# DSH 沙箱镜像：Node 24 + JRE 17 + 已装好的 agent 依赖 + MCP server。
# 镜像里只放运行时需要的东西；宿主机只挂 workspace 和 DSH_HOME，
# backend/frontend/.git 等仓库目录根本不进容器。
FROM node:24-bookworm-slim

# MCP server 是 Java 17 字节码（见 mcp-server/pom.xml 的 release），只装 JRE
RUN apt-get update \
    && apt-get install -y --no-install-recommends openjdk-17-jre-headless ca-certificates \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# 依赖只装一次，锁文件保证可复现；Linux 下会装 linux 平台的原生模块
COPY agent/package.json agent/pnpm-lock.yaml ./
RUN npm i -g pnpm@10.34.5 \
    && CI=true pnpm install --frozen-lockfile

# 项目自己的 patch、提示词、MCP server
COPY agent/cordis.patch.yml ./cordis.patch.yml
COPY agent/prompts ./prompts
COPY mcp-server/target/mcp-server.jar ./mcp/mcp-server.jar
COPY sandbox/run-mcp.sh ./run-mcp.sh
RUN chmod +x ./run-mcp.sh \
    && mkdir -p /app/home /app/workspace \
    # 仓库里很多文件是 600（写工具默认权限），容器以非 root 运行时需要可读
    && chmod -R a+rX /app

ENV DSH_HOME=/app/home
WORKDIR /app/workspace

# 容器启动即进入 SDK stdio 模式；Java 后端通过 docker run -i 与它通信
ENTRYPOINT ["node", "/app/node_modules/@deepseek-ai/dsh/lib/bin.js", \
            "--profile", "sdk-minimal", "--patch", "/app/cordis.patch.yml"]
