> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# MCP 恢复与控制台补全（2026-10-15）

本次在 [上一轮安全和运行时修复](security-approval-runtime-repair-2026-10-14.md) 基础上补齐工具审批恢复和前端操作入口。本文描述已实现行为，历史编排计划不代表所有里程碑已经完成。

## MCP 执行边界

审批依次经过 `PENDING → PREPARING → EXECUTING`。准备阶段只复验策略和发现工具；必须成功提交带执行 token 的 `EXECUTING` 后才允许外发。每次状态更新与 `tool_approval_transition` 历史写入处于同一事务，网络请求在事务外执行。

| 状态/事件 | 处理方式 |
| --- | --- |
| PREPARING 超时或发现暂不可用 | 回到 PENDING，可再次人工审批 |
| EXECUTING 超时、连接中断、响应无效 | UNCERTAIN，不能自动重发 |
| 明确成功/失败 | EXECUTED / FAILED，持久化结果后通知所属任务 |
| 主人确认已执行成功 | 保存核实结果并完成原任务；内容任务继续后续步骤 |
| 主人确认失败 | FAILED，不再调工具 |
| 主人确认未执行 | 回到 PENDING，仍需重新批准 |

Execution 单工具任务审批完成后直接结束原任务，不重新调度外部工具。事件早于 Worker 挂起时由后台再次对账。终态记录的 `event_pending` 在审计或事件投递失败时保留，下一轮恢复重投。监听器必须允许重复事件。

Execution 使用任务内 `execution-tool`，Content 使用断点步骤名作为稳定 operation key。相同任务、Agent、步骤复用审批；同 key 改变工具或参数会拒绝。无 key 的兼容调用仍是独立调用，不能将其当成通用 HTTP 幂等协议。

HTTP 传输关闭自动重试和重定向，单次调用上限 45 秒；响应上限 1 MiB，校验 JSON-RPC 版本、请求 ID 和结果结构。参数必须是 JSON 对象，拒绝重复键和尾随 JSON。工具发现使用不可变快照一次发布，重名工具从可调用清单移除并返回不可用，必须修正服务端工具命名。

## API 与配置

MCP 恢复接口要求启用 MCP，并携带 `X-PersonaOS-Approval-Token`，匹配 `PERSONAOS_MCP_APPROVAL_TOKEN`。

- `GET /api/mcp/recovery`：最多返回 200 条 PREPARING、EXECUTING、UNCERTAIN，包含执行 token。
- `POST /api/mcp/reconcile`：字段为 `id`、`executionToken`、`resolution`、`resultContent`、`note`。resolution 为 EXECUTED、FAILED、NOT_EXECUTED；依据 note 必填，成功结果必填。过期页面的 token 返回 409，非法输入返回 400。
- `POST /api/execution/tool-call`：管理令牌保护，提交工具名称与对象参数，返回 taskId。
- `POST /api/research/pipeline`：现在同样要求 `X-PersonaOS-Admin-Token`，避免匿名创建 AI 任务。

配置 `PERSONAOS_MCP_EXECUTION_TIMEOUT_SECONDS` 默认 120 秒，实际最小 60 秒；`PERSONAOS_MCP_RECOVERY_INTERVAL_MS` 默认 60000。首次升级执行新增 Flyway V19，旧 EXECUTING 保守迁移为 UNCERTAIN，必须人工核对。请勿修改已应用迁移的校验和。

## 控制台

控制台顶部“控制台访问令牌”支持管理令牌和 MCP 审批令牌。点击应用会替换两项令牌，刷新查询；令牌仅留在当前页面内存，不写入 localStorage、sessionStorage、URL 或构建产物。刷新页面后需重新填写。清除后会刷新缓存，受保护接口重新进入未授权状态。

- 任务流转：提交 Execution 工具任务，校验 JSON 对象，显示入队 taskId。
- MCP：保留工具调用与审批，并新增执行恢复面板；核对必须选择结论、填写依据、勾选已核实，成功时填写产物结果。页面携带所看到的执行 token；不存在自动重试核对或工具外发。
- 每日复盘：触发研究流水线，并显示 taskId。
- 记忆治理：查看候选规则条件与动作，批准/拒绝待审规则，展示激活说明。
- 审批列表：提交期间禁用重复操作，显示成功、失败、未知结果和已改变状态。
- 手机导航改成两列，避免整屏被导航占据；恢复表单在窄屏自动换行。

## 验证与连续测试前的边界

自动化覆盖审批外发边界、异常结果、过期尝试、通知重投、参数规范化、重名工具、恢复接口鉴权及前端构建。PostgreSQL 集成测试新增 V19 去重、token 隔离、超时回收、重新审批和通知标志的真实 SQL 验证；没有 Docker 时会明确跳过，不能据此宣称数据库验证通过。

浏览器交互检查采用模拟 API，不发送真实外部消息，不生成或发布真实视频。本次不启动一周连续测试。

本轮验证结果：`mvn package` 成功，344 项测试中 339 项通过、5 项因 Docker 不可用跳过；`frontend/` 下 `npm run build` 成功。无头 Chrome 验证令牌请求头、恢复依据与 token、防止恢复时外发、Execution 参数校验、研究触发、规则审核，1440px 桌面及 390px 手机无横向溢出、无 JavaScript 异常，截图已人工检查。

浏览器检查脚本固化于 `frontend/scripts/verify-operations.mjs`，构建前端后从仓库根目录运行 `node frontend/scripts/verify-operations.mjs`。需要 Node 22 和本机 Chrome；可用 `PERSONAOS_CHROME_BIN` 指定可执行文件。脚本使用本地 5186/9228 端口、独立的 `target/browser-profile`，模拟 API 并输出截图到 `target/`，不要求启动真实后端。受限运行环境可能需要允许启动无头浏览器。

连续测试前仍需在可运行 Docker/PostgreSQL 的环境完成数据库集成测试，并连接实际部署的 MCP 服务验证协议和权限。当前 HTTP 客户端支持本项目使用的直接 JSON-RPC tools/list、tools/call，不是完整 Streamable HTTP / SSE 会话客户端。内置本地内容 MCP 只验证调用链，不等于真实视频制作和平台发布。

动态 DAG、通用 ToolCall/ApprovalGate 步骤执行器及更多消息渠道入站仍属于后续功能范围；本次没有用空实现补齐这些框架。已实现入口及恢复链路需要上述真实环境验证后，再作为一周连测基线。

## 后续代码复查：规则审核与计划并发创建

继续复查发现并修复以下问题：

1. **规则重复激活与相反决策覆盖**：审核现在在事务中 `SELECT ... FOR UPDATE` 锁定候选，生效操作与审核状态一起提交。ACTIVATED 再批准、REJECTED 再拒绝直接返回原记录；相反结论返回参数错误，不能用“拒绝”假装撤销已经生效的事实。真正撤销生效需要独立的补偿设计，当前不提供伪撤销。
2. **激活入口缺少批准校验**：`RuleActivationService` 只处理 APPROVED。审核服务先设置批准状态再调用；数据库访问失败必须抛出并回滚，不能吞掉异常后留下部分生效。来源不存在等正常业务失败仍保留 APPROVED 和失败说明。
3. **已批准但未生效缺少操作入口**：记忆治理展示“重试规则生效”，明确重试已有批准规则。已生效或已拒绝项不再展示审核按钮。
4. **PostgreSQL 并发计划创建事务失败**：原先捕获唯一键异常后继续 SELECT，事务实际上已进入失败状态。改用 `INSERT ... ON CONFLICT(task_id) DO NOTHING`，输家正常读回赢家，只有赢家创建步骤。计划与步骤仍在同一事务提交，无需修改数据库结构。
5. **浏览器回归脚本复用旧页面**：测试先进入空白页再打开控制台，禁用 HTTP 缓存并等待按钮可操作；退出时通过 CDP 关闭专用浏览器，避免只切换 hash 而继续测试旧构建。

本次追加验证：`mvn test` 共 351 项，345 项通过、6 项因 Docker 不可用跳过；新增规则重复审核、相反决策、批准前置条件、数据库异常传播及并发计划创建用例。前端构建和无头 Chrome 交互检查通过，包括规则生效重试。PostgreSQL 并发用例已加入集成测试，但本机没有实际执行，仍须在连测环境补跑。
