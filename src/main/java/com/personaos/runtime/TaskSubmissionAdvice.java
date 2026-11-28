package com.personaos.runtime;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import java.util.Map;

/** 提交幂等错误的稳定 HTTP 契约，不暴露内部键、参数或任务内容。 */
@RestControllerAdvice
public class TaskSubmissionAdvice {
    /**
     * @param error 提交错误
     * @return 同键不同参数 409，非法键 400
     */
    @ExceptionHandler(TaskSubmissionException.class)
    public ResponseEntity<?> rejected(TaskSubmissionException error) {
        return ResponseEntity.status(error.isConflict() ? 409 : 400).body(Map.of(
                "code", error.isConflict() ? "TASK_SUBMISSION_CONFLICT" : "INVALID_IDEMPOTENCY_KEY", "message", error.getMessage()));
    }
}
