# 9. 消息通道、主动建议与真实媒体

## 学习目标与前置知识

理解事件 ID、webhook、长轮询和长连接。本章把外部输入与真实产物连接起来，同时保留清晰的权限边界。

```mermaid
flowchart LR
    Telegram[Telegram 长轮询或 webhook] --> Inbound[认证与统一消息]
    Feishu[飞书官方长连接或 webhook] --> Inbound
    Wechat[微信网关] --> Inbound
    Inbound --> Task[持久任务]
    Sources[关注联系人与 RSS] --> Suggestions[待确认建议]
    Suggestions --> Task
    Task --> VideoReview[视频工具审批]
    VideoReview --> Media[独立媒体 MCP]
    Media --> Asset[真实 MP4 与摘要]
    Asset --> PublishReview[单独发布审批]
    PublishReview --> Library[本地作品库]
```

## 通道代码

- [InboundMessageService](../../src/main/java/com/personaos/channel/InboundMessageService.java)：认证后的统一任务接收。
- [TelegramPollingClient](../../src/main/java/com/personaos/telegram/TelegramPollingClient.java)：消息接收提交后才推进 offset。
- [FeishuConnection](../../src/main/java/com/personaos/feishu/FeishuConnection.java)：官方 SDK 长连接生命周期。
- [FeishuWebhookController](../../src/main/java/com/personaos/feishu/FeishuWebhookController.java)：原始请求签名、时间窗口、官方解密。

平台事件 ID、消息 ID 与 taskId 是不同概念。HTTP 重投同事件 ID 返回原任务；相同正文但不同事件 ID 是不同消息。
群标识必须完整传递。当前安全策略仍阻止群聊自动回复，接通通道不会自动扩大这一权限。

## 主动建议

[ProactiveDiscoveryService](../../src/main/java/com/personaos/research/ProactiveDiscoveryService.java) 收集长期未互动联系人和关注主题条目，
[ProactiveSuggestionStore](../../src/main/java/com/personaos/research/ProactiveSuggestionStore.java) 负责冷却、每日限额和接受建议的事务。
默认阈值14天、冷却7天、每日最多5条。无历史互动数据显示未知；热度公式为 `round(100 * exp(-days / 30))`，版本写在返回记录里。

## 媒体代码与产物

[renderer.py](../../services/media/renderer.py) 用 Pillow 排版，再用固定参数调用 FFmpeg；没有 shell=True，也不执行模型生成命令。
[storage.py](../../services/media/storage.py) 使用内容摘要标识资产，先写视频后提交 manifest。
[server.py](../../services/media/server.py) 用官方 MCP Python SDK 暴露工具，专用令牌认证。
[AssetService](../../src/main/java/com/personaos/content/AssetService.java) 在业务侧重新校验大小、摘要、内容 ID 和下载权限。

输入为 contentPieceId、topic、script。生成返回 `asset://<摘要>`；发布返回 `library://<摘要>`。
这些不是占位地址：后台可同步、校验并通过受保护 HTTP 下载真实 MP4。

## 实验与验收

```powershell
mvn test '-Dtest=TelegramInboundServiceTest,FeishuWebhookControllerTest,ConversationKeyTest'
services/media/.venv/Scripts/python.exe -m pytest -q services/media
```

媒体测试会真实渲染、解码并核对 SHA-256，也验证相同输入复用产物、错误内容归属拒绝发布。
网络账号联调另行记录：不将模拟网关成功当作真实微信成功，也不将本地作品库当作外部平台发布。
