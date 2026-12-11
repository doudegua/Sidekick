# HANDOFF：agentic-web 项目启动说明

> 这份文档是给这个新会话的交接材料。读完请**先复述你的理解与计划**，等确认后再动手写代码。

---

## 这个项目要做什么

一个传统 Spring Boot 后端，里面缝进一个 agent 运行时（DSH）。对外包装成「智能客服 / 运营助手 / 工单助手」这类系统。

**业务外壳不重要。** 明确说过：不面产品，业务流转不是主要问题。重点是**技术骨架**，是“传统 Java + 内嵌 agent”这套东西能不能真正跑通、能不能讲清楚。

核心判断：后端岗位的区分度已经从“会写 CRUD”转移到“能把 agent 缝进业务系统”。

---

## 参考项目（可以复制骨架，不要复制业务）

`/Users/huakaifugui/Workspace/Java/@web/draft/my-project`

已经上线运行的校园论坛，技术栈 Spring Boot 3 + Vue 3 + MySQL 8 + Redis + RabbitMQ + Kafka + MinIO + Docker Compose。骨架质量高，注释密度大，写了大量“为什么这么做、不这么做会怎样”。先去读它的 `AGENT.md` 和几个 config 类。

### 可以复制（通用骨架）

- `my-project-backend/src/main/java/net/doudegua/config/` 下的 `SecurityConfiguration`、`WebConfiguration`、`CacheConfiguration`（Caffeine + TTL 抖动）、`MinioConfiguration`
- `filter/` 下的 `JwtAuthorizeFilter`、`FlowLimitFilter`（Redis Lua 限流）
- `utils/` 下的 `JwtUtils`、`FlowUtils`、`SnowflakeIdGenerator`、`ControllerUtils`
- `entity/RestBean`（统一返回）与统一异常处理
- `Dockerfile`、`docker-compose.yml`、`my-project-frontend/nginx.conf`
- 前端骨架：router、`src/net/index.js`、登录页、布局组件

### 不要复制（论坛业务）

- Topic / Comment / TopicLike / Course / Video 的 entity、mapper、service、controller
- `schema.sql` 里对应的业务表
- 所有业务页面

---

## DSH 的集成方式（已核实）

- DSH 有 `--profile sdk-minimal`：SDK stdio 启动 + JSON-RPC 服务、持久 shell、`read_image`、`working_directory` 三个工具、MCP 资源、Session 持久化到 `$DSH_HOME/sessions`（未压缩 JSONL）。**这个 profile 本来就没有 Web UI**，不需要去抠界面。
- 自定义靠 `--patch` 文件和 `dsh plugin --profile ...`，改 Cordis 配置树。不要去 fork DSH 源码。
- DSH 可以配 MCP 客户端条目，所以它能通过 MCP 调用我们的后端接口。

---

## 目标架构

```
浏览器
  │  POST /api/agent/task        提交任务，立刻返回 taskId
  ▼
Spring Boot ──► RabbitMQ ──► AgentWorker
                                │  起/复用子进程
                                ▼
                    dsh --profile sdk-minimal（JSON-RPC over stdio）
                                │  MCP client
                                ▼
                        我们的 MCP server ──► Spring Boot 内部接口
                                ▼
                    结果写回 MySQL + Redis
浏览器 ◄── SSE /api/agent/task/{id}/stream
```

---

## 目录结构（建议，可调整）

```
agentic-web/
├── backend/            复制骨架，删掉论坛业务
├── frontend/           复制骨架
├── mcp-server/         新写，把 backend 的查询能力包装成 MCP 工具
├── agent/              DSH workspace 与 DSH_HOME 都指向这里
│   ├── cordis.patch.yml
│   ├── prompts/
│   └── sessions/
├── docker-compose.yml
├── docs/
└── README.md
```

把 DSH 的 workspace 和 `DSH_HOME` 限制在 `agent/` 下，让它碰不到 `backend/` 的代码。

---

## 最小闭环（第一版只做这个）

```
① 建表 agent_task（id / 输入 / 状态 / 结果 / 时间）
② POST /api/agent/task 写库、投 RabbitMQ、立刻返回 taskId
③ Worker 消费 → 起 dsh 子进程 → 通过 JSON-RPC 发一句提示词
④ 拿到结果写回 task 表
⑤ GET /api/agent/task/{id} 返回结果
```

这五步全是无业务的技术骨架。跑通之后再挂 MCP 工具、SSE、前端。

---

## 需要重点想清楚的技术点

1. **进程边界**：Java 怎么管理 dsh 子进程（启动、超时、崩溃重启、并发多实例）
2. **会话映射**：一个业务任务对应一个 DSH session，路径怎么算、怎么隔离
3. **代理身份**：agent 异步执行时没有用户 JWT，它调后端接口用谁的身份
4. **异步与可靠性**：长任务走 RabbitMQ，失败重试、DLT、幂等（参考项目里抢课那套可以直接借鉴）
5. **成本限流**：每次 agent 调用烧 token，用 Redis 限流
6. **流式输出**：SSE 怎么把 dsh 的逐块输出转给前端

---

## 工作方式

项目主人是学习者，做这个是为了能在面试里讲清楚技术细节。

- 每一步先说清在解决什么问题、不这么做会怎样，再动手
- 同时要给能跑的完整代码，不要只给原理和伪代码
- 不要一次给一大坨，按最小闭环一步步来
- 他会自己动手写一部分，别全包
- 凡是你没验证过的结论，明确标出来，别说得像事实

---

## 现在请先做

1. 读参考项目的 `AGENT.md` 和几个 config 类，了解骨架风格
2. 确认 DSH 在这个工作区的实际形态（`dsh --help`、profile 列表、sdk-minimal 的 JSON-RPC 怎么用）
3. 把你的理解、疑问、第一版计划讲出来，特别是不确定的地方

**先不要写代码，等确认后再开始。**
