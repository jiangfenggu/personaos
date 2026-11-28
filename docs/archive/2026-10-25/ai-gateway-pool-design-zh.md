> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 动态 AI 中转池设计

## 目标

当前 AI 接入依赖静态配置里的 DeepSeek、Claude 或 Ollama。外部中转 API 不稳定，如果把中转 URL 和密钥写进配置文件，会导致每次替换都需要改配置和重启，也不适合后续通过爬虫自动发现中转。

本设计把中转管理改为数据库驱动的动态池：配置文件只保留开关、策略和主密钥来源，不保存任何中转 URL 或 API Key。

## 核心思路

中转数据分为两层：

- `ai_gateway_candidate`：候选发现池。手动录入、批量导入、未来爬虫发现的 URL/key 都先进入这里。
- `ai_gateway_endpoint`：生产调用池。只有验证通过并晋升后的中转才会被 AI 路由调用。

这种分层避免爬虫发现的脏数据、失效 key 或恶意 URL 直接影响运行时 AI 调用。

## Module 与 Interface

- `AiGatewaySource`：中转来源 Interface。当前先支持手动来源，后续可以增加爬虫来源、批量导入来源、第三方同步来源。
- `AiGatewayIngestionService`：统一导入入口。所有来源都调用它写入候选池。
- `GatewayCandidateValidator`：验证候选中转能否完成一次 OpenAI-compatible chat 调用。
- `AiGatewayEndpointStore`：生产池持久化入口，负责成功、失败、熔断状态更新。
- `GatewayEndpointSelector`：按启用状态、熔断状态、优先级、权重选择候选 endpoint。
- `GatewayPoolAiProvider`：对 `AiRouterService` 暴露一个普通 `AiProvider`，把动态中转池隐藏在这个 Module 后面。
- `OpenAiCompatibleGatewayClient`：第一版调用 OpenAI-compatible `/chat/completions` 协议。
- `SecretCryptoService`：加密存储 API Key，并生成不可逆指纹用于去重。

## 数据流

```text
手动录入/未来爬虫
  -> AiGatewayIngestionService
  -> ai_gateway_candidate
  -> GatewayCandidateValidator
  -> VALID
  -> promote
  -> ai_gateway_endpoint
  -> GatewayPoolAiProvider
  -> GatewayEndpointSelector
  -> OpenAiCompatibleGatewayClient
```

## 运行时选择策略

1. 只选择 `enabled=true` 的 endpoint。
2. 排除仍处于 `OPEN` 且 `circuit_open_until` 未到期的 endpoint。
3. 优先选择 `priority` 数值更小的 endpoint。
4. 同一优先级内按 `weight` 加权随机。
5. 单次请求最多尝试 `maxAttempts` 个不同 endpoint。
6. 成功后记录成功次数、成功时间，并关闭熔断。
7. 失败后记录失败次数、失败时间；达到阈值后打开熔断一段时间。

## 安全策略

- API Key 不明文入库，使用 AES-GCM 加密。
- 主密钥从 `personaos.secrets.master-key` 或环境变量 `PERSONAOS_SECRET_MASTER_KEY` 注入。
- 后台查询只返回 key 指纹，不返回明文密钥。
- 所有管理接口复用 `AdminHttpGuard`，必须带 `X-PersonaOS-Admin-Token`。

## 扩展爬虫的预留点

未来爬虫只需要实现一个新的来源 Adapter：

```text
CrawlerGatewaySource
  -> 解析网页或接口结果
  -> 生成 AiGatewayIngestionRequest
  -> 调用 AiGatewayIngestionService.ingest(...)
```

爬虫不需要知道数据库表结构，不需要直接修改生产池，也不需要理解 AI 路由逻辑。这样中转来源变化集中在 ingestion seam，运行时调用链保持稳定。

## 第一阶段落地范围

- 新增候选池与生产池表。
- 新增密钥加密服务。
- 新增 OpenAI-compatible 中转调用。
- 新增手动导入、验证、晋升、启用、禁用、删除接口。
- 接入 `gateway_pool` AI 路由。
- 补中文 Javadoc 和核心测试。
