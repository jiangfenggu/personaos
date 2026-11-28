package com.personaos.security.tool;

import com.personaos.config.ToolSecurityProperties;
import com.personaos.security.RiskLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 工具到风险等级的判定策略。
 *
 * <p>判定优先级：显式配置（精确名）→ 显式配置（小写名）→ 默认风险。刻意不做基于关键词的
 * 启发式猜测——"read_file" 和 "delete_file" 都不含明显危险词却风险天差地别，猜测会引入
 * 误判。未登记的工具一律按配置的默认风险（默认 L3，需审批）处理，保证安全可预测。</p>
 */
@Service
@RequiredArgsConstructor
public class ToolRiskPolicy {

    private final ToolSecurityProperties properties;

    /**
     * 判定一个工具的风险等级。
     *
     * @param toolName 工具名称
     * @return 风险等级；工具名为空或未登记时返回配置的默认风险
     */
    public RiskLevel riskOf(String toolName) {
        if (!StringUtils.hasText(toolName)) {
            return properties.getDefaultRisk();
        }
        RiskLevel override = properties.getRiskOverrides().get(toolName);
        if (override == null) {
            override = properties.getRiskOverrides().get(toolName.toLowerCase(Locale.ROOT));
        }
        return override != null ? override : properties.getDefaultRisk();
    }
}
