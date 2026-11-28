> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# PersonaOS 记忆系统详细设计（2026-06-06）

## 1. 文档目标

这份文档不是泛泛而谈“AI 记忆是什么”，而是要回答 PersonaOS 接下来真正要做的几个工程问题：

1. 记忆系统在 PersonaOS 里到底服务什么目标
2. 应该采用什么分层模型，而不是继续把历史消息直接塞进上下文
3. 短期记忆、长期记忆、用户画像、任务轨迹、技能沉淀之间如何分工
4. 微信、Telegram、飞书等多平台接入后，记忆如何按用户、会话、渠道、任务做隔离和汇聚
5. 如何在成本、准确性、可追溯性、治理、安全之间取得平衡

这份设计同时参考了：

- 腾讯云 Agent Memory / TencentDB Agent Memory 的公开资料
- 腾讯开发者社区关于“分层记忆”的实战文章
- Hermes Agent 官方能力说明
- Hermes Agent 的 memory providers 机制
- LangGraph / LangChain 的 state + store 设计
- AutoGen 的 Memory protocol
- Semantic Kernel 的 thread memory provider
- CrewAI 的统一 Memory
- Mem0 的 layered memory 设计
- Letta 的 memory blocks
- LlamaIndex 的 memory blocks + waterfall memory
- Graphiti / Zep 的 temporal context graph

下面所有带链接的结论，尽量都对应一手或官方资料。个别“组合结论”会明确标注为我的工程推断。

---

## 2. 什么是 PersonaOS 需要的“记忆系统”

### 2.1 不是聊天记录存档

PersonaOS 需要的记忆系统，不等于“把所有消息存到数据库里”。
聊天存档解决的是“保留原始数据”，记忆系统解决的是“下一次推理时取回正确的那部分数据”。

这两者区别很大：

- 存档关注完整性
- 记忆关注召回质量
- 存档是被动保存
- 记忆是主动提炼、组织、检索、注入

### 2.2 不是单纯向量库

很多 Agent 记忆方案的第一反应是：

1. 把对话切片
2. 做 embedding
3. 存向量库
4. 查询时 top-k 召回

这个方案能用，但不够。

TencentDB Agent Memory 明确批评了“把所有数据切片并平铺为向量”的方案，认为这种方式缺乏宏观视角，也不利于从高层摘要回到底层证据。[TencentDB Agent Memory README_CN](https://github.com/TencentCloud/TencentDB-Agent-Memory/blob/main/README_CN.md)

我认同这个判断。
PersonaOS 如果要长期可用，不能只有一层扁平向量记忆，至少要有：

- 原始证据层
- 原子事实层
- 场景归纳层
- 用户画像层
- 当前任务工作记忆层

### 2.3 PersonaOS 里的记忆系统本质

PersonaOS 的记忆系统，本质上是一个“多层上下文管理与经验沉淀系统”，职责包括：

1. 为当前任务提供短期上下文
2. 为跨会话交互提供长期个性化
3. 为任务恢复与控制台提供可追溯历史
4. 为将来 Skill / SOP 自动沉淀提供原材料
5. 为多平台统一用户建模提供身份聚合基础

---

## 3. 外部资料里最值得吸收的结论

## 3.1 腾讯：分层、渐进披露、可追溯

腾讯云产品页明确给出“四层渐进式记忆架构”，从原始对话、关键信息、场景归纳到用户画像逐层沉淀，并且强调“双路召回”“动态智能上下文卸载”“全局资源管理”。
来源：[Agent Memory 智能体记忆服务](https://cloud.tencent.com/product/agm)

TencentDB Agent Memory 的开源 README 更进一步，把这个思想落成工程结构：

- 长期记忆：`L0 Conversation -> L1 Atom -> L2 Scenario -> L3 Persona`
- 短期记忆：原始工具日志 -> JSONL 摘要 -> Mermaid 任务画布
- 高层负责抽象与方向
- 低层负责证据与精度
- 所有层都可沿索引链路下钻恢复

关键点在这里：

- 它不是“摘要完就扔”
- 它强调“能折叠，也能展开；能抽象，也能追证”
- 它把“可读文件系统 + 数据库存储”混合使用，而不是全都塞进向量库

这对 PersonaOS 很重要，因为你后面不仅要做聊天，还要做任务、审批、跨平台、多 Agent 协作。
单一向量层很快会失控。

### 3.2 腾讯开发者社区：三层记忆是入门最低可用解

腾讯开发者社区那篇实战文章虽然不是官方产品文档，但它很准确地抓住了一个最小可行模式：

- `AGENT.md`：项目级长期记忆
- 会话摘要：中期记忆
- 滑动窗口 recent messages：短期记忆

文章把它组装成：

1. system prompt + `AGENT.md`
2. conversation summary
3. recent messages

来源：[从 800 行到 1000 行：我的 Agent 实现了分层记忆](https://developer.cloud.tencent.com/article/2625803)

这不是终局方案，但它说明一件事：
在复杂记忆系统之前，先做“三层上下文拼装”就能显著改善效果。

对 PersonaOS 的启发是：

- 第一阶段不要一上来就追求最复杂的图谱记忆
- 可以先建立“静态长期上下文 + 增量摘要 + 窗口消息”的可靠基座
- 然后再逐步把原子事实、画像、技能、图谱加进去

### 3.3 Hermes：内置轻量记忆 + 可插拔外部记忆

Hermes Agent 官方站点和 memory providers 文档说明得很清楚：

- Hermes 自带内置记忆
- 外部 memory provider 是增量能力，不替代内置记忆
- provider 机制会做几件事：
  - 把 provider context 注入 system prompt
  - 在每轮前预取相关记忆
  - 在每轮后同步对话
  - 会话结束时抽取记忆
  - 将内置记忆写操作镜像到外部 provider

来源：

- [Hermes Agent 官网](https://hermes-agent.ai/)
- [Hermes Memory Providers 文档](https://github.com/NousResearch/hermes-agent/blob/main/website/docs/user-guide/features/memory-providers.md)

这个设计对 PersonaOS 的价值非常高，因为它告诉我们：

1. 内置轻量记忆和外部长期记忆不冲突
2. 记忆系统不一定要绑死某一家后端
3. “预取 + 注入 + 回写 + 会话结束抽取”是一条合理的闭环

我的工程推断是：PersonaOS 应该借鉴 Hermes 的这个模式，把记忆系统做成内部标准接口，底下可以接：

- 本地 PostgreSQL + pgvector
- Redis + PostgreSQL 组合
- 外部记忆服务
- 后续如果需要，也可以接 Graphiti / Mem0 / 腾讯 Agent Memory 风格的后端

### 3.4 LangGraph / LangChain：线程态与长期态要分开

LangGraph 官方把 memory 分成两类：

- short-term memory：thread-scoped memory，作为 agent state 的一部分
- long-term memory：跨 session 的 store

来源：

- [LangGraph Memory 概念文档](https://docs.langchain.com/oss/javascript/concepts/memory)
- [LangGraph Add Memory 文档](https://docs.langchain.com/oss/python/langgraph/add-memory)
- [LangChain Long-term memory 文档](https://docs.langchain.com/oss/python/langchain/long-term-memory)

它的核心思想非常值得直接吸收：

- 线程态记忆应该和运行状态一起持久化
- 长期记忆应该按 namespace / key 组织
- 运行态与知识态不要混在一个表或一个 blob 里

PersonaOS 现在已经有：

- `task_snapshot`
- `task_state_transition`
- `task_run`
- `task_event`

这其实已经具备“线程态 / 任务态”的雏形了。
下一步不是推翻重来，而是把长期记忆接到这套运行态旁边。

### 3.5 AutoGen：Memory 必须是协议，不是库绑定

AutoGen 的官方 Memory 文档非常工程化。它不先规定你必须用哪种后端，而是先定义一个 `Memory` protocol，核心方法包括：

- `add`
- `query`
- `update_context`
- `clear`
- `close`

并给出了 ChromaDB、Redis、Mem0 等实现示例。
来源：[AutoGen Memory and RAG](https://microsoft.github.io/autogen/stable/user-guide/agentchat-user-guide/memory.html)

这个思想对 PersonaOS 很关键，因为你当前项目已经有明显的“未来会适配多平台、多工具、多后端”的趋势。
如果记忆系统直接写死在某个向量库 SDK 上，后面会非常难演进。

我建议 PersonaOS 明确建立自己的 `MemoryStore` / `MemoryRetriever` / `MemoryWriter` 这类内部接口，而不是把 Mem0、pgvector、Graphiti 的调用直接散在业务代码里。

### 3.6 Semantic Kernel：thread 记忆与 user 记忆并存

Semantic Kernel 的 agent memory 文档里有个很实用的点：

- 每条消息进入 thread 时可抽取记忆
- 调用 agent 时按当前请求查询记忆
- 可以配置 `UserId` 做长期用户记忆
- 也可以配置 `ThreadId` 做短期线程记忆

来源：[Adding memory to Semantic Kernel Agents](https://learn.microsoft.com/en-us/semantic-kernel/frameworks/agent/agent-memory)

这和 Mem0 的 `user_id + run_id` 思想很接近。
PersonaOS 很适合借鉴这个分离：

- `ownerId + externalUserId` 决定长期用户记忆归属
- `taskId / threadId / draftId / channelSessionId` 决定短期任务记忆归属

### 3.7 CrewAI：统一 Memory API，但内部仍有多维打分

CrewAI 当前官方文档强调它提供一个统一 `Memory` 类，替代过去分散的 short-term / long-term / entity / external memory 类型。
但它内部仍然会做：

- scope 推断
- importance 推断
- semantic + recency + importance 复合打分
- atomic memory extraction

来源：[CrewAI Memory 文档](https://docs.crewai.com/en/concepts/memory)

这个设计说明：

- 对业务调用方来说，接口可以统一
- 但内部实现不能真的简化成“只有一种记忆”

PersonaOS 也应该这么做：
对上层业务隐藏复杂性，对底层实现保留层次。

### 3.8 Mem0：按 Conversation / Session / User / Org 分层

Mem0 官方的 `Memory Types` 文档把记忆层分得很清楚：

- conversation memory
- session memory
- user memory
- organizational memory

并明确说明：

- conversation 是当前轮次内
- session 是任务级 / 当前通道级
- user 是跨会话持久化
- org 是共享知识层

来源：[Mem0 Memory Types](https://docs.mem0.ai/core-concepts/memory-types)

这和 PersonaOS 非常贴合，因为你未来至少会有：

- 主人记忆
- 联系人记忆
- 群组 / 工作区共享记忆
- 项目 / agent 专有记忆

Mem0 还强调“不要 over-fetching”，即不要把不该召回的层混着取回来。
这对 PersonaOS 也非常重要，尤其涉及多用户与隐私隔离。

### 3.9 Letta：memory block 是上下文原语，不只是存储

Letta 的 memory blocks 文档有一个很强的观点：
memory block 不是单纯数据仓库，而是一种“始终可见、可共享、可被 agent 自主维护”的上下文原语。

关键特性：

- agent-managed
- shareable
- always visible
- 可作为 scratchpad、policy block、state block、共享 block

来源：[Letta Memory Blocks](https://docs.letta.com/guides/core-concepts/memory/memory-blocks)

我认为 PersonaOS 非常值得借鉴这个思想，用 block 的方式表达高价值上下文，例如：

- `persona_block`
- `owner_policies_block`
- `current_task_block`
- `contact_profile_block`
- `channel_constraints_block`

这些 block 不必每次检索，可以直接注入关键任务的 system context。

### 3.10 LlamaIndex：waterfall memory + memory blocks

LlamaIndex 的 memory 模块明确提出 memory 会“waterfall into memory blocks”：

- 有 FIFO 消息队列
- 有 token limit / flush size
- 超限后把旧消息交给 memory blocks 处理
- 取回时把 memory blocks 注入 system message 或 latest user message

来源：[LlamaIndex Memory API](https://developers.llamaindex.ai/python/framework-api-reference/memory/memory/)

这对 PersonaOS 的启发是：

- 旧消息不应该简单删除
- 而应该在 token 压力触发时“下沉”到摘要 / 原子事实 / 画像层
- 记忆写入应由“压力阈值 + 事件触发”共同驱动

### 3.11 Graphiti / Zep：时间维度不能缺位

Graphiti 的核心价值不是“又一个知识图谱”，而是“temporal context graph”：

- 事实有有效时间窗
- 关系会变化
- 旧事实不能直接覆盖
- 原始 episode 作为 provenance 保留

来源：

- [Graphiti GitHub README](https://github.com/getzep/graphiti)
- [Zep Graphiti Overview](https://help.getzep.com/graphiti/getting-started/overview)

PersonaOS 如果后面只存“最新偏好”，会遇到两个问题：

1. 用户偏好会变
2. 某些历史任务恢复时需要知道“当时”的状态，而不是“现在”的状态

所以 PersonaOS 的长期记忆一定要保留：

- 事实创建时间
- 最近验证时间
- 失效或被替代时间
- 来源证据

这不一定第一期就上图数据库，但数据模型必须为时间性预留位置。

---

## 4. PersonaOS 记忆系统的设计目标

我建议把目标分成 6 条：

### 4.1 准确召回

记忆系统要解决“该记得的能记得”，而不是“什么都存了但取不出来”。

### 4.2 可追溯

高层画像、摘要、结论必须能下钻回来源证据。
这一点直接吸收腾讯分层记忆的思想。

### 4.3 多平台统一用户建模

同一个用户可能在微信、Telegram、飞书上与 PersonaOS 交互。
系统需要在身份映射后把这些交互汇聚成统一人物记忆。

### 4.4 成本可控

长程任务、群聊、多平台、多 Agent 都会放大 token 成本。
记忆系统必须承担一部分上下文压缩职责。

### 4.5 治理与隔离

不同用户、不同 owner、不同 workspace、不同群组之间必须隔离。
记忆不能因为向量召回把别人的数据拿出来。

### 4.6 可迭代

第一期不要直接把系统做成重型知识图谱平台。
应该允许从“摘要 + 原子事实 + 画像”逐步演进到图谱与技能沉淀。

---

## 5. PersonaOS 目标架构：六层记忆模型

我建议 PersonaOS 不要只做腾讯的 L0-L3，也不要只做三层摘要，而是采用一个更适合你当前项目演进路径的六层模型。

## 5.1 M0 原始证据层（Evidence Layer）

存什么：

- 原始对话消息
- 原始任务输入
- 原始草稿内容
- 工具调用结果
- 网关响应
- 任务事件 payload

来源：

- `chat_message`
- `task_event`
- `task_run`
- 文件归档

作用：

- 追证
- 审计
- 离线重建更高层记忆

这层不直接注入 LLM。

## 5.2 M1 工作记忆层（Working / Session Layer）

存什么：

- 当前线程 recent window
- 当前 task 的关键中间状态
- 当前审批 / 当前群聊 / 当前会话的短期上下文
- 最近工具结果摘要

作用：

- 保障当前任务连续性
- 任务暂停后可恢复
- 当前轮前注入

这层生命周期一般是：

- turn 内
- task 内
- session 内

对应主键建议：

- `task_id`
- `thread_id`
- `channel_session_id`
- `draft_id`

## 5.3 M2 原子事实层（Atomic Fact Layer）

存什么：

- “用户喜欢简短回复”
- “联系人 A 是老板”
- “飞书群 B 是项目群”
- “该用户不允许自动转账”

要求：

- 每条事实尽量原子化
- 每条事实都挂来源证据
- 每条事实有置信度、时间信息、冲突状态

这一层是长期记忆真正的基本单位。

## 5.4 M3 场景片段层（Scenario / Episode Layer）

存什么：

- 某次调试会话总结
- 某次审批任务总结
- 某次与某联系人的关系更新
- 某个项目阶段的工作上下文块

这层的作用是：

- 把 M2 的离散事实组织成“可理解的片段”
- 用于更高质量召回
- 便于多事实成组注入

它对应腾讯方案里的 `Scenario`，也类似 Graphiti 的 episode / context chunk，只是 PersonaOS 第一版不一定非要做图。

## 5.5 M4 用户画像层（Persona / Profile Layer）

存什么：

- 表达偏好
- 关系画像
- 风险偏好
- 工作习惯
- 沟通边界
- 常见任务模式

这层应该尽量小、稳定、可人工审阅。

不要把它做成黑盒长摘要，而是做成结构化 profile，例如：

```json
{
  "tone_preferences": ["简短", "直接", "避免空话"],
  "communication_constraints": ["涉及转账必须确认", "夜间少打扰"],
  "relationship_tags": ["重要联系人", "项目协作方"],
  "channel_preferences": {
    "WECHAT": "日常沟通",
    "FEISHU": "工作协作"
  }
}
```

## 5.6 M5 技能 / SOP 层（Skill Layer）

这是比腾讯 Roadmap 再往前一步的 PersonaOS 专有层。

存什么：

- 某类任务的稳定处理步骤
- 某类风险审批的标准流程
- 某类联系人回复的惯用模板与约束
- 失败后重试与补偿经验

这层不是“记住用户说过什么”，而是“记住系统以后该怎么做”。

它会和 agent 的 procedural memory、tool policy、workflow template 融合。

---

## 6. PersonaOS 的写入链路设计

记忆系统最容易失败的地方，不是存储，而是“什么时候写、写什么、写到哪一层”。

我建议 PersonaOS 的写入链路按事件驱动：

### 6.1 turn 级写入

触发点：

- 收到用户消息
- 生成 agent 回复
- 完成一次工具调用

动作：

- 原始消息进入 M0
- 当前轮消息进入 M1
- 若命中显著偏好 / 事实变更，则候选写入 M2

### 6.2 task 级写入

触发点：

- task 进入 `SUSPENDED`
- task `DONE`
- task `FAILED`
- task `ARCHIVED`

动作：

- 汇总该 task 的关键事实
- 生成任务 episode
- 更新对应联系人 / 项目 / owner 的 M3
- 必要时刷新 M4 用户画像
- 若某类步骤反复出现且成功率高，进入 M5 候选池

### 6.3 session 级写入

触发点：

- 会话窗口达到阈值
- 长时间无交互后 session 关闭
- channel session 切换

动作：

- recent window 增量摘要
- 过期工作记忆下沉到 M3 / M2

### 6.4 人工操作级写入

触发点：

- 主人审批通过 / 拒绝 / 修改草稿
- 主人明确纠正 persona 行为

动作：

- 作为高质量监督样本进入 M2 / M3
- 更新 M4 中的偏好或边界
- 若反复出现，沉淀到 M5

---

## 7. PersonaOS 的召回链路设计

我建议采用“分层候选 + 多路打分 + 限额注入”。

### 7.1 召回顺序

#### 第 0 步：直接上下文

优先加载：

- 当前消息
- 当前 task 快照
- 当前 recent window
- 当前 draft / run / event 的必要摘要

#### 第 1 步：固定注入 block

优先注入高价值 block：

- `persona_block`
- `owner_policy_block`
- `channel_constraint_block`

#### 第 2 步：检索长期记忆

按照以下顺序查：

1. 精确过滤
   - owner
   - user
   - channel
   - conversation / contact / group
   - task type
2. 向量召回
3. 关键词召回
4. 元数据与时间窗过滤
5. 重排序

### 7.2 多路打分

建议最终分数由这些维度组成：

- semantic similarity
- keyword exactness
- recency
- importance
- source reliability
- relationship proximity
- channel relevance
- contradiction penalty

这部分可以借鉴 CrewAI 的 composite scoring，以及腾讯“双路召回”的思路。

### 7.3 注入预算

不要把召回结果原样塞进 prompt。

建议每次注入预算拆成：

- 固定 block：10% - 20%
- 当前线程/任务上下文：40% - 60%
- 长期记忆召回：20% - 30%
- 预留给模型输出与工具调用：剩余部分

---

## 8. 数据模型设计建议

## 8.1 新增核心表

我建议新增以下表，而不是把记忆继续混进现有 task 表里。

### `memory_item`

原子记忆表。

建议字段：

- `id`
- `owner_id`
- `subject_type` (`USER` / `CONTACT` / `GROUP` / `PROJECT` / `AGENT`)
- `subject_id`
- `memory_type` (`WORKING` / `FACT` / `SCENARIO` / `PROFILE` / `SKILL`)
- `scope_type` (`TURN` / `SESSION` / `TASK` / `USER` / `ORG`)
- `scope_id`
- `content`
- `summary`
- `attributes_json`
- `importance_score`
- `confidence_score`
- `source_count`
- `status` (`ACTIVE` / `SUPERSEDED` / `DELETED` / `CONFLICTED`)
- `valid_from`
- `valid_to`
- `created_at`
- `updated_at`

### `memory_evidence`

记忆与证据映射表。

字段：

- `memory_id`
- `evidence_type` (`CHAT_MESSAGE` / `TASK_EVENT` / `TASK_RUN` / `FILE_REF`)
- `evidence_id`
- `evidence_excerpt`
- `created_at`

### `memory_relation`

记忆之间的关系表。

字段：

- `from_memory_id`
- `relation_type`
- `to_memory_id`
- `weight`
- `created_at`

### `memory_profile`

高层画像表，可按 subject 聚合维护。

字段：

- `owner_id`
- `subject_type`
- `subject_id`
- `profile_json`
- `source_memory_ids_json`
- `version`
- `updated_at`

### `memory_recall_log`

召回审计表。

字段：

- `id`
- `task_id`
- `thread_id`
- `query_text`
- `candidate_count`
- `selected_memory_ids_json`
- `final_prompt_tokens`
- `recall_strategy`
- `created_at`

## 8.2 向量存储策略

第一期建议不要引入独立向量数据库集群，先采用：

- PostgreSQL + pgvector

理由：

1. 你当前项目已经在用 PostgreSQL
2. 任务状态和记忆元数据天然要和业务表 join
3. 先把系统做对，再追求大规模向量侧扩展

后续如果规模上来，再演进到：

- PostgreSQL 存结构与关系
- 向量库存 embedding
- 文件系统存原始大对象

这也和腾讯“异构存储”的方向一致。

---

## 9. 与现有 PersonaOS 代码的映射关系

## 9.1 你已经有的基础

你当前项目已经有几块非常适合接记忆系统的基础：

- `chat_message`：原始消息证据
- `task_snapshot`：当前任务态
- `task_state_transition`：状态历史
- `task_run`：单次执行尝试
- `task_event`：结构化事实事件
- `DraftService`：高质量人工反馈入口
- `OwnerIdentityService`：多平台 identity 映射起点
- `MessageChannel`：多平台通道抽象

换句话说，你现在并不是“从零做记忆系统”，而是已经把记忆系统最重要的“证据层”和“运行时事件层”搭起来了。

## 9.2 应该怎么接入

### 第一期

先做：

- M1 工作记忆
- M2 原子事实
- M4 用户画像简版

不要第一期就做：

- 完整图谱关系推理
- 自动技能生成
- 跨 agent 全局共享记忆市场

### 第二期

补：

- M3 场景片段
- 记忆冲突合并
- 召回日志与评测
- 控制台记忆观测面板

### 第三期

再做：

- M5 Skill / SOP
- temporal relation
- graph retrieval
- 跨 agent / 跨平台共享策略

---

## 10. 多平台场景下的记忆归属设计

你明确说了不止要支持微信，还要适配 Telegram、飞书等平台。
这会把“同一个人是谁”变成记忆系统的核心问题。

## 10.1 不能用 channel user id 直接当长期主键

原因很简单：

- 微信联系人 ID 不是 Telegram user id
- 飞书 open_id 也不是微信 external id
- 同一个现实用户在不同平台有不同标识

所以需要分两层：

### 外部身份层

- `platform = WECHAT`
- `external_id = wx_xxx`

### 统一主体层

- `subject_type = CONTACT`
- `subject_id = contact_123`

记忆应主要挂在统一主体层。
平台身份只作为映射和过滤条件。

## 10.2 主人记忆与联系人记忆要分开

至少分三种主体：

- `OWNER`
- `CONTACT`
- `GROUP / WORKSPACE`

因为：

- 主人的表达偏好
- 联系人的画像与边界
- 群组 / 工作空间的共享规则

不是一回事。

---

## 11. 记忆提炼策略

如果没有好的提炼策略，记忆系统会迅速充满噪声。

## 11.1 适合直接进入原子事实层的内容

- 明确偏好
- 明确身份关系
- 明确约束
- 明确事实更新
- 明确审批决策

例子：

- “以后回复我都简短一点”
- “这个人是甲方负责人”
- “涉及付款一定先问我”
- “这次改成飞书联系”

## 11.2 不适合直接写长期记忆的内容

- 一次性寒暄
- 情绪性抱怨但无长期意义
- 未确认的猜测
- 大段工具输出原文
- 单轮临时推理草稿

这些应该停留在：

- M0
- M1
- 或者最多进 M3 episode

## 11.3 冲突处理

当新记忆与旧记忆冲突时，不要覆盖写死。

建议：

1. 标记旧记忆为 `SUPERSEDED`
2. 新记忆写入新版本
3. 在关系表里记录 `supersedes`
4. 画像重建时优先使用新事实

这部分直接借鉴 Graphiti 的时间与版本思想。

---

## 12. 短期记忆压缩设计

这里直接吸收腾讯短期符号化记忆和 LlamaIndex waterfall 的思想。

## 12.1 当前 PersonaOS 可落地版本

第一期可以不用 Mermaid 任务画布，先做：

- recent window
- incremental summary
- task event digest

即：

1. 最近 N 轮原始消息直接保留
2. 旧消息增量摘要
3. 工具调用与 task event 提炼成结构化摘要块

## 12.2 第二期升级

再引入：

- 任务步骤图
- 下钻引用
- 大对象外部卸载

即：

- 大工具输出写文件
- 上下文只保留摘要和引用 ID
- 需要时再按 ID 读取原文

这一步非常适合你后面做：

- 多工具 agent
- 网页抓取
- 代码工程任务
- 复杂审批与工作流

---

## 13. 召回失败与质量评估

记忆系统不做评估，基本等于不可维护。

## 13.1 至少要记录什么

- 用户问题
- 召回了哪些记忆
- 哪些记忆进入了 prompt
- 最终输出是否使用了召回记忆
- 用户是否纠正
- 本轮 token 消耗

## 13.2 建议评测维度

- factual recall
- preference recall
- personalization accuracy
- contradiction rate
- over-retrieval rate
- token overhead
- latency

## 13.3 PersonaOS 可直接做的在线信号

- 主人是否修改草稿
- 主人是否拒绝回复
- 主人是否重复同一偏好
- 任务是否因为信息遗漏失败

这些都能反向评估记忆系统是否起作用。

---

## 14. 安全与治理设计

## 14.1 需要默认遵守的规则

- 不把未经治理的敏感信息直接写入长期记忆
- 不跨 owner 召回
- 不跨联系人错误合并
- 高风险事实必须带证据
- 支持逻辑删除与硬删除

## 14.2 敏感信息处理

建议把以下内容特殊处理：

- 银行卡号
- 身份证号
- 精确住址
- access token / 密钥
- 未授权的第三方隐私信息

策略：

- 默认不入长期记忆
- 或仅存 hash / masked value
- 或进入加密区并显式标记敏感级别

## 14.3 可解释性

后续控制台一定要能回答：

- 为什么这条回复提到了这个偏好
- 这条偏好来自哪次对话
- 这条画像上次什么时候更新

否则记忆系统一旦出错，几乎不可调。

---

## 15. PersonaOS 的实施路线

## 第一阶段：最小可用记忆（建议本周开始）

目标：

- 让系统先具备跨会话记住用户偏好的能力
- 不引入过重依赖

交付：

1. `memory_item` / `memory_evidence` 基础表
2. 原子事实提炼器
3. 用户画像聚合器简版
4. 最近窗口 + 增量摘要拼装器
5. 在 `MessageHandler` / `DraftService` / `TaskWorker` 接入读写链路

## 第二阶段：可观测与可调试记忆

目标：

- 让你看见系统到底记住了什么

交付：

1. 记忆控制台接口
2. 记忆召回日志
3. 证据下钻
4. 记忆失效 / supersede 机制

## 第三阶段：场景记忆与任务卸载

目标：

- 降 token
- 提升长任务连续性

交付：

1. 任务摘要块
2. 大对象卸载
3. 引用式恢复
4. 任务图谱或任务画布

## 第四阶段：技能沉淀与图谱增强

目标：

- 从“记住信息”升级到“记住做法”

交付：

1. Skill 候选生成
2. 常见流程 SOP 化
3. temporal relation
4. Graphiti 风格关系增强或自研轻量图层

---

## 16. 我对 PersonaOS 的最终建议

如果只给一个结论，我的建议是：

**不要把 PersonaOS 的记忆系统做成“一个向量库 + 一个 summarize prompt”。**

更合理的路线是：

1. 先用三层上下文把短期连续性做好
   也就是静态长期上下文 + 增量摘要 + recent window

2. 再把长期记忆拆成原子事实、场景片段、用户画像
   直接吸收腾讯分层记忆和 Mem0 分层思想

3. 运行态与记忆态分开建模
   吸收 LangGraph 的 thread state / long-term store 思想

4. 用协议隔离后端实现
   吸收 AutoGen 的 Memory protocol 思想

5. 所有高层记忆都必须能追溯到底层证据
   直接吸收 TencentDB Agent Memory 的核心设计

6. 为时间性和冲突预留结构
   借鉴 Graphiti 的 temporal context graph 思想

这样做出来的 PersonaOS 记忆系统，才不会只是“聊天机器人多存了点历史”，而会真正成为：

- 多平台统一人格中枢
- 多任务连续执行的上下文中枢
- 多 Agent 协作的经验中枢
- 后续 SOP / Skill / Workflow 自动沉淀的知识中枢

---

## 17. 参考资料

### 腾讯 / 腾讯云

1. 腾讯云 Agent Memory 产品页
   https://cloud.tencent.com/product/agm

2. TencentDB Agent Memory 开源 README
   https://github.com/TencentCloud/TencentDB-Agent-Memory/blob/main/README_CN.md

3. 腾讯开发者社区分层记忆实战文章
   https://developer.cloud.tencent.com/article/2625803

### Hermes

4. Hermes Agent 官网
   https://hermes-agent.ai/

5. Hermes Memory Providers 文档
   https://github.com/NousResearch/hermes-agent/blob/main/website/docs/user-guide/features/memory-providers.md

### LangChain / LangGraph

6. LangGraph Memory 概念
   https://docs.langchain.com/oss/javascript/concepts/memory

7. LangGraph Add Memory
   https://docs.langchain.com/oss/python/langgraph/add-memory

8. LangChain Long-term Memory
   https://docs.langchain.com/oss/python/langchain/long-term-memory

### Microsoft / AutoGen / Semantic Kernel

9. AutoGen Memory and RAG
   https://microsoft.github.io/autogen/stable/user-guide/agentchat-user-guide/memory.html

10. Semantic Kernel Agent Memory
    https://learn.microsoft.com/en-us/semantic-kernel/frameworks/agent/agent-memory

### CrewAI / Mem0 / Letta / LlamaIndex / Graphiti

11. CrewAI Memory
    https://docs.crewai.com/en/concepts/memory

12. Mem0 Memory Types
    https://docs.mem0.ai/core-concepts/memory-types

13. Mem0 OSS Overview
    https://docs.mem0.ai/open-source/overview

14. Letta Memory Blocks
    https://docs.letta.com/guides/core-concepts/memory/memory-blocks

15. LlamaIndex Memory API
    https://developers.llamaindex.ai/python/framework-api-reference/memory/memory/

16. Graphiti GitHub README
    https://github.com/getzep/graphiti

17. Zep Graphiti Overview
    https://help.getzep.com/graphiti/getting-started/overview
