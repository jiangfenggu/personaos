# 全面测试与持续运行基线

本轮范围：先完成预算与经验语义开发，再验证模型、数据库、审批、通道契约、前端、媒体、存储与部署。微信未接入，消息发送只允许隔离测试网关。

## 可重复执行的检查

| 范围 | 命令 | 证明的事实 |
| --- | --- | --- |
| 后端全量 | `mvn verify` | 业务、安全、状态、租约、事务、迁移、预算与经验测试 |
| 防止数据库假绿 | `python scripts/assert_test_results.py` | 运行时、记忆、业务与pgvector数据库用例确实执行，无skip |
| 前端构建 | `npm --prefix frontend run build` | TypeScript与生产产物构建 |
| 媒体 | `python -m pytest -q services/media` | 真实FFmpeg视频解码、摘要、路径/权限与存储协议 |
| 模型固定评测 | `python scripts/run_model_evaluation.py` | 生产DeepSeekService/Router的固定输入、结构/证据/时间窗检查 |
| 应用端到端 | `python scripts/verify_local_stack.py` | 真实JVM/PostgreSQL/MCP/浏览器，模型和网关使用fixture |
| 真实模型端到端 | `python scripts/verify_local_stack.py --model deepseek --output target/verification/deepseek-e2e` | 同一应用链路调用真实DeepSeek，消息网关仍模拟 |
| 10分钟基线 | `python scripts/verify_local_stack.py --soak-seconds 600 --output target/verification/soak` | 并发提交、审核、完成、去重、资源采样与恢复 |
| 真实S3 | `python scripts/verify_storage.py` | 运行隔离MinIO，上传、下载、权限拒绝；视频、元数据和发布记录完整恢复到另一个桶 |
| 完整容器 | `python scripts/verify_container_stack.py` | 已构建后端/前端/媒体镜像的网络、反向代理、数据库和共享资产 |
| 容器S3全链路 | `python scripts/verify_container_stack.py --storage s3` | Python上传与Java读取同一真实MinIO桶，核对下载摘要，拒绝无令牌访问 |
| 文档 | `python scripts/verify_docs.py` | 链接、API、迁移、表与历史归档摘要一致 |

Python运行环境安装 `services/media/requirements.txt` 与 `scripts/requirements-verification.txt`。浏览器需要Chrome或Playwright Chromium。
真实模型凭据从 `PERSONAOS_AI_DEEPSEEK_API_KEY` 进程环境读取，不写入源码、报告、日志和镜像。

## 判分与证据

固定数据集在 [agent-cases.json](../evaluations/agent-cases.json)。规划评测与生产使用同一PlanningPrompt和DagValidator，不能用更宽松的测试提示替代实际能力。
失败样例保留原报告；修正后单独输出新报告。少量固定样例通过只说明这些契约成立，不代表模型不会幻觉。

预算测试验证：规划开始前落库、次数跨重启保留、工具审批等待不扣时、实际执行扣时、重复回调不重复扣费、并发预留不超额、旧token不能完成。
经验测试验证：提示词/route/时间窗/引用保持原样；不同目标不共用统计；含敏感原文或具体工具参数仅作观察；旧改写模板升级后取消自动复用资格。

持续运行报告保存在 `target/verification/soak/soak.json`。它记录4路提交、每轮耗时、RSS内存、线程、未知结果数。
10分钟只是可复现基线，不能代替一周真实使用。后续扩展时以相同模型fixture、并发和数据量比较，真实模型成本评测另跑，避免把负载测试变成无界API消费。

## 容器准备

```powershell
docker build -t personaos-backend:verification .
docker build -t personaos-frontend:verification frontend
docker build -t personaos-media:verification services/media
docker build -t personaos-minio:2025-10-15 services/storage
```

MinIO社区版本使用固定官方源码构建，避免依赖已不可拉取的旧镜像标签。
Go依赖与编译缓存用于失败后继续构建，保持官方模块校验；首次构建耗时通常高于后续构建。
后端镜像同样缓存Maven依赖仓库，修改源码无需重新下载全部依赖；本地settings与凭据不进入构建上下文。
Docker镜像源/下载失败属于环境失败，必须保留日志；不得将真实S3或pgvector测试替换成mock后宣称环境验收完成。

本轮最终结果见 [开发与验收记录](implementation-progress-2026-11-04.md)，学习路线见 [十章教程](learning/README.md)。
