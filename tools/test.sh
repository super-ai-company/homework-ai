#!/bin/bash
# 全部自动测试：单测 → 接口 → 批改流程。不调用真模型。
set -euo pipefail
cd "$(dirname "$0")/.."
MVN=$(command -v mvn || ls -d ~/.m2/wrapper/dists/apache-maven-*/*/apache-maven-*/bin/mvn | head -1)
(cd homework-api && "$MVN" -q test); node homework-miniapp/scripts/check.js | tail -1; python3 tools/eval-test.py
pkill -f tools/fake-model.py || true; python3 tools/fake-model.py & F=$!; trap 'kill $F 2>/dev/null; pkill -f homework-api/target/app.jar || true' EXIT
export HOMEWORK_SWEEP_MS=1500 HOMEWORK_AI_RETRY_SECONDS=1,1,1 HOMEWORK_AI_BASE_URL=http://127.0.0.1:19133/v1 HOMEWORK_AI_VISION_MODEL=fake HOMEWORK_AI_EXPECT_MODEL="other-ok, fake"
mysql -uroot -e 'DROP DATABASE IF EXISTS homework_dev'; rm -rf homework-api/data/images homework-api/logs
HOMEWORK_DAILY_PAGES=3 tools/restart.sh; python3 tools/api-test.py | tail -1
mysql -uroot -e 'DROP DATABASE IF EXISTS homework_dev'; rm -rf homework-api/data/images
HOMEWORK_SKIP_BUILD=1 HOMEWORK_DAILY_PAGES=200 tools/restart.sh; python3 tools/flow-test.py
HOMEWORK_SKIP_BUILD=1 HOMEWORK_DAILY_PAGES=200 HOMEWORK_AI_EXTRA_BODY='{"enable_thinking":true}' HOMEWORK_AI_FAST_BODY='{"enable_thinking":false}' tools/restart.sh; python3 tools/recheck-test.py
# 换成正式微信登录后，试用时发的登录态要作废
mysql -uroot homework_dev -e "insert into hw_user(open_id) values ('dev:old'),('oReal'); insert into hw_session(token_hash,user_id,expires_at) select sha2(if(open_id='oReal',repeat('b',64),repeat('a',64)),256),id,now()+interval 9 day from hw_user where open_id in ('dev:old','oReal')"
code() { curl -s -o /dev/null -w '%{http_code}' -H "X-MP-Token: $(printf "$1%.0s" $(seq 64))" http://127.0.0.1:19130/api/mp/me; }
[ "$(code a)$(code b)" = 200200 ] || { echo "✗ 试用时登录态应能用"; exit 1; }
HOMEWORK_SKIP_BUILD=1 HOMEWORK_WECHAT_APP_ID=x HOMEWORK_WECHAT_APP_SECRET=x tools/restart.sh
[ "$(code a)$(code b)" = 401200 ] || { echo "✗ 换正式登录后试用登录态没作废"; exit 1; }; echo "✓ 换正式登录后，试用登录态作废，正式的不受影响"
[ -s homework-api/logs/access.log ] || { echo "✗ 没有访问日志，没法核对"; exit 1; }
if grep -rqE '[0-9]{8}/[0-9a-f]{32}' homework-api/logs/access.log; then echo "✗ 访问日志里有图片地址"; exit 1; fi; echo "✓ 访问日志里没有图片地址"
