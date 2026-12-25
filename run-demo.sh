#!/bin/sh
# macOS/Linux launcher for the spring-mcp-guard demo. Requires JDK 8+ on PATH.
# Put this script next to the demo jar (as in the release zip), then run ./run-demo.sh
set -eu
DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

if ! command -v java >/dev/null 2>&1; then
  echo "ERROR: java not found on PATH. Install JDK 8 or newer and retry." >&2
  exit 1
fi

JAR="$DIR/spring-mcp-guard-demo-0.2.0.jar"
if [ ! -f "$JAR" ]; then
  # Fall back to any demo jar sitting next to this script.
  JAR=$(ls "$DIR"/spring-mcp-guard-demo-*.jar 2>/dev/null | head -n 1 || true)
fi
if [ -z "${JAR:-}" ] || [ ! -f "$JAR" ]; then
  echo "ERROR: spring-mcp-guard-demo-0.2.0.jar not found next to this script ($DIR)." >&2
  echo "Download it from https://github.com/sssjack/spring-mcp-guard/releases (v0.2.0)" >&2
  exit 1
fi

echo "Starting spring-mcp-guard demo: $JAR"
echo "Open http://localhost:8080 in your browser (Ctrl+C to stop)."
echo "If startup fails with 'Port 8080 was already in use', stop the other process"
echo "or pick another port: ./run-demo.sh --server.port=8081"
exec java -jar "$JAR" "$@"
