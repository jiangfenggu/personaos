package com.personaos.memory.longterm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.memory.longterm.model.HypothesisRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;

/**
 * 假设规则候选访问入口。
 *
 * <p>只负责候选规则的读写。候选的生成来自进化引擎、确认来自治理接口，本 mapper 不承载业务逻辑。</p>
 */
@Mapper
public interface HypothesisRuleMapper extends BaseMapper<HypothesisRule> {
    /**
     * 梦境候选复用已有唯一键，冲突不使 PostgreSQL 事务失效。
     * @param rule 待创建候选
     * @return 插入为 1，已有同来源候选为 0
     */
    @Insert("""
        INSERT INTO hypothesis_rule(owner_id, rule_type, condition_key, condition_json, action_json, confidence, status, created_at)
        VALUES (#{ownerId}, #{ruleType}, #{conditionKey},
                #{conditionJson,typeHandler=com.personaos.infra.JsonMapTypeHandler},
                #{actionJson,typeHandler=com.personaos.infra.JsonMapTypeHandler}, #{confidence}, #{status}, #{createdAt})
        ON CONFLICT (owner_id, rule_type, condition_key) DO NOTHING
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertDreamCandidate(HypothesisRule rule);
}
