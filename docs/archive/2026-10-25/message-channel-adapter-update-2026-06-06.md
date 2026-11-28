> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 消息通道抽象改造说明

## 背景

PersonaOS 第一条可运行主链路基于微信实现，因此原代码里很多地方直接出现
`WechatGatewayClient`。这在微信 MVP 阶段可以工作，但如果后续要适配
Telegram、飞书、邮箱、Slack、Discord 等工具，运行时、审批服务和 Agent
不应该继续直接依赖微信 API。

这次改造的目标是把“消息从哪个平台发出去”抽成通用接口，让微信成为第一个
适配器，而不是系统内核的一部分。

## 本次做了什么

### 1. 新增通用消息通道层

新增包：

```text
src/main/java/com/personaos/channel
```

新增核心类型：

| 类型 | 作用 |
|---|---|
| `MessageChannel` | 所有平台发送适配器必须实现的接口 |
| `MessageDeliveryService` | 统一投递服务，按 channel 选择具体适配器 |
| `OutboundMessageRequest` | 平台无关的外发消息请求 |
| `OutboundMessageResult` | 平台无关的外发消息结果 |
| `MessageChannelException` | 带 channel、requestId、状态码、是否可重试的发送异常 |

业务代码以后应该优先依赖 `MessageDeliveryService`，不要直接依赖微信、飞书
或 Telegram 客户端。

### 2. 微信网关改成第一个 Adapter

`WechatGatewayClient` 现在实现 `MessageChannel`，通道名为 `WECHAT`。

同时补了可靠性能力：

- 请求体增加 `requestId`
- 返回 `OutboundMessageResult`
- 4xx 不重试
- 5xx 和网络异常按配置重试
- 支持 `personaos.wechat.send-timeout-ms`
- 支持 `personaos.wechat.max-retries`
- 失败抛出 `MessageChannelException`

保留了旧的 `sendMessage(toId, content)` 方法，目的是降低这次改造的破坏面。
新代码应该走 `MessageDeliveryService`。

### 3. 入站消息和草稿开始携带 channel

改动模型：

```text
IncomingMessage.channel
DraftMessage.channel
TaskQueue.SocialPayload.channel
```

当前默认值仍然是 `WECHAT`，所以已有微信链路保持兼容。

后续 Telegram / 飞书入口只需要把平台消息转换成 `IncomingMessage`，并设置：

```java
message.setChannel("TELEGRAM");
```

或：

```java
message.setChannel("FEISHU");
```

之后运行时和审批链路不需要知道具体平台。

### 4. 草稿审批和 Worker 不再直接绑定微信

`DraftService` 现在通过 `MessageDeliveryService` 发：

- 新草稿审批通知
- 主人确认后的最终回复
- 主人编辑后的最终回复

`TaskWorker` 处理 `OWNER_COMMAND` 后，也通过 `MessageDeliveryService` 把结果发回主人。

这意味着审批流已经具备跨平台基础：

```text
平台入口
-> IncomingMessage(channel=xxx)
-> TaskQueue
-> SocialAgentWorker
-> MessageHandler
-> DraftService 保存草稿(channel=xxx)
-> 主人审批
-> MessageDeliveryService
-> 对应平台 Adapter
```

### 5. 增加测试覆盖

新增：

```text
src/test/java/com/personaos/wechat/WechatGatewayClientTest.java
```

覆盖：

- 微信发送请求带 `requestId`
- 4xx 不重试
- 5xx 重试后成功

同步更新了现有测试，让它们验证通用通道投递行为。

## 本次改造后的效果

### 运行时更干净

运行时不再关心“微信怎么发消息”。它只关心：

```text
我要往某个 channel 给某个 toId 发一段 content
```

平台协议细节被压到 Adapter 内部。

### 后续接新平台更容易

新增 Telegram 时，理想改动是：

```text
TelegramController 或 TelegramWebhookController
TelegramMessageConverter
TelegramChannel implements MessageChannel
配置项 personaos.telegram.*
测试 TelegramChannel
```

新增飞书时类似：

```text
FeishuController 或 FeishuWebhookController
FeishuMessageConverter
FeishuChannel implements MessageChannel
配置项 personaos.feishu.*
测试 FeishuChannel
```

不应该再修改 `DraftService`、`TaskWorker`、`MessageHandler` 的平台发送逻辑。

### 发送失败更容易诊断

`MessageChannelException` 现在保留：

- channel
- requestId
- statusCode
- retryable

下一步接 `task_event` 时，可以把这些字段落库，用于控制台、梦境复盘和失败补偿。

## 已验证

执行命令：

```bash
mvn test
```

结果：

```text
Tests run: 26, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## 仍需注意

当前 `DraftMessage` 仍在 `model.pojo.wechat` 包下，只是字段上已经平台无关。
后续建议迁移到更通用的包，例如：

```text
com.personaos.approval
```

或：

```text
com.personaos.draft
```

但这次没有继续迁移包名，避免扩大改动面。

owner 身份已经升级为跨平台配置：

```text
personaos.owner.default-channel
personaos.owner.identities.wechat
personaos.owner.identities.telegram
personaos.owner.identities.feishu
```

兼容旧配置：

```text
personaos.wechat.owner-id
```

如果 `personaos.owner.identities.WECHAT` 为空，系统会回退读取旧的微信 owner ID。

## 建议 Git 提交描述

```text
feat(channel): introduce message channel abstraction

- add MessageChannel seam and MessageDeliveryService routing
- convert WechatGatewayClient into WECHAT channel adapter
- add requestId, structured result, retry, and channel exception handling
- carry channel through IncomingMessage, task payload, and draft metadata
- route draft approval and owner command replies through generic delivery
- add WechatGatewayClient reliability tests
```
