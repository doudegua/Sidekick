#!/bin/sh
# MCP server 启动脚本：dsh-mcp-client 通过 stdio 拉起这个进程。
# dsh 会清洗子进程环境，所以需要的值都通过 patch 文件里的 !!js 表达式显式注入。
set -e
DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
JAVA_BIN=${AGENT_JAVA_BIN:-java}
exec "$JAVA_BIN" -jar "$DIR/target/mcp-server.jar"
