package com.personaos.security.tool;

import com.personaos.security.RiskLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApprovalPolicyTest {

    private final ApprovalPolicy policy = new ApprovalPolicy();

    @Test
    void readOnlyRisksAreAllowed() {
        assertEquals(ToolDecision.ALLOW, policy.decide(RiskLevel.L0_READ_PUBLIC));
        assertEquals(ToolDecision.ALLOW, policy.decide(RiskLevel.L1_READ_PRIVATE));
    }

    @Test
    void writeRisksRequireApproval() {
        assertEquals(ToolDecision.REQUIRE_APPROVAL, policy.decide(RiskLevel.L2_GENERATE_DRAFT));
        assertEquals(ToolDecision.REQUIRE_APPROVAL, policy.decide(RiskLevel.L3_EXTERNAL_WRITE));
    }

    @Test
    void dangerousRiskIsDenied() {
        assertEquals(ToolDecision.DENY, policy.decide(RiskLevel.L4_DANGEROUS));
    }

    @Test
    void unknownRiskIsConservativelyGatedByApproval() {
        assertEquals(ToolDecision.REQUIRE_APPROVAL, policy.decide(null));
    }
}
