#!/bin/bash
# 用微信官方工具编译并出真机预览码（不上传版本，不影响借用的小程序）：tools/wx-preview.sh <AppID> <接口域名> <输出目录>
# 试用口令从标准输入读。没有自己的 AppID 前，借已登记 CI 密钥的开发容器。
set -euo pipefail
cd "$(dirname "$0")/.."; APP=$1; API=$2; OUT=$3; read -r KEY || true
rm -rf "${OUT:?}/mini"; mkdir -p "$OUT"; cp -R homework-miniapp "$OUT/mini"
K="$KEY" python3 - "$OUT/mini" "$APP" "$API" <<'P'
import json, os, sys
d, app, api = sys.argv[1:]
p = d + "/project.config.json"; j = json.load(open(p)); j["appid"] = app; json.dump(j, open(p, "w"), ensure_ascii=False)
p = d + "/utils/config.js"; s = open(p).read(); s = s.replace("http://127.0.0.1:19130'", api + "'").replace("https://homework.example.com", api).replace("trialKey: 'dev'", "trialKey: '%s'" % os.environ["K"]); open(p, "w").write(s)
P
cd "$OUT"; OUT=$PWD # 微信的工具会在当前目录留空文件夹，别留在仓库里
~/LocalEnv/bin/agent-control credential pipe "wechat-ci-$APP" -- "$(command -v node)" /Volumes/M2USB/dev/wx-miniprogram-base/wxci.mjs preview "$OUT/mini" 1.0.0 "红勾勾预览"
