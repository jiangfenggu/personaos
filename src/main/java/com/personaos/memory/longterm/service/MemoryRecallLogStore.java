package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.longterm.mapper.MemoryRecallLogMapper;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 长期记忆召回审计日志的写入与查询服务。
 *
 * <p>在消息上下文组装命中记忆后调用 {@link #record} 落库；治理接口通过 {@link #list}
 * 按任务或主体检索。写入前会对上下文预览做敏感信息脱敏与长度截断。</p>
 */
@Service
@RequiredArgsConstructor
public class MemoryRecallLogStore {

    private final MemoryRecallLogMapper memoryRecallLogMapper;
    private final OwnerIdentityService ownerIdentityService;
    private final SensitiveMemoryFilter sensitiveMemoryFilter;

    /**
     * 记录一次记忆召回。
     *
     * <p>{@code subject} 或 {@code message} 为空时直接跳过，避免脏数据。</p>
     *
     * @param taskId 关联任务 ID，可为空
     * @param subject 记忆主体
     * @param message 触发召回的入站消息
     * @param memoryIds 命中的记忆条目 ID 列表
     * @param context 组装后的上下文文本，会脱敏并截断预览
     */
    public void record(String taskId,
                       MemorySubject subject,
                       IncomingMessage message,
                       List<Long> memoryIds,
                       String context) {
        if (subject == null || message == null) {
            return;
        }
        memoryRecallLogMapper.insert(MemoryRecallLog.builder()
                .taskId(taskId)
                .ownerId(subject.ownerId())
                .subjectType(subject.subjectType())
                .subjectId(subject.subjectId())
                .channel(ownerIdentityService.normalizeChannel(message.getChannel()))
                .externalId(message.getFromId())
                .recalledMemoryIds(joinIds(memoryIds))
                .contextPreview(preview(sensitiveMemoryFilter.redact(context)))
                .metadataJson(Map.of(
                        "hasContext", StringUtils.hasText(context),
                        "memoryCount", memoryIds == null ? 0 : memoryIds.size(),
                        "group", message.isGroup()
                ))
                .createdAt(LocalDateTime.now())
                .build());
    }

    /**
     * 按任务或主体查询召回日志。
     *
     * @param taskId 任务 ID 过滤，可为空
     * @param subjectId 主体 ID 过滤，可为空
     * @param limit 返回条数上限，会被钳制在 1~200
     * @return 按创建时间倒序的日志列表
     */
    public List<MemoryRecallLog> list(String taskId, String subjectId, int limit) {
        LambdaQueryWrapper<MemoryRecallLog> wrapper = new LambdaQueryWrapper<MemoryRecallLog>()
                .orderByDesc(MemoryRecallLog::getCreatedAt)
                .last("LIMIT " + clamp(limit, 1, 200));
        if (StringUtils.hasText(taskId)) {
            wrapper.eq(MemoryRecallLog::getTaskId, taskId);
        }
        if (StringUtils.hasText(subjectId)) {
            wrapper.eq(MemoryRecallLog::getSubjectId, subjectId);
        }
        return memoryRecallLogMapper.selectList(wrapper);
    }

    /**
     * 将记忆 ID 列表拼接为逗号分隔字符串。
     *
     * @param ids 记忆 ID 列表
     * @return 拼接结果，空列表返回空串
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
     * 生成不超过 300 字符的上下文预览。
     *
     * @param context 原始上下文
     * @return 预览文本
     */
    private String preview(String context) {
        if (!StringUtils.hasText(context)) {
            return "";
        }
        return context.length() <= 300 ? context : context.substring(0, 300);
    }

    /**
     * 将数值钳制在闭区间 [min, max]。
     *
     * @param value 原始值
     * @param min 下限
     * @param max 上限
     * @return 钳制后的值
     */
    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
