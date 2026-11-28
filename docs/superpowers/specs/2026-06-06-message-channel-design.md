# PersonaOS Message Channel Design

## Context

PersonaOS currently names the first social integration as WeChat end to end:
`WechatController`, `WechatGatewayClient`, `DraftService`, and task payloads all assume
that outgoing messages are delivered through the WeChat gateway.

The long-term product needs more channels, including Telegram and Feishu. The
runtime, approval flow, and Agent layer should not know platform-specific send
details.

## Design

Add a small message channel seam:

- `MessageChannel` is the interface implemented by concrete channel adapters.
- `MessageDeliveryService` routes an outgoing request to the adapter that supports
  the request channel.
- `WechatGatewayClient` becomes the first adapter and keeps the existing HTTP
  gateway protocol, now with a `requestId`.
- `TaskQueue.SocialPayload`, `IncomingMessage`, and draft metadata carry a
  `channel` value. The default remains `WECHAT` for backward compatibility.

The first implementation keeps the existing WeChat inbound endpoint. Future
Telegram and Feishu work should add their own controllers or gateway converters
that produce the same internal `IncomingMessage` and task payload shape.

## First Slice

1. Add channel interface and request/result objects.
2. Route outgoing sends through `MessageDeliveryService`.
3. Make WeChat sending reliable: request id, structured result, 4xx no retry,
   5xx/network retry, configurable timeout and retry count.
4. Preserve current WeChat MVP tests and behavior.

## Out Of Scope

- Telegram and Feishu real API clients.
- Unified owner identity across all platforms.
- UI control plane.
- MCP/tool execution.
