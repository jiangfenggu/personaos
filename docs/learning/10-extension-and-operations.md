# 10. 新增能力、测试与工程交付

## 学习目标与前置知识

完成一项小扩展，写出验收测试，并能解释重启、未知结果和部署配置的处理方式。

```mermaid
flowchart LR
    Requirement[能力与验收条件] --> Contract[输入输出与权限]
    Contract --> Runner[Runner 或 MCP Tool]
    Runner --> Tests[单元与数据库测试]
    Tests --> Browser[真实后端交互]
    Browser --> Package[打包与部署]
    Package --> Recovery[监控与恢复演练]
```

## 练习：增加报告质量检查步骤

目标是检查报告是否包含标题、摘要和行动建议，并把检查结果保存为可查询步骤输出。
现有 `save_report` 已做最小结构检查；练习增加独立的内容质量规则，例如“每个行动项必须非空且不能完全重复”。

1. 在测试中写两个例子：合法三条行动通过，重复/空行动失败。
2. 在 [InternalStepRunner](../../src/main/java/com/personaos/orchestration/runner/InternalStepRunner.java) 附近建立明确的检查方法或独立内部动作。
3. 如新增 action，更新 [DagValidator](../../src/main/java/com/personaos/orchestration/DagValidator.java) 的允许清单；不允许模型绕过清单注册新动作。
4. 新模板使用新版本，已有计划继续恢复其原定义。
5. 检查输出只记录判断依据，不自动修改原文、不发送消息。

这份练习不是尚未实现的产品承诺，而是留给学习者的扩展任务。现有业务仍按已提交的最小结构规则运行。

## 练习：增加一个只读工具

实现 `report_list_recent`，限定可查询当前主人域内最近20份报告。输入只有 limit；owner 由可信服务端上下文提供。
工具通过 MCP 注册和现有安全链调用；名称可以加入明确的只读风险映射，但不能因为工具自报 readOnly 就自动放行。
用未配置权限、非法 limit、数据库失败、重复调用测试它。只读工具重复调用可以重复读取，外部写不能照抄这种重试方式。

## 部署与排障入口

- [TaskPageController](../../src/main/java/com/personaos/runtime/controller/TaskPageController.java)：游标分页与实际 Agent/风险字段。
- [OperationsController](../../src/main/java/com/personaos/runtime/controller/OperationsController.java)：存活、就绪、依赖降级和只读保留预览。
- [OutboundHttp](../../src/main/java/com/personaos/security/OutboundHttp.java)：可配置 URL 的 DNS 地址校验、响应限制和重定向策略。
- [备份恢复脚本](../../scripts/backup_restore.py)：备份后恢复到临时容器，源数据库不变。

收到错误后按 taskId → planId/stepKey → draftId/pendingId → attemptToken 查找。先确认状态事实，再决定是否允许重试。
`RUNNING` 时间过长检查心跳与租约；`UNCERTAIN` 检查外部系统；数据库 DOWN 影响就绪，Redis DEGRADED 可由 Dispatcher 补偿。

## 验收命令

```powershell
mvn verify
python scripts/assert_test_results.py
npm --prefix frontend run build
python scripts/verify_docs.py
git diff --check
```

`assert_test_results.py` 不允许把数据库测试跳过当作通过。CI 还运行媒体测试和本地真实后端浏览器测试。
模型质量评估与工程契约测试分开：固定任务集、模型/提示版本、人工评分、成本、失败类别一起记录。

完成这十章后，你应该可以从一个功能需求推导接口、权限、状态、重试、测试和部署，而不只会拼接提示词。
