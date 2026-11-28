# 3. 模型路由与结构化输出

## 学习目标与前置知识

熟悉 Java 接口、异常和 JSON。学会把模型看作一个可能超时、返回错误格式的外部依赖。

```mermaid
flowchart LR
    Business[业务输入] --> Router[AiRouterService]
    Router --> Preferred[首选 Provider]
    Preferred -->|失败| Fallback[有序候选 Provider]
    Preferred --> Result[AiChatResult]
    Fallback --> Result
    Result --> Check[success 与结构校验]
    Check --> Artifact[报告或计划产物]
```

## 代码导航

- [AiProvider](../../src/main/java/com/personaos/ai/AiProvider.java)：不同供应方的适配接口。
- [AiRouterService](../../src/main/java/com/personaos/ai/AiRouterService.java)：只做选择、fallback 和结果标记，不包含人格或任务事务。
- [AiCompletion](../../src/main/java/com/personaos/ai/AiCompletion.java)：供应方报告的 token 用量；未报告时为 null。
- [DagValidator](../../src/main/java/com/personaos/orchestration/DagValidator.java)：模型生成计划的结构与能力校验。

在 Router 的首选调用和 fallback 处设置断点，观察 preferredRoute、实际 route 与 success。
社交业务使用人格；研究、规划和工具业务使用中立提示。人格改变表达方式，不改变权限。

## 输入输出与失败分类

`AiChatResult(reply, route, success, inputTokens, outputTokens)` 保留正文、实际路线与用量。
不能用“回复中是否包含暂不可用”判断失败，因为正常回答也可能包含这些字。

计划必须是完整 JSON，节点有 key、type、dependsOn、input、inputRefs。
解析成功仍不代表可执行：环、未知工具、越权动作和 Schema 错误都会拒绝。
计划第一次校验失败允许模型修正一次；第二次失败明确结束，不无限重试消耗额度。

OpenAI-compatible 和 DeepSeek 适配器保存实际 usage。其他未报告用量的适配器显示未知。
字符/token 估算可以用于上下文预算，但不能伪装成真实计费数据。
如果首选模型调用失败、回退模型成功，最后一次响应的 usage 只覆盖回退调用，不能充当整个请求的总用量。
Router 此时保留成功回复并把总用量置为未知；预算页面同时显示已测量部分和未知调用数。

## 实验与验收

```powershell
mvn test '-Dtest=AiRouterServiceTest,DagValidatorTest,LlmContextSummarizerTest'
```

失败实验：让测试 Provider 抛异常，观察是否只选择支持当前请求的下一 Provider。
再把计划 `dependsOn` 改为自身：JSON 仍合法，但业务校验必须失败。
手工连接真实模型时记录 prompt 版本、模型名称、用量和产物质量；本地 fixture 只能验证协议与状态，不能衡量智能程度。
本项目的固定真实模型评测和重现命令见 [全面测试指南](../verification-guide.md)。
