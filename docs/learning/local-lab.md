# 完整本地实操与验证证据

## 隔离的自动实验

这个实验使用真实 Java 后端、临时 PostgreSQL、浏览器、MCP 和真实 FFmpeg 视频。
模型与消息网关是脚本内明确标记的 fixture，不会发送真实微信、Telegram 或飞书消息。
Redis 故意不可用，用于验证数据库调度恢复。数据库和子进程结束后清理，日志与视频留在 `target/e2e/`。

```powershell
mvn package '-DskipTests'
npm --prefix frontend ci
npm --prefix frontend run build
python -m venv services/media/.venv
services/media/.venv/Scripts/python.exe -m pip install -r services/media/requirements.txt -r scripts/requirements-verification.txt
services/media/.venv/Scripts/python.exe scripts/verify_local_stack.py
```

Windows 默认使用已安装的 Chrome，可用 `PERSONAOS_CHROME_BIN` 指定。其他环境先运行 `python -m playwright install chromium`。
Linux 字幕需要中文字体，推荐安装 `fonts-noto-cjk`。FFmpeg 可从 imageio-ffmpeg 获取，或通过 `PERSONAOS_FFMPEG_BIN` 显式指定。

脚本验收：重复目标提交去重、等待计划审批时重启、三步报告、经验记录、浏览器风险复核和草稿拒绝、桌面/手机页面、视频和发布分别审批、资产完整性、备份恢复演练。
输出 `result.json` 明确列出真实依赖和模拟依赖，不能据此宣称外部账号已经接通。

## 连接自己的模型和通道

复制 `.env.example` 为本机 `.env`，填管理、审批、入站和媒体的独立令牌；模型密钥只放环境，不写进教程或代码。
IDE/JVM 本身不自动加载 `.env`，请使用 IDE 环境变量或 Docker Compose 的 env_file。

本地媒体服务配置示例（值中的令牌使用你本机生成的值）：

```text
PERSONAOS_MCP_ENABLED=true
PERSONAOS_MCP_PRIMARY_ENABLED=true
PERSONAOS_MCP_PRIMARY_TRANSPORT=streamable-http
PERSONAOS_MCP_PRIMARY_BASE_URL=http://127.0.0.1:7830/mcp
PERSONAOS_MCP_PRIMARY_AUTHORIZATION=Bearer <本机媒体令牌>
PERSONAOS_MEDIA_TOKEN=<同一个本机媒体令牌>
PERSONAOS_CONTENT_DEFAULT_PLATFORM=local-library
```

应用在容器中时媒体地址改为 `http://media:7830/mcp`。先启动真实模型或配置可用模型账户，再提交研究目标。
没有模型配置时得到明确失败或已有社交兜底草稿；不要把兜底文本当有效报告。

Telegram 本地入站使用 polling，飞书使用 websocket；开启相应 inbound-enabled，配置账号身份和权限。
webhook 模式另需平台配置的 URL 与认证材料；本机没有公网入口时不要求启用 webhook。
微信网关未提供稳定 messageId/eventId 时，不承诺跨投递去重。

## 可选 RAG

默认数据库不要求 pgvector。使用可选 Compose 覆盖或已安装扩展的 PostgreSQL，然后按顺序执行：

1. `src/main/resources/db/optional/rag_pgvector.sql`
2. `src/main/resources/db/optional/rag_visibility_v2.sql`

开启 `personaos.rag.enabled` 并选择真实 embedding。向量维度须匹配 `vector(768)`；placeholder 只适合管线测试。

## 备份与演练

```powershell
python scripts/backup_restore.py backup --output backups/local-20261105 --assets data/assets
python scripts/backup_restore.py rehearse --backup backups/local-20261105
```

目标备份目录必须不存在，脚本不会覆盖已有备份。Compose 命名资产卷需先导出到本地目录，再传给 `--assets`。
S3 模式使用存储服务的版本化/备份机制，下载对应 manifest 和对象后同样核对摘要；脚本不会假称已备份远程桶。
加密主密钥单独存入加密密码库，并保留当时的部署配置版本。只有数据库备份而没有主密钥，无法恢复已加密的模型凭据。
