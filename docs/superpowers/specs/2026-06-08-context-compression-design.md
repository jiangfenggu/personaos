# PersonaOS 上下文压缩设计

日期：2026-06-08

## 目标

PersonaOS 需要一个上下文控制层，让长对话和长任务在模型上下文窗口内稳定运行，同时不丢失用户意图、owner 指令、安全约束和任务连续性。

本设计组合三类思路：

- Claude Code 风格的分层压缩：先做低成本的本地裁剪和替换，只有在上下文压力很高时才调用模型摘要。
- Codex 风格的用户消息保护：用户意图和 owner 指令的保留优先级高于 assistant 文本、工具输出和召回记忆。
- 四级水位线与跨轮替换缓存：同一段历史内容在内容和策略版本不变时，跨轮复用同一个压缩结果，避免 prompt 结构漂移。

## 非目标

- 不替换现有长期记忆系统。
- 第一轮代码不引入 Redis 或数据库持久化。
- 不直接修改 AI provider 实现。
- 不摘要当前用户消息。
- 不隐藏原始证据。被压缩的上下文片段必须保留可审计引用。

## 与当前代码的关系

现有 `ContextAssembler` 已经把环境、对话历史和记忆块组装成 prompt 文本。新的上下文控制能力应该放在这个边界附近，而不是塞进 `ClaudeService`、`DeepSeekService` 或 `AiRouterService`。

第一版保持 provider 路由不变：

```text
SocialAgentWorker / OwnerCommandAgentWorker
  -> ContextAssembler
  -> ContextOptimizer
  -> AiRouterService
```

第一轮代码可以先把现有 `ContextBlock` 适配成更丰富的 `ContextPart`。后续再逐步让调用方直接生产 `ContextPart`。

## 上下文片段模型

新增更适合预算控制的上下文模型：

```java
record ContextPart(
        String partId,
        String role,
        ContextPartKind kind,
        String content,
        ProtectionLevel protectionLevel,
        Compressibility compressibility,
        String originalRef,
        String contentHash,
        int estimatedTokens,
        Map<String, String> metadata
) {}
```

`partId` 必须在多轮中保持稳定，表示同一个逻辑对象。例如：

- `chat:{messageId}`
- `task-event:{eventId}`
- `memory:{memoryId}`
- `summary:{sessionId}:{summaryVersion}`
- `policy:{ownerId}:{policyVersion}`

`contentHash` 必须在渲染内容变化时变化。它是跨轮 replacement cache key 的一部分。

## 保护等级

压缩策略使用显式保护等级，而不是只依赖上下文类型。

| 等级 | 含义 | 压缩规则 |
|---|---|---|
| `STRICT` | 当前用户消息、owner 指令、安全规则、当前任务状态 | 永不裁剪、替换或摘要 |
| `BUDGETED` | 较早的用户消息和显式用户约束 | 在用户保护预算内保持原文 |
| `NORMAL` | assistant 文本、记忆片段、任务说明 | 可被替换或摘要 |
| `COMPRESSIBLE` | 工具输出、日志、大段检索结果 | 优先裁剪和替换 |

大段用户粘贴需要单独处理：用户真正的指令文本标为 `STRICT`，但粘贴进来的日志、文件内容或工具输出应标为 `COMPRESSIBLE`，并带上 `originalRef`。

## 四级水位线

优化器计算：

```text
usage_ratio = estimated_prompt_tokens / context_budget.max_tokens
```

默认水位线：

| 层级 | 比例 | 动作 |
|---|---:|---|
| Tier 0 | `< 0.60` | 不压缩 |
| Tier 1 | `>= 0.60` | 裁剪可压缩的长片段 |
| Tier 2 | `>= 0.80` | 用占位文本替换旧的 normal/compressible 片段 |
| Tier 3 | `>= 0.95` | 摘要保护窗口之外的旧 delta |

层级是累积的。进入 Tier 3 时，先执行 Tier 1 和 Tier 2；如果仍然超过目标预算，再执行摘要。

## 各层级行为

### Tier 1：裁剪

只裁剪 `COMPRESSIBLE` 片段。保留开头、结尾和原始引用：

```text
[snipped tool output: original=task-event:abc123, before=4200 chars]
<head>
...
<tail>
```

### Tier 2：占位替换

把较早的 `NORMAL` 和 `COMPRESSIBLE` 片段替换为稳定占位文本：

```text
[omitted assistant/tool context: part=chat:abc123, reason=budget, ref=chat:abc123]
```

Tier 2 不作用于 `STRICT`。只有当用户保护预算被耗尽后，才允许作用于 `BUDGETED`。

### Tier 3：增量摘要

只摘要旧 delta：

- 位于 protected recent window 之前
- 尚未被摘要
- 不是 `STRICT`
- 不是当前用户输入

摘要目标使用固定结构：

```json
{
  "progress": [],
  "decisions": [],
  "user_constraints": [],
  "open_todos": [],
  "risks": [],
  "evidence_refs": []
}
```

第一轮代码只定义 summarizer 接口，并在测试中使用确定性的 fake summarizer。LLM 摘要属于后续集成。

## 替换缓存

跨轮缓存 key：

```text
ownerId + sessionId + partId + contentHash + policyVersion
```

缓存值：

```java
record ContextReplacement(
        String partId,
        String contentHash,
        CompressionTier tier,
        ReplacementType replacementType,
        String replacementText,
        String originalRef,
        int tokensBefore,
        int tokensAfter
) {}
```

第一版使用 `InMemoryReplacementCacheStore`。后续可以加 Redis 和 PostgreSQL，而不改变优化器行为。

### 后续持久化表字段

第一轮代码只使用内存缓存，不创建数据库表。后续如果需要跨进程、跨重启复用 replacement cache，建议新增 `context_replacement_cache` 表，字段含义如下：

| 字段 | 含义 | 说明 |
|---|---|---|
| `id` | 主键 | 可使用 UUID 或数据库自增 ID |
| `owner_id` | owner ID | 用于隔离不同主人、工作空间或租户 |
| `session_id` | 会话 ID | 用于隔离不同聊天、任务线程或 channel session |
| `part_id` | 上下文片段 ID | 对应 `ContextPart.partId`，同一逻辑内容跨轮保持稳定 |
| `content_hash` | 内容哈希 | 对应 `ContextPart.contentHash`，内容变化时让缓存自然失效 |
| `policy_version` | 压缩策略版本 | 策略变化后可以避免复用旧 replacement |
| `tier` | 触发水位线 | 记录生成 replacement 时是 Tier 1、Tier 2 还是 Tier 3 |
| `replacement_type` | 替换类型 | `SNIP`、`PLACEHOLDER` 或 `SUMMARY` |
| `replacement_text` | 替换文本 | 下一轮命中缓存后直接注入 prompt |
| `original_ref` | 原始引用 | 用于回查原始消息、任务事件、工具输出或记忆证据 |
| `tokens_before` | 替换前 token 估算 | 用于审计压缩收益 |
| `tokens_after` | 替换后 token 估算 | 用于审计压缩收益 |
| `created_at` | 创建时间 | 用于排查和缓存治理 |
| `expires_at` | 过期时间 | 用于清理旧会话缓存 |

建议唯一索引：

```sql
unique(owner_id, session_id, part_id, content_hash, policy_version)
```

## Prompt Cache 稳定性

优化器应保持稳定排序：

1. policy 和 persona blocks
2. 持久 memory/profile blocks
3. 缓存摘要
4. 已压缩的旧对话
5. 受保护的最近对话
6. 当前用户消息
7. 动态环境和检索输出

当前时间、天气、当前检索结果这类动态数据应放在稳定块之后，尽量提高 provider 侧 prompt cache 命中率。

## 配置

在现有配置体系中加入上下文预算配置：

```yaml
personaos:
  context:
    max-tokens: 120000
    target-ratio: 0.85
    tier1-ratio: 0.60
    tier2-ratio: 0.80
    tier3-ratio: 0.95
    protected-recent-tokens: 8000
    protected-user-tokens: 20000
    snip-head-chars: 1200
    snip-tail-chars: 800
    policy-version: v1
```

第一轮可测试实现可以先在测试中直接构造 `ContextBudget`，不必马上接 Spring 配置。

## 可观测性

每次优化结果需要暴露：

- 使用的 tier
- 优化前后的 token 估算
- replacement 数量
- cache hit 数量
- 被摘要的 part ID
- 被保护的 part ID

后续接入时可把这些信息写入 `task_event`，事件类型为 `CONTEXT_OPTIMIZED`。

## 测试计划

第一轮核心代码满足以下单元测试即视为通过：

1. 低于 60% 时，Tier 0 返回原始片段。
2. 超过 60% 时，Tier 1 裁剪长工具输出。
3. 超过 80% 时，Tier 2 用占位文本替换旧 normal/compressible 片段。
4. 超过 95% 时，Tier 3 对符合条件的旧片段调用 summarizer。
5. `STRICT` 用户消息永不被裁剪、替换或摘要。
6. `BUDGETED` 用户消息在保护预算内保持原文。
7. 相同 `partId + contentHash + policyVersion` 会复用缓存 replacement。
8. 当存在足够可压缩片段时，优化后的上下文不超过目标预算。

## 实施切片

### Slice 1：核心库

在 `com.personaos.context` 下新增模型和纯 Java 优化器。

预计文件：

- `ContextPart`
- `ContextPartKind`
- `ProtectionLevel`
- `Compressibility`
- `CompressionTier`
- `ReplacementType`
- `ContextBudget`
- `ContextReplacement`
- `ReplacementCacheStore`
- `InMemoryReplacementCacheStore`
- `ContextSummarizer`
- `ContextOptimizer`
- `OptimizedContext`

### Slice 2：现有上下文适配

增加从 `ContextBlock` 到 `ContextPart` 的适配方法。保持现有 `assemble(List<ContextBlock>)` 行为不变。

### Slice 3：Agent 接入

在 social 和 owner agent 调用 `AiRouterService.chat()` 前插入优化流程。

### Slice 4：持久化缓存与审计

增加 Redis/PostgreSQL replacement cache，并写入 `CONTEXT_OPTIMIZED` task event。

## 设计决策

- 第一轮使用本地 token 估算。精确 provider tokenizer 后续可以藏在接口后面。
- 优化器返回结构化 parts 和渲染后的 prompt 文本。测试同时断言结构化决策和最终文本。
- 摘要被视为带证据引用的 replacement part，不是破坏性覆盖。
- 压缩策略必须有版本号，规则变化时可以让旧缓存自然失效。

## 开放风险

- 本地 token 估算不一定准确。`target-ratio` 留出余量，降低 provider 侧溢出风险。
- 过度使用占位替换可能移除有用的 assistant 推理。测试和排序策略应优先压工具输出和陈旧 assistant 文本。
- 摘要质量取决于 summarizer。第一轮避免模型依赖，只验证编排行为。
