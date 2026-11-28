package com.personaos.dream;

/** 审核终态或动作重试前置条件不匹配，应返回 409 而非覆盖原记录。 */
public class DreamReviewConflictException extends RuntimeException {
    /** @param message 冲突原因 */
    public DreamReviewConflictException(String message) { super(message); }
}
