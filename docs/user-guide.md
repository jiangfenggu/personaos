# PersonaOS 整体使用手册

适用版本：2026-11-06 当前工作区。面向第一次使用本项目的个人用户，命令以 Windows PowerShell 为例。
项目目录按 `C:\projects\personaos` 编写；如果你的目录不同，替换命令中的路径。

**第一次使用，先完成第 3–5 节：启动服务、进入控制台、生成一份运行报告。这个过程不需要接入微信。**
随后再启用媒体、消息通道和知识库。功能的代码状态与验证证据见 [项目进度](project-status.md)。

## 目录

- [1. 这个项目可以怎样用](#1-这个项目可以怎样用)
- [2. 全部功能与页面入口](#2-全部功能与页面入口)
- [3. 第一次启动：本机开发方式](#3-第一次启动本机开发方式)
- [4. 进入控制台与填写令牌](#4-进入控制台与填写令牌)
- [5. 第一个任务：研究目标到报告](#5-第一个任务研究目标到报告)
- [6. 每日复盘与经验复用](#6-每日复盘与经验复用)
- [7. 任务状态与各种审批](#7-任务状态与各种审批)
- [8. 内容生产、视频与本地发布](#8-内容生产视频与本地发布)
- [9. 社交回复和消息通道](#9-社交回复和消息通道)
- [10. 人格、画像与记忆治理](#10-人格画像与记忆治理)
- [11. RAG 知识库与知识关系](#11-rag-知识库与知识关系)
- [12. 主动建议与梦境复盘](#12-主动建议与梦境复盘)
- [13. 模型路由、中转池与工具](#13-模型路由中转池与工具)
- [14. 完整 Docker 部署](#14-完整-docker-部署)
- [15. 日常启动、停止与备份](#15-日常启动停止与备份)
- [16. 常见问题与处理方法](#16-常见问题与处理方法)
- [17. 建议的使用与学习顺序](#17-建议的使用与学习顺序)

## 1. 这个项目可以怎样用

PersonaOS 是一个需要你参与审核的个人 Agent 工作台。你可以提交目标，让模型生成可检查的步骤，
由系统执行已实现的能力、保存结果，并在需要发送消息或调用写入工具时等待你批准。
目前最适合的四种用途是：

1. **运行研究**：把本项目最近一段时间的失败任务、待审草稿、召回记录等整理成报告和行动建议。
2. **辅助回复消息**：接到消息后结合人格与记忆生成草稿，你检查、修改并批准发送。
3. **内容制作**：给出选题，生成文字脚本，经审批制作真实图文 MP4，再登记到本地作品库。
4. **学习 Agent 工程**：观察模型、计划、工具、审批、状态、记忆和恢复怎样协作。

“提交目标”可执行的范围取决于当前 Runner 和已配置的 MCP 工具。仅输入“搜索全网”“操作微信”或
“发布到某平台”不会自动获得这些能力。研究默认使用内部运行事实，可另行配置 RSS；没有通用浏览器代理或任意 Shell 执行器。

本地媒体当前制作图文页面组成的视频，没有默认的真人出镜、配音或生成式视频服务。
`local-library` 的“发布”是登记本地作品，并不上传到短视频平台。

## 2. 全部功能与页面入口

控制台左侧目前有 18 个入口。大部分高级模块可以先不配置；页面存在不代表外部依赖已经连接。

| 页面 | 具体能做什么 | 使用前需要什么 |
| --- | --- | --- |
| 目标与计划 | 输入目标、生成并审核计划、查看依赖与节点输出、阅读最终报告、确认执行经验 | 数据库、后端、可用模型 |
| 系统概览 | 查看任务、审批、模型、人格和最近产出的摘要 | 后端与管理令牌 |
| 任务流转 | 按状态和内容查询任务、加载更多、查看执行记录/事件/断点；提交指定工具任务 | 工具任务另需 MCP |
| 审批队列 | 风险复核、草稿编辑/批准/拒绝、发送结果核对，以及工具和洞察审批 | 管理令牌；MCP 项另需审批令牌 |
| 人格面具 | 查看社交表达风格和规则 | 人格由服务端配置，页面选择不保存配置 |
| 用户画像 | 查看联系人、群组等主体的长期画像 | 接入消息并积累记忆后才有数据 |
| 记忆治理 | 审核事实状态、查看召回/证据/进化日志、维护跨平台身份、审核候选规则 | 已有事实或身份数据 |
| AI 路由 | 查看模型供应方、路由和配置可用性 | 配置模型；列表可用不等于网络调用已成功 |
| 中转池 | 添加候选模型端点、验证、晋升、启停与调整端点策略 | 可选；需要加密主密钥和真实端点 |
| 梦境复盘 | 从运行记录生成洞察，审核建议，查看动作结果或显式重试失败动作 | 已有运行记录 |
| 内容生产 | 提交选题、查看脚本和内容状态、为已有内容创建发布任务 | 模型；视频与发布另需媒体 MCP |
| MCP 工具 | 发现工具、查看参数、调用、审批、核对未知结果 | MCP 服务及独立审批令牌 |
| RAG 检索 | 写入知识、选择可见范围、语义检索 | 可选 pgvector 表、真实 embedding 服务 |
| 每日复盘 | 阅读内部事实摘要、历史复盘；启动三步研究流水线 | 三步流水线中的分析需要模型 |
| 知识关系 | 从确认事实和身份重建关系、查看证据、生成并审核模型候选关系 | 已有事实；模型推断另需模型 |
| 主动建议 | 关注联系人、查看真实互动数据、扫描提醒/主题机会、接受后创建任务 | 联系记录或已配置订阅源 |
| 媒体资产 | 同步已生成资产、校验摘要、加载并播放真实视频 | 媒体产物与正确存储配置 |
| 运行诊断 | 查看数据库/Redis/恢复能力、预览数据保留范围 | 后端与管理令牌；保留预览不会删除数据 |

没有接消息通道时，用户画像、联系人、草稿和关系页面为空是正常现象。
研究、计划、模型评测和内容制作可以独立使用。

## 3. 第一次启动：本机开发方式

这种方式方便学习和调试：Docker 运行数据库与 Redis，两个 PowerShell 窗口分别运行后端和前端。
如果希望全部放进容器，直接使用 [第 14 节](#14-完整-docker-部署)，不要同时启动两套后端占用同一端口。

### 3.1 检查软件

在 PowerShell 中执行：

```powershell
Set-Location C:\projects\personaos
java -version
mvn -version
node -v
npm -v
docker version
docker compose version
```

需要 Java 17、Maven、Node.js/npm 和已运行的 Docker Engine。前端推荐使用项目 CI 对齐的 Node.js 22。
`docker version` 应同时显示 Client 和 Server。只有客户端信息或连接错误时，先启动 Docker Desktop。
Python 3.12 在媒体、自动验收和备份脚本中使用，第一次只运行研究目标可以暂不安装。

### 3.2 启动 PostgreSQL 与 Redis

```powershell
Set-Location C:\projects\personaos
docker compose up -d
docker compose ps
```

预期看到 `personaos-postgres` 和 `personaos-redis`，状态最终为 healthy。
首次会下载镜像，耗时取决于网络。

| 服务 | 本机端口 | 用途 |
| --- | --- | --- |
| PostgreSQL | 5433 | 保存任务、计划、审批、记忆和业务记录 |
| Redis | 6379 | 调度信号和缓存 |
| Java 后端 | 7824 | 业务接口 |
| Vite 前端 | 5173 | 开发控制台 |
| 独立媒体服务 | 7830 | 可选，生成真实视频 |

**这条 Compose 命令只启动数据库与 Redis。** 此时还不能访问控制台业务。
数据库表由后端启动时的 Flyway 自动创建，不要再手工运行旧的 `src/main/sql/personaos.sql`。
默认数据库无需 pgvector。

### 3.3 在窗口 A 配置并启动后端

下面先用进程环境变量，避免误以为 Spring Boot 会自动读取 `.env`。
管理令牌和 MCP 审批令牌是你本机生成的访问密码，与 DeepSeek API Key 是三种不同凭据。

```powershell
Set-Location C:\projects\personaos
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:PERSONAOS_SERVER_ADDRESS = '127.0.0.1'
$env:PERSONAOS_ADMIN_TOKEN = [guid]::NewGuid().ToString('N')
$env:PERSONAOS_MCP_APPROVAL_TOKEN = [guid]::NewGuid().ToString('N')
$env:PERSONAOS_WECHAT_INBOUND_TOKEN = [guid]::NewGuid().ToString('N')
$env:PERSONAOS_AI_ACTIVE = 'deepseek'
$env:PERSONAOS_AI_DEEPSEEK_BASE_URL = 'https://api.deepseek.com/v1'
$env:PERSONAOS_AI_DEEPSEEK_MODEL = 'deepseek-chat'
$env:PERSONAOS_AI_GATEWAY_POOL_ENABLED = 'false'
$env:PERSONAOS_MCP_ENABLED = 'false'
$env:PERSONAOS_TELEGRAM_ENABLED = 'false'
$env:PERSONAOS_TELEGRAM_INBOUND_ENABLED = 'false'
$env:PERSONAOS_FEISHU_ENABLED = 'false'
$env:PERSONAOS_FEISHU_INBOUND_ENABLED = 'false'

$personaosApiSecret = Read-Host '请输入 DeepSeek API Key（输入不回显）' -AsSecureString
$env:PERSONAOS_AI_DEEPSEEK_API_KEY = (
    New-Object System.Management.Automation.PSCredential('api', $personaosApiSecret)
).GetNetworkCredential().Password
Remove-Variable personaosApiSecret

Write-Host "管理令牌：$env:PERSONAOS_ADMIN_TOKEN"
Write-Host "MCP 审批令牌：$env:PERSONAOS_MCP_APPROVAL_TOKEN"
mvn spring-boot:run
```

将本机显示的两个控制台令牌保存到自己的密码管理器，稍后填到网页。不要把显示令牌的终端截图公开。
API Key 不会在上述命令中输出。

这些配置只对当前 PowerShell 及其子进程有效；关闭窗口后，需要重新配置。
如果已经配置过同名环境变量、不同数据库密码或真实通道身份，先核对现有配置，不要混用两套设置。

默认开发配置使用 `localhost:5433/persona_os`、用户名 `personaos` 和仓库中的本地开发密码。
如果你修改过 Compose 的数据库密码，同步设置 `SPRING_DATASOURCE_PASSWORD`。
已有数据库卷不会因为改了环境变量而自动修改数据库用户密码。

启动成功后终端应出现 `Started PersonaOsApplication`；首次启动还会看到迁移到 V32。
保持窗口 A 运行。后续终端中出现模型调用日志并不等于向联系人发送了消息。

首次仅用控制台时可以不填真实主人平台 ID，系统使用 `default-owner` 作为资料归属。
后续修改默认主人身份可能让已有资料显示在旧归属下；开始保存长期资料前固定主人配置，换身份需显式迁移。
当前没有一键迁移 owner 的页面或通用迁移脚本，需要开发者在备份副本中制定数据迁移方案。
如果现在只是试用，可先用 `default-owner`；准备正式积累资料时再确定长期身份配置。

### 3.4 在窗口 B 启动前端

```powershell
Set-Location C:\projects\personaos\frontend
npm ci
npm run dev
```

依赖已安装且未改变时，以后只需 `npm run dev`。
打开终端显示的 Local 地址，通常为 `http://127.0.0.1:5173`。
如果端口被占用，Vite 可能选择新端口，以实际输出为准。

前端把 `/api` 代理到 `http://127.0.0.1:7824`；直接打开 7824 不会得到 React 控制台。
保持窗口 B 运行。

### 3.5 验证后端健康

在第三个 PowerShell 窗口执行只读检查：

```powershell
Invoke-RestMethod http://127.0.0.1:7824/api/health/live
Invoke-RestMethod http://127.0.0.1:7824/api/health/readiness
```

第一项验证进程能响应，第二项验证数据库就绪。它们不证明模型、消息平台或媒体服务已经配置成功。
模型是否可用，用第 5 节的实际任务验证。

### 3.6 保存本机配置，避免每次重新输入

第 3.3 节是首次最小配置。以后启用了媒体或通道，不要再次原样粘贴其中的 `false` 开关，
应沿用你调整过的配置。可以在 IDE 的运行配置中保存环境变量，也可将当前配置保存在已忽略的本机 `.env`。

创建文件时不覆盖已有内容：

```powershell
Set-Location C:\projects\personaos
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

把管理令牌、模型密钥和实际启用的功能设置到对应行。使用简单的 `NAME=value` 格式：不加引号、
不写 `${其他变量}`，不在值后附加注释。`Bearer 媒体令牌` 中间的空格要保留。
本机 MCP 地址用 `127.0.0.1`，容器地址用 `media`，切换运行方式时要同步调整。

在本机启动后端前，**明确运行以下加载命令**，它只解析数据，不执行 `.env` 中的脚本：

```powershell
Set-Location C:\projects\personaos
Get-Content -LiteralPath .env -Encoding UTF8 | ForEach-Object {
    $personaosLine = $_.Trim()
    if ($personaosLine -and -not $personaosLine.StartsWith('#')) {
        $personaosPair = $personaosLine.Split('=', 2)
        if ($personaosPair.Count -ne 2 -or $personaosPair[0] -notmatch '^[A-Z][A-Z0-9_]*$') {
            throw '无效的环境配置行，请使用 NAME=value 格式'
        }
        [Environment]::SetEnvironmentVariable($personaosPair[0], $personaosPair[1], 'Process')
    }
}
mvn spring-boot:run
```

这段加载器不会输出密钥。请在新开的 PowerShell 中使用，避免文件未列出的旧环境变量继续影响行为。
纯本机配置只保存在本机，不要提交 `.env`。

## 4. 进入控制台与填写令牌

1. 打开前端首页，点击“打开控制台”。也可以直接打开 `http://127.0.0.1:5173/#plans`。
2. 首次进入会显示“登录控制台”。
3. “管理令牌”填写窗口 A 中的 `PERSONAOS_ADMIN_TOKEN`。
4. 需要工具权限时，展开“工具审批权限（可选）”，填写 `PERSONAOS_MCP_APPROVAL_TOKEN`；也可以先留空。
5. 点击“连接工作台”，验证成功后进入左侧“运行诊断”检查依赖。错误令牌会明确提示，不能假报连接成功。

两种令牌不要填反，也不要填 DeepSeek Key。登录后通过 HttpOnly 会话 Cookie 保持状态，**切页和刷新无需重填**。
后端保存令牌摘要；原始令牌不写入浏览器存储或 URL。30 分钟无请求、后端重启、主动退出或令牌轮换后需重新登录。
普通页面与 MCP 审批权限分别验证；未提供审批令牌时，其他功能仍可使用，工具页面会给出连接提示。

本地开发如希望完全免输入，可在后端启动环境设置 `PERSONAOS_CONSOLE_LOCAL_ACCESS=true` 后重启。
仅允许 dev 与显式回环监听；prod、非回环监听会拒绝启用。该模式信任本机进程，
只适用于可信电脑；浏览器写请求仍校验 CSRF，微信入站令牌和业务审批不会被关闭。

刚开始未启用 MCP 时，“MCP 未启用”并不影响纯内部研究任务。
页面顶部显示在线，只说明后端有响应；判断完整状态要看运行诊断和实际任务结果。

## 5. 第一个任务：研究目标到报告

建议先用项目已明确支持的运行复盘目标：

```text
生成最近24小时运行复盘。先采集本系统运行资料，再分析失败任务和待处理事项，最后保存含标题、摘要和行动建议的报告。没有数据就明确说明，不要编造，不发送消息。
```

### 5.1 提交与审核

1. 打开“目标与计划”，在“提交研究目标”中粘贴上述文字。
2. 点击“生成执行计划”，记下返回的任务 ID。
3. 等待计划生成。页面会轮询更新，模型响应需要一些时间。
4. 查看“执行计划”的来源、步骤和依赖图。典型结构是采集 → 分析 → 保存。
5. 点击节点，展开其输入与结果，确认时间窗口和动作符合要求。
6. 在“审核整个计划”处点击“批准继续”。不符合预期时点击“拒绝继续”，修改目标后重新提交。

当前页面不提供任意编辑已生成计划的功能。已开始的计划保持原定义，不能一边运行一边替换步骤。
批准计划只允许执行这些步骤；遇到外部写入工具仍会再次要求具体工具审批。

### 5.2 查看结果

等待计划进入 `DONE`，在同一“执行计划”面板下方展开报告标题，查看 `title`、`summary`、`actions`。
计划页面保留节点输入、输出、来源与执行用量，可用于追溯报告依据。

如果离开过页面：到“任务流转”，按内容查询，点击对应任务 ID，
在详情中的“执行计划”查看节点与报告。普通社交任务没有计划，显示“此任务尚未创建计划”可以是正常情况。

**验收自己第一次操作是否成功：** 有任务 ID、有你批准过的计划、三个步骤完成、能展开已保存报告。
新数据库几乎没有运行事实时，报告应说明资料有限，不应声称已经完成真实消息收发。

### 5.3 如何读预算与来源

| 字段 | 含义 |
| --- | --- |
| `AI` | 本次调用模型生成计划 |
| `STATIC` | 使用项目内置流程模板 |
| `PROCEDURAL_MEMORY` | 使用已确认、兼容且相关的历史流程经验 |
| 已执行 / 预算 | 规划、步骤与批准后工具执行累计的活动时间；默认总预算 600 秒 |
| 已报告 tokens | 供应方实际返回的用量，不能直接当成金额 |
| 未报告用量的调用 | 未能取得完整用量；未知不代表免费或零消耗 |

等待你审核不扣活动时间。节点最多 12 个，单个节点失败最多额外重试两次。
重启不会重新发放预算；计划结构校验失败最多让模型修正一次，仍失败则结束。

## 6. 每日复盘与经验复用

### 6.1 三种容易混淆的报告入口

| 入口 | 实际做什么 | 去哪里读结果 |
| --- | --- | --- |
| 每日定时复盘，默认 07:00 | 聚合运行事实，生成基础摘要；聚合本身不调用模型 | “每日复盘”的最新/历史报告 |
| “每日复盘”中的“启动研究流水线” | 使用内置三步流程：采集、模型分析、校验并保存报告 | 基础摘要在“每日复盘”；最终模型报告在对应任务的“执行计划” |
| “目标与计划”中的“生成执行计划” | 按输入目标选取经验或生成计划，先等你审核 | 对应计划面板的节点结果和最终报告 |

因此，在“每日复盘”只看到统计摘要，不代表模型报告丢失；到“任务流转”打开这次流水线的任务查看。
基础统计依赖已有运行数据，不是整个电脑的监控或全网新闻搜索。

### 6.2 最容易复现的经验学习实验

1. 到“每日复盘”，点击一次“启动研究流水线”，等待任务 `DONE`。
2. 到“目标与计划”下方“执行经验”，刷新列表，等待恢复扫描写入该计划的经验记录。
3. 展开“查看路径与来源”，核对记录的是实际执行过的流程。
4. 如果显示“待人工确认”，点击“确认此经验可复用”。
5. 回到“每日复盘”，再次启动研究流水线。这是新一次执行，不是重复重试旧请求。
6. 在第二次任务详情中核对 `来源：PROCEDURAL_MEMORY`，以及指向原经验的 ID。

如果还显示 `STATIC`，检查经验是否成功、已确认、同主人、同任务类型和兼容版本。
确认“目标任务”的经验不会自动用于另一种任务类型。

经验只是可复用流程，不会训练 DeepSeek 的权重，也不会自动提高工具权限。
含具体联系人正文、固定历史输出、凭据或未参数化工具参数的路径可能显示“仅作执行观察”，不能批准为自动复用模板。
需要停用经验时，点击“撤销复用许可”。

## 7. 任务状态与各种审批

### 7.1 看任务状态

| 状态 | 对使用者的含义 | 建议操作 |
| --- | --- | --- |
| `READY` / 排队 | 已持久化，等待执行者领取 | 稍等，长期不动时查后端/数据库调度 |
| `RUNNING` | 正在执行 | 查看当前步骤，避免重复提交 |
| `SUSPENDED` | 正在等审批或待处理结果 | 根据当前步骤到对应页面处理 |
| `DONE` | 该任务流程完成 | 继续核对具体报告、草稿或媒体产物 |
| `FAILED` | 已明确结束，原因见事件/步骤 | 先定位错误；修好配置后再发起新的意图 |

页面也兼容展示一些历史状态。判断风险要看后端给出的风险字段，不能把“失败”当成“高风险”。
“任务流转”支持按状态和任务内容查询以及“加载更多任务”。详情中的执行记录、事件时间线和业务断点可展开阅读。

### 7.2 不同批准按钮的后果

| 对象 | 页面与按钮 | 批准以后会发生什么 |
| --- | --- | --- |
| 风险复核 | 审批队列 → “允许继续生成草稿” | 重新经过安全检查，继续生成待审草稿，不发送消息 |
| 回复草稿 | 审批队列 → “批准发送此内容” | **实际尝试向草稿列出的收件人发送**；修改文本后批准会发送修改内容 |
| 整个计划/步骤门禁 | 目标与计划 → “批准继续” | 继续运行计划或步骤，不能代替工具批准 |
| MCP 工具 | 审批队列或 MCP 工具中的待审批项 | **实际调用列出的工具及参数**，可能生成文件或写入外部平台 |
| 执行经验 | 目标与计划 → “确认此经验可复用” | 允许以后相关任务选用，当前不执行或外发 |
| 主动建议 | 主动建议 → “接受并创建任务” | 创建目标任务，之后仍审核计划和必要的外部动作 |
| 知识关系 | 知识关系 → “确认关系” | 将候选关系确认为有效知识，不发送消息 |
| 梦境洞察 | 梦境复盘中的批准 | 执行已实现的安全动作或生成候选规则；查看实际动作结果 |

### 7.3 发送或工具结果未知时

草稿的 `SEND_UNCERTAIN` 与工具的 `UNCERTAIN` 表示“请求可能已执行，但本系统没有可靠结果”。
不能把它们当成失败后直接重发。

- **草稿**：在“审批队列”选择 `SEND_UNCERTAIN`，去实际平台核对，勾选核对确认，
  再选择“确认已经发送”或“确认未发送，重新开放审批”。
- **工具**：在“MCP 工具 → 执行恢复与结果核对”选择结论，填写核对依据；
  确认执行成功时填写真实结果或产物地址。确认未执行只会重新开放审批，需要再次批准才执行。
- **主人通知**：草稿存在但通知失败时，页面可显示通知核对项。通知没送达与回复没发送是两件事。

页面过旧会收到 409 冲突：刷新数据后查看最新状态，不要反复点击旧按钮。
刷新会恢复有效的控制台登录会话，无需重新填写令牌。

## 8. 内容生产、视频与本地发布

### 8.1 启动真实媒体服务

本节配合第 3 节的本机后端。准备 Python 3.12，在窗口 C 执行：

```powershell
Set-Location C:\projects\personaos
python -m venv services/media/.venv
services/media/.venv/Scripts/python.exe -m pip install -r services/media/requirements.txt
$env:PERSONAOS_MEDIA_TOKEN = [guid]::NewGuid().ToString('N')
$env:PERSONAOS_ASSET_ROOT = 'C:\projects\personaos\data\assets'
Write-Host "媒体服务令牌：$env:PERSONAOS_MEDIA_TOKEN"
services/media/.venv/Scripts/python.exe services/media/server.py
```

已有虚拟环境时直接复用，不必重建。依赖包含静态 FFmpeg 获取库；Windows 使用微软雅黑等可用中文字体。
自定义 FFmpeg 可设 `PERSONAOS_FFMPEG_BIN`，自定义字体可设 `PERSONAOS_FONT_FILE`。

停止窗口 A 的后端（Ctrl+C），在**同一个窗口 A** 保留原模型和管理令牌，并增加：

```powershell
$env:PERSONAOS_MCP_ENABLED = 'true'
$env:PERSONAOS_MCP_PRIMARY_ENABLED = 'true'
$env:PERSONAOS_MCP_PRIMARY_NAME = 'content'
$env:PERSONAOS_MCP_PRIMARY_TRANSPORT = 'streamable-http'
$env:PERSONAOS_MCP_PRIMARY_BASE_URL = 'http://127.0.0.1:7830/mcp'
$personaosMediaSecret = Read-Host '输入窗口 C 中的媒体服务令牌' -AsSecureString
$env:PERSONAOS_MCP_PRIMARY_AUTHORIZATION = 'Bearer ' + (
    New-Object System.Management.Automation.PSCredential('media', $personaosMediaSecret)
).GetNetworkCredential().Password
Remove-Variable personaosMediaSecret
$env:PERSONAOS_ASSETS_MODE = 'filesystem'
$env:PERSONAOS_ASSETS_ROOT = 'C:\projects\personaos\data\assets'
$env:PERSONAOS_CONTENT_DEFAULT_PLATFORM = 'local-library'
$env:PERSONAOS_DEV_LOCAL_MCP_ENABLED = 'false'
mvn spring-boot:run
```

媒体服务用的是 `PERSONAOS_ASSET_ROOT`，后端用的是 `PERSONAOS_ASSETS_ROOT`，两者必须指向同一实际目录。
媒体令牌与控制台 MCP 审批令牌不同：前者验证 Java 到媒体服务的请求，后者验证你在网页中的工具操作。

打开“MCP 工具”，应发现 `content_generate_video` 和 `content_publish`。
`/api/dev/local-mcp` 是旧的测试适配器，不会生成本节的真实 MP4；不要混淆两个服务。

### 8.2 做出第一个视频

1. 在“内容生产 → 提交选题”输入“用简单语言解释为什么 Agent 调用工具需要人工审批”。
2. 点击“生成脚本任务”，记下任务 ID，查看“最新脚本”或“最近内容”。
3. 到“MCP 工具”或“审批队列”，找到关联任务的 `content_generate_video`。
4. 查看选题、脚本和内容 ID，批准视频生成。这个操作会真实写入媒体文件。
5. 等待出现 `content_publish`，检查发布目标为 `local-library`，再批准。
6. 到“媒体资产”点击“同步并校验资产”，然后点击“加载并播放视频”。

内容生产会先请求视频审批，完成后请求发布审批，是两个不同的动作。
拒绝发布不等于删除已生成的视频；状态和产物以页面记录为准。
如果列表未更新，可使用页面刷新功能，或重新进入相应页面。

`asset://...` 是资产标识，`library://...` 是本地作品登记标识，都不是可以直接粘贴到浏览器的公开下载地址。
播放器通过带管理令牌的下载接口读取文件。本机文件方式的 MP4、元数据和发布记录在 `data/assets`。

### 8.3 单独发布已有内容

在“内容生产 → 发布已有内容”选择已生成视频的内容，填写发布目标，点击“创建发布审批任务”。
随后在工具审批中确认。无视频资产的内容不能仅靠发布按钮变成视频。

默认媒体服务只支持 `local`、`local-library`、`draft`，这三者都登记到本地作品库。
要发布到真实外部平台，需接入该平台的 MCP 发布工具、账号和权限；修改目标字符串本身不会新增平台能力。

## 9. 社交回复和消息通道

### 9.1 接通以后怎样使用

普通文本消息的路径是：平台入站 → 安全检查 → 必要的风险复核 → 生成草稿 → 你批准 → 平台发送。
没有真实通道时，页面不会自动产生联系人消息，也不必为了试运行研究功能伪造平台 ID。

如果已有历史聊天导出，可以使用 [微信历史快照只读连接](../services/wechat-history/README.md)。
它与实时消息通道不同，已支持本机离线别名沟通画像；默认不允许读取原始身份/正文，
不自动导入已确认记忆，也不会把旧消息重新入队回复。

到“审批队列 → 草稿治理”可以查看原消息、收件人、通道及草稿。编辑“回复内容”后点击
“批准发送此内容”，或点击“拒绝草稿”。默认草稿有效期为 30 分钟，可通过 `PERSONAOS_DRAFT_TIMEOUT_MINUTES` 配置。

在已认证且已配置为主人的消息账号中，也可以使用以下命令；`abc123` 替换成真实草稿 ID：

| 命令 | 含义 |
| --- | --- |
| `y abc123` | 批准发送原草稿 |
| `n abc123` | 拒绝草稿 |
| `e abc123 修改后的内容` | 发送编辑后的内容 |
| `s abc123` | 已在平台核实发送成功，补记结果 |
| `r abc123` | 已核实未发送，重新开放审批；不会立即重发 |

普通联系人发同样的命令不能获得主人权限。

### 9.2 Telegram：本机长轮询

当前代码支持文本入站长轮询和 webhook。个人本机优先用 polling，不需要公开回调地址。
准备机器人 token、主人 Telegram 数字用户 ID，并让主人先在客户端与机器人建立可发送消息的会话。
主人 ID 不是用户名，也不是机器人 token。

在后端启动环境中设置真实值：

```text
PERSONAOS_TELEGRAM_ENABLED=true
PERSONAOS_TELEGRAM_INBOUND_ENABLED=true
PERSONAOS_TELEGRAM_INBOUND_MODE=polling
PERSONAOS_TELEGRAM_BOT_TOKEN=<你的机器人token>
PERSONAOS_OWNER_TELEGRAM_ID=<主人的数字用户ID>
```

这些是配置值说明，需用第 3 节的 `$env:变量名 = '值'`、IDE 环境设置或 Compose `.env` 注入。
本地 Maven 不会因为 `.env` 中有这些行就自动读取。
同一个机器人不要同时由另一实例长轮询；从 webhook 切换时还需处理平台已登记的 webhook。

用测试联系人发一条无敏感内容的消息，按“任务出现 → 草稿出现 → 主人批准 → 对方实际收到”逐项验收。
首次先测私聊。群消息是否到达还受平台权限和机器人隐私设置影响。

### 9.3 飞书：官方长连接

准备飞书应用的 App ID、App Secret，启用机器人、消息接收事件及相应发送权限，并确保测试用户在应用可用范围。
本项目事件处理入口使用 `im.message.receive_v1`，默认长连接模式为 `websocket`。

```text
PERSONAOS_FEISHU_ENABLED=true
PERSONAOS_FEISHU_INBOUND_ENABLED=true
PERSONAOS_FEISHU_INBOUND_MODE=websocket
PERSONAOS_FEISHU_APP_ID=<应用ID>
PERSONAOS_FEISHU_APP_SECRET=<应用密钥>
PERSONAOS_OWNER_FEISHU_ID=<主人的open_id>
PERSONAOS_FEISHU_RECEIVE_ID_TYPE=open_id
```

主人 ID 和发送使用的 ID 类型需要匹配，不能把显示姓名或邮箱当作 `open_id`。
平台控制台的权限/发布流程可能变化，以实际应用后台为准；本项目已通过适配器测试，尚未替你完成真实账号联调。

### 9.4 微信与 webhook 模式

微信需要另一个真实网关将消息转换为本项目的统一入站格式，并提供可用的发送接口。
仅启动仓库中的 PostgreSQL/Redis，或仅有一个名为微信网关的容器，并不代表协议已经对接。
本机 Windows 个人微信的候选方案及当前兼容性边界见 [实时收发选型](wechat-live-integration-research-2026-11-06.md)。
指定好友/群的首版网关代码与配置见 [指定会话微信网关](../services/wechat-gateway/README.md)：
默认只监控、关闭发送；2026-11-07 已在 3.9.12.55 完成文件传输助手发送、回显监听与去重验证，
其他好友入站、群消息和 AI 审批发送完整链路仍待联调。
接入该网关时需额外设置 `PERSONAOS_WECHAT_GATEWAY_TOKEN`、
`PERSONAOS_WECHAT_GATEWAY_STRICT_RESPONSE=true`，地址为 `http://127.0.0.1:5032`。

配置包括 `PERSONAOS_WECHAT_GATEWAY_URL`、`PERSONAOS_WECHAT_INBOUND_TOKEN`、`PERSONAOS_OWNER_WECHAT_ID`。
具体路径、消息字段和认证头见 [接口参考](code-reference.md)；网关有稳定事件 ID 时传入，缺失时不按正文相同猜测重复。
除非网关已证明按请求 ID 去重，否则保持 `PERSONAOS_WECHAT_GATEWAY_IDEMPOTENT=false`。

webhook 模式另需可达回调入口：Telegram 为 `/api/telegram/webhook`，使用
`PERSONAOS_TELEGRAM_WEBHOOK_SECRET`；飞书为 `/api/feishu/webhook`，需 verification token、encrypt key 和平台签名。
两者都要将对应 `INBOUND_MODE` 改成 `webhook`，不能用管理令牌代替平台认证。

`PERSONAOS_OWNER_DEFAULT_CHANNEL` 影响默认主人身份/通知，也影响部分数据归属。
准备切换默认通道前先处理已有数据归属；添加一个通道并不要求立即切换默认通道。
各平台主人身份本身仍需分别配置。

## 10. 人格、画像与记忆治理

### 10.1 人格如何生效

“人格面具”显示当前社交名字、表达风格和规则。名字/风格可通过
`PERSONAOS_PERSONA_NAME`、`PERSONAOS_PERSONA_STYLE` 设置；规则在服务端 `personaos.persona.rules` 中配置。

页面顶部的选择用于查看上下文，不会持久改变服务端人格。修改配置后重启后端，再产生新草稿观察变化。
人格只影响社交回复，研究、规划和内容任务使用各自的中立提示。

### 10.2 画像和事实

“用户画像”是从消息和长期事实投影出的上下文；不是读取了联系人全部聊天或外部社交账号资料。
没有接消息时，列表为空很正常。画像中的推断应结合证据阅读，不应直接当作已确认事实。

在“记忆治理”中查看事实、状态和召回记录，使用页面提供的状态操作处理不准确或不再有效的内容。
当前列表的 `ACTIVE` 按钮将条目标为有效，`DELETE` 将状态设为 `DELETED`，不是立即清空数据库审计记录。
在“记忆证据与进化追溯”选择事实，查看来源证据和最近进化日志。
记忆进化默认关闭，启用会按现有策略整理记忆，不是自动修改程序代码。

### 10.3 跨平台身份

“记忆治理 → 维护外部身份”填写主体类型、统一主体 ID、通道、平台身份 ID 和显示名称。
例如，你确认微信和 Telegram 的两个外部账号属于同一人后，可以为它们维护同一个内部主体 ID。
没有确认前，不要因为名字相同就合并。

“编辑映射”“停用身份”“启用身份”会修改实际身份记录；这个表单不是配置平台登录凭据，也不是设置谁是主人。
主人身份仍由后端配置管理。

候选规则可批准或拒绝；批准后要看“生效说明”。某些候选只保留观察，不代表已经变成可执行规则。

## 11. RAG 知识库与知识关系

### 11.1 知识入库的操作

先启用下面的依赖，再到“RAG 检索”：

1. 选择“新知识的可见范围”。
2. 填写来源 ID，例如 `note-agent-approval-001`，用来说明这段资料的来源。
3. 在“入库”文本框粘贴资料并提交，记录返回的知识 ID。
4. 在“语义检索”输入相关问题，点击“搜索”，检查原文、来源和距离。

当前页面以文本入库为主，不是 PDF/Word 文件上传器。管理员搜索能看到的内容，不一定允许进入联系人回复。

| 可见范围 | 使用含义 |
| --- | --- |
| `OWNER_PRIVATE` | 仅主人管理查询；不自动加入社交回复 |
| `SUBJECT_PRIVATE` | 指定 CONTACT 或 GROUP 主体的社交上下文可用，需要正确主体 ID |
| `OWNER_SHARED` | 主人明确允许用于各联系人的社交回复 |

默认选主人私有。共享资料可能被模型写入待发送草稿，提交前应选择符合用途的范围。
历史未标注知识不会因升级自动共享。

### 11.2 可选依赖准备

RAG 默认关闭。DeepSeek 聊天模型配置不等于已经有 embedding 服务。
需要支持 pgvector 的 PostgreSQL、两份可选 SQL 和真实 embedding（Ollama 或兼容 OpenAI 的服务）。

**尚未创建业务数据库的新环境**，可从一开始用向量镜像启动依赖：

```powershell
docker compose -f docker-compose.yml -f compose.vector.yml up -d
```

然后按第 3 节启动后端，让普通 Flyway 迁移完成。已有业务库先备份，并确认数据库镜像与版本兼容后再升级；
不要通过删除数据卷解决扩展安装问题。准备好 pgvector 后，以下命令把 SQL 复制进数据库容器并执行：

```powershell
Set-Location C:\projects\personaos
docker cp src/main/resources/db/optional/rag_pgvector.sql personaos-postgres:/tmp/rag_pgvector.sql
docker exec personaos-postgres psql -U personaos -d persona_os -v ON_ERROR_STOP=1 -f /tmp/rag_pgvector.sql
docker cp src/main/resources/db/optional/rag_visibility_v2.sql personaos-postgres:/tmp/rag_visibility_v2.sql
docker exec personaos-postgres psql -U personaos -d persona_os -v ON_ERROR_STOP=1 -f /tmp/rag_visibility_v2.sql
```

这两份 SQL 不属于默认 Flyway 启动路径。最直接的本机示例是另外安装并启动 Ollama，下载 embedding 模型：

```powershell
ollama pull nomic-embed-text
```

后端默认连接 `http://localhost:11434`，embedding 模型默认为 `nomic-embed-text`。
在窗口 A 中设置以下环境变量（或把相同键值保存到 `.env` 后按第 3.6 节加载），再重启后端：

```powershell
$env:PERSONAOS_RAG_ENABLED = 'true'
$env:PERSONAOS_RAG_EMBEDDING_PROVIDER = 'ollama'
$env:PERSONAOS_RAG_EMBEDDING_DIMENSION = '768'
```

这不改变 DeepSeek 作为聊天模型的选择。容器后端连接主机 Ollama 时，另用第 15.3 节的附加配置文件设置
`personaos.ai.ollama.base-url: http://host.docker.internal:11434`，并确认 Ollama 允许容器访问。
默认只监听主机回环的 Ollama 不一定能从容器连接。

也可使用兼容 OpenAI 的 embedding，配置值如下；凭据属于该 embedding 服务，不要直接假设 DeepSeek 聊天密钥适用：

```text
PERSONAOS_RAG_ENABLED=true
PERSONAOS_RAG_EMBEDDING_PROVIDER=openai
PERSONAOS_RAG_EMBEDDING_DIMENSION=768
PERSONAOS_RAG_EMBEDDING_OPENAI_BASE_URL=<支持embeddings的基础地址>
PERSONAOS_RAG_EMBEDDING_OPENAI_API_KEY=<embedding服务密钥>
PERSONAOS_RAG_EMBEDDING_OPENAI_MODEL=<支持768维输出的模型>
```

默认表是 `vector(768)`，模型输出维度必须对应；更换 embedding 模型不能直接复用旧向量。
`placeholder` 仅生成测试用哈希向量，不具有语义检索能力。
配置细节见 [运行说明](local-runtime-setup.md#rag-联调)和 [记忆学习章节](learning/06-memory-and-knowledge.md)。

### 11.3 知识关系

在“知识关系”点击“从确认事实重建关系”，可以查看身份与确认事实形成的关系和证据。
填写联系人主体 ID 并点击“生成待审关系建议”会调用模型；候选关系须点击“确认关系”才生效。
无事实、无身份时不会凭空出现图谱。当前页面以带证据的关系列表展示，不是自由绘制图谱的编辑器。

## 12. 主动建议与梦境复盘

### 12.1 主动建议

“主动建议”页面可以关注联系人：输入真实的内部主体 ID 与显示名，点击“关注此联系人”。
默认未映射联系人通常使用通道前缀，例如 `WECHAT:联系人ID`；映射过的使用统一主体 ID。
应从已有画像/身份记录确认 ID，不要凭姓名猜。

页面显示最近互动、30 天互动次数及热度。没有可用数据时显示未知，系统不会用“未知”推断超过 14 天未联系。
点击“现在扫描建议”立即扫描；扫描只产生建议。查看来源后选择“接受并创建任务”或“忽略建议”。
接受联系提醒首先创建研究/建议任务，不直接发出问候。

自动扫描默认关闭，启用配置为：

```text
PERSONAOS_PROACTIVE_ENABLED=true
PERSONAOS_PROACTIVE_INACTIVITY_DAYS=14
PERSONAOS_PROACTIVE_COOLDOWN_DAYS=7
PERSONAOS_PROACTIVE_DAILY_LIMIT=5
PERSONAOS_PROACTIVE_TOPICS=Agent,Java
```

默认每日 08:00 按 Asia/Shanghai 扫描。主题机会还需要启用研究外部来源并配置真实 RSS，
当前匹配方式是订阅条目标题包含关注关键词，不是开放式全网搜索或复杂投资判断。
`PERSONAOS_NEWS_RSS_URL` 是环境新闻来源，不能代替 `personaos.research.external.rss-feeds` 的订阅列表。

### 12.2 梦境复盘

“梦境复盘”整理已有运行记录，产生需要你审核的洞察。可以手动触发，也有默认每日 03:30 的调度。
新环境没有足够事件时没有洞察是正常现象。

批准后检查动作结果：已支持的安全动作可以执行，其他建议可能只形成待审候选规则。
批准不是自动改代码、自动训练模型或自动外发。
动作失败时先检查原因，再用“重试洞察动作”；重复点击批准不会替代显式重试。

## 13. 模型路由、中转池与工具

### 13.1 模型

当前先用 DeepSeek 即可。`PERSONAOS_AI_ACTIVE=deepseek` 指定默认供应方，
`PERSONAOS_AI_DEEPSEEK_MODEL=deepseek-chat` 指定模型。修改服务端配置后重启生效。
“AI 路由”用于查看，不是保存 API Key 或切换默认模型的配置编辑器。

路由器可在已配置供应方间回退。没有完整 usage 时保留未知，不用字符估算冒充供应方账单。
费用和账户额度仍要以模型供应方记录为准。

### 13.2 中转池（可选）

单个 DeepSeek 账号不需要中转池。只有需要管理多个兼容模型端点时才使用：

1. 在服务端设置稳定的 `PERSONAOS_SECRET_MASTER_KEY`，并设置 `PERSONAOS_AI_GATEWAY_POOL_ENABLED=true` 后重启。
2. 在“中转池”新增候选，填真实基础地址、模型和凭据。
3. 验证候选；验证会实际访问外部端点。
4. 验证通过后晋升为端点，再根据页面提供的策略启用和调整。
5. 需要把中转池设为默认路线时，配置 `PERSONAOS_AI_ACTIVE=gateway_pool`。

主密钥用于加密数据库中的端点凭据，丢失后不能靠数据库备份还原明文凭据。
不要每次启动随机更换已有中转池的主密钥。

### 13.3 MCP 工具与执行任务

MCP 是外部能力接口。只配置模型不会自动出现文件、搜索或发布工具，需要启动并配置 MCP 服务。
当前支持直接 JSON-RPC 与 Streamable HTTP；填写与服务匹配的 transport 和认证头。

“MCP 工具”的直接“调用”适合协议联调，返回工具结果或待审批 ID。
如果要在任务流转中跟踪执行，用“任务流转 → 提交执行任务”，填写工具名称及 JSON 对象参数，
点击“提交任务”，随后检查工具审批和任务结果。

参数应按发现到的工具 Schema 填写，不要输入 Shell 命令当作工具名，也不要输入 JSON 数组代替对象。
未知工具、非法参数和危险动作会被拒绝。工具自称只读也不能改变服务端风险规则。

## 14. 完整 Docker 部署

这是一条替代第 3 节本机后端/前端的启动方式。开始前停止本机 Java、Vite 和本机媒体进程，避免端口冲突。
下面示例启用媒体，首次构建可能较慢。

### 14.1 准备 `.env`

```powershell
Set-Location C:\projects\personaos
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

修改已有字段，不要保留重复且冲突的同名配置。至少填写：

```text
PERSONAOS_ADMIN_TOKEN=<独立管理令牌>
PERSONAOS_WECHAT_INBOUND_TOKEN=<独立入站令牌，即使暂不接微信也配置>
PERSONAOS_MCP_APPROVAL_TOKEN=<独立审批令牌>
PERSONAOS_AI_ACTIVE=deepseek
PERSONAOS_AI_DEEPSEEK_API_KEY=<你的DeepSeek密钥>
PERSONAOS_AI_GATEWAY_POOL_ENABLED=false
PERSONAOS_MCP_ENABLED=true
PERSONAOS_MCP_PRIMARY_ENABLED=true
PERSONAOS_MCP_PRIMARY_TRANSPORT=streamable-http
PERSONAOS_MCP_PRIMARY_BASE_URL=http://media:7830/mcp
PERSONAOS_MCP_PRIMARY_AUTHORIZATION=Bearer <媒体令牌>
PERSONAOS_MEDIA_TOKEN=<与上一行相同的媒体令牌>
PERSONAOS_CONTENT_DEFAULT_PLATFORM=local-library
PERSONAOS_ASSETS_MODE=filesystem
PERSONAOS_DEV_LOCAL_MCP_ENABLED=false
```

尖括号是说明，必须替换为本机真实值，不要原样运行。可用 `[guid]::NewGuid().ToString('N')` 生成各独立本地令牌。
`.env` 已被 Git 忽略，仍需自己妥善保存。

与本机 Maven 不同，`compose.app.yml` 明确设置 `env_file`，因此容器后端会读取 `.env`。
容器里的媒体地址必须使用 `media:7830`，因为 `127.0.0.1` 在后端容器中指向后端自己。
后端内部监听由 Compose 设置为 `0.0.0.0`，主机端口仍只绑定 `127.0.0.1`。

如果在第 3 节的同一个 PowerShell 中运行 Compose，已有 `$env:` 值可能覆盖 `.env` 的插值值。
建议新开一个没有临时配置的窗口，避免令牌/模式混用。

### 14.2 启动与检查

```powershell
docker compose -f docker-compose.yml -f compose.app.yml --profile media up -d --build
docker compose -f docker-compose.yml -f compose.app.yml --profile media ps
docker compose -f docker-compose.yml -f compose.app.yml logs --tail 100 backend
```

打开 `http://127.0.0.1:8080/#plans`，用 `.env` 的管理/审批令牌登录控制台。
前端镜像内的 Nginx 已配置 `/api` 反向代理。
后端为 prod 配置，缺少管理或微信入站令牌会拒绝启动。

这套方式的资产保存在 `personaos-assets` 命名卷，而不是主机项目的 `data/assets`。
不要因为主机目录为空就认定视频没有生成。

### 14.3 可选 MinIO/S3

默认先使用文件存储。S3 需要创建桶、设置正确账号权限，并让 Java 后端和媒体服务使用同一 endpoint/bucket。
`--profile storage` 可启动仓库的 MinIO 服务，`PERSONAOS_S3_ACCESS_KEY`、`PERSONAOS_S3_SECRET_KEY` 也用于该服务初始凭据。
需要同时启用媒体与存储时，将启动命令的 profile 写成 `--profile media --profile storage`。

先在 `.env` 中填写存储访问键和至少 8 位的存储密钥，保持 `PERSONAOS_ASSETS_MODE=filesystem`，只启动存储服务：

```powershell
docker compose -f docker-compose.yml -f compose.app.yml --profile storage up -d --build minio
```

本机 S3 API 地址是 `http://127.0.0.1:9000`，管理控制台端口为 9001。
如果仅使用过 Docker，还没有本机 Python 虚拟环境，先安装 Python 3.12，
并执行第 8.1 节的创建 venv 和 pip 安装两条命令；不需要启动本机媒体进程。
为避免依赖控制台版本，可以用已安装媒体依赖的 Python 创建桶。在新的 PowerShell 中运行第 3.6 节的环境加载部分
（此时不要执行末尾的 `mvn spring-boot:run`），再执行：

```powershell
@'
import os
import boto3
from botocore.exceptions import ClientError
client = boto3.client('s3', endpoint_url='http://127.0.0.1:9000',
    aws_access_key_id=os.environ['PERSONAOS_S3_ACCESS_KEY'],
    aws_secret_access_key=os.environ['PERSONAOS_S3_SECRET_KEY'],
    region_name='us-east-1')
bucket = os.getenv('PERSONAOS_S3_BUCKET', 'personaos-assets')
try:
    client.head_bucket(Bucket=bucket)
except ClientError as error:
    if error.response['ResponseMetadata']['HTTPStatusCode'] != 404:
        raise
    client.create_bucket(Bucket=bucket)
print('Bucket ready:', bucket)
'@ | services/media/.venv/Scripts/python.exe -
```

在切换双方存储模式前先创建配置的桶（默认 `personaos-assets`），然后设置：

```text
PERSONAOS_ASSETS_MODE=s3
PERSONAOS_S3_ENDPOINT=http://minio:9000
PERSONAOS_S3_BUCKET=personaos-assets
PERSONAOS_S3_ACCESS_KEY=<存储访问键>
PERSONAOS_S3_SECRET_KEY=<存储密钥>
```

已有文件资产不会因改成 S3 自动迁移。先迁移并校验再切换，避免原资产不可读。
Compose 用 `PERSONAOS_ASSETS_MODE` 配置 Java，同时将其映射成媒体进程需要的 `PERSONAOS_STORAGE_MODE`；
上述 endpoint/bucket/凭据由两端共用。保存 `.env` 后执行带 `--profile media --profile storage` 的完整 `up -d` 命令。
此时使用一个干净的新 PowerShell，或重新加载更新后的 `.env`，否则先前加载的 `filesystem` 环境值可能覆盖新配置。
真实 MinIO 与跨语言读写验收方法见 [测试指南](verification-guide.md)。

## 15. 日常启动、停止与备份

### 15.1 每次使用前做什么

本机方式：启动 Docker Desktop → `docker compose up -d` → 按第 3.6 节加载当前环境并启动后端 → 启动前端 → 填控制台令牌。
已使用向量镜像时，继续带上 `-f compose.vector.yml`，不要切回不带扩展的默认镜像。
本机依赖用 `docker compose -f docker-compose.yml -f compose.vector.yml up -d`；
完整容器用 `docker compose -f docker-compose.yml -f compose.app.yml -f compose.vector.yml --profile media up -d`。
同一个 PowerShell 内 Ctrl+C 停止后端再启动，环境变量还在；关闭窗口后重新注入。
已启用本机媒体时，还要启动窗口 C 的服务，并恢复原媒体令牌及 `PERSONAOS_ASSET_ROOT`；
其令牌要继续匹配后端 Authorization，不要每次随机生成新值却忘记更新另一端。

容器方式：保留 `.env` 后，用第 14 节的完整 Compose 启动命令即可。配置变更后用 `up -d` 让容器重建并加载新环境；
仅 `restart` 不会更新容器创建时的环境配置。

应用后台需要持续运行才会接消息、执行定时任务和恢复扫描。
待审任务保存在 PostgreSQL；关闭再打开并不等于丢失，但草稿仍受有效期限制。

### 15.2 停止

本机前端/后端在各自窗口 Ctrl+C；然后按需要暂停依赖：

```powershell
Set-Location C:\projects\personaos
docker compose stop
```

完整容器方式使用：

```powershell
docker compose -f docker-compose.yml -f compose.app.yml --profile media stop
```

如果启用了 storage，也在完整命令中带上该 profile。`stop` 保留数据卷。
不要把 `down -v` 当成普通退出命令，它会删除 Compose 数据卷。

### 15.3 日志与定时任务

本机方式主要看后端终端；完整容器方式用 `docker compose ... logs --tail 100 backend`。
先按任务 ID 查“任务流转”，再找对应日志，通常比只看一段异常更容易定位。

默认梦境 03:30、每日复盘 07:00；记忆进化默认关闭，开启后默认 04:00；主动扫描开启后默认 08:00。
本机 Java 的梦境/每日复盘等使用进程时区，容器设置 Asia/Shanghai。关机时不会执行计划中的扫描。
不要为了关闭某一项定时功能而关闭整个 Spring scheduling，恢复扫描也依赖它。

需要列表或分组配置时，本机可以放到 `data/local/application.yml`（该目录已被 Git 忽略）：

```powershell
New-Item -ItemType Directory -Force C:\projects\personaos\data\local | Out-Null
notepad C:\projects\personaos\data\local\application.yml
```

按需要编辑下面示例；它保持外部来源与记忆进化关闭，并仅关闭两项定时触发，手工入口仍可用：

```yaml
personaos:
  dream:
    cron: "-"
  research:
    cron: "-"
    external:
      enabled: false
      rss-feeds:
        - name: 我的订阅
          url: https://example.com/feed.xml
          enabled: false
  memory:
    evolution:
      enabled: false
```

`example.com` 是占位地址。启用 RSS 时替换成真实订阅地址，同时开启 external 和对应 feed。
启用记忆进化时改该 `enabled` 为 true；恢复梦境定时设 `cron: "0 30 3 * * *"`，
恢复每日复盘定时设 `cron: "0 0 7 * * *"`。
在后端启动环境增加 `$env:SPRING_CONFIG_ADDITIONAL_LOCATION = 'file:C:/projects/personaos/data/local/'`，再启动后端。
在 `.env` 中保存同一键值也可以；环境配置优先级高于文件，冲突时先排查同名环境变量。
这是本机附加配置。完整容器方式需通过自己的 Compose 覆盖文件只读挂载该目录，
并把 additional-location 指向容器内挂载路径，不能直接使用 `E:/...`。

例如保存下面内容到本机 `data/local/compose.extra.yml`：

```yaml
services:
  backend:
    volumes:
      - ./data/local:/app/local-config:ro
    environment:
      SPRING_CONFIG_ADDITIONAL_LOCATION: file:/app/local-config/
```

从项目根目录启动；多个 Compose 文件的相对挂载路径按第一个文件所在目录解析：

```powershell
docker compose -f docker-compose.yml -f compose.app.yml -f data/local/compose.extra.yml --profile media up -d
```

已使用 pgvector 或 S3 的，再保留对应 `-f compose.vector.yml` 或 `--profile storage` 参数。
如果要连接主机 Ollama，在同一个 `application.yml` 的现有 `personaos` 节点下添加：

```yaml
  ai:
    ollama:
      base-url: http://host.docker.internal:11434
      embedding-model: nomic-embed-text
```

上面是嵌入现有 `personaos` 节点的片段，不能把文件改成只有 `ai` 顶层，也不要重复写两个 `personaos`。

### 15.4 备份和恢复演练

需要保管三类数据：PostgreSQL、实际媒体文件，以及使用中转池时的加密主密钥。
部署配置和通道凭据也应独立保管。数据保留页面只有预览，不会替你自动清理或备份。

**先停写，再执行下面的备份命令。** 先停止接收新的入站消息，等待正在执行的任务/工具有明确结果，
再停止 Java 后端和媒体进程，保持 PostgreSQL 运行。仅关闭浏览器不会停止后台写入。
本机方式 Ctrl+C 停止窗口 A/C；完整容器方式用 `docker compose -f docker-compose.yml -f compose.app.yml --profile media stop backend media`。
已进入未知结果的外发先保留状态，不靠备份或重启推断执行失败。

本机文件存储、默认数据库容器的备份示例：

```powershell
Set-Location C:\projects\personaos
$personaosBackup = 'backups\manual-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
python scripts/backup_restore.py backup --output $personaosBackup --assets data/assets
python scripts/backup_restore.py rehearse --backup $personaosBackup
```

备份目标目录必须不存在。恢复演练使用新的临时数据库，不覆盖源数据库。
上述现有演练脚本面向默认无 pgvector 的数据库；已启用扩展的备份需在同样安装扩展的测试实例恢复。

完整容器方式先把资产卷导出，再传给 `--assets`。`docker cp` 可以从已停止但未删除的 backend 容器复制：

```powershell
$personaosAssetExport = 'backups\assets-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
New-Item -ItemType Directory -Path $personaosAssetExport | Out-Null
$personaosBackendId = docker compose -f docker-compose.yml -f compose.app.yml ps -a -q backend
docker cp "${personaosBackendId}:/app/data/assets/." $personaosAssetExport
$personaosBackup = 'backups\compose-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
python scripts/backup_restore.py backup --output $personaosBackup --assets $personaosAssetExport
```

S3 模式必须备份远程桶里的视频、JSON 元数据和发布记录；`backup_restore.py` 不会自动下载远程桶。
只保存 `database.dump` 或只保存 MP4，都不足以恢复全部业务状态。
`rehearse` 会验证归档摘要、将数据库恢复到临时实例，并核对已恢复视频与元数据中的摘要；
它不是把正式服务切换到备份的一键按钮。正式恢复需要先准备兼容扩展的新库、恢复数据库和资产、
恢复原主密钥与配置，在关闭真实入站的测试实例验证后再切换连接。当前未提供自动执行这整个切换流程的脚本。

## 16. 常见问题与处理方法

| 现象 | 检查与处理 |
| --- | --- |
| 打开 7824 没有网页 | 这是后端端口；开发控制台用 Vite 地址，容器控制台用 8080 |
| 首页能打开但页面无数据 | 先启动后端，再填管理令牌；首页静态内容不代表后端在线 |
| 403 | 核对令牌与当前后端是否一致；会话过期或服务端令牌轮换后重新登录；CSRF 错误先刷新 |
| 503 / 未配置管理令牌 | 后端没有配置相应令牌；网页输入不能替后端创建配置 |
| `.env` 已填，但模型仍未配置 | 本机 Maven 不自动加载 `.env`；用进程环境、IDE 或完整 Compose 注入 |
| DeepSeek 请求失败 | 查实际路由、base URL、key、额度、网络和超时；不要把完整密钥粘到日志或报告 |
| 计划生成失败 | 看任务事件与校验原因；目标先缩小为本地运行复盘，不要求未接入的能力 |
| 一直待审批 | 看 currentStep：计划、风险、草稿、工具各有独立入口，不是一个总批准按钮 |
| 同样的目标创建了多条任务 | 网络重试和新一次提交不同；已成功接收后再次提交会创建新任务，先查已有任务 ID |
| 409 冲突 | 记录已被处理或版本变化；重新读取最新状态再决定 |
| MCP 发现不到工具 | 检查总开关、PRIMARY 开关、地址、transport、Authorization；容器用 media 主机名 |
| 视频完成但资产为空 | 点击同步校验，检查 Java 与媒体是否共用目录/桶，不能混用测试 MCP |
| `asset://` 无法直接打开 | 在“媒体资产”用鉴权播放器读取，它不是公开 HTTP 地址 |
| 发布目标填某平台却失败 | 默认服务只支持本地作品库；真实平台需要相应工具和账号 |
| 任务 DONE，但不是实际发消息 | DONE 代表该任务定义完成；研究任务仅保存报告，发送需核对草稿与平台结果 |
| 经验不可复用 | 看复用检查说明；敏感固定输入、失败、版本不兼容或不同任务类型均可能被排除 |
| RAG 为空/报向量表不存在 | 核对 RAG 开关、pgvector、两份可选 SQL、embedding 与 768 维配置 |
| 画像/主动建议为空 | 没有真实互动事实不会生成联系热度或长期未联系提醒；主题还需订阅源 |
| 数据库就绪失败 | 检查容器、5433、数据库密码、Flyway 日志；不要通过删业务卷绕过问题 |
| Redis 降级 | 数据库 Dispatcher 可恢复调度，但 Redis 相关缓存能力会受影响；修复 Redis 并观察积压 |
| 更换主人 ID 后旧资料消失 | 检查资料归属域，旧记录可能仍在旧 owner 下；不能用反复换 ID 解决 |
| 工具/草稿未知结果 | 先到实际平台核对；不要重新提交同一外部动作来试探 |

遇到问题时保留任务 ID、当前步骤、错误时间和去敏后的错误消息。
完整测试命令见 [测试指南](verification-guide.md)，不需要每次使用项目前跑全部自动测试。

## 17. 建议的使用与学习顺序

1. **先完成一次目标报告**：第 3–5 节，认识模型生成、计划审核与节点结果。
2. **跑两次内置研究流水线**：第 6 节，证明第二次确实采用已确认经验。
3. **做一个真实 MP4**：第 8 节，体会计划、工具审批和产物校验的区别。
4. **接入一个测试消息通道**：第 9 节，先私聊和少量测试联系人，观察风险、草稿与发送核对。
5. **积累真实资料后使用记忆/RAG/主动建议**：第 10–12 节，检查来源与可见范围。
6. **再读源码和做扩展**：[十章 Agent 学习路线](learning/README.md)提供源码入口、断点和失败实验。

本轮已有 469 项后端测试、真实 DeepSeek 的 4 个固定评测场景、本地媒体/存储/恢复验收和 10 分钟并发基线。
这说明已测场景成立，不代表你的真实平台账号已连接，也不代表一周持续运行已验收。
后续使用时以真实产物、平台记录、任务状态与审批记录共同判断结果。
