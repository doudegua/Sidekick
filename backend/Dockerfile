# 后端镜像：agent 运行时（Node + 已装依赖）+ Spring Boot jar + MCP server。
# 运行时基于预构建的 Temurin JRE，避免在镜像里 apt 装 JDK（网络慢时不稳定）。
#
# 构建前先在宿主机打包：
#   cd backend && mvn -q -DskipTests package
#   cd mcp-server && mvn -q clean package

FROM node:24-bookworm-slim AS agent-deps
WORKDIR /opt/agent
COPY agent/package.json agent/pnpm-lock.yaml ./
RUN npm i -g pnpm@10.34.5 \
    && CI=true pnpm install --frozen-lockfile
COPY agent/cordis.patch.yml ./cordis.patch.yml
COPY agent/prompts ./prompts
RUN chmod -R a+rX /opt/agent

# 直接用本地已拉取的 JDK 镜像做运行时基座（自带 JRE 21），
# 避免再拉一份 JRE 镜像；镜像体积的代价换构建稳定。
FROM maven:3.9-eclipse-temurin-21

COPY --from=agent-deps /usr/local/bin/node /usr/local/bin/node
COPY --from=agent-deps /opt/agent /opt/agent
COPY backend/target/agentic-web-backend-0.0.1-SNAPSHOT.jar /app/backend.jar
COPY mcp-server/target/mcp-server.jar /opt/mcp/mcp-server.jar

# 后端容器以 root 运行，不需要递归改权限；递归 chmod 在大依赖目录上会卡很久
RUN printf '#!/bin/sh\nexec java -jar /opt/mcp/mcp-server.jar\n' > /opt/mcp/run.sh \
    && chmod +x /opt/mcp/run.sh \
    && mkdir -p /opt/agent/home /opt/agent/workspace

ENV TZ=Asia/Shanghai

WORKDIR /app
EXPOSE 8080

# 健康检查放 compose 里用 node fetch 做，镜像不额外装 curl
ENTRYPOINT ["java", "-jar", "/app/backend.jar"]
