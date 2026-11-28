package com.personaos.runtime;

import org.apache.ibatis.annotations.*;

/** 提交键与任务同事务写入，ON CONFLICT 避免并发唯一冲突破坏事务。 */
@Mapper
public interface TaskSubmissionMapper {
    /**
     * 先插入请求键占位；引用的快照必须在同一事务提交前创建。
     * @param scope 可信调用域和操作
     * @param key 请求键
     * @param hash 规范载荷摘要
     * @param taskId 新任务 ID
     * @return 新建为 1，已存在为 0
     */
    @Insert("INSERT INTO task_submission(scope, request_key, payload_hash, task_id) VALUES(#{scope}, #{key}, #{hash}, #{taskId}) ON CONFLICT DO NOTHING")
    int insert(@Param("scope") String scope, @Param("key") String key, @Param("hash") String hash, @Param("taskId") String taskId);

    /**
     * 读取已提交记录，用于校验参数并返回原任务。
     * @param scope 可信调用域和操作
     * @param key 请求键
     * @return 已提交记录
     */
    @Select("SELECT payload_hash, task_id FROM task_submission WHERE scope=#{scope} AND request_key=#{key}")
    Submission find(@Param("scope") String scope, @Param("key") String key);

    /**
     * 请求键的不可变绑定。
     * @param payloadHash 规范载荷摘要
     * @param taskId 已接收任务
     */
    record Submission(String payloadHash, String taskId) { }
}
