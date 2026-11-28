# 7. 静态流程、动态 DAG 与预算

## 学习目标与前置知识

理解拓扑排序、接口策略和数据库状态。你要能画出依赖图，并判断哪种失败需要重试、哪种必须等待人工。

```mermaid
flowchart TD
    Goal[目标] --> Select[已确认经验 / 静态模板 / 模型规划]
    Select --> Validate[验证结构与工具能力]
    Validate --> Persist[保存版本化计划]
    Persist --> Review[目标计划等待人工确认]
    Review --> Ready[按拓扑顺序选就绪节点]
    Ready --> Claim[步骤尝试 token 与预算]
    Claim --> Runner[事务外 Runner]
    Runner --> Done[提交输出并推进依赖]
    Runner --> Wait[持久审批引用]
    Wait --> Ready
    Done --> Ready
```

## 核心代码与调试

- [DagDefinition](../../src/main/java/com/personaos/orchestration/DagDefinition.java)：可审阅的声明式格式。
- [DagValidator](../../src/main/java/com/personaos/orchestration/DagValidator.java)：节点数、依赖、工具 Schema、拓扑排序。
- [DagPlanEngine](../../src/main/java/com/personaos/orchestration/DagPlanEngine.java)：选择计划与执行就绪节点。
- [PlanV2Store](../../src/main/java/com/personaos/orchestration/PlanV2Store.java)：创建、领取、计时、提交、审批和产物。
- [PlanBudgetStore](../../src/main/java/com/personaos/orchestration/PlanBudgetStore.java)：规划、步骤和工具共用的持久预留与结算。
- [PlanningPrompt](../../src/main/java/com/personaos/orchestration/PlanningPrompt.java)：生产与真实模型评测共用的结构化计划约束。

在 `plan`、`resolve`、`begin`、`finish` 设置断点。观察 inputRefs 只能引用明确依赖的输出字段。
工具节点首版要求参数在计划中明确出现；模型不能从未审核的任意上游字符串拼装新工具权限。

## 约束与输入输出

计划版本为 2，最多 12 个节点，节点类型为 INTERNAL、AI_CALL、TOOL_CALL、APPROVAL_GATE。
节点失败最多额外重试两次。默认累计活动预算 600000ms，涵盖规划调用、步骤执行和批准后的工具调用，等待审批不计时。
PlanBudgetStore在调用前预留剩余容量，按唯一token一次结算。规划次数也持久化，重启不会重新获得两次机会。
步骤尝试最多运行 120000ms，旧 Future 即使迟到返回也不能继续保存报告。

同一个 DAG 的分支按稳定拓扑顺序串行处理，分支汇合不是同时执行多个线程。
v1 历史计划仍按原顺序恢复；运行中不替换为新模板，避免“恢复时突然多执行了一步”。

## 失败实验

```powershell
mvn test '-Dtest=DagValidatorTest,PlanExecutorTest,PlanStoreTest,BusinessRecoveryPostgresIntegrationTest'
```

依次验证：依赖环、缺失依赖、未注册工具、参数类型错误、缺失上游字段、预算耗尽、旧尝试提交。
将任务暂停在计划审批处，再重启应用；批准后应继续原计划。
人工计划批准和工具外发批准分别存在。不能用“主人已经同意目标”推导所有外部动作都被授权。

## 扩展思考

无限自主循环需要额外的终止条件、预算和评估。本项目选择有界 DAG，适合清楚观察每一步的入参、结果和失败原因。
新增 Runner 的完整练习见 [第十章](10-extension-and-operations.md)。

用量分为已报告输入/输出tokens和未报告调用数。供应方fallback前的失败可能收费，只有最后一次响应不能冒充完整费用；外部工具费用未上报时显示未知。
