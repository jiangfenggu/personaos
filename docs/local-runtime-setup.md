# PersonaOS 运行、配置与测试

核对日期：2026-11-06。第一次启动和逐页面操作先读 [整体使用手册](user-guide.md)。
设计见 [整体设计](system-design.md)，当前遗漏见 [项目进度](project-status.md)。
本文面向本机开发与联调；现提供应用/前端/媒体 Dockerfile、完整 Compose 覆盖与 CI。
完整学习实验、真实媒体、可选存储和备份步骤见 [本地实操](learning/local-lab.md)。

## 前置条件

- Java 17、Maven、Node.js（浏览器验证脚本使用 Node 22）、npm。
- PostgreSQL、Redis；使用仓库 Compose 时需 Docker Engine 正常运行。
- 社交联调需外部微信网关和主人身份；内容/Execution 联调需实际 MCP 服务。
- AI 功能至少配置一个可用 Provider；模型密钥可以为空以运行无需外网的单元测试。

`NodeJs/` 是本地工具目录，不属于需要提交的项目代码。
不要把真实令牌、密码或 .env 提交到仓库。

## 1. 启动数据库与 Redis

从仓库根目录：

```powershell
docker compose up -d
docker compose ps
```

| 服务 | 本机地址 | 说明 |
| --- | --- | --- |
| PostgreSQL | `localhost:5433/persona_os` | Compose 中容器端口 5432 |
| Redis | `localhost:6379` | 调度信号与会话 |
| 后端 | `http://127.0.0.1:7824` | 默认仅回环监听 |
| 前端开发 | `http://127.0.0.1:5173` | Vite 代理 /api 到 7824 |

Compose 只启动依赖，不启动后端、前端、微信网关、模型或真实 MCP。
本机可用独立 PostgreSQL/Redis 替代 Compose；Testcontainers 集成测试仍需要 Docker。

结构统一由应用启动时的 Flyway V1–V32 管理，不要执行遗留
`src/main/sql/personaos.sql`，也不要修改已应用的迁移。
`postgres:16` 默认不附带 pgvector，可选 RAG 必须另行准备支持扩展的数据库。

## 2. 注入配置

可保存本机配置副本：

```powershell
Copy-Item .env.example .env
```

如果本地已有 .env，不要覆盖。
Spring Boot 的 `mvn spring-boot:run` **不会自动读取该文件**；
需要在 IDE、服务管理器或启动进程中注入环境变量。Compose 的 .env 行为不等于 Spring 自动加载。

开发环境示例：

```powershell
$env:PERSONAOS_ADMIN_TOKEN = 'replace-with-local-admin-token'
$env:PERSONAOS_WECHAT_INBOUND_TOKEN = 'replace-with-local-inbound-token'
$env:PERSONAOS_OWNER_WECHAT_ID = 'replace-with-owner-id'
$env:PERSONAOS_WECHAT_GATEWAY_URL = 'http://127.0.0.1:5000'
$env:PERSONAOS_AI_DEEPSEEK_API_KEY = 'replace-with-api-key'
mvn spring-boot:run
```

上面的字符串是占位示例。只做管理界面与单元测试时无需填写真实 AI key；
实际生成回复或内容前必须配置可用模型。
使用仓库内的指定会话微信网关时，按 [网关运行说明](../services/wechat-gateway/README.md)
配置 `5032`、独立 `PERSONAOS_WECHAT_GATEWAY_TOKEN` 和严格回执模式；
上面的 `5000` 只是兼容已有外部网关的示例地址。

默认激活 dev，从 application-dev.yml 读取本地数据服务缺省地址。
如果使用 prod，必须显式提供数据库和 Redis 参数：

```powershell
$env:SPRING_PROFILES_ACTIVE = 'prod'
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:5433/persona_os'
$env:SPRING_DATASOURCE_USERNAME = 'personaos'
$env:SPRING_DATASOURCE_PASSWORD = 'replace-with-db-password'
$env:SPRING_DATA_REDIS_HOST = 'localhost'
$env:SPRING_DATA_REDIS_PORT = '6379'
```

prod 缺少管理令牌或微信入站令牌会停止启动。
prod 不自动提供 TLS、RBAC、备份或网关服务；敏感查询和 MCP 读取现已要求对应令牌，
对外访问仍需明确反向代理和访问策略。

## 3. 启动前端

另开终端：

```powershell
cd frontend
npm ci
npm run dev
```

Vite 默认端口 5173，如已占用会提示实际端口。
首次进入控制台时输入管理令牌；需要工具权限时，可展开“工具审批权限”填写 MCP 审批令牌。
后端验证通过后建立 HttpOnly、SameSite=Strict 会话 Cookie。切页、刷新无需重复填写；
30 分钟无请求、后端重启或令牌轮换后需重新登录。令牌不进入 localStorage、sessionStorage 或 URL。
脚本调用仍支持 `X-PersonaOS-Admin-Token`、`X-PersonaOS-Approval-Token`，无需改为 Cookie。

仅本机开发可在启动后端前设置 `PERSONAOS_CONSOLE_LOCAL_ACCESS=true`，重启后自动进入控制台。
开关默认关闭；要求 dev 且显式绑定 `127.0.0.1` 或 `::1`，prod 或非回环绑定会拒绝启动。
启用本机模式时 `server.forward-headers-strategy` 必须保持 `none`，不能让代理改写来源地址。
免令牌仅用于直接本机连接，不接受转发头和跨站请求；浏览器写操作仍需会话 CSRF 校验。
本机进程因此可访问控制台，应只在可信电脑使用；外部工具和消息发送的业务审批仍然保留。

生产前端使用 `npm run build` 生成 frontend/dist，交给静态服务器托管；
需要把同源 /api 反向代理到后端，Vite 的开发代理不会自动存在于生产环境。
仓库的 `frontend/nginx.conf` 与前端镜像已提供容器内 `/api` 反向代理，完整启动方式见本文第 7 节。

## 能力启用清单

表中的“默认”来自当前配置和 Properties，不等于功能已经联调通过。

| 能力 | 默认 | 启用与前置条件 |
| --- | --- | --- |
| Worker | 开启，3 线程 | `personaos.runtime.worker.enabled`；与 Dispatcher 可独立控制 |
| Dispatcher | 开启，5 秒扫描，300 秒租约 | `personaos.runtime.dispatcher.*`；需要 PostgreSQL；建议保持开启保障恢复 |
| MCP | 关闭 | `PERSONAOS_MCP_ENABLED=true`、PRIMARY_ENABLED、PRIMARY_BASE_URL 与 APPROVAL_TOKEN |
| 本地验证 MCP | 关闭 | `PERSONAOS_DEV_LOCAL_MCP_ENABLED=true`；只用于联调，不生产真实媒体 |
| LLM 上下文摘要 | 关闭 | `PERSONAOS_CONTEXT_SUMMARIZER_ENABLED=true`，可用模型；默认超时 8000ms |
| 认知价值评分 | 关闭 | `PERSONAOS_COGNITION_VALUE_SCORING_ENABLED=true`；真实样本与阈值验证 |
| 记忆进化 | 关闭 | `personaos.memory.evolution.enabled=true`；数据库并发/升级测试已验收，启用前仍需检查自己资料的治理策略 |
| 画像外部分析 | 关闭 | `PERSONAOS_PROFILE_ANALYSIS_ENABLED=true`、endpoint、凭据 |
| RAG | 关闭 | `PERSONAOS_RAG_ENABLED=true`、pgvector、可选 DDL、真实 embedding 和维度 |
| RSS 研究源 | 关闭 | `PERSONAOS_RESEARCH_EXTERNAL_ENABLED=true`，配置 rss-feeds 列表 |
| Telegram 出站 | 关闭 | `PERSONAOS_TELEGRAM_ENABLED=true`、bot token、主人 Telegram ID |
| 飞书出站 | 关闭 | `PERSONAOS_FEISHU_ENABLED=true`、app id/secret、主人飞书 ID |
| 动态中转池 | 开启但没有 endpoint 就无可调用项 | `PERSONAOS_SECRET_MASTER_KEY`、候选验证晋升及 enabled endpoint |
| 梦境 / 每日研究 | 默认 cron 调度 | 梦境 03:30，研究 07:00；应用运行时区决定实际触发时间 |

多项高级设置没有在 YAML 中逐个声明环境变量占位符，使用 Spring 配置文件或标准配置绑定。
结构化设置可放到已忽略的 `data/local/application.yml`，并在本机启动环境设置
`SPRING_CONFIG_ADDITIONAL_LOCATION=file:C:/projects/personaos/data/local/`。继续使用 dev 配置：

```yaml
personaos:
  memory:
    evolution:
      enabled: false
  research:
    external:
      enabled: false
      rss-feeds:
        - name: 示例订阅
          url: https://example.com/feed.xml
          enabled: false
  runtime:
    worker:
      enabled: true
    dispatcher:
      enabled: true
```

此例保持可选能力关闭。启用前完成真实来源检查，不要直接把示例 feed 当作可用服务。

### MCP 联调

```powershell
$env:PERSONAOS_MCP_ENABLED = 'true'
$env:PERSONAOS_MCP_PRIMARY_ENABLED = 'true'
$env:PERSONAOS_MCP_PRIMARY_BASE_URL = 'http://127.0.0.1:7824/api/dev/local-mcp'
$env:PERSONAOS_DEV_LOCAL_MCP_ENABLED = 'true'
$env:PERSONAOS_MCP_APPROVAL_TOKEN = 'replace-with-local-approval-token'
```

此配置只验证本地 JSON-RPC 工具链。真实服务应替换 URL 并关闭本地验证服务。
客户端保留直接 JSON-RPC，并支持配置为 Streamable HTTP 的初始化、会话、JSON/SSE 响应与工具分页；
真实媒体服务使用后者。传输模式必须与所接服务一致。
工具未登记风险时默认 L3，不能为省审批而把实际外部写改成只读。

### RAG 联调

1. 准备已安装 pgvector 的 PostgreSQL。
2. 明确数据库后，依次执行 [可选 RAG SQL](../src/main/resources/db/optional/rag_pgvector.sql) 与
   [可见范围升级 SQL](../src/main/resources/db/optional/rag_visibility_v2.sql)。
3. 设置 RAG 开关、embedding provider 为 ollama 或 openai，配置对应端点与模型。
4. 确认向量维度与表列一致，默认 768；更换 embedding 模型后按新模型重新构建索引数据。
5. 用已知问题检验召回质量。placeholder 是哈希占位，不算语义检索验收。

RAG 已按 owner 和主体可见范围隔离；启用前执行两份可选 SQL，旧无 owner 知识仅供管理查询。

## 4. 检查启动结果

```powershell
Invoke-WebRequest http://127.0.0.1:7824/api/wechat/health
```

这是 HTTP 存活检查，不验证全部依赖。
还需检查 Flyway 到 V32、数据库连接、Redis、已配置的模型与 MCP 工具发现。
未配置管理员令牌的受保护接口返回 503；错误令牌返回 403。
MCP 未启用返回 503，所有 MCP 读取和变更缺审批令牌或令牌不匹配均返回 403。

接口清单和权限矩阵见 [代码与接口参考](code-reference.md)。
已有数据库就绪探针与管理依赖诊断；健康文本或前端在线仍不代表模型、外部平台均验收通过。

## 5. 自动化验证

梦境动作恢复默认每 60 秒扫描（`personaos.dream.recovery-interval-ms`），当前动作尝试期限为 5 分钟。
FAILED 不自动重跑，核查后通过控制台“重试洞察动作”或管理接口 retry-action 操作。
V20 将历史未知结果标为 LEGACY_REVIEW，不会在升级时自动重放。

V21 增加任务接收请求键。Execution、内容生产/发布、研究流水线可带 `Idempotency-Key`，
为 1–128 位字母、数字或 `:._-`；同一次意图的网络重试复用原键，同键换参数返回 409。
数据库接收成功后 Redis 故障仍返回 taskId，由已启用的 Dispatcher 扫描 READY 恢复。
浏览器键仅在表单挂载期间保留；刷新/离开后先查任务列表，避免重新创建已经接收的请求。
每日研究按服务器本地日期去重，部署多实例时统一时区；无请求键的管理调用，以及缺少稳定事件 ID 的微信重复投递，不承诺请求去重。
请求键目前无自动清理策略，不能删除记录后仍宣称旧请求具有永久幂等保证。

V22 增加活跃事实与消息来源的唯一约束，使用 PostgreSQL 16 支持的 NULLS NOT DISTINCT。
升级在 MIGRATE_EXACT / MIGRATE_EVIDENCE 保留原始审计后合并重复来源、保留确认属性并更新画像引用；
不改写 V1–V21。升级前备份业务库，在测试副本先验证存量迁移，不能把单元测试视为 SQL 验收。
当前默认业务表为 40 张（含 V30 执行尝试账本），迁移临时表随事务结束清理。

后端全量测试和打包：

```powershell
mvn test
mvn package
```

数据库契约：

```powershell
mvn test '-Dtest=RuntimeRecoveryPostgresIntegrationTest,MemoryPostgresIntegrationTest'
```

没有 Docker 时测试标为 skipped；应在有 Docker 的环境补跑，不能记为通过。
数据库集成测试使用临时容器，不需要对真实业务库做破坏性验证。

前端构建：

```powershell
cd frontend
npm run build
```

回到仓库根目录，运行模拟 API 的浏览器验证：

```powershell
node frontend/scripts/verify-operations.mjs
```

需要 Node 22 和本机 Chrome，可通过 PERSONAOS_CHROME_BIN 指定路径。
脚本使用本地 5186/9228、target/browser-profile，输出截图到 target。
它验证控制台交互，不发送真实微信、不制作真实视频、不证明真实后端端到端通过。

文档验证：

```powershell
python scripts/verify_docs.py
git diff --check
```

历史代码基线：2026-10-25，406 通过 / 20 项 PostgreSQL 用例因 Docker 不可用跳过，
前端构建、模拟 API 浏览器回归及 `mvn package -DskipTests` 打包成功。

## 6. 故障核对与一周连测

- 先从 taskId 找 task_snapshot、run、event、checkpoint，再关联草稿、审批记录、planId。
- UNKNOWN 草稿先核对真实发送结果；UNCERTAIN 工具先核对真实外部结果，不能直接重新调用。
- MCP 核对需要当前 executionToken、结论和依据；确认未执行只回待批，仍需重新批准。
- RISK_REVIEW 在控制台风险复核处理；批准仅恢复草稿生成，继续保留草稿审批。
- 依赖或进程恢复后验证 READY 能被扫描、旧租约不能覆盖新执行、终态通知能重投。
- 生产前备份 PostgreSQL、稳定保管加密主密钥，并演练恢复；提供备份与隔离恢复脚本，本地实验会实际演练；S3需另外备份远程桶。

先根据 [项目进度](project-status.md) 核对真实通道与资料效果等未验收边界，再固定代码、配置、时区与外部服务版本。
一周内记录成功/失败、审批时长、重复副作用、未知结果、恢复耗时、积压和真实产物有效性。
本次没有启动、安排或自动化一周连续测试。


## 7. 完整应用与媒体部署

先创建本机 `.env`，填独立管理/入站/审批/媒体令牌及选用模型。默认Compose只启数据库和Redis，应用覆盖如下：

```powershell
docker compose -f docker-compose.yml -f compose.app.yml --profile media up -d --build
```

前端 `http://127.0.0.1:8080`，后端7824，媒体7830；主机端口绑定回环，容器内部监听0.0.0.0。
容器内MCP地址为 `http://media:7830/mcp`，transport为streamable-http，Authorization为Bearer加媒体专用令牌。
媒体进程无特权、只读根文件系统、受限内存/CPU，资产目录单独可写。

可选 `compose.vector.yml` 替换数据库镜像后，仍须按顺序执行 `rag_pgvector.sql` 与 `rag_visibility_v2.sql`。
不可给已有业务卷随意更换数据库大版本。S3使用storage profile，先创建bucket再切换双方模式；已有资产需显式迁移和校验。

就绪接口 `/api/health/readiness` 验证数据库；`/api/health/live` 只证明进程响应。
管理诊断 `/api/operations/health` 显示Redis降级与Dispatcher恢复能力，保留预览不会删除记录。
后台调度可用 `spring.task.scheduling.enabled=false` 关闭，方便隔离测试；正常运行保持开启。

最终本地验收结果、真实账号与长期运行边界见 [实施记录](implementation-progress-2026-11-04.md)。
