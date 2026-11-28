package com.personaos.security.tool;

import com.personaos.config.ToolSecurityProperties;
import com.personaos.security.RiskLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolRiskPolicyTest {

    private final ToolSecurityProperties properties = new ToolSecurityProperties();
    private final ToolRiskPolicy policy = new ToolRiskPolicy(properties);

    @Test
    void unknownToolFallsBackToDefaultRisk() {
        // 默认 L3：未登记的工具不会被自动执行。
        assertEquals(RiskLevel.L3_EXTERNAL_WRITE, policy.riskOf("some_unregistered_tool"));
    }

    @Test
    void explicitOverrideWins() {
        properties.getRiskOverrides().put("read_task_status", RiskLevel.L1_READ_PRIVATE);
        properties.getRiskOverrides().put("delete_file", RiskLevel.L4_DANGEROUS);

        assertEquals(RiskLevel.L1_READ_PRIVATE, policy.riskOf("read_task_status"));
        assertEquals(RiskLevel.L4_DANGEROUS, policy.riskOf("delete_file"));
    }

    @Test
    void blankToolNameUsesDefaultRisk() {
        properties.setDefaultRisk(RiskLevel.L4_DANGEROUS);
        assertEquals(RiskLevel.L4_DANGEROUS, policy.riskOf(null));
        assertEquals(RiskLevel.L4_DANGEROUS, policy.riskOf("  "));
    }
}
