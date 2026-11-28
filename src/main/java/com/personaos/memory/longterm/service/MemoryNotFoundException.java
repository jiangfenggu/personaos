package com.personaos.memory.longterm.service;

/**
 * 长期记忆条目不存在时抛出的运行时异常。
 *
 * <p>通常由治理接口在更新状态等写操作时触发，控制器可映射为 HTTP 404。</p>
 */
public class MemoryNotFoundException extends RuntimeException {

    /**
     * 构造异常。
     *
     * @param memoryId 不存在的记忆 ID
     */
    public MemoryNotFoundException(Long memoryId) {
        super("memory item not found: " + memoryId);
    }
}
