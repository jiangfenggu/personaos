> 历史资料：2026-10-25 整理前快照。当前事实见 [整体设计](../../system-design.md) 与 [项目进度](../../project-status.md)。正文保留原时点判断，相对链接已调整。

# 记忆进化引擎设计方案

> 日期：2026-07-08
> 范围：把系统说明模块 8 的"进化引擎每晚自动运行"从当前的最小版本补齐到设计承诺。
> 状态：已实现（2026-07-08）。四个子引擎、访问追踪、假设规则候选、进化审计、治理接口均已落地，全量测试 252 通过。默认关闭，需显式开启。

## 1. 为什么做这件事

`系统说明.txt` 模块 8 对进化引擎有四条承诺：

1. 情节记忆：进化引擎自动**合并相似事件**。
2. 情节记忆：**遗忘低访问低关联**的记忆（软删除保留 30 天可恢复）。
3. 语义记忆：主动发现频繁行为模式，**自动生成假设规则等待确认**。
4. 程序记忆：自动从行为数据提炼候选规则推送主人确认，确认后入库。

`personaos-gap-analysis-2026-06-14.md` 把"进化引擎名不副实"列为硬伤 5。但复核代码后，结论要修正：

**进化引擎不是零实现，而是最保守的第一版。** `MemoryEvolutionService` 已经存在，实现了：

- `mergeDuplicates()`：合并内容**完全相同**的活跃事实，保留置信度最高一条，其余标 `SUPERSEDED`。
- `forgetStale()`：把 `importanceScore < 0.3 且创建超过 30 天`的活跃记忆标 `EXPIRED`。
- `MemoryEvolutionJob`：默认 04:00 的夜间入口，默认关闭。

差距在于"保守"二字，逐条对照：

| 承诺 | 现状 | 差距 |
|---|---|---|
| 合并**相似**事件 | 只合并内容完全相同 | 🔴 "相似"没做，只做了"相同" |
| 遗忘**低访问低关联** | 只看 `低重要性 + 旧` | 🟡 没有访问频率、没有关联度 |
| 软删除保留 30 天可恢复 | `SUPERSEDED`/`EXPIRED` 软删除已做 | 🟢 已具备，缺物理清理 |
| 频繁模式 → **假设规则待确认** | 完全没有 | 🔴 零实现 |

本方案补齐后三条差距，保留第一版所有正确的克制决策。

## 2. 设计原则

继承现有 `MemoryEvolutionService` 已经做对的四条，新增一条：

1. **确定性优先、LLM 可选**。默认零 LLM，夜间任务不烧钱、不因模型抖动误删。
2. **软删除、可恢复、可审计**。任何合并/遗忘都不物理删数据。
3. **默认关闭，保守启用**。数据量小时误合并/误删代价高于收益，每个子引擎独立开关。
4. **失败隔离**。一个子步骤抛异常不中断整轮进化（对齐 `DailyReviewService` 的来源隔离风格）。
5. **（新增）每个进化判断都留证据**。当前合并/遗忘直接改状态，事后无法回答"为什么这条被遗忘了"。新设计把进化决策写入审计表。

不做的事（明确排除）：

- 不引入 LangGraph4j（已有 ADR 决策）。
- 不让假设规则自动生效——必须走主人确认。
- 不依赖真实向量环境——本机默认 placeholder embedding 也要能跑。
- 不跨 subject 合并记忆（设计文档 980 行明确"不跨联系人错误合并"）。

## 3. 总体结构

进化引擎拆成四个独立、可单独开关的子步骤，由 `evolve()` 顺序编排：

```
MemoryEvolutionService.evolve()
 ├─ 1. mergeDuplicates()   [已有] 精确去重——保留不动
 ├─ 2. mergeSimilar()      [新增] 相似合并（文本降级为默认，向量可选）
 ├─ 3. forgetStale()       [改造] 遗忘：引入访问频率 + 关联度衰减模型
 └─ 4. proposeRules()      [新增] 频繁模式 → 假设规则候选（写入待确认，不自动生效）
```

每个子步骤 try/catch 包裹，单步失败只记日志并把该步计数记为 0，不影响后续步骤。

`EvolutionResult` 从 `(merged, forgotten)` 扩展为 `(exactMerged, similarMerged, forgotten, proposedRules)`。

## 4. 子引擎 1：精确去重（保留不动）

现有 `mergeDuplicates()` 逻辑正确，本轮不改，只做一处修正见 §5.3（证据改挂）。

## 5. 子引擎 2：相似合并 `mergeSimilar`

### 5.1 触发条件

在同一 `(ownerId, subjectType, subjectId, memoryType)` 分组内，两条 ACTIVE 记忆相似度 ≥ 阈值（默认 0.90）时合并。分组保证绝不跨主体、跨记忆类型合并。

### 5.2 相似度计算：文本降级为默认，向量可选

新增 `MemorySimilarityCalculator`，独立类便于测试。两级策略：

- **默认（文本）**：规范化后计算字符级相似度。规范化 = 去空格、转小写、去标点。相似度用 bi-gram Jaccard 系数（对中文短句稳定，无需分词依赖）。这是本机默认路径，placeholder embedding 环境下正常工作。
- **可选（向量）**：当 `personaos.memory.evolution.similarity.use-vector=true` 且 `EmbeddingService.active().name()` 不是 `placeholder` 时，改用余弦相似度。检测到 placeholder 时自动回落到文本策略并记一条 info 日志，避免"配了向量但其实是占位"导致误判。

```java
double similarity(MemoryItem a, MemoryItem b) {
    if (useVector && embeddingActiveAndReal()) {
        return cosine(embed(a.content), embed(b.content));
    }
    return biGramJaccard(normalize(a.content), normalize(b.content));
}
```

### 5.3 合并动作

与精确合并一致，外加一处修正：

1. 组内保留 `confidenceScore` 最高（并列时 `sourceCount` 高、`id` 小）的一条。
2. 其余标 `SUPERSEDED`、写 `validTo`、`updatedAt`。
3. 抬升保留条的 `sourceCount`（累加被合并条的证据计数）。
4. **修正**：把被合并条的 `memory_evidence` 记录改挂到保留条（`UPDATE memory_evidence SET memory_id=keep WHERE memory_id IN (superseded)`）。现有精确合并漏了这步——证据会随 SUPERSEDED 条被召回过滤掉，导致保留条的证据链不完整。本轮顺带修掉。
5. 写一条 `memory_evolution_log`（action=MERGE_SIMILAR，记录 keep/superseded id、相似度、策略）。

### 5.4 性能边界

沿用现有 `MAX_SCAN=2000` 的单轮扫描上限。相似合并是组内两两比较，最坏 O(组内数²)。因分组已按主体切分，单组通常很小；再加每组比较条数上限（默认 200），避免异常大组拖垮夜间任务。

## 6. 子引擎 3：遗忘改造 `forgetStale`

### 6.1 现状问题

现在公式 `importance < 0.3 && age > 30d` 太粗，完全没有"访问"和"关联"两个维度，不符合"遗忘低访问低关联"的承诺。一条被频繁召回、很有用但重要性打分偏低的记忆，会被误删。

### 6.2 综合保留分模型

```
retentionScore = w_imp  * importanceScore
               + w_conf * confidenceScore
               + w_acc  * recencyFactor(lastAccessedAt)   // 最近被召回 → 分高
               + w_rel  * relevanceFactor(sourceCount)    // 证据多 → 分高

遗忘条件：status=ACTIVE 且 age > minAgeDays 且 retentionScore < forgetThreshold
```

- `recencyFactor`：基于 `lastAccessedAt` 的时间衰减。最近 7 天内被召回 = 1.0，随时间指数衰减，从未被召回（null）= 0。
- `relevanceFactor`：`min(1.0, sourceCount / N)`，证据越多关联越强。
- 权重默认：`w_imp=0.35, w_conf=0.20, w_acc=0.30, w_rel=0.15`，可配置。
- `forgetThreshold` 默认 0.35，`minAgeDays` 默认 30。

被遗忘的记忆写 `memory_evolution_log`（action=FORGET，记录当时的 retentionScore 和四个分量），保证事后可解释。

### 6.3 访问追踪：新增 last_accessed_at + access_count

这是"遗忘低访问记忆"的数据前提。方案：给 `memory_item` 加两列，召回时更新。

- 加列：`last_accessed_at TIMESTAMP`、`access_count INT DEFAULT 0`。
- 更新点：`LongTermMemoryService.recallBlocksForMessage()` 已经拿到 `recallContext.memoryIds()` 并写 `memory_recall_log`。在同一处对命中的 memoryIds 批量执行 `UPDATE memory_item SET access_count=access_count+1, last_accessed_at=now() WHERE id IN (...)`。
- 该 UPDATE 失败不能影响召回主流程（try/catch 包裹，仅记日志）——召回是读路径，追踪失败最多让某条记忆的衰减分偏低，不能拖垮回复。

为什么不反查 `memory_recall_log`：召回日志会被清理、且每晚全表扫描慢。冗余两列写入代价极小（召回本就低频），换来遗忘判断快且稳定。

## 7. 子引擎 4：假设规则生成 `proposeRules`

系统说明"自我强化学习闭环"的核心，当前零实现。

### 7.1 输入

扫描两类高稳定度信号：

- `memory_item` 中 `confidenceScore ≥ 0.9 且 sourceCount ≥ N`（反复出现的稳定事实/偏好/约束）。
- `procedural_memory` 中 `success=true 且 confidenceScore ≥ 0.8`（高成功率执行路径）。

### 7.2 输出：新表 hypothesis_rule，状态 PENDING_REVIEW

候选规则写入新表，**绝不自动生效**。示例：

- 某联系人消息反复出现"要求简短回复"的事实 → 候选 `IF subject=该联系人 THEN 回复风格=简短`。
- 某类任务反复走同一成功路径 → 候选 `IF taskType=X THEN 建议路径=Y`。

去重：生成前先查已有硬规则（`cognition.rules`）和已存在的同 condition 候选，命中则跳过，避免生成"付款必须审批"这类已是硬规则的噪声。

### 7.3 边界

呼应系统说明"任何变更推送你确认，支持一键回滚"：

- 候选只入 `hypothesis_rule` 表，走主人确认才能提升为正式规则/画像。
- **默认只生成、不主动推送**（避免每晚打扰），主人在控制台批量查看确认。
- 确认接口复用 `MemoryGovernanceController` 的 `AdminHttpGuard` 守卫模式，新增端点见 §9。
- 确认动作本身也留痕（谁在何时确认/拒绝哪条候选）。

本轮 `proposeRules` 只做"生成候选并入库"，确认后如何注入认知规则引擎（easy-rules）是下一轮的事，本轮不实现自动生效链路，避免一次改动面过大。

## 8. 数据库改动：V15__add_memory_evolution.sql

```sql
-- 1. 访问追踪
ALTER TABLE memory_item ADD COLUMN IF NOT EXISTS last_accessed_at TIMESTAMP;
ALTER TABLE memory_item ADD COLUMN IF NOT EXISTS access_count INTEGER NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS idx_memory_item_last_accessed ON memory_item (last_accessed_at);

-- 2. 假设规则候选
CREATE TABLE IF NOT EXISTS hypothesis_rule (
    id                  BIGSERIAL PRIMARY KEY,
    owner_id            VARCHAR(64)  NOT NULL,
    rule_type           VARCHAR(32)  NOT NULL,   -- FACT_PATTERN / PROCEDURAL_PATH
    condition_json      JSONB        NOT NULL,
    action_json         JSONB        NOT NULL,
    evidence_memory_ids TEXT,
    confidence          DOUBLE PRECISION DEFAULT 0.5,
    status              VARCHAR(16)  NOT NULL DEFAULT 'PENDING_REVIEW', -- PENDING_REVIEW/APPROVED/REJECTED
    reviewed_at         TIMESTAMP,
    created_at          TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_hypothesis_rule_owner_status ON hypothesis_rule (owner_id, status);

-- 3. 进化决策审计
CREATE TABLE IF NOT EXISTS memory_evolution_log (
    id           BIGSERIAL PRIMARY KEY,
    action       VARCHAR(32)  NOT NULL,   -- MERGE_EXACT/MERGE_SIMILAR/FORGET/PROPOSE_RULE
    memory_id    BIGINT,                  -- 主记忆（保留条 / 被遗忘条）
    detail_json  JSONB,                   -- 相似度、retentionScore 分量、被合并 id 列表等
    created_at   TIMESTAMP    NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_memory_evolution_log_action ON memory_evolution_log (action);
CREATE INDEX IF NOT EXISTS idx_memory_evolution_log_memory ON memory_evolution_log (memory_id);
```

迁移只加列、加表，不回改历史迁移，不改已有列，Flyway checksum 安全。

## 9. Java 改动清单

新增：

- `memory.longterm.service.MemorySimilarityCalculator` — 向量优先/文本降级的相似度计算。
- `memory.longterm.model.HypothesisRule` + `mapper.HypothesisRuleMapper`。
- `memory.longterm.model.MemoryEvolutionLog` + `mapper.MemoryEvolutionLogMapper`。
- `memory.longterm.service.HypothesisRuleService` — 生成、查询、确认/拒绝候选。

改造：

- `MemoryEvolutionService`：加 `mergeSimilar()`、改造 `forgetStale()`、加 `proposeRules()`，扩展 `EvolutionResult`，每步写 `memory_evolution_log`，修 §5.3 证据改挂。
- `MemoryItem`：加 `lastAccessedAt`、`accessCount` 字段。
- `LongTermMemoryService.recallBlocksForMessage()`：召回命中后批量更新访问追踪（失败隔离）。
- `MemoryProperties.Evolution`：加 `similarity`（use-vector、threshold）、`forget` 权重组、`proposeRules`（enabled、minConfidence、minSourceCount）子配置，各子引擎独立开关。
- `MemoryGovernanceController`：加假设规则接口。

新增 HTTP 接口（沿用 AdminHttpGuard）：

```
GET   /api/memory/hypotheses?status=PENDING_REVIEW    列出候选规则
PATCH /api/memory/hypotheses/{id}/status              确认/拒绝（APPROVED/REJECTED）
GET   /api/memory/evolution-logs?action=...           查看进化决策审计
```

## 10. 配置

```yaml
personaos:
  memory:
    evolution:
      enabled: false                # 总开关，默认关闭
      cron: "0 0 4 * * *"
      merge-exact: true
      merge-similar:
        enabled: true
        threshold: 0.90
        use-vector: false           # 默认文本降级；true 且 embedding 非 placeholder 才用向量
        max-compare-per-group: 200
      forget:
        enabled: true
        min-age-days: 30
        forget-threshold: 0.35
        weight-importance: 0.35
        weight-confidence: 0.20
        weight-access: 0.30
        weight-relevance: 0.15
      propose-rules:
        enabled: true
        min-confidence: 0.90
        min-source-count: 3
```

## 11. 测试计划

每个子引擎独立单测（沿用现有 `MemoryEvolutionServiceTest` 的 mock mapper 风格）：

- `mergeSimilar`：相似度达阈值合并、低于阈值不合并、跨 subject 不合并、证据改挂正确、向量不可用时走文本降级。
- `MemorySimilarityCalculator`：bi-gram Jaccard 对中文短句的相似/不相似样本、placeholder 检测回落。
- `forgetStale`：高访问低重要性记忆不被遗忘（回归保护）、从未访问且旧且低分被遗忘、retentionScore 分量计算。
- `proposeRules`：达标事实生成候选、已是硬规则的不重复生成、候选状态为 PENDING_REVIEW 不自动生效。
- 访问追踪：召回命中后 access_count+1、追踪 UPDATE 失败不影响召回返回。
- 集成层面在现有全量 `mvn test` 中验证不回归。

## 12. 实现顺序建议

1. V15 迁移 + `MemoryItem` 加字段 + 访问追踪写入（最底层，其他都依赖它）。
2. `MemorySimilarityCalculator` + `mergeSimilar`（纯确定性，风险低）。
3. `forgetStale` 改造（依赖访问追踪）。
4. `hypothesis_rule` / `memory_evolution_log` 表 + 模型 + `HypothesisRuleService` + `proposeRules`。
5. 治理接口 + 全量测试。

每步跑一次聚焦测试，全部完成后跑一次 `mvn test` 确认 228+ 用例不回归。
