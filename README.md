# 红勾勾 · AI 批改作业小程序

| 目录 | 说明 |
|---|---|
| `homework-api/` | Spring Boot 3.5 + MySQL 8.4，端口 19130。提示词在 `src/main/resources/prompts/` |
| `homework-miniapp/` | 微信原生小程序，用开发者工具直接打开 |
| `homework-admin/` | 后台：用量、失败原因、模型耗时、改判和反馈 |
| `deploy/` | `release.sh` 一条命令发版（自动备份、健康检查、失败退回）；`.env.example` 是配置清单 |
| `shared/` | 颜色、用词、笔形、版本号的唯一标准；改完跑 `python3 shared/sync.py`，发版前 `xm-standard check .` |
| `tools/` | `test.sh` 全部自动测试（假模型，不花钱）；`eval.py` 真模型批改评测；`preview/` 浏览器里跑小程序；`wx-preview.sh` 微信预览码 |

## 本机开发
```bash
tools/restart.sh                       # 需要 JDK 17、Maven、本机 MySQL；模型走内网网关
python3 tools/eval.py                  # 逐题对答案；真实作业照片 real1.jpg 只在本机，不进仓库
tools/test.sh                          # 单测、接口、批改流程，会清空本机 homework_dev 库
(cd tools/preview && npm i) ; node tools/preview/server.mjs   # http://127.0.0.1:19140
node tools/preview/flow.mjs /tmp/shots # 自动走完整流程并截图
node tools/preview/states.mjs /tmp/states # 每页各种状态截图，查溢出和点击区；不用后端
```

## 正式上线清单
1. 企业主体注册小程序，拿到 AppID 和 AppSecret；完成小程序备案。
2. 类目选「深度合成 → AI问答」，交模型方算法备案截图和合作协议；「AI 生成」标注已做在页面里。
3. 百炼千问已评测过关并在试用环境使用（`qwen4-max`，见 `docs/DECISIONS.md`）。正式环境单独建一把 Key，换之前先评测：`EVAL_ENV=<线路配置> EVAL_KEY_ITEM=<钥匙串条目> deploy/ci.sh eval`，0 冤枉才切。
4. 已备案的 HTTPS 域名指到国内服务器，加进小程序后台的 request、uploadFile、downloadFile 合法域名。
5. 正式包只用 `tools/wx-upload.sh <AppID> https://<域名> <版本>` 上传：它填好 AppID 和域名、去掉试用口令，占位值没换就不让传。不要从开发者工具里直接点上传。
6. 小程序后台填《用户隐私保护指引》：相册/摄像头、上传的图片；内容照小程序内「隐私说明」。
7. 登记 AppID 的 CI 上传密钥（`wechat-ci-<AppID>`）。服务器删掉 `secrets/homework.wechat.trial-key`，加 `homework.wechat.app-secret`。
8. 提审、发布。上传前在微信开发者工具勾「编译模式 → 下次编译模拟更新」，看「有新版本」弹不弹；开发版和体验版测不了更新。
9. 发布后在项目目录跑 `~/LocalEnv/bin/xm-launch`，照它给的下一条命令做，全部打勾才算上线：官网一页（介绍、小程序码、隐私、支持）、公司首页 xmanx.com、提交收录。官网第一次公开前，样片先给老板看。

### 提审时照着填
- 名称：红勾勾（以微信可注册为准）。简介：拍一张孩子写完的作业，红笔批在照片上，讲清错在哪，自动整理错题本。
- 类目：深度合成 → AI问答。要交：模型技术方的《互联网信息服务算法备案》截图、我方主体和技术方的合作协议（写明算法名称或备案编号）。
- 隐私保护指引，照实填，和小程序内「隐私说明」一致：
  - 选中的照片或拍摄的照片：用于识别和批改作业，保存 180 天。
  - 摄像头：用于拍摄作业。
  - 微信登录标识（openid）：用于识别账号。没有手机号、位置、头像昵称，正式版不收集设备号。
  - 用户填写的内容：孩子的称呼（可用小名）、年级，用于调整批改和讲解；意见反馈。
  - 学习记录：批改结果、错题、改过的批改、练习情况，用于错题本，保存 180 天。
  - 不满十四周岁孩子的信息：每添加一个孩子，都要监护人单独勾选同意。
  - 第三方：照片会发给大模型服务方（写百炼对应主体）用于识别。
- 审核说明：不需要测试账号，打开就能用；首次使用填称呼和年级。只批改已完成的作业，没写的题不给答案；所有 AI 内容有「AI 生成」标注；没有课程、视频、支付和用户间公开内容。
- 审核员没有作业照片时：首页点「看看批完什么样」，示例作业能走完批改结果、讲解、练习、划掉的全过程；要试真批改可用 `tools/fixtures/math.jpg`。
