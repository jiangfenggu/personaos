# 2. 跟踪消息与风险复核

## 学习目标与前置知识

理解 Controller、异步队列和条件更新。你要能解释普通消息与“付款”消息为何进入不同等待点，以及批准风险后为什么仍不能直接发消息。

```mermaid
sequenceDiagram
    participant Channel as 已认证通道
    participant Queue as TaskQueue
    participant Worker as TaskWorker
    participant Social as SocialReplyPipeline
    participant DB as PostgreSQL
    participant Owner as 主人
    Channel->>Queue: 消息与平台事件 ID
    Queue->>DB: 接收键与 READY 同事务
    Worker->>DB: 原子领取并获得租约
    Worker->>Social: 消息与 TaskRunContext
    Social-->>Worker: RISK_REVIEW
    Worker->>DB: 复核记录与 SUSPENDED 同事务
    Owner->>DB: 审核版本与批准结论
    DB-->>Worker: READY 可重新领取
    Worker->>Social: 安全过滤并核对许可
    Social->>DB: 唯一草稿与通知记录
    Owner->>DB: 单独批准草稿发送
```

## 源码与断点

- [SocialReplyPipeline](../../src/main/java/com/personaos/social/SocialReplyPipeline.java)：安全检查先于风险许可，`processAndGenerateDraft` 才调用模型。
- [RiskReviewService](../../src/main/java/com/personaos/approval/risk/RiskReviewService.java)：`create` 需要当前租约；`decide` 比较版本、载荷摘要和策略版本。
- [TaskResultCommitter](../../src/main/java/com/personaos/runtime/TaskResultCommitter.java)：把复核记录与挂起合成一个提交。
- [DraftService](../../src/main/java/com/personaos/approval/service/DraftService.java)：主人命令和管理页面最终使用相同的发送逻辑。

入站的外部 ID 只是待验证数据。平台认证通过后，服务端确定通道；Worker 注入租约。不能从 HTTP 请求接受一个声称“已审批”的布尔值。

## 请求与观察

使用 [本地实操](local-lab.md) 启动服务后，在控制台“审批队列”查看风险复核。
接口形状如下，实际 ID 和版本从列表读取：

```json
{"version":1,"decision":"APPROVED","note":"已核对，可以准备回复草稿"}
```

此请求发往 `/api/risk-reviews/{id}/decisions`，返回持久复核记录。
预期任务从 `SUSPENDED` 经 `RESUMED` 进入 `READY`；Worker 再生成草稿，随后进入 `AWAITING_APPROVAL`。

## 失败实验与验收

```powershell
mvn test '-Dtest=BusinessRecoveryPostgresIntegrationTest,SocialMessageHandlerTest,DraftServiceTest'
```

测试覆盖：相同结论重复提交返回原结果；相反结论冲突；载荷改变不复用旧许可；失效租约不能创建审核或草稿。
本地 E2E 会在真实浏览器批准风险、拒绝草稿，并断言消息网关没有收到发给联系人的消息。

调试时不要把所有 `SUSPENDED` 强制改成 `READY`。风险、草稿、工具、计划对应不同许可，恢复需要匹配具体等待点。
