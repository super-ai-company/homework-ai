#!/bin/bash
# 上传正式包到微信后台（之后在公众平台提审）：tools/wx-upload.sh <AppID> https://<正式域名> <版本号>
# 在临时目录里填 AppID、域名，去掉试用口令，再自检：占位值没换掉就不传。只想看能不能过：最后加 --check
set -euo pipefail
cd "$(dirname "$0")/.."; APP=$1; API=$2; VER=$3
OUT=$(mktemp -d /tmp/homework-mini.XXXXXX); trap 'rm -rf "${OUT:?}"' EXIT
cp -R homework-miniapp "$OUT/mini"
python3 - "$OUT/mini" "$APP" "$API" "$VER" <<'P'
import json, sys
d, app, api, ver = sys.argv[1:]
p = d + "/project.config.json"; j = json.load(open(p)); j["appid"] = app; json.dump(j, open(p, "w"), ensure_ascii=False)
p = d + "/utils/config.js"; s = open(p).read()
for a, b in (("https://homework.example.com", api.rstrip("/")), ("trialKey: 'dev'", "trialKey: ''")):
    assert s.count(a) == 1, a; s = s.replace(a, b)
if f"version: '{ver}'" not in s: sys.exit(f"版本号和 shared/standard.json 不一样：{ver}")
open(p, "w").write(s)
P
node "$OUT/mini/scripts/check.js" --release
[ "${4:-}" = --check ] && exit
cd "$OUT"; ~/LocalEnv/bin/agent-control credential pipe "wechat-ci-$APP" -- "$(command -v node)" /Volumes/M2USB/dev/wx-miniprogram-base/wxci.mjs upload "$OUT/mini" "$VER" "红勾勾 $VER"
