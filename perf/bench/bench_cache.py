#!/usr/bin/env python3
"""缓存压测：同一套 Zipf 热点流量，对比三种读路径。

- db    : 直接查库（/internal/bench/customer/{id}?level=db），无缓存基线
- redis : 只读 Redis L2（预热后），测 L2 命中
- cache : 正常业务读路径，L1 + L2

另外测一次"冷 key 并发回源"，验证 SETNX + 本地单飞是否只打一次 DB。

只依赖标准库，用法：
  python3 perf/bench/bench_cache.py --requests 3000 --concurrency 8
"""
import argparse
import json
import random
import re
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

DB_LOAD_PATTERN = re.compile(
    r'cache_access_total\{[^}]*layer="db"[^}]*result="load"[^}]*\}\s+([\d.]+)'
)
PROM_PATTERN = re.compile(
    r'cache_access_total\{[^}]*layer="(?P<layer>[^"]+)"[^}]*name="customer"[^}]*result="(?P<result>[^"]+)"[^}]*\}\s+(?P<value>[\d.]+)'
)


def get(url, token, timeout=10):
    request = urllib.request.Request(url, headers={"X-Agent-Token": token})
    started = time.perf_counter()
    with urllib.request.urlopen(request, timeout=timeout) as response:
        response.read()
    return (time.perf_counter() - started) * 1000.0


def fetch_counters(base_url, token):
    request = urllib.request.Request(base_url + "/actuator/prometheus")
    with urllib.request.urlopen(request, timeout=10) as response:
        text = response.read().decode("utf-8", "replace")
    counters = {}
    for match in PROM_PATTERN.finditer(text):
        key = (match.group("layer"), match.group("result"))
        counters[key] = float(match.group("value"))
    return counters


def fetch_db_load_total(base_url):
    """跨画像/订单/工单三个资源的 DB 回源总数，用于验证单飞"""
    request = urllib.request.Request(base_url + "/actuator/prometheus")
    with urllib.request.urlopen(request, timeout=10) as response:
        text = response.read().decode("utf-8", "replace")
    return sum(float(value) for value in DB_LOAD_PATTERN.findall(text))


def percentiles(latencies, points=(50, 95, 99)):
    ordered = sorted(latencies)
    result = {}
    for point in points:
        index = min(len(ordered) - 1, int(round(point / 100.0 * (len(ordered) - 1))))
        result[point] = ordered[index]
    return result


def run_phase(name, url_builder, ids, concurrency, token):
    latencies = []
    errors = []

    def one(customer_id):
        try:
            return get(url_builder(customer_id), token), None
        except Exception as exc:  # noqa: BLE001 - 压测脚本只关心失败率
            return None, str(exc)

    started = time.perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as pool:
        for latency, error in pool.map(one, ids):
            if error:
                errors.append(error)
            else:
                latencies.append(latency)
    wall = time.perf_counter() - started
    points = percentiles(latencies)
    return {
        "name": name,
        "requests": len(ids),
        "concurrency": concurrency,
        "wall": wall,
        "throughput": len(ids) / wall,
        "p50": points[50],
        "p95": points[95],
        "p99": points[99],
        "errors": len(errors),
        "errorSample": errors[0] if errors else None,
    }


def zipf_ids(customers, requests, seed, exponent):
    rng = random.Random(seed)
    weights = [1.0 / ((rank + 1) ** exponent) for rank in range(customers)]
    return rng.choices(range(1, customers + 1), weights=weights, k=requests)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--agent-token", default="local-dev-agent-token")
    parser.add_argument("--customers", type=int, default=20000)
    parser.add_argument("--requests", type=int, default=3000)
    parser.add_argument("--concurrency", type=int, default=8)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--zipf-exponent", type=float, default=0.8)
    parser.add_argument("--cold-concurrency", type=int, default=50)
    parser.add_argument("--markdown-out", default=None)
    args = parser.parse_args()

    token = args.agent_token
    ids = zipf_ids(args.customers, args.requests, args.seed, args.zipf_exponent)
    distinct = list(dict.fromkeys(ids))
    print(f"客户池={args.customers} 请求={args.requests} 并发={args.concurrency} "
          f"不同客户={len(distinct)} Zipf指数={args.zipf_exponent}")

    # 预热：让 L1/L2 都填上，再测纯读
    print("预热缓存 ...")
    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        list(pool.map(lambda cid: get(f"{args.base_url}/internal/bench/customer/{cid}?level=cache", token), distinct))

    results = []
    counters_before = fetch_counters(args.base_url, token)
    for level, label in (("db", "纯 DB"), ("redis", "Redis L2"), ("cache", "L1+L2")):
        before = fetch_counters(args.base_url, token)
        phase = run_phase(label, lambda cid, lv=level: f"{args.base_url}/internal/bench/customer/{cid}?level={lv}",
                          ids, args.concurrency, token)
        after = fetch_counters(args.base_url, token)
        phase["counters"] = {
            key: after.get(key, 0) - before.get(key, 0)
            for key in set(after) | set(before)
        }
        results.append(phase)
        print(f"{label}: {phase['throughput']:.0f} rps p50={phase['p50']:.2f}ms "
              f"p95={phase['p95']:.2f}ms p99={phase['p99']:.2f}ms 错误={phase['errors']}")

    # 冷 key 并发：删缓存后同时打同一个客户，验证单飞
    cold_id = ids[0]
    cold_url = f"{args.base_url}/internal/bench/customer/{cold_id}?level=cache"
    evict_request = urllib.request.Request(
        f"{args.base_url}/internal/bench/evict/{cold_id}",
        headers={"X-Agent-Token": token},
        method="DELETE")
    evict_body = json.loads(urllib.request.urlopen(evict_request, timeout=10).read().decode("utf-8"))
    if evict_body.get("code") != 200:
        raise RuntimeError(f"清缓存失败: {evict_body}")
    cold_before = fetch_db_load_total(args.base_url)
    cold_started = time.perf_counter()
    with ThreadPoolExecutor(max_workers=args.cold_concurrency) as pool:
        list(pool.map(lambda _: get(cold_url, token), range(args.cold_concurrency)))
    cold_wall = time.perf_counter() - cold_started
    cold_after = fetch_db_load_total(args.base_url)
    cold_db_loads = cold_after - cold_before

    markdown = build_markdown(args, results, cold_id, cold_wall, cold_db_loads)
    print()
    print(markdown)
    if args.markdown_out:
        with open(args.markdown_out, "w", encoding="utf-8") as file:
            file.write(markdown)
        print(f"结果已写入 {args.markdown_out}")


def build_markdown(args, results, cold_id, cold_wall, cold_db_loads):
    lines = [
        "## 缓存压测结果",
        "",
        f"- 客户池：{args.customers}，请求数：{args.requests}/路径，并发：{args.concurrency}",
        f"- 流量分布：Zipf（指数 {args.zipf_exponent}），热点集中在少数客户",
        "",
        "| 读路径 | 吞吐 (req/s) | p50 (ms) | p95 (ms) | p99 (ms) | 错误 |",
        "|---|---:|---:|---:|---:|---:|",
    ]
    for phase in results:
        lines.append(
            f"| {phase['name']} | {phase['throughput']:.0f} | {phase['p50']:.2f} | "
            f"{phase['p95']:.2f} | {phase['p99']:.2f} | {phase['errors']} |"
        )
    lines += ["", "| 读路径 | L1 hit | L1 miss | L2 hit | L2 miss | DB load |",
              "|---|---:|---:|---:|---:|---:|"]
    for phase in results:
        counters = phase["counters"]
        lines.append(
            f"| {phase['name']} | {counters.get(('l1', 'hit'), 0):.0f} | "
            f"{counters.get(('l1', 'miss'), 0):.0f} | {counters.get(('l2', 'hit'), 0):.0f} | "
            f"{counters.get(('l2', 'miss'), 0):.0f} | {counters.get(('db', 'load'), 0):.0f} |"
        )
    lines += [
        "",
        "> 计数器只统计走缓存读路径的请求；纯 DB / 纯 Redis 两行不经过 cache.access 埋点，所以为 0。",
        "",
        f"冷 key 并发回源：客户 {cold_id} 被 {args.cold_concurrency} 个请求同时命中，"
        f"耗时 {cold_wall * 1000:.1f}ms，三个资源合计 DB 回源 {cold_db_loads:.0f} 次"
        f"（组合查询含画像/订单/工单三个资源，单飞生效时每个资源 1 次，合计 3；"
        f"50 并发无单飞时约 150 次）。",
        "",
        "> 说明：客户端是 Python 线程 + urllib，本身有 0.2~0.4ms 的调度/HTTP 开销，"
        "三条路径都包含这部分固定成本；对比看相对差异，不要当成服务端净耗时。",
    ]
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    main()
