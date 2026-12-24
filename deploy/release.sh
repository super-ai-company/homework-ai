#!/bin/bash
# 发版到 1.84 试用环境：deploy/release.sh；退回上一版：deploy/release.sh --back
# 顺序：核对标准 → 全部自动测试 → 构建 → 备份库 → 换版本 → 健康检查，不健康自动退回。
set -euo pipefail
cd "$(dirname "$0")/.."
H=shift@192.168.1.84; D=/srv/data/compose/homework; S="ssh -i $HOME/.ssh/id_ed25519_newhost -o BatchMode=yes -o ConnectTimeout=8"
start() { $S $H "cd $D && echo TAG=$1 > .env && docker compose up -d 2>&1 | tail -3 && for i in \$(seq 90); do [ \"\$(docker inspect -f '{{.State.Health.Status}}' m4-homework-api)\" = healthy ] && exit 0; sleep 2; done; docker logs --tail 40 m4-homework-api; exit 1"; }
OLD=$($S $H "sed -n s/^TAG=//p $D/.env 2>/dev/null" || true)
if [ "${1:-}" = --back ]; then PREV=$($S $H "cat $D/previous"); start "$PREV"; $S $H "echo $OLD > $D/previous"; echo "已退回 $PREV"; exit; fi
[ -z "$(git status --porcelain)" ] || { echo "先提交代码"; exit 1; }
TAG=$(git rev-parse --short=10 HEAD); T=$(mktemp -d); trap 'rm -rf -- "${T:?}"' EXIT
MVN=$(command -v mvn || ls -d ~/.m2/wrapper/dists/apache-maven-*/*/apache-maven-*/bin/mvn | head -1)
~/LocalEnv/bin/xm-standard check .
~/LocalEnv/bin/heavy-run tools/test.sh > /tmp/hw-test.log 2>&1 || { tail -20 /tmp/hw-test.log; exit 1; }; echo "自动测试通过"
(cd homework-api && "$MVN" -q clean package)
(cd homework-admin && npm ci --no-audit --no-fund >/dev/null 2>&1 && npm run build >/dev/null)
mkdir -p "$T/static"; cp homework-api/target/app.jar deploy/Dockerfile.api "$T/"; cp -R homework-admin/dist "$T/static/admin"; node tools/preview/build-try.mjs "$T/static/try"
COPYFILE_DISABLE=1 tar --no-xattrs -czf - -C "$T" . | $S $H "docker build -q -f Dockerfile.api -t homework-api:$TAG - >/dev/null"
scp -q -i ~/.ssh/id_ed25519_newhost deploy/docker-compose.yml deploy/backup.sh "$H:$D/"
[ -z "$OLD" ] || $S $H "$D/backup.sh before-$TAG"
if start "$TAG"; then
  [ -z "$OLD" ] || [ "$OLD" = "$TAG" ] || $S $H "echo $OLD > $D/previous"
  KEEP=$($S $H "cat $D/previous 2>/dev/null" || true)
  $S $H "docker images homework-api --format '{{.Tag}}' | grep -vx -e $TAG -e '${KEEP:-none}' | sed 's/^/homework-api:/' | xargs -r docker rmi >/dev/null" || true
  echo "已上线 $TAG"
else [ -z "$OLD" ] || { start "$OLD"; echo "新版没起来，已退回 $OLD"; }; exit 1; fi
