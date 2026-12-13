#!/bin/sh
# 容器内启动 MCP server。dsh-mcp-client 通过 stdio 拉起它。
set -e
exec java -jar /app/mcp/mcp-server.jar
