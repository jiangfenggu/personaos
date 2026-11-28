package com.personaos.runtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 任务事件写入服务。
 *
 * <p>本服务把“事件类型、操作者、结构化载荷”的写入方式集中起来。业务代码只需要说明发生了什么，
 * 不需要知道 JSONB 字段如何序列化，也不需要直接依赖 Mapper。</p>
 *
 * @since 0.0.1
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskEventStore {

    private static final String DEFAULT_OPERATOR = "SYSTEM";
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final TaskEventMapper mapper;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    /**
     * 写入一个不关联 run 的任务事件。
     *
     * @param taskId 任务 ID
     * @param kind 事件类型
     * @param payload 事件载荷对象；可以是 Map、record 或普通 Java Bean
     * @param operator 操作者，空值时使用 SYSTEM
     */
    public void append(String taskId, String kind, Object payload, String operator) {
        append(taskId, null, kind, payload, operator);
    }

    /**
     * 写入一个任务事件。
     *
     * @param taskId 任务 ID
     * @param runId 关联 run ID，可为空
     * @param kind 事件类型
     * @param payload 事件载荷对象；可以是 Map、record 或普通 Java Bean
     * @param operator 操作者，空值时使用 SYSTEM
     */
    public void append(String taskId, UUID runId, String kind, Object payload, String operator) {
        if (!StringUtils.hasText(taskId) || !StringUtils.hasText(kind)) {
            log.warn("[task-event] skip invalid event taskId={} kind={}", taskId, kind);
            return;
        }

        mapper.insert(TaskEvent.builder()
                .taskId(taskId)
                .runId(runId)
                .kind(kind)
                .payload(toPayload(payload))
                .operator(StringUtils.hasText(operator) ? operator : DEFAULT_OPERATOR)
                .createdAt(LocalDateTime.now())
                .build());
    }

    /**
     * 按任务 ID 查询最近事件。
     *
     * <p>事件表是 append-only，所以对控制台来说最实用的读取方式就是
     * “按时间倒序拿最近 N 条”。这里同时按 createdAt 和自增 id 倒序，
     * 避免极端情况下同一时刻写入多条事件时顺序不稳定。</p>
     *
     * @param taskId 任务 ID
     * @param limit 返回条数上限
     * @return 最近事件列表；taskId 为空时返回空列表
     */
    public List<TaskEvent> listByTaskId(String taskId, int limit) {
        if (!StringUtils.hasText(taskId)) {
            return List.of();
        }

        Page<TaskEvent> page = new Page<>(1, normalizeLimit(limit));
        Page<TaskEvent> result = mapper.selectPage(page, new LambdaQueryWrapper<TaskEvent>()
                .eq(TaskEvent::getTaskId, taskId)
                .orderByDesc(TaskEvent::getCreatedAt)
                .orderByDesc(TaskEvent::getId));
        return result.getRecords();
    }

    /**
     * 把任意载荷转换为可写入 JSONB 的 Map。
     *
     * @param payload 原始载荷
     * @return JSONB 载荷 Map，空载荷返回空 Map
     */
    private Map<String, Object> toPayload(Object payload) {
        if (payload == null) {
            return Map.of();
        }
        if (payload instanceof Map<?, ?> source) {
            Map<String, Object> result = new LinkedHashMap<>();
            source.forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        }
        return objectMapper.convertValue(payload, MAP_TYPE);
    }

    /**
     * 统一约束事件查询条数。
     *
     * @param limit 原始条数
     * @return 安全范围内的条数
     */
    private long normalizeLimit(int limit) {
        if (limit <= 0) {
            return 50;
        }
        return Math.min(limit, 200);
    }
}
