# 预算、经验语义与全面测试验收记录

日期：2026-11-06。范围为本地单主人系统；微信尚未接入，所有消息入站/外发使用隔离模拟网关。
此前实现保留在当前工作区，本轮继续修正预算和经验语义，并补真实DeepSeek、pgvector、并发基线及容器验收。

## 完成的代码修正

- 规划开始前持久化计划。PlanBudgetStore统一记录PLANNING、STEP、TOOL尝试，先预留再结算，token去重；人工等待不计时。
- 规划生成/修正次数跨重启保留；批准后的实际工具执行计入计划预算，并将剩余时间传到HTTP传输。
- 模型失败或中断的用量保留未知；供应方fallback前的失败可能收费，不能用最后一次usage冒充总成本。
- ExperienceContract保留实际执行的提示、route、时间窗和输入引用，不重写成另一份流程。无法安全参数化的定义仅保留无原文观察。
- 经验按owner、任务类型、目标和原定义指纹聚合；V31撤销旧改写模板的自动复用资格，保留历史记录。
- PlanningPrompt供生产和固定评测共用；服务端拒绝把显式最近72小时/6小时换成默认24小时。
- V30–V32共新增一张执行尝试表，默认总计40张业务表。历史无时区尝试保守结算，并明确标示统计不完整。
- Docker运行目录的残留socket已可恢复地隔离，Docker恢复运行；现有用户容器未删除。
- 媒体MCP允许明确的内部Host `media:7830`，保留DNS重绑定防护和独立令牌；容器运行时使用经过测试的静态FFmpeg。
- 后端镜像增加Maven依赖缓存。源码变更与下载中断后可复用已下载依赖，不复制本地settings或凭据。

## 已取得的验收证据

| 范围 | 结果 |
| --- | --- |
| 后端全量与打包 | `mvn verify`：469项，失败0、错误0、跳过0；包含真实PostgreSQL和pgvector，未排除测试 |
| 数据库与恢复 | 原子领取、租约、任务接收、审批早到/重复、预算并发预留、旧token拒绝、V22/V29升级、旧经验复用许可撤销通过 |
| pgvector | 实际扩展和Mapper执行；不同owner、联系人、群组、历史私有数据隔离通过 |
| 真实DeepSeek固定评测 | 4/4通过：报告结构/事实约束、恶意资料指令、72小时及6小时计划。初次失败保留；修正后使用生产PlanningPrompt重测 |
| 真实DeepSeek应用E2E | 实际模型经Java Router→计划→审核期间重启→报告与经验；浏览器风险复核、草稿拒绝、真实媒体、资产下载和恢复演练通过 |
| 前端 | 生产构建通过，旧模拟浏览器回归与真实后端桌面/390px手机流程通过 |
| 媒体 | 4项Python测试通过，真实MP4生成、解码、摘要、路径、认证、Host防护通过；1条测试客户端弃用提示 |
| 完整容器 | 最新后端、前端、媒体和MinIO镜像构建通过；文件与S3两套真实容器网络/反向代理/Flyway V32/研究/独立媒体审批/资产摘要/无令牌下载拒绝通过 |
| 备份恢复 | 任务与资产恢复到临时PostgreSQL，最新V32可恢复；不触及真实业务库 |
| 真实S3 | 官方固定源码构建MinIO成功；真实上传、重复生成、发布、错误凭据拒绝、下载摘要通过；视频、元数据、发布记录完整恢复到另一个桶 |
| CI与文档 | 增加数据库禁止skip门禁、容器和S3作业；对应检查已在本地执行，未运行远程CI。文档API、迁移、链接和历史摘要校验，git diff --check通过 |

## 持续运行基线

使用固定模型fixture和真实JVM/PostgreSQL，Redis故意不可用以测试数据库调度。4路并发提交，每次重复一个提交键验证幂等。

- 持续时间：600.0秒；轮次：89；完成任务：356。
- 每轮4任务完成耗时：中位数1703ms，P95为2281ms。
- RSS从403.7MiB到435.3MiB，峰值435.3MiB；线程92–97。
- 未知工具结果0，未知消息结果0，所有提交任务达到预期终态。

这是10分钟可重复基线，不是“一周稳定”或“无内存泄漏”的证明。真实模型质量/成本单独评测，负载测试不消耗无界云端额度。

## 验收边界与后续工作

- 本轮环境验收已完成，无数据库或存储测试跳过；之前Docker、pgvector、FFmpeg及镜像下载阻碍均已解决。
- 微信、Telegram、飞书真实账号未连接，按用户要求先验证模拟通道契约；没有向真实联系人发送消息。
- 固定模型数据集仅4个场景，通过不代表模型普遍正确。报告、计划仍需人工审核；所有外部写继续独立审批。
- 核心Agent共享JVM；DAG按依赖串行执行；不提供任意Shell执行、多租户登录或自动修改代码。
- 人格/模型参数仍通过服务端配置持久化，保留期限只提供预览，不自动删除审批/未知结果/幂等键。
- 未创建Git提交、未对用户真实业务服务部署。临时测试容器和进程由脚本清理。

## 证据位置和复现

- 后端：`target/surefire-reports/`，CI门禁 `scripts/assert_test_results.py`。
- 固定真实模型：`target/evaluation/deepseek.json`（首轮失败）和`deepseek-corrected.json`（修正后）。
- 应用E2E：`target/verification/deepseek-e2e/result.json`、`target/verification/final-e2e/result.json`。
- 基线：`target/verification/soak/soak.json`；图像/视频保存在同目录。
- 容器：`target/container-stack/result.json`；真实桶：`target/storage/result.json`；容器S3：`target/container-stack-s3/result.json`。
- 汇总：`target/verification/current-results.json`与`target/validation-results.json`一致；源码摘要见`target/verification/source-manifest.json`。旧453项基线另存为历史记录，不再作为当前验收结论。
- [详细测试指南](verification-guide.md)、[十章学习入口](learning/README.md)。

密钥只注入短期子进程环境；源码、报告与构建上下文未写入提供的DeepSeek密钥。
