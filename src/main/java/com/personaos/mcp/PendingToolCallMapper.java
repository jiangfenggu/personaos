package com.personaos.mcp;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import java.time.LocalDateTime;
import java.util.List;

/**
 * pending_tool_call 表访问入口。
 */
@Mapper
public interface PendingToolCallMapper extends BaseMapper<PendingToolCall> {

    /** 按任务→计划→审批的顺序使用；预算预留与审批领取共享事务。 */
    @Select("SELECT * FROM pending_tool_call WHERE id=#{id} FOR UPDATE")
    @org.apache.ibatis.annotations.Results(value={@org.apache.ibatis.annotations.Result(column="arguments",property="argumentsJson")})
    PendingToolCall lockById(@Param("id") Long id);

    /** 相同 request_key 只创建一次，冲突时不改写已有审批及参数。 */
    @Insert("INSERT INTO pending_tool_call(tool_name, arguments, task_id, agent_name, risk, audit_id, status, created_at, request_key) "
            + "VALUES(#{toolName},#{argumentsJson},#{taskId},#{agentName},#{risk},#{auditId},'PENDING',#{createdAt},#{requestKey}) "
            + "ON CONFLICT (request_key) DO NOTHING")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertIfAbsent(PendingToolCall pending);

    /** 查询唯一业务调用的审批记录。 */
    @Select("SELECT * FROM pending_tool_call WHERE request_key=#{key}")
    @org.apache.ibatis.annotations.Results(id = "pendingRecovery", value = {
            @org.apache.ibatis.annotations.Result(column = "arguments", property = "argumentsJson")})
    PendingToolCall findByRequestKey(@Param("key") String key);

    /** 准备阶段尚不允许调用工具，先领取本次尝试标识。 */
    @Update("UPDATE pending_tool_call SET status='PREPARING', execution_token=#{token}, execution_deadline=#{deadline}, "
            + "decided_at=NULL, decision_note=NULL, result_content=NULL, event_pending=FALSE WHERE id=#{id} AND status='PENDING'")
    int reserve(@Param("id") Long id, @Param("token") String token, @Param("deadline") LocalDateTime deadline);

    /** 仅有效准备租约可跨过外发边界；过期准备工作不允许继续执行。 */
    @Update("UPDATE pending_tool_call SET status='EXECUTING', execution_deadline=#{deadline} "
            + "WHERE id=#{id} AND status='PREPARING' AND execution_token=#{token} AND execution_deadline >= #{now}")
    int beginExecution(@Param("id") Long id, @Param("token") String token,
                       @Param("deadline") LocalDateTime deadline, @Param("now") LocalDateTime now);

    /** 带尝试标识与租期条件的状态转换；expired=true 仅供超时回收使用。 */
    @Update("UPDATE pending_tool_call SET status=#{target}, result_content=#{result}, decision_note=#{note}, "
            + "decided_at=#{now}, execution_deadline=NULL, event_pending=#{eventPending} "
            + "WHERE id=#{id} AND status=#{expected} AND execution_token IS NOT DISTINCT FROM #{token} "
            + "AND ((#{expired}=TRUE AND execution_deadline < #{now}) OR "
            + "(#{expired}=FALSE AND (execution_deadline IS NULL OR execution_deadline >= #{now})))")
    int transition(@Param("id") Long id, @Param("token") String token, @Param("expected") String expected,
                   @Param("target") String target, @Param("result") String result, @Param("note") String note,
                   @Param("eventPending") boolean eventPending, @Param("expired") boolean expired,
                   @Param("now") LocalDateTime now);

    /** 与状态变更处于同一事务的不可变历史。 */
    @Insert("INSERT INTO tool_approval_transition(pending_id,from_status,to_status,execution_token,note) "
            + "VALUES(#{id},#{from},#{to},#{token},#{note})")
    int recordTransition(@Param("id") Long id, @Param("from") String from, @Param("to") String to,
                         @Param("token") String token, @Param("note") String note);

    /** 扫描超时尝试，回收时仍必须再次条件更新。 */
    @Select("SELECT * FROM pending_tool_call WHERE status IN ('PREPARING','EXECUTING') "
            + "AND execution_deadline < #{now} ORDER BY execution_deadline LIMIT 100")
    @org.apache.ibatis.annotations.ResultMap("pendingRecovery")
    List<PendingToolCall> findExpiredAttempts(@Param("now") LocalDateTime now);

    /** 扫描未确认投递的终态；每条记录自身就是可重投的持久化结果。 */
    @Select("SELECT * FROM pending_tool_call WHERE event_pending=TRUE ORDER BY id LIMIT 100")
    @org.apache.ibatis.annotations.ResultMap("pendingRecovery")
    List<PendingToolCall> findUndeliveredDecisions();

    /** 只确认同一尝试、同一终态，避免旧事件覆盖新尝试的待投递标记。 */
    @Update("UPDATE pending_tool_call SET event_pending=FALSE WHERE id=#{id} AND status=#{status} "
            + "AND execution_token IS NOT DISTINCT FROM #{token}")
    int markDelivered(@Param("id") Long id, @Param("status") String status, @Param("token") String token);

    /** 审批完成早于 Worker 挂起的 Execution 任务，需要后续再次回写结果。 */
    @Select("SELECT p.* FROM pending_tool_call p JOIN task_snapshot t ON t.task_id=p.task_id "
            + "WHERE p.agent_name='execution' AND p.status IN ('EXECUTED','FAILED','REJECTED') "
            + "AND t.task_type='EXECUTION_TOOL_CALL' AND t.status='SUSPENDED' ORDER BY p.id LIMIT 100")
    @org.apache.ibatis.annotations.ResultMap("pendingRecovery")
    List<PendingToolCall> findExecutionDecisionsToReconcile();

    /**
     * 找出内容审批终态但断点尚未消费、或断点已消费而任务仍挂起的记录。
     * 查询只选需要补偿的记录，避免历史终态挤占每轮批次。
     * @return 最多 100 条待对账审批
     */
    @Select("SELECT DISTINCT p.* FROM pending_tool_call p "
            + "JOIN task_snapshot t ON t.task_id=p.task_id "
            + "JOIN task_checkpoint c ON c.task_id=p.task_id "
            + "AND c.payload->>'pendingToolCallId'=CAST(p.id AS text) "
            + "WHERE p.agent_name='content' AND p.status IN ('EXECUTED','FAILED','REJECTED') "
            + "AND (c.status='SUSPENDED' OR (t.status='SUSPENDED' AND NOT EXISTS "
            + "(SELECT 1 FROM task_checkpoint waiting WHERE waiting.task_id=t.task_id AND waiting.status='SUSPENDED'))) "
            + "ORDER BY p.id LIMIT 100")
    List<PendingToolCall> findContentDecisionsToReconcile();

}
