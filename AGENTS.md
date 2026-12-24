# homework-ai（红勾勾 · AI 批改作业小程序）
需求和范围看 `docs/PLAN.md`，为什么这样定看 `docs/DECISIONS.md`，怎么跑看 `README.md`。
- 一套栈：Spring Boot + JDBC + MySQL + Flyway；原生小程序；Vue 3 + Element Plus 后台。不引入第二套。
- 已上线的迁移文件不改，只加新的 `V<n>__*.sql`。
- 冤枉孩子比漏判更糟：改提示词、换模型、动批改流程，必须跑 `tools/eval.py` 且 0 冤枉才能发。
- 没写的题任何接口都不返回答案；每个查询都带 user_id。
- 日志不出现作业内容、图片地址、登录态、密钥。
- 颜色、用词、笔形、版本号先改 `shared/standard.json` 再跑 `shared/sync.py`；发版前 `xm-standard check .` 要过。
- 改批改流程先在 `tools/flow-test.py` 加一条，`tools/test.sh` 全过再发。
- 真实孩子的作业照片不进仓库（仓库是公开的）。
- 改界面后跑 `tools/preview/states.mjs`（一分钟，不用后端）和 `tools/preview/flow.mjs`，自己打开截图看过再交。
- 小程序正文字号不小于 24rpx；红色只用于批改和主要动作。
