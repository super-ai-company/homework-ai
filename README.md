# 红勾勾 · AI 批改作业小程序

| 目录 | 说明 |
|---|---|
| `homework-api/` | Spring Boot 3.5 + MySQL 8.4，端口 19130。提示词在 `src/main/resources/prompts/` |
| `homework-miniapp/` | 微信原生小程序，用开发者工具直接打开 |
| `homework-admin/` | 后台：用量、失败原因、模型耗时、改判和反馈 |
| `deploy/` | `release.sh` 一条命令发版（自动备份、健康检查、失败退回）；`.env.example` 是配置清单 |
| `tools/` | `dev.sh` 本机起后端；`eval.py` 批改评测；`api-test.py` 接口测试；`preview/` 浏览器里跑小程序 |

## 本机开发
```bash
tools/restart.sh                       # 需要 JDK 17、Maven、本机 MySQL；模型走内网网关
python3 tools/eval.py                  # 逐题对答案；真实作业照片 real1.jpg 只在本机，不进仓库
HOMEWORK_DAILY_PAGES=3 tools/restart.sh && python3 tools/api-test.py
(cd tools/preview && npm i) ; node tools/preview/server.mjs   # http://127.0.0.1:19140
node tools/preview/flow.mjs /tmp/shots # 自动走完整流程并截图
```

## 正式上线清单
1. 企业主体注册小程序，拿到 AppID 和 AppSecret；完成小程序备案。
2. 类目选「深度合成 → AI问答」，交模型方算法备案截图和合作协议；「AI 生成」标注已做在页面里。
3. 开通阿里云百炼，`app.env` 换成千问视觉模型，跑 `tools/eval.py <地址>`（口令从标准输入给，用法见文件开头），0 冤枉才切。
4. 已备案的 HTTPS 域名指到国内服务器，加进小程序后台的 request、uploadFile、downloadFile 合法域名。
5. 改 `homework-miniapp/utils/config.js` 的正式域名和 `project.config.json` 的 AppID。
6. 小程序后台填《用户隐私保护指引》：相册/摄像头、上传的图片；内容照小程序内「隐私说明」。
7. 服务器删掉 `secrets/homework.wechat.trial-key`，加 `homework.wechat.app-secret`。
8. 上传、提审、发布。
