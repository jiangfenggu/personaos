> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 代码复查与修复（2026-10-25）

本轮接续 [MCP 与控制台修复](mcp-console-readiness-2026-10-15.md)，
核查程序记忆持久化、候选规则生效和多步计划恢复。
本轮未修改前端业务代码，未启动一周连续测试。

## 已修复的问题

| 问题 | 原有影响 | 当前处理 |
| --- | --- | --- |
| 程序记忆使用 Map 处理器映射 String | 执行路径 JSON 数组无法按 Java 类型正常读写 | 新增 `JsonStringTypeHandler`，数组/对象保留结构，普通描述编码为 JSON 字符串 |
| JSONB 路径使用字符串等值查询 | PostgreSQL 不支持 JSONB 与 VARCHAR 直接比较 | 绑定参数后显式转为 JSONB；结构相同、空白不同的路径可匹配 |
| 成功率统计把 BOOLEAN 与整数比较，别名未加引号 | PostgreSQL 查询报错，或返回键与调用方约定不同 | 使用 `success IS TRUE`，保留 `taskType`、`successCount` 键名 |
| 路径候选生效时重新挑选最高分来源 | 批准路径 A，实际可能提升后来排名更高的 B | 新候选保存来源 ID；审核锁定来源并核对已批准路径；旧候选按保存的路径精确匹配 |
| 事实候选只按来源 ID 提升 | 来源内容、主体、归属或有效状态变化后仍可能被确认 | 核对 owner、主体、ACTIVE 状态和候选保存的事实；不匹配保持 APPROVED 并记录未生效原因 |
| 只有任务最终提交受租约保护 | 旧 Worker 仍能覆盖步骤输出、错误或计划聚合状态 | 每次步骤写入均在短事务中锁定任务，校验当前租约和计划归属，再进行条件写入 |
| 步骤占位失败后挂起 | 没有审批或其他唤醒事件，任务可能永久停住 | 交回任务级重投，下轮读取最新步骤状态 |
| 非 ACTIVE 计划继续执行、Runner 空结果处理不完整 | 已取消计划可能继续执行，空结果绕过步骤失败记录 | 非 ACTIVE 计划停止；空结果和缺失 Runner 按持久化步骤失败/重试流程处理 |

## 实现契约

- Worker 在数据库领取后把唯一 `leaseOwner` 注入 `TaskRunContext`，不从队列载荷获取凭据。
  四参数构造器保留兼容性，但不具备计划步骤写入权限。
- `TaskSnapshotStore.requireActiveClaim` 必须加入已有事务。
  先 `SELECT ... FOR UPDATE` 获取任务行锁，再核对 RUNNING、持有者和到期时间；
  等待锁期间已经过期的租约也不能写入。
- PlanStore 先锁任务，再从数据库读取步骤和计划，不能依赖旧 Worker 内存中的 planId。
  `completeRunning`、`failRunning` 只接受 RUNNING；完成时显式清理旧错误和审批引用。
  计划置 DONE 前还会检查不存在未完成步骤。
- 任务行锁只覆盖短数据库事务，不跨越 AI、Runner 或网络调用。
  回收器和新领取者必须等写入事务结束后才能修改同一任务。
- 规则来源锁与候选审核处于同一事务；数据库写入必须影响一行，失败回滚审核及生效。
  来源已变更属于业务校验失败，不能改选其他来源。
- 本轮没有修改表结构或已应用迁移。

## 验证结果

2026-10-25 在当前工作区执行：

```powershell
mvn test '-Dtest=JsonStringTypeHandlerTest,RuleActivationServiceTest,HypothesisRuleServiceTest'
mvn test '-Dtest=PlanExecutorTest,PlanStoreTest,TaskSnapshotStoreTest,TaskWorkerTest'
mvn package
cd frontend
npm run build
```

- 程序记忆与规则生效针对性测试：23 项通过。
- 计划、快照、Worker 针对性测试：46 项通过；随后完整回归覆盖新增用例。
- 最终 `mvn package`：共 368 项，360 项通过、8 项跳过，无失败或错误，JAR 打包成功。
- 前端 TypeScript 与 Vite 生产构建通过。本轮没有重复浏览器交互测试；
  上轮模拟 API 的桌面和手机交互验证见前述 MCP 与控制台修复文档。
- `git diff --check` 通过。

8 项跳过均为 `RuntimeRecoveryPostgresIntegrationTest`，原因是本机 Docker 引擎不可用。
新增了程序记忆 JSONB 往返、BOOLEAN 统计、批准来源绑定，以及任务回收后旧租约不能写步骤的
真实 PostgreSQL 用例；这些 SQL/事务用例已编译，尚未实际执行。
完整 Maven 日志在 `target/review-2026-10-25-package.log`，前端日志在
`target/review-2026-10-25-frontend.log`，均为本地验证产物。

## 连测前仍需验证的边界

1. 在 Docker 可用的环境补跑 PostgreSQL 集成测试：
   `mvn test '-Dtest=RuntimeRecoveryPostgresIntegrationTest'`。
2. 实际部署的 MCP、AI、微信网关和内容发布服务仍需联调，
   单元测试与前端构建不能证明真实外部服务可用。
3. 本轮租约修复保护数据库状态和步骤结果。RUNNING 步骤在崩溃恢复后可能重跑，
   Runner 的外部写操作仍必须经过 MCP 安全、审批、审计链，并提供幂等保证。
4. 动态 DAG、通用 ToolCall/ApprovalGate Runner、完整 Streamable HTTP/SSE 客户端
   仍属后续功能范围。当前静态 RESEARCH_PIPELINE 与直接 JSON-RPC 客户端的通过，
   不能解释为所有历史规划均已实现。

本轮已修复上述确认的代码缺陷；数据库及真实外部服务验证完成后，
再固定部署版本开展一周连续测试。
