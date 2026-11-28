# 8. 经验记录、确认与复用

## 学习目标与前置知识

理解 outbox、聚合统计与幂等。学会证明“系统用了经验”，而不是看到数据库里有经验记录就宣布学习完成。

```mermaid
sequenceDiagram
    participant Plan as 计划执行
    participant DB as PostgreSQL
    participant Job as 经验恢复任务
    participant Owner as 主人
    participant Next as 下一次规划
    Plan->>DB: 终态与经验 outbox 同事务
    Job->>DB: 锁待处理记录并原子累计
    Owner->>DB: 审核兼容路径
    Next->>DB: 同域、同类型、已确认、目标相似查询
    DB-->>Next: 路径 ID 与版本
    Next->>DB: 冻结采用路径及选择原因
```

## 阅读顺序

- [ExecutionLearningService](../../src/main/java/com/personaos/memory/ExecutionLearningService.java)：`collect`、`recommend`、`confirm`。
- [ExperienceContract](../../src/main/java/com/personaos/memory/ExperienceContract.java)：验证参数化和语义保持，不用新编写的模板替代实际运行路径。
- [ExecutionLearningJob](../../src/main/java/com/personaos/memory/ExecutionLearningJob.java)：未处理 outbox 扫描。
- [ProceduralMemory](../../src/main/java/com/personaos/memory/ProceduralMemory.java)：成功/失败次数、版本、确认和用量。
- [BusinessRecoveryPostgresIntegrationTest](../../src/test/java/com/personaos/runtime/BusinessRecoveryPostgresIntegrationTest.java)：三步研究后实际复用。

在 collect 的 outbox 行锁、统计 UPSERT、processed 更新处设置断点。三者共事务，崩溃后补跑只能计一次。
步骤可重试失败不立即算整条路径失败，只有计划终态进入统计。

## 路径选择

先要求 owner、taskType、版本兼容、成功且已确认。目标相似度低于 0.5 的候选直接剔除，再综合相似度和置信度排序。
没有匹配时使用静态模板；新目标没有模板才请求模型规划。运行中不重新选路径。

ExperienceContract要求可复用路径保留实际执行的提示词、route、windowHours及引用，不能在采集时改写语义。
路径按owner、任务类型、目标摘要指纹和原定义指纹分别聚合，不能把不同目标合并后只保留第一个目标。
路径模板不携带凭据、历史输出或联系人正文。当前含具体工具参数的执行保留为观察记录，脱敏后标记不可自动复用；可复用的研究路径通过输入引用传递本次资料。
SOCIAL_REPLY、OWNER_COMMAND 以及少于三步的路径不进入复杂经验学习。

## 用量和质量

inputTokens/outputTokens 来自供应方响应。没有 measurement 的运行保留未知；累计测量次数与总量分开记录。
成功率只是流程是否完成，不代表报告内容正确。实际评估还需要来源可信度、报告完整性、人工修改量和模型成本。

## 可重复实验

```powershell
mvn test '-Dtest=BusinessRecoveryPostgresIntegrationTest,ProceduralMemoryServiceTest,RuleActivationServiceTest'
```

预期现象：第一次三步研究保存报告；经验恢复器记录一次；确认路径；同目标下一次计划的 `plan_source=PROCEDURAL_MEMORY` 且 `source_path_id` 指向原经验。
失败实验：同一 outbox 重投两次，success_count 不增加两次；改变目标或撤销确认，应该回退而不是强行复用。

V31将旧版重写过的路径标为仅观察，不让历史成功率替未执行过的变体背书。无法证明参数化的输入只留无原文摘要；安全检查失败不能偷偷改成另一份可执行模板。
