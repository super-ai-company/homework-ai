#!/bin/bash
# 把当前代码送到 1.84，在一次性容器里跑：deploy/ci.sh test | eval [轮数] | build <标签>
# 评测用的模型和试用环境是同一份配置（app.env），测的就是线上那个；想试别的：EVAL_MODEL=<请求名> EVAL_EXPECT=<实际模型名里含的字> deploy/ci.sh eval
# 换一条线路试：EVAL_ENV=<本机 env 文件，盖掉 app.env 里同名的项> EVAL_KEY_ITEM=<钥匙串条目>；EVAL_OUT=<本机目录> 把批改图和逐题结果带回来看
#   test   单测、接口、批改流程（假模型）      eval   真模型批改评测（冤枉 0 处、漏判不超过 5% 才算过）
#   build  打出正式镜像 homework-api:<标签>
# 临时目录和数据库用完即删；依赖缓存在 homework-m2、homework-npm 两个卷里。
set -euo pipefail
cd "$(dirname "$0")/.."
MODE=${1:-test}; ARG=${2:-1}; H=shift@192.168.1.84; S="ssh -i $HOME/.ssh/id_ed25519_newhost -o BatchMode=yes -o ConnectTimeout=8 -o ServerAliveInterval=20"
R=/tmp/homework-ci-$$; N=t-homework-$$
trap '$S $H "docker rm -f $N-db $N-run >/dev/null 2>&1; docker run --rm -v ${R:?}:/x alpine sh -c \"rm -rf /x/* /x/.[!.]*\" >/dev/null 2>&1; rmdir $R" || true' EXIT
# 上次被强行打断留下的（超过 2 小时），先清掉
$S $H 'for d in $(find /tmp -maxdepth 1 -name "homework-ci-*" -mmin +120 2>/dev/null); do n=${d##*-}; docker rm -f t-homework-$n-db t-homework-$n-run >/dev/null 2>&1; docker run --rm -v "$d":/x alpine sh -c "rm -rf /x/* /x/.[!.]*"; rmdir "$d"; done' || true
{ git ls-files -co --exclude-standard; [ "$MODE" != eval ] || ls tools/fixtures/real*.jpg 2>/dev/null || true; } | while read -r f; do [ ! -e "$f" ] || echo "$f"; done | COPYFILE_DISABLE=1 tar --no-xattrs -czf - -T - | $S $H "mkdir -m 700 $R && tar -xzf - -C $R"
$S $H "docker build -q -t homework-ci -f $R/deploy/Dockerfile.ci $R/deploy >/dev/null"
RUN="docker run --rm --name $N-run -v $R:/w -v homework-m2:/root/.m2 -v homework-npm:/root/.npm"
if [ "$MODE" = build ]; then
  $S $H "$RUN homework-ci bash -c 'set -e; (cd homework-api && mvn -q -DskipTests clean package); (cd homework-admin && npm ci --no-audit --no-fund >/dev/null && npm run build >/dev/null); mkdir -p out/static; cp homework-api/target/app.jar deploy/Dockerfile.api out/; cp -R homework-admin/dist out/static/admin; node tools/preview/build-try.mjs out/static/try; chmod -R a+rX out' && docker build -q -t homework-api:$ARG -f $R/out/Dockerfile.api $R/out"
  exit
fi
NET=; [ "$MODE" != eval ] || NET="--network homework_default" # 只有这个网段能连到模型网关
$S $H "docker run -d --name $N-db $NET --tmpfs /var/lib/mysql:size=1g -e MYSQL_ALLOW_EMPTY_PASSWORD=yes mysql:8.4.13 >/dev/null; for i in \$(seq 60); do docker exec $N-db mysqladmin ping -uroot -h127.0.0.1 --silent >/dev/null 2>&1 && exit 0; sleep 1; done; exit 1"
RUN="$RUN --network container:$N-db"
if [ "$MODE" = test ]; then $S $H "$RUN homework-ci tools/test.sh"; exit; fi
KF=/srv/data/compose/homework/secrets/homework.ai.api-key; XE=; RC=0
[ -z "${EVAL_KEY_ITEM:-}" ] || { security find-generic-password -s "$EVAL_KEY_ITEM" -w | $S $H "umask 077; cat > $R/.key"; KF=$R/.key; }
[ -z "${EVAL_ENV:-}" ] || { $S $H "cat > $R/.eval.env" < "$EVAL_ENV"; XE="--env-file $R/.eval.env"; }
$S $H "$RUN -v $KF:/run/key:ro --env-file /srv/data/compose/homework/app.env $XE ${EVAL_MODEL:+-e HOMEWORK_AI_VISION_MODEL=$EVAL_MODEL -e HOMEWORK_AI_EXPECT_MODEL=${EVAL_EXPECT:-$EVAL_MODEL}} homework-ci bash -c 'export HOMEWORK_AI_API_KEY=\$(cat /run/key); tools/restart.sh || exit 1; bad=0; for i in \$(seq $ARG); do python3 -u tools/eval.py --out out-eval/\$i ${EVAL_ARGS:-} || bad=1; done; grep -h ERROR homework-api/logs/error.log | head -5; mysql -N homework_dev -e \"select model,purpose,count(*),round(avg(ms)/1000,1),sum(ok=0),sum(prompt_tokens),sum(completion_tokens) from hw_ai_call group by 1,2\"; chmod -R a+rX out-eval; exit \$bad'" || RC=$?
[ -z "${EVAL_OUT:-}" ] || { mkdir -p "$EVAL_OUT"; $S $H "tar -czf - -C $R/out-eval ." | tar -xzf - -C "$EVAL_OUT" || echo "没取回批改图，评测可能没跑起来"; }
exit $RC
