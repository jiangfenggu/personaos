package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.mapper.MemoryProfileMapper;
import com.personaos.memory.longterm.model.MemoryItem;
import com.personaos.memory.longterm.model.MemoryProfile;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 长期记忆画像投影器。
 *
 * <p>投影器负责把若干条活跃原子事实聚合成轻量画像，并把画像与事实列表格式化成
 * 草稿生成前可使用的上下文片段。它不负责提取事实，也不负责判断消息属于哪个主体。
 * 这样拆分后，长期记忆主服务只保留编排职责，画像聚合策略可以单独演进。</p>
 *
 * <p>该设计对应
 * {@code docs/archive/2026-10-25/personaos-memory-system-design-2026-06-06.md}
 * 中“M2 原子事实层 -> M4 用户画像层”的关系：画像是投影结果，事实和证据仍是
 * 可追溯的数据源。</p>
 */
@Component
@RequiredArgsConstructor
public class MemoryProfileProjector {

    private static final String STATUS_ACTIVE = "ACTIVE";

    private final MemoryItemMapper memoryItemMapper;
    private final MemoryProfileMapper memoryProfileMapper;
    private final OwnerIdentityService ownerIdentityService;
    private final ContactProfileAnalyzer contactProfileAnalyzer;

    /**
     * 重新聚合当前主体的轻量画像。
     *
     * <p>一期直接读取当前主体最近且重要的活跃事实，再组合成 JSON profile。该方法不会
     * 删除旧事实，也不会处理冲突；冲突治理应在后续记忆状态机中完成。</p>
     *
     * @param subject 画像主体
     * @param message 触发本次画像更新的入站消息
     * @param changedMemoryIds 本轮新增或更新的记忆 ID
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rebuildProfile(MemorySubject subject, IncomingMessage message, List<Long> changedMemoryIds) {
        List<MemoryItem> items = memoryItemMapper.selectList(new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getOwnerId, subject.ownerId())
                .eq(MemoryItem::getSubjectType, subject.subjectType())
                .eq(MemoryItem::getSubjectId, subject.subjectId())
                .eq(MemoryItem::getStatus, STATUS_ACTIVE)
                .orderByDesc(MemoryItem::getImportanceScore)
                .orderByDesc(MemoryItem::getUpdatedAt)
                .last("LIMIT 10"));

        List<String> facts = items.stream()
                .map(MemoryItem::getContent)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("subjectType", subject.subjectType());
        profile.put("subjectId", subject.subjectId());
        profile.put("displayName", safe(message.getFromName()));
        profile.put("channel", ownerIdentityService.normalizeChannel(message.getChannel()));
        profile.put("facts", facts);
        profile.put("preferenceSummary", summarizeFacts(facts));
        // Only filtered facts drive the stored projection; raw message text may contain
        // secrets that were deliberately excluded from the fact list.
        profile.putAll(contactProfileAnalyzer.analyzeLocal(subject,
                IncomingMessage.builder().fromName(message.getFromName()).content("").build(), facts));
        profile.put("lastObservedAt", LocalDateTime.now().toString());

        MemoryProfile existing = memoryProfileMapper.selectOne(new LambdaQueryWrapper<MemoryProfile>()
                .eq(MemoryProfile::getOwnerId, subject.ownerId())
                .eq(MemoryProfile::getSubjectType, subject.subjectType())
                .eq(MemoryProfile::getSubjectId, subject.subjectId())
                .last("LIMIT 1 FOR UPDATE"));

        if (existing == null) {
            int inserted=memoryProfileMapper.insert(MemoryProfile.builder()
                    .ownerId(subject.ownerId())
                    .subjectType(subject.subjectType())
                    .subjectId(subject.subjectId())
                    .profileJson(profile)
                    .sourceMemoryIds(joinIds(items.stream().map(MemoryItem::getId).toList()))
                    .version(1)
                    .updatedAt(LocalDateTime.now())
                    .build());
            if(inserted!=1) throw new IllegalStateException("profile insertion failed");
            return;
        }

        existing.setProfileJson(profile);
        existing.setSourceMemoryIds(joinIds(items.stream().map(MemoryItem::getId).toList()));
        existing.setVersion(existing.getVersion() == null ? 1 : existing.getVersion() + 1);
        existing.setUpdatedAt(LocalDateTime.now());
        if(memoryProfileMapper.updateById(existing)!=1) throw new IllegalStateException("profile update failed");
    }

    /** Rebuild after merge/governance without reintroducing the deleted source message. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refreshAfterMutation(MemoryItem item) {
        MemorySubject subject = new MemorySubject(item.getOwnerId(), item.getSubjectType(), item.getSubjectId());
        MemoryProfile existing = findProfile(subject);
        Map<String,Object> prior = existing == null || existing.getProfileJson() == null ? Map.of() : existing.getProfileJson();
        IncomingMessage message = IncomingMessage.builder().content("")
                .fromName(String.valueOf(prior.getOrDefault("displayName", item.getSubjectId())))
                .channel(String.valueOf(prior.getOrDefault("channel", "SYSTEM"))).build();
        rebuildProfile(subject, message, List.of());
    }

    /**
     * Suspend caller transactions during optional network analysis. Apply only to the
     * version read before the call, so slow analysis cannot overwrite newer facts.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void enrichProfile(MemorySubject subject, IncomingMessage message) {
        MemoryProfile current = findProfile(subject);
        if (current == null || current.getProfileJson() == null) return;
        Object raw = current.getProfileJson().get("facts");
        List<String> facts = raw instanceof List<?> values ? values.stream().map(String::valueOf).toList() : List.of();
        Object external = contactProfileAnalyzer.analyze(subject, message, facts).get("externalPersonality");
        if (external instanceof Map<?,?> values && !values.isEmpty()) {
            Map<String,Object> result = new LinkedHashMap<>();
            values.forEach((key,value) -> result.put(String.valueOf(key),value));
            memoryProfileMapper.enrichIfCurrent(current.getId(), current.getVersion(), result);
        }
    }

    private MemoryProfile findProfile(MemorySubject subject) {
        return memoryProfileMapper.selectOne(new LambdaQueryWrapper<MemoryProfile>()
                .eq(MemoryProfile::getOwnerId, subject.ownerId()).eq(MemoryProfile::getSubjectType, subject.subjectType())
                .eq(MemoryProfile::getSubjectId, subject.subjectId()).last("LIMIT 1"));
    }

    /**
     * 为当前消息构建长期记忆上下文。
     *
     * <p>一期不做向量召回，只取当前主体的画像和最高优先级事实，确保 prompt 注入内容
     * 足够短且可解释。后续如果加入向量检索或多路召回，应在该类内扩展候选选择逻辑，
     * 不要让消息处理器直接拼数据库查询。</p>
     *
     * @param subject 当前消息对应的长期记忆主体
     * @param limit 最大返回事实条数，上限会被限制为 8
     * @return 可拼入 prompt 的长期记忆片段；没有记忆时返回空字符串
     */
    public String buildContext(MemorySubject subject, int limit) {
        return buildRecallContext(subject, limit).context();
    }
    /**
     * 为主体构建召回上下文（画像摘要 + 事实片段）。
     *
     * @param subject 记忆主体
     * @param limit 事实条数上限
     * @return 召回上下文
     */

    public RecallContext buildRecallContext(MemorySubject subject, int limit) {
        MemoryProfile profile = memoryProfileMapper.selectOne(new LambdaQueryWrapper<MemoryProfile>()
                .eq(MemoryProfile::getOwnerId, subject.ownerId())
                .eq(MemoryProfile::getSubjectType, subject.subjectType())
                .eq(MemoryProfile::getSubjectId, subject.subjectId())
                .last("LIMIT 1"));

        List<MemoryItem> facts = memoryItemMapper.selectList(new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getOwnerId, subject.ownerId())
                .eq(MemoryItem::getSubjectType, subject.subjectType())
                .eq(MemoryItem::getSubjectId, subject.subjectId())
                .eq(MemoryItem::getStatus, STATUS_ACTIVE)
                .orderByDesc(MemoryItem::getImportanceScore)
                .orderByDesc(MemoryItem::getUpdatedAt)
                .last("LIMIT " + Math.max(1, Math.min(limit, 8))));

        if (profile == null && facts.isEmpty()) {
            return new RecallContext("", List.of());
        }

        StringBuilder builder = new StringBuilder("### 长期记忆 ###\n");
        appendProfile(builder, subject, profile);
        appendFacts(builder, facts);
        return new RecallContext(
                builder.toString().trim(),
                facts.stream().map(MemoryItem::getId).filter(Objects::nonNull).toList()
        );
    }

    public record RecallContext(String context, List<Long> memoryIds) {
    }
    /**
     * 执行内部方法 appendProfile。
     *
     * @param builder 参数
     * @param subject 参数
     * @param profile 参数
     */

    private void appendProfile(StringBuilder builder, MemorySubject subject, MemoryProfile profile) {
        if (profile == null || profile.getProfileJson() == null || profile.getProfileJson().isEmpty()) {
            return;
        }
        Object displayName = profile.getProfileJson().get("displayName");
        Object subjectType = profile.getProfileJson().get("subjectType");
        Object preferenceSummary = profile.getProfileJson().get("preferenceSummary");
        Object interests = profile.getProfileJson().get("interests");
        Object likes = profile.getProfileJson().get("likes");
        Object dislikes = profile.getProfileJson().get("dislikes");
        Object communicationStyle = profile.getProfileJson().get("communicationStyle");
        Object personalityHint = profile.getProfileJson().get("personalityHint");
        Object replyAdvice = profile.getProfileJson().get("replyAdvice");
        builder.append("- 主体: ")
                .append(displayName == null ? subject.subjectId() : displayName)
                .append(" (").append(subjectType == null ? subject.subjectType() : subjectType).append(")\n");
        if (preferenceSummary != null) {
            builder.append("- 画像摘要: ").append(preferenceSummary).append("\n");
        }
        appendProfileLine(builder, "兴趣", interests);
        appendProfileLine(builder, "喜欢", likes);
        appendProfileLine(builder, "不喜欢", dislikes);
        appendProfileLine(builder, "沟通风格", communicationStyle);
        appendProfileLine(builder, "性格提示", personalityHint);
        appendProfileLine(builder, "回复建议", replyAdvice);
    }
    /**
     * 执行内部方法 appendProfileLine。
     *
     * @param builder 参数
     * @param label 参数
     * @param value 参数
     */

    private void appendProfileLine(StringBuilder builder, String label, Object value) {
        String formatted = formatProfileValue(value);
        if (StringUtils.hasText(formatted) && !"[]".equals(formatted) && !"{}".equals(formatted)) {
            builder.append("- ").append(label).append(": ").append(formatted).append("\n");
        }
    }
    /**
     * 格式化输出（ProfileValue）。
     *
     * @param value 参数
     * @return 返回值
     */

    private String formatProfileValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Map<?, ?> map) {
            Object summary = map.get("summary");
            if (summary != null && StringUtils.hasText(String.valueOf(summary))) {
                return String.valueOf(summary);
            }
            return map.entrySet().stream()
                    .filter(entry -> entry.getValue() != null)
                    .map(entry -> entry.getKey() + "=" + entry.getValue())
                    .collect(Collectors.joining("；"));
        }
        if (value instanceof Iterable<?> iterable) {
            StringBuilder builder = new StringBuilder();
            for (Object item : iterable) {
                if (item == null) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append("；");
                }
                builder.append(item);
            }
            return builder.toString();
        }
        return String.valueOf(value);
    }
    /**
     * 执行内部方法 appendFacts。
     *
     * @param builder 参数
     * @param facts 参数
     */

    private void appendFacts(StringBuilder builder, List<MemoryItem> facts) {
        if (facts.isEmpty()) {
            return;
        }
        builder.append("- 已知事实:\n");
        int index = 1;
        for (MemoryItem fact : facts) {
            builder.append("  ").append(index++).append(". ").append(fact.getContent()).append("\n");
        }
    }
    /**
     * 摘要（Facts）。
     *
     * @param facts 参数
     * @return 返回值
     */

    private String summarizeFacts(List<String> facts) {
        if (facts == null || facts.isEmpty()) {
            return "";
        }
        return facts.stream().filter(StringUtils::hasText).limit(4).collect(Collectors.joining("；"));
    }
    /**
     * 拼接字符串（Ids）。
     *
     * @param ids 参数
     * @return 返回值
     */

    private String joinIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "";
        }
        return ids.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .collect(Collectors.joining(","));
    }
    /**
     * 执行内部方法 safe。
     *
     * @param value 参数
     * @return 返回值
     */

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
