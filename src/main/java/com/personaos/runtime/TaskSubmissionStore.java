package com.personaos.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

/**
 * 接收任务的短事务边界：提交键、QUEUED、READY 及审计全部提交后才允许发 Redis 信号。
 * <p>无键调用仍被接受但不承诺请求重放去重；同键复用不再发送可能包含新参数的 Redis 消息。</p>
 */
@Service
@RequiredArgsConstructor
public class TaskSubmissionStore {
    private final TaskSnapshotStore snapshots;
    private final TaskSubmissionMapper mapper;
    private final ObjectMapper json = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    /**
     * 持久化接收结果，不代表执行成功或任务当前状态。
     * @param taskId 已接收任务 ID
     * @param created 是否新建
     */
    public record Accepted(String taskId, boolean created) { }

    /**
     * 原子接收任务，不调用 Redis。
     * @param state 新任务 QUEUED 快照
     * @param scope 服务端确定的调用域及操作
     * @param key 可选请求键
     * @return 新任务或已存在任务的接收结果
     */
    // Acceptance is durable even when invoked from a larger business transaction. The queue
    // must never publish a signal for an uncommitted task or acknowledge a later rollback.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Accepted accept(TaskState state, String scope, String key) {
        if (key != null) {
            if (scope == null || !scope.matches("[A-Za-z0-9:._-]{1,160}") || !key.matches("[A-Za-z0-9:._-]{1,128}")) {
                throw new TaskSubmissionException("Idempotency-Key 必须为 1-128 位字母、数字或 : . _ -", false);
            }
            String hash = fingerprint(state);
            if (mapper.insert(scope, key, hash, state.getTaskId()) == 0) {
                var existing = mapper.find(scope, key);
                if (existing == null) throw new IllegalStateException("submission disappeared");
                if (!hash.equals(existing.payloadHash())) throw new TaskSubmissionException("同一请求键不能用于不同任务参数", true);
                return new Accepted(existing.taskId(), false);
            }
        }
        snapshots.save(state);
        snapshots.markReady(state.getTaskId(), "task accepted and ready for worker");
        return new Accepted(state.getTaskId(), true);
    }

    private String fingerprint(TaskState state) {
        try {
            // Parse into ordinary Maps so ORDER_MAP_ENTRIES_BY_KEYS also canonicalizes nested JSON objects.
            Object payload = json.readValue(state.getPayload(), Object.class);
            byte[] canonical = json.writeValueAsString(Map.of("type", state.getTaskType(), "priority", state.getPriority(),
                    "payload", payload)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot fingerprint task payload", e);
        }
    }
}
