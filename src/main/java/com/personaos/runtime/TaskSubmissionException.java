package com.personaos.runtime;

/** 请求键非法或被用于不同参数，HTTP 应返回明确错误而不创建第二个任务。 */
public class TaskSubmissionException extends RuntimeException {
    private final boolean conflict;
    /**
     * @param message 可展示错误
     * @param conflict 是否同键参数冲突
     */
    public TaskSubmissionException(String message, boolean conflict) { super(message); this.conflict = conflict; }
    /** @return 参数冲突为 true，格式非法为 false */
    public boolean isConflict() { return conflict; }
}
