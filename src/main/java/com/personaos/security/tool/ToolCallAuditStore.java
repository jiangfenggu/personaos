package com.personaos.security.tool;

import com.personaos.security.RiskLevel;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 工具调用审计写入服务。 */
@Service
@RequiredArgsConstructor
public class ToolCallAuditStore {

  private final ToolCallAuditMapper mapper;

  /**
   * 记录一次工具裁决。
   *
   * @return 审计记录 ID
   */
  public Long record(ToolCallRequest request, RiskLevel risk, ToolDecision decision) {
    ToolCallAudit audit =
        ToolCallAudit.builder()
            .toolName(request.toolName())
            .taskId(request.taskId())
            .agentName(request.agentName())
            .argsSummary(request.argsSummary())
            .risk(risk == null ? null : risk.name())
            .decision(decision == null ? null : decision.name())
            .createdAt(LocalDateTime.now())
            .build();
    if (mapper.insert(audit) != 1 || audit.getId() == null)
      throw new IllegalStateException("tool authorization audit was not persisted");
    return audit.getId();
  }

  /**
   * 回填工具执行结果。
   *
   * @param auditId 审计记录 ID
   * @param outcome 执行结果
   */
  public void recordOutcome(Long auditId, String outcome) {
    if (auditId == null) {
      return;
    }
    ToolCallAudit audit = mapper.selectById(auditId);
    if (audit != null) {
      audit.setOutcome(outcome);
      mapper.updateById(audit);
    }
  }
}
