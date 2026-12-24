#!/bin/bash
# 本机起后端：tools/dev.sh   （MySQL 用本机 3306 的 homework_dev 库；模型走本机转发）
set -euo pipefail
cd "$(dirname "$0")/.."
mysql -uroot -e "CREATE DATABASE IF NOT EXISTS homework_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
MVN=$(command -v mvn || ls -d ~/.m2/wrapper/dists/apache-maven-*/*/apache-maven-*/bin/mvn | head -1)
[ -n "${HOMEWORK_SKIP_BUILD:-}" ] || (cd homework-api && "$MVN" -q -DskipTests package)
[ -n "${HOMEWORK_AI_BASE_URL:-}" ] || nc -z 127.0.0.1 19131 2>/dev/null || { /opt/homebrew/bin/python3 tools/dev-relay.py & trap 'kill %1 2>/dev/null' EXIT; }
export HOMEWORK_DB_USER=root HOMEWORK_DB_NAME=homework_dev HOMEWORK_WECHAT_TRIAL_KEY=dev HOMEWORK_DATA_DIR=homework-api/data HOMEWORK_LOG_DIR=homework-api/logs \
  HOMEWORK_FILE_SECRET=dev-only-secret-dev-only-secret-0000 HOMEWORK_ADMIN_PASSWORD="${HOMEWORK_ADMIN_PASSWORD:-dev-only-admin}" HOMEWORK_DAILY_PAGES="${HOMEWORK_DAILY_PAGES:-200}" \
  HOMEWORK_AI_BASE_URL="${HOMEWORK_AI_BASE_URL:-http://127.0.0.1:19131/v1}" HOMEWORK_AI_API_KEY="${HOMEWORK_AI_API_KEY:-relay}" HOMEWORK_AI_VISION_MODEL="${HOMEWORK_AI_VISION_MODEL:-biz-main}"
F=$(ls /Volumes/M2USB/_scratch/homework-ai/fonts-*/LXGWWenKai-Regular.ttf 2>/dev/null | head -1 || true); [ -z "$F" ] || export HOMEWORK_FONT_PATH="${HOMEWORK_FONT_PATH:-$F}" # 找不到就用默认路径
java -jar homework-api/target/app.jar
