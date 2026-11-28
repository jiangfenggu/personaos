package com.personaos.memory.longterm.service;

import com.personaos.context.ContextBlock;
import com.personaos.memory.longterm.extractor.ExplicitFactExtractor;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 长期记忆编排：事务外提取并过滤，事实与证据/画像原子提交，随后执行可选画像增强。
 * 外部增强只能条件写入其读取的画像版本，不能覆盖更新后的事实。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LongTermMemoryService {
    private final MemoryItemMapper memoryItemMapper;
    private final ExplicitFactExtractor explicitFactExtractor;
    private final MemorySubjectResolver memorySubjectResolver;
    private final MemoryProfileProjector memoryProfileProjector;
    private final SensitiveMemoryFilter sensitiveMemoryFilter;
    private final MemoryRecallLogStore memoryRecallLogStore;
    private final MemoryFactStore factStore;

    /**
     * @param message 可信入站消息
     * @param chatMessageId 已持久化来源 ID；null 表示独立观察，不承诺重放去重
     */
    public void rememberUserMessage(IncomingMessage message, Long chatMessageId) {
        if (message == null || !StringUtils.hasText(message.getContent())) return;
        MemorySubject subject = memorySubjectResolver.resolve(message);
        if (subject == null) return;
        List<String> facts = explicitFactExtractor.extractFacts(message.getContent()).stream()
                .filter(fact -> sensitiveMemoryFilter.evaluate(fact).allowed()).distinct().toList();
        if (facts.isEmpty()) return;
        String excerpt = explicitFactExtractor.normalizeText(sensitiveMemoryFilter.redact(message.getContent()));
        if (excerpt.length() > 80) excerpt = excerpt.substring(0, 80);
        if (factStore.remember(subject, message, chatMessageId, facts, excerpt)) {
            // 外部分析不能回滚已接收的观察；慢结果由画像版本条件丢弃。
            try { memoryProfileProjector.enrichProfile(subject, message); }
            catch (Exception e) { log.warn("[memory] optional profile enrichment failed subject={}", subject.subjectId(), e); }
        }
    }

    /**
     * @param message 当前消息
     * @param limit 最大事实数
     * @return prompt 上下文
     */
    public String buildContextForMessage(IncomingMessage message, int limit) {
        return buildContextForMessage(message, limit, null);
    }

    /**
     * @param message 当前消息
     * @param limit 最大事实数
     * @param taskId 可选召回审计关联
     * @return prompt 上下文或空文本
     */
    public String buildContextForMessage(IncomingMessage message, int limit, String taskId) {
        List<ContextBlock> blocks = recallBlocksForMessage(message, limit, taskId);
        return blocks.isEmpty() ? "" : blocks.get(0).content();
    }

    /**
     * @param message 当前消息
     * @param limit 最大召回事实数
     * @param taskId 可选审计关联
     * @return 上下文块；旁路访问统计失败不打断回复
     */
    public List<ContextBlock> recallBlocksForMessage(IncomingMessage message, int limit, String taskId) {
        MemorySubject subject = memorySubjectResolver.resolve(message);
        if (subject == null) return List.of();
        var context = memoryProfileProjector.buildRecallContext(subject, limit);
        memoryRecallLogStore.record(taskId, subject, message, context.memoryIds(), context.context());
        if (context.memoryIds() != null && !context.memoryIds().isEmpty()) {
            try { memoryItemMapper.recordAccess(context.memoryIds(), LocalDateTime.now()); }
            catch (Exception e) { log.warn("[memory] recall access tracking failed", e); }
        }
        if (!StringUtils.hasText(context.context())) return List.of();
        return List.of(ContextBlock.of("long_term_memory", "长期记忆", context.context(), 30, 2200));
    }
}
