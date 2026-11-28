package com.personaos.content;

import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.AdminHttpGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 内容 Agent 的触发与查询接口。
 *
 * <p>{@code POST /produce} 入队脚本生成 + 视频审批任务；{@code POST /publish} 入队发布审批任务；
 * {@code GET} 查询已产出的内容片段。控制器不直接调用 AI 或 MCP，所有动作都走统一运行时。</p>
 */
@RestController
@RequestMapping("/api/content")
@RequiredArgsConstructor
public class ContentController {

    private static final int CONTENT_PRIORITY = 4;
    private static final int MAX_TOPIC_LENGTH = 120;
    private static final String DEFAULT_TOPIC = "今日热点";

    private final ContentPipelineService contentPipelineService;
    private final TaskQueue taskQueue;
    private final AdminHttpGuard adminHttpGuard;

    /**
     * 入队一个内容生产任务。
     *
     * <p>HTTP 入口只负责归一化选题并提交任务，不直接调用 AI 生成脚本。这样内容生产仍走
     * 统一运行时，可被 {@code task_snapshot}、{@code task_run} 和 {@code task_event} 追踪。</p>
     *
     * @param request 内容生产请求；为空时使用默认选题
     * @return 包含任务 ID 的响应
     */
    public ResponseEntity<?> produce(String token, ProduceRequest request) { return produce(token, request, null); }

    /** @param token 管理令牌 @param request 内容选题 @param key 同一次提交的稳定键 @return 已接收任务 */
    @PostMapping("/produce")
    public ResponseEntity<?> produce(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                     @RequestBody ProduceRequest request,
                                     @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        String topic = normalizeTopic(request == null ? null : request.topic());
        String payload = taskQueue.toJson(Map.of("topic", topic));
        String taskId = key == null ? taskQueue.submitSystemTask(TaskTypes.CONTENT_PRODUCTION, payload, CONTENT_PRIORITY)
                : taskQueue.submitSystemTask(TaskTypes.CONTENT_PRODUCTION, payload, CONTENT_PRIORITY, "console:produce", key);
        return ResponseEntity.ok(Map.of("taskId", taskId));
    }

    /**
     * 为已有内容片段入队一个发布审批任务。
     *
     * <p>发布是外部写操作，控制器只提交任务；真正的工具审批由内容 Agent 和 MCP 安全层处理。</p>
     *
     * @param request 发布请求
     * @return 包含任务 ID 的响应
     */
    public ResponseEntity<?> publish(String token, PublishRequest request) { return publish(token, request, null); }

    /** @param token 管理令牌 @param request 发布请求 @param key 同一次提交的稳定键 @return 已接收任务 */
    @PostMapping("/publish")
    public ResponseEntity<?> publish(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                     @RequestBody PublishRequest request,
                                     @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        if (request == null || request.contentPieceId() == null || request.contentPieceId() <= 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "contentPieceId required"));
        }
        String platform = request.platform() == null ? "" : request.platform().trim();
        String payload = taskQueue.toJson(Map.of(
                "action", "publish",
                "contentPieceId", request.contentPieceId(),
                "platform", platform
        ));
        String taskId = key == null ? taskQueue.submitSystemTask(TaskTypes.CONTENT_PRODUCTION, payload, CONTENT_PRIORITY)
                : taskQueue.submitSystemTask(TaskTypes.CONTENT_PRODUCTION, payload, CONTENT_PRIORITY, "console:publish", key);
        return ResponseEntity.ok(Map.of("taskId", taskId));
    }

    /**
     * 查询最新内容片段。
     *
     * @return 有内容时返回 200 和内容片段；没有内容时返回 204
     */
    @GetMapping("/latest")
    public ResponseEntity<?> latest(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        ContentPiece piece = contentPipelineService.latest();
        return piece == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(piece);
    }

    /**
     * 查询最近内容片段。
     *
     * @param limit 返回条数上限，服务层会做安全裁剪
     * @return 最近内容片段列表
     */
    @GetMapping
    public ResponseEntity<?> recent(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                    @RequestParam(defaultValue = "14") int limit) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(contentPipelineService.recent(limit));
    }
    /**
     * 规范化输入值（Topic）。
     *
     * @param rawTopic 参数
     * @return 返回值
     */

    private String normalizeTopic(String rawTopic) {
        String topic = rawTopic == null ? "" : rawTopic.trim();
        if (topic.isBlank()) {
            return DEFAULT_TOPIC;
        }
        return topic.length() <= MAX_TOPIC_LENGTH ? topic : topic.substring(0, MAX_TOPIC_LENGTH);
    }

    /**
     * 内容生产请求。
     *
     * @param topic 选题；为空时使用默认选题
     */
    public record ProduceRequest(String topic) {
    }

    /**
     * 内容发布请求。
     *
     * @param contentPieceId 内容片段 ID
     * @param platform 目标发布平台；为空时使用内容配置默认平台
     */
    public record PublishRequest(Long contentPieceId, String platform) {
    }
}
