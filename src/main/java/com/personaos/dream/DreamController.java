package com.personaos.dream;

import com.personaos.security.AdminHttpGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 做梦机制的 REST API。
 *
 * <p>提供运行复盘、查询、审核与显式动作重试。批准后由服务启动受限动作，
 * 建议中的外部写操作仍须另行走 MCP 审批。典型调用：</p>
 *
 * <pre>{@code
 * POST /api/dream/run?hours=24
 * GET  /api/dream/insights?reviewStatus=PENDING_REVIEW&limit=50
 * POST /api/dream/insights/1/approve
 * POST /api/dream/insights/1/reject
 * }</pre>
 */
@RestController
@RequestMapping("/api/dream")
@RequiredArgsConstructor
public class DreamController {

    private final DreamInsightService dreamInsightService;
    private final AdminHttpGuard adminHttpGuard;

    /**
     * 手动触发最近 N 小时的做梦分析。
     *
     * <p>用于后台按钮、调试脚本或临时补跑。{@code hours} 的边界由
     * {@link DreamInsightService#runDreamForLastHours(int)} 统一限制。</p>
     *
     * @param hours 回看小时数，默认 24
     * @return 本次新生成并落库的洞察列表
     */
    @PostMapping("/run")
    public ResponseEntity<?> run(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                 @RequestParam(defaultValue = "24") int hours) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(dreamInsightService.runDreamForLastHours(hours));
    }

    /**
     * 查询梦境洞察。
     *
     * @param reviewStatus 可选审核状态，例如 {@code PENDING_REVIEW}
     * @param insightType 可选洞察类型，例如 {@code RECALL_GAP}
     * @param limit 返回数量上限，默认 50
     * @return 按创建时间倒序排列的洞察列表
     */
    @GetMapping("/insights")
    public ResponseEntity<?> list(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                  @RequestParam(required = false) String reviewStatus,
                                  @RequestParam(required = false) String insightType,
                                  @RequestParam(defaultValue = "50") int limit) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(dreamInsightService.list(reviewStatus, insightType, limit));
    }

    /**
     * 批准一条洞察。
     *
     * <p>批准后只启动一次受限动作，返回持久审核结论与动作结果。</p>
     *
     * @param id {@code dream_insight.id}
     * @return 更新后的洞察
     */
    @PostMapping("/insights/{id}/approve")
    public ResponseEntity<?> approve(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                     @PathVariable Long id) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(dreamInsightService.approve(id));
    }

    /**
     * 拒绝一条洞察。
     *
     * <p>拒绝只更新审核状态，不会删除洞察，方便后续审计和规则调参。</p>
     *
     * @param id {@code dream_insight.id}
     * @return 更新后的洞察
     */
    @PostMapping("/insights/{id}/reject")
    public ResponseEntity<?> reject(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                    @PathVariable Long id) {
        ResponseEntity<Map<String, Object>> guard = adminHttpGuard.guard(token);
        if (guard != null) {
            return guard;
        }
        return ResponseEntity.ok(dreamInsightService.reject(id));
    }

    /**
     * 核查失败或历史未知动作后显式重试，不重复改变审核结论。
     * @param token 管理令牌
     * @param id 已批准洞察 ID
     * @return 持久审核与动作结果
     */
    @PostMapping("/insights/{id}/retry-action")
    public ResponseEntity<?> retryAction(@RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
                                         @PathVariable Long id) {
        var guard = adminHttpGuard.guard(token);
        return guard == null ? ResponseEntity.ok(dreamInsightService.retryAction(id)) : guard;
    }

    /** @param exception 过时或相反决策 @return 稳定的 409 错误 */
    @ExceptionHandler(DreamReviewConflictException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(DreamReviewConflictException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "DREAM_REVIEW_CONFLICT", "message", exception.getMessage()));
    }

    /**
     * 把洞察不存在的业务异常转换成稳定 JSON 响应。
     *
     * @param exception 未找到异常
     * @return {@code 404} 响应体，包含机器可读错误码
     */
    @ExceptionHandler(DreamInsightNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(DreamInsightNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "code", "DREAM_INSIGHT_NOT_FOUND",
                "message", exception.getMessage()
        ));
    }
}
