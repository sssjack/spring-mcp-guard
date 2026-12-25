#!/bin/sh
# macOS/Linux launcher: requires JDK 8+ on PATH.
exec java -jar "$(dirname "$0")/spring-mcp-guard-demo-0.1.0.jar" "$@"
