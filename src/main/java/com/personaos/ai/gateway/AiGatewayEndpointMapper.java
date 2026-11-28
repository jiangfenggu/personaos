package com.personaos.ai.gateway;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * ai_gateway_endpoint 表访问入口。
 */
@Mapper
public interface AiGatewayEndpointMapper extends BaseMapper<AiGatewayEndpoint> {

    /**
     * 原子记录一次成功：计数自增、失败清零、关闭熔断。
     *
     * <p>用数据库端 {@code success_count + 1} 而非读改写，并发调用不会互相覆盖。</p>
     *
     * @param id endpoint ID
     * @return 受影响行数
     */
    @Update("UPDATE ai_gateway_endpoint SET success_count = COALESCE(success_count, 0) + 1, "
            + "failure_count = 0, last_success_at = now(), circuit_status = 'CLOSED', "
            + "circuit_open_until = NULL, validation_status = 'VALID', updated_at = now() "
            + "WHERE id = #{id}")
    int recordSuccessAtomically(@Param("id") Long id);

    /**
     * 原子记录一次失败并返回累加后的失败计数。
     *
     * <p>PostgreSQL 的 {@code UPDATE ... RETURNING} 保证"自增 + 读回"是同一原子操作，
     * 调用方据返回值判断是否达到熔断阈值。</p>
     *
     * @param id endpoint ID
     * @return 更新后的 failure_count；endpoint 不存在时返回 null
     */
    @Select("UPDATE ai_gateway_endpoint SET failure_count = COALESCE(failure_count, 0) + 1, "
            + "last_failure_at = now(), updated_at = now() "
            + "WHERE id = #{id} RETURNING failure_count")
    Integer recordFailureAtomically(@Param("id") Long id);

    /**
     * 条件开启熔断：仅当失败计数仍达到阈值时才置 OPEN（并发的成功清零会让条件失效）。
     *
     * @param id endpoint ID
     * @param threshold 熔断阈值
     * @param openSeconds 熔断持续秒数
     * @return 受影响行数
     */
    @Update("UPDATE ai_gateway_endpoint SET circuit_status = 'OPEN', "
            + "circuit_open_until = now() + (#{openSeconds} * INTERVAL '1 second'), updated_at = now() "
            + "WHERE id = #{id} AND failure_count >= #{threshold}")
    int openCircuitIfThresholdReached(@Param("id") Long id,
                                      @Param("threshold") int threshold,
                                      @Param("openSeconds") int openSeconds);
}
