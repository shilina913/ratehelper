#!/usr/bin/env bash
set -euo pipefail
PROJECT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
if ! command -v java >/dev/null 2>&1; then
  echo "请先安装 Java 21。" >&2
  exit 1
fi
exec java "$PROJECT_DIR/mock-bank/MockBank.java" "${MOCK_BANK_PORT:-9000}"
