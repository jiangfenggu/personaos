package com.personaos.dream;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;

/**
 * {@link DreamInsight} 的 MyBatis-Plus Mapper。
 *
 * <p>当前只使用 {@link BaseMapper} 的标准 CRUD 能力：
 * {@link DreamInsightService} 通过它插入新洞察、按条件查询洞察列表、按主键读取并更新
 * 审核状态。复杂查询暂时放在服务层用 {@code LambdaQueryWrapper} 组合，避免在第一版
 * 做梦机制中引入额外 XML 映射。</p>
 */
@Mapper
public interface DreamInsightMapper extends BaseMapper<DreamInsight> {
    /**
     * 原子创建待审核提醒，冲突时不破坏当前事务。
     * @param insight 由 DreamEngine 生成的洞察
     * @return 插入条数，重复为 0
     */
    @Insert("""
        INSERT INTO dream_insight(insight_type, source_refs, summary, proposed_action, confidence, review_status, created_at)
        VALUES(#{insightType}, #{sourceRefs,typeHandler=com.personaos.infra.JsonMapTypeHandler}, #{summary},
               #{proposedAction,typeHandler=com.personaos.infra.JsonMapTypeHandler}, #{confidence}, 'PENDING_REVIEW', #{createdAt})
        ON CONFLICT (insight_type, summary) WHERE review_status = 'PENDING_REVIEW' DO NOTHING
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertPending(DreamInsight insight);
}
