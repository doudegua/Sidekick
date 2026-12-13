# agentic-web

一个「传统 Spring Boot 后端 + 内嵌 agent 运行时（DSH）」的演示项目：业务侧是客服/运营平台，agent 通过 MCP 工具查询业务数据，任务异步执行，过程用 SSE 推送。

技术栈：Spring Boot 3.5 / MySQL 8 / Redis / RabbitMQ / MyBatis-Plus / Caffeine / Node 24（DSH 运行时）/ Docker。

## 目录

```
backend/     Spring Boot 业务后端 + agent 编排（MQ、SSE、缓存、限流、worker 池）
frontend/    Vue 3 + Element Plus + ECharts（任务台、经营看板）
agent/       DSH 运行时：package.json 锁版本、cordis patch、系统提示词
mcp-server/  把后端查询包成 MCP 工具的独立 Java 进程（stdio）
sandbox/     DSH 容器沙箱镜像（Node + JRE + MCP）
perf/mock/   客服场景 mock 数据生成器（客户/订单/工单/知识库）
docker/      compose 用的初始化 SQL
```

架构与关键取舍见各模块里的注释；沙箱说明见 [sandbox/README.md](sandbox/README.md)。

## 本地开发

依赖：JDK 21、Maven、Node 24（nvm）、Docker（仅沙箱模式需要）、本机 MySQL/Redis/RabbitMQ。

```bash
# 1. agent 运行时依赖（一次）
cd agent && pnpm install

# 2. MCP server jar（镜像/后端部署都要）
cd mcp-server && mvn -q package

# 3. 后端
cd backend && mvn spring-boot:run

# 4. 前端（5173 被占时换端口）
cd frontend && pnpm dev --port 5174
```

数据库表由 `schema.sql` 启动时自动创建。mock 数据：

```bash
python3 perf/mock/generate_mock_data.py --execute
```

## Docker Compose 部署

前置：先在宿主机打包后端和 MCP（镜像构建只做组装，镜像内不再跑 Maven）：

```bash
cd backend && mvn -q -DskipTests package
cd mcp-server && mvn -q clean package
```

```bash
cp .env.example .env
# 填 DEEPSEEK_API_KEY，改 JWT_KEY / MYSQL_ROOT_PASSWORD
docker compose up -d --build
```

- 前端：http://127.0.0.1:8090
- MySQL：127.0.0.1:3307（方便从本机灌 mock 数据）
- RabbitMQ 管理台：http://127.0.0.1:15673（guest/guest）
- 演示账号：`admin / 123456`、`demo / demo123`（仅 compose 初始化时写入）

灌 mock 数据：

```bash
python3 perf/mock/generate_mock_data.py --host 127.0.0.1 --port 3307 \
  --user root --password "$MYSQL_ROOT_PASSWORD" --execute
```

后端镜像里包含 Node 24 + agent 依赖，默认走 worker 池；容器沙箱是独立镜像 `agentic-dsh`，
本地开发时用 `AGENT_SANDBOX_ENABLED=true` 打开（见 sandbox/README.md）。compose 不挂 docker
socket，所以 agent 在 backend 容器内以 worker 池方式运行。

镜像构建说明：首次构建会从 npm 下载 agent 依赖，网络慢时耗时较长；后端镜像基于本地已有的
JDK 21 镜像组装，避免在镜像里 apt 安装 JRE。

## 压测

缓存三条读路径（纯 DB / Redis L2 / L1+L2）用同一套 Zipf 热点流量对比：

```bash
python3 perf/bench/bench_cache.py --requests 3000 --concurrency 8   --markdown-out perf/bench/RESULTS.md
```

压测端点 `/internal/bench/customer/{id}?level=db|redis|cache` 只用于演示，服务令牌保护。
最近一次结果在 [perf/bench/RESULTS.md](perf/bench/RESULTS.md)：热点流量下 L1+L2 吞吐约为
纯 DB 的 1.7 倍；冷 key 50 并发只回源 3 次（每个资源一次）。

## 已实现

- 账号/JWT、统一返回与异常、限流
- agent 任务：RabbitMQ 异步、幂等抢占、重试/死信、启动恢复
- DSH 子进程：stdio JSON-RPC、超时/回收、worker 池、容器沙箱
- MCP 工具：客户画像/订单/工单/销售分析，服务令牌身份
- 两级缓存：Caffeine + Redis，TTL 抖动/空值缓存/SETNX 单飞
- 客服工单闭环：创建/队列/详情/指派/状态流转/关闭，状态机校验 + 操作审计 + 缓存失效
- 知识库检索（关键词版），客服 agent 可先查政策再回答并注明来源
- agent 写工具：创建工单、改工单状态（人工明确要求时调用，审计 operator=0）
- SSE 步骤级过程推送、数字员工预设、结构化结论卡片与动作记录
- 成本闸门：日 token 预算 + 提交频率
