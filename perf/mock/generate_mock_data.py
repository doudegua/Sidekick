#!/usr/bin/env python3
"""生成客服场景的 mock 数据（客户 / 订单 / 工单 / 知识库）。

为什么需要它：
  缓存和 agent 工具只有在"读多、热点集中、数据量够大"时才测得出收益。
  这个脚本按热点分布造数据：2% 的 VIP 客户、10% 的高频客户承担大部分订单和工单，
  知识库前 20 篇是热点文章。压测脚本按这个分布打，才能看到命中率和 p99 的变化。

用法：
  # 只生成 SQL 文件，自己导入
  python3 perf/mock/generate_mock_data.py

  # 生成并直接导入本地 MySQL（会先执行 schema.sql，然后 TRUNCATE 这几张表）
  python3 perf/mock/generate_mock_data.py --execute

  # 调规模（默认 2 万客户 / 10 万订单 / 3 万工单 / 300 篇文章）
  python3 perf/mock/generate_mock_data.py --customers 50000 --orders 300000 --execute

依赖：只用到 Python 标准库；--execute 需要 PATH 里有 mysql 客户端（root 无密码，库 agentic_web）。
"""
import argparse
import datetime
import os
import random
import subprocess
import sys

SURNAMES = "赵钱孙李周吴郑王冯陈褚卫蒋沈韩杨朱秦尤许何吕施张孔曹严华金魏陶姜"
GIVEN = "伟芳娜秀英敏静丽强磊军洋勇艳杰娟涛明超霞平刚桂英华建国志强秀兰海燕"
CITIES = ["北京", "上海", "广州", "深圳", "杭州", "成都", "武汉", "南京", "西安", "苏州", "天津", "重庆", "长沙", "郑州", "青岛"]
PRODUCTS = [
    ("轻量跑鞋", 299), ("降噪耳机", 899), ("智能手表", 1299), ("保温杯", 129),
    ("双肩包", 459), ("机械键盘", 599), ("护眼台灯", 259), ("空气炸锅", 499),
    ("电动牙刷", 199), ("充电宝", 159), ("瑜伽垫", 89), ("咖啡豆礼盒", 168),
]
CHANNELS = ["淘宝", "京东", "抖音", "小程序"]
CHANNEL_WEIGHTS = [40, 25, 20, 15]
TICKET_TYPES = ["咨询", "物流", "售后", "投诉"]
TICKET_STATUS = ["OPEN", "PROCESSING", "RESOLVED", "CLOSED"]
TICKET_TEMPLATES = {
    "咨询": ["这个商品有优惠吗？", "尺码怎么选？", "什么时候补货？", "支持七天无理由吗？"],
    "物流": ["快递三天没更新了", "能改地址吗？", "显示签收但我没收到", "发什么快递？"],
    "售后": ["收到货有划痕", "耳机一边没声音", "想换货怎么操作", "保修期多久？"],
    "投诉": ["客服态度差", "承诺赠品没发", "退款拖了一周", "活动价格和页面不一致"],
}
KNOWLEDGE_CATEGORIES = ["活动规则", "退换货", "物流", "产品使用", "发票"]
KNOWLEDGE_TITLES = [
    "双十一活动规则总览", "满减与优惠券叠加说明", "七天无理由退货流程",
    "换货地址与运费承担", "物流异常处理话术", "签收异常处理流程",
    "耳机配对与重置方法", "手表充电与续航说明", "发票开具与邮寄",
    "大促期间发货时效说明",
]

DDL_CANDIDATES = [
    os.path.join(os.path.dirname(__file__), "..", "..", "backend",
                 "src", "main", "resources", "db", "schema.sql"),
]


def sql_value(value):
    if value is None:
        return "NULL"
    if isinstance(value, (int, float)):
        return str(value)
    text = str(value).replace("\\", "\\\\").replace("'", "''")
    return f"'{text}'"


def write_batches(handle, table, columns, rows, chunk=500):
    if not rows:
        return
    column_sql = ",".join(columns)
    for start in range(0, len(rows), chunk):
        handle.write(f"INSERT INTO {table} ({column_sql}) VALUES\n")
        handle.write(",\n".join(
            "(" + ",".join(sql_value(v) for v in row) + ")" for row in rows[start:start + chunk]))
        handle.write(";\n")


def weighted_pick(rng, weights):
    return rng.choices(range(len(weights)), weights=weights, k=1)[0]


def random_time(rng, days=365):
    now = datetime.datetime.now()
    delta = datetime.timedelta(seconds=rng.randint(0, days * 86400))
    return (now - delta).strftime("%Y-%m-%d %H:%M:%S")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--customers", type=int, default=20000)
    parser.add_argument("--orders", type=int, default=100000)
    parser.add_argument("--tickets", type=int, default=30000)
    parser.add_argument("--articles", type=int, default=300)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--out", default=os.path.join(os.path.dirname(__file__), "mock-data.sql"))
    parser.add_argument("--execute", action="store_true", help="生成后直接导入本地 MySQL")
    parser.add_argument("--recreate", action="store_true",
                        help="先 DROP 这五张 mock 表再按 schema 重建（改表结构时用）")
    parser.add_argument("--database", default="agentic_web")
    parser.add_argument("--host", default=None, help="MySQL host（默认走本机 socket）")
    parser.add_argument("--port", type=int, default=None, help="MySQL 端口")
    parser.add_argument("--user", default="root", help="MySQL 用户")
    parser.add_argument("--password", default=None, help="MySQL 密码")
    args = parser.parse_args()

    rng = random.Random(args.seed)
    total = args.customers

    # 热点分布：按 Zipf 式衰减造"头部客户"，与真实客服场景相符——
    # 少数高价值/问题频发客户贡献了大部分进线和工单，缓存要扛的就是这些 key。
    # 权重 = 1 / rank^0.7；排名越靠前，被查/下单/进线的概率越高。
    customer_weights = [1.0 / ((rank + 1) ** 0.7) for rank in range(total)]
    # 前 2% 的客户标记为 VIP，压测时热点 key 就落在他们身上
    vip_ids = set(range(1, max(2, total // 50) + 1))

    print(f"生成客户 {total} 条（VIP {len(vip_ids)}，头部客户按 Zipf 分布）...")
    customers = []
    for cid in range(1, total + 1):
        level = 3 if cid in vip_ids else rng.choices([0, 1, 2], weights=[70, 22, 8])[0]
        customers.append((
            cid,
            rng.choice(SURNAMES) + "".join(rng.choice(GIVEN) for _ in range(rng.choice([1, 2]))),
            f"1{rng.choice('3456789')}{rng.randint(100000000, 999999999)}",
            rng.choice(CITIES),
            level,
            1 if cid in vip_ids else 0,
            round(rng.uniform(0, 50000), 2),
            random_time(rng, 30),
            random_time(rng, 365),
        ))

    print(f"生成订单 {args.orders} 条...")
    orders = []
    order_no_seq = 2026000000
    for _ in range(args.orders):
        cid = weighted_pick(rng, customer_weights) + 1
        product, price = rng.choice(PRODUCTS)
        status = rng.choices(
            ["PAID", "SHIPPED", "REFUNDING", "REFUNDED", "CLOSED"],
            weights=[35, 40, 8, 7, 10])[0]
        order_no_seq += 1
        channel = rng.choices(CHANNELS, weights=CHANNEL_WEIGHTS)[0]
        orders.append((cid, f"O{order_no_seq}", product, round(price * rng.uniform(0.8, 1.2), 2),
                       status, channel, random_time(rng, 365)))

    print(f"生成工单 {args.tickets} 条...")
    tickets = []
    for _ in range(args.tickets):
        cid = weighted_pick(rng, customer_weights) + 1
        ticket_type = rng.choice(TICKET_TYPES)
        status = rng.choices(["OPEN", "PROCESSING", "RESOLVED", "CLOSED"],
                             weights=[18, 17, 40, 25])[0]
        created = random_time(rng, 180)
        tickets.append((
            cid,
            rng.choice([None, rng.randint(1, max(1, args.orders))]),
            ticket_type,
            status,
            rng.choices([1, 2, 3], weights=[50, 35, 15])[0],
            rng.choice(TICKET_TEMPLATES[ticket_type]),
            rng.choice(["", "坐席A", "坐席B", "坐席C"]),
            created,
            created,
        ))

    print(f"生成知识库 {args.articles} 篇...")
    articles = []
    for aid in range(1, args.articles + 1):
        title = rng.choice(KNOWLEDGE_TITLES)
        articles.append((
            f"{title}（{aid:03d}）",
            rng.choice(KNOWLEDGE_CATEGORIES),
            f"{title}。这是 mock 内容，用于演示知识库检索与缓存。关键词：{rng.choice(['退款', '优惠券', '物流', '保修', '发票'])}。",
            random_time(rng, 365),
        ))

    with open(args.out, "w", encoding="utf-8") as handle:
        handle.write("SET NAMES utf8mb4;\n")
        for table in ("db_customer_order", "db_service_ticket", "db_knowledge_article", "db_customer"):
            handle.write(f"TRUNCATE TABLE {table};\n")
        write_batches(handle, "db_customer",
                      ["id", "name", "phone", "city", "level", "vip", "total_spend",
                       "last_active_at", "created_at"], customers)
        write_batches(handle, "db_customer_order",
                      ["customer_id", "order_no", "product_name", "amount", "status", "channel",
                       "created_at"], orders)
        write_batches(handle, "db_service_ticket",
                      ["customer_id", "order_id", "type", "status", "priority", "content",
                       "assignee", "created_at", "updated_at"], tickets)
        write_batches(handle, "db_knowledge_article",
                      ["title", "category", "content", "updated_at"], articles)

    size_mb = os.path.getsize(args.out) / 1024 / 1024
    print(f"SQL 已生成: {args.out} ({size_mb:.1f} MB)")

    def mysql_cmd(*extra):
        command = ["mysql"]
        if args.host:
            command.append(f"-h{args.host}")
        if args.port:
            command.append(f"-P{args.port}")
        command.append(f"-u{args.user}")
        if args.password:
            command.append(f"-p{args.password}")
        command.extend(extra)
        return command

    if args.execute:
        ddl = next((path for path in DDL_CANDIDATES if os.path.isfile(path)), None)
        if ddl is None:
            raise SystemExit("找不到 schema.sql，无法建表")
        if args.recreate:
            print("重建 mock 表 ...")
            subprocess.run(
                mysql_cmd("-e",
                          f"DROP TABLE IF EXISTS {args.database}.db_customer_order, {args.database}.db_service_ticket, "
                          f"{args.database}.db_knowledge_article, {args.database}.db_customer;"),
                check=True)
        print(f"执行 schema.sql: {ddl}")
        subprocess.run(mysql_cmd(args.database), stdin=open(ddl, "rb"), check=True)
        print(f"导入数据到 {args.database} ...")
        subprocess.run(mysql_cmd(args.database), stdin=open(args.out, "rb"), check=True)
        print("导入完成")
        subprocess.run(
            mysql_cmd("-e",
                      f"SELECT 'customer' t, COUNT(*) c FROM {args.database}.db_customer "
                      f"UNION ALL SELECT 'order', COUNT(*) FROM {args.database}.db_customer_order "
                      f"UNION ALL SELECT 'ticket', COUNT(*) FROM {args.database}.db_service_ticket "
                      f"UNION ALL SELECT 'article', COUNT(*) FROM {args.database}.db_knowledge_article;"),
            check=True)


if __name__ == "__main__":
    sys.exit(main())
