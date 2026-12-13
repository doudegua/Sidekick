# DSH 容器沙箱

把 DSH 运行时（Node）和 MCP server（Java）打进一个镜像，Java 后端通过
`docker run -i` 与容器内进程用 stdio JSON-RPC 通信。一任务一容器，用完自动删除。

## 构建

先构建 MCP server（镜像要用它的 jar）：

```bash
cd mcp-server && mvn -q package
```

再构建镜像（在仓库根目录执行）：

```bash
docker build -f sandbox/Dockerfile -t agentic-dsh:0.1 .
```

镜像约 1.1GB：Node 24 + JRE 17 + 构建期装好的 agent 依赖。

## 启用

```bash
export AGENT_SANDBOX_ENABLED=true
cd backend && mvn spring-boot:run
```

执行路径的选择顺序：容器沙箱 > worker 池 > 一任务一进程。

## 隔离边界

- 只挂载两个可写目录：`agent/workspace` 和 `agent/home`（DSH_HOME）。
  `backend/`、`frontend/`、`.git` 不进容器，容器里访问宿主路径会报
  `No such file or directory`。
- 资源限制：`--memory 1g --cpus 2 --pids-limit 256`，由 `agent.sandbox.*` 配置。
- 以宿主机 uid:gid 运行（非 root），根文件系统只读，`--cap-drop ALL`，
  `--security-opt no-new-privileges`；`/tmp` 单独挂 `rw,exec,nosuid,nodev` tmpfs。
- 容器内 MCP server 通过 `host.docker.internal:8080` 回调后端内部接口。

## 已知约束

- 不要给 `/tmp` 挂 `--tmpfs`：Docker 默认带 `noexec`，DSH 加载器会先把原生模块
  落到 `/tmp` 再 `dlopen`，noexec 下会报找不到可用 native binding。
- 一任务一容器启动比池化慢，适合演示隔离和不可信输入；高频任务切回池化。
- 镜像内依赖是 Linux 平台产物，不能直接复用宿主机的 `agent/node_modules`。
- MCP server 必须是 Java 17 字节码：改 `release` 后要 `mvn clean package`，
  否则 Maven 可能复用旧 class，容器里 JRE 17 会报 UnsupportedClassVersionError。
- 镜像内的文件在构建时统一放宽了读权限（仓库文件默认 600，非 root 读不到）。
- 首次构建需要拉取 `node:24-bookworm-slim`；本机镜像加速器不稳定时，
  可以从可用镜像站拉取后 `docker tag` 成该名字。
