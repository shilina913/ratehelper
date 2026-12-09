#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJECT_DIR"

# Codex bundles these tools on this machine. Prefer a regular Node installation.
RUNTIME_DIR="$HOME/.cache/codex-runtimes/codex-primary-runtime/dependencies"
if ! command -v node >/dev/null 2>&1 || [[ "$(command -v node)" == /Applications/ChatGPT.app/* ]]; then
  if [[ -x "$RUNTIME_DIR/node/bin/node" ]]; then
    export PATH="$RUNTIME_DIR/node/bin:$PATH"
  fi
fi
if ! command -v pnpm >/dev/null 2>&1 && [[ -x "$RUNTIME_DIR/bin/fallback/pnpm" ]]; then
  export PATH="$RUNTIME_DIR/bin/fallback:$PATH"
fi

for tool in java mvn node pnpm curl lsof; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "缺少 $tool，请安装后重试。" >&2
    exit 1
  fi
done

for port in 8080 5174; do
  if lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "端口 $port 已占用，请先停止原服务，再运行此脚本。" >&2
    exit 1
  fi
done

export VITE_CHAT_MODE="${VITE_CHAT_MODE:-agentscope}"
export RATEHELPER_MODEL_ENABLED="${RATEHELPER_MODEL_ENABLED:-true}"

if [[ ! -x frontend/node_modules/.bin/vite ]]; then
  pnpm --dir frontend install --frozen-lockfile
fi

echo "正在构建后端…"
mvn -B -f backend/pom.xml -DskipTests package

BACKEND_PID=""
FRONTEND_PID=""
cleanup() {
  trap - EXIT INT TERM
  for pid in "$FRONTEND_PID" "$BACKEND_PID"; do
    if [[ -n "$pid" ]]; then
      kill -TERM "$pid" 2>/dev/null || true
    fi
  done
  for pid in "$FRONTEND_PID" "$BACKEND_PID"; do
    if [[ -n "$pid" ]]; then
      wait "$pid" 2>/dev/null || true
    fi
  done
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Use direct service processes so cleanup can stop both reliably.
java -jar backend/target/ratehelper-backend-0.1.0-SNAPSHOT.jar &
BACKEND_PID=$!

for ((attempt = 0; attempt < 60; attempt++)); do
  if ! kill -0 "$BACKEND_PID" 2>/dev/null; then
    echo "后端启动失败，请查看上方日志。" >&2
    exit 1
  fi
  if curl --silent --fail --max-time 1 -H 'X-RateHelper: workspace'       http://127.0.0.1:8080/api/workspaces >/dev/null; then
    break
  fi
  if [[ "$attempt" -eq 59 ]]; then
    echo "后端启动超时，请查看上方日志。" >&2
    exit 1
  fi
  sleep 1
done

(
  cd frontend
  exec node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 5174 --strictPort
) &
FRONTEND_PID=$!

for ((attempt = 0; attempt < 30; attempt++)); do
  if ! kill -0 "$FRONTEND_PID" 2>/dev/null; then
    echo "前端启动失败，请查看上方日志。" >&2
    exit 1
  fi
  if curl --silent --fail --max-time 1 http://127.0.0.1:5174/ >/dev/null; then
    break
  fi
  if [[ "$attempt" -eq 29 ]]; then
    echo "前端启动超时。" >&2
    exit 1
  fi
  sleep 1
done

echo "前后端已启动，页面地址 http://127.0.0.1:5174/"
echo "模型调用开关 ${RATEHELPER_MODEL_ENABLED}。按 Ctrl+C 停止两个服务。"
while kill -0 "$BACKEND_PID" 2>/dev/null && kill -0 "$FRONTEND_PID" 2>/dev/null; do
  sleep 1
done
echo "一个服务已退出，正在停止另一个服务。" >&2
exit 1
