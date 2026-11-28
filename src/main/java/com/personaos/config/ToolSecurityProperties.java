package com.personaos.config;

import com.personaos.security.RiskLevel;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 工具调用安全配置（接入 MCP 前的动作级风险策略）。
 *
 * <p>{@code risk-overrides} 用显式映射声明已知工具的风险等级；未在表中的工具按
 * {@code default-risk} 处理。默认未知工具按 {@code L3_EXTERNAL_WRITE} 走审批，
 * 保证"只读先行、写操作后置"——任何没被显式登记为低风险的工具都不会被自动执行。</p>
 *
 * <p>配置示例：</p>
 * <pre>
 * personaos.tool:
 *   default-risk: L3_EXTERNAL_WRITE
 *   risk-overrides:
 *     list_models: L0_READ_PUBLIC
 *     read_task_status: L1_READ_PRIVATE
 *     send_message: L3_EXTERNAL_WRITE
 *     delete_file: L4_DANGEROUS
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.tool")
public class ToolSecurityProperties {

    /** 未在 overrides 中登记的工具的默认风险等级。 */
    private RiskLevel defaultRisk = RiskLevel.L3_EXTERNAL_WRITE;

    /** 工具名 → 风险等级的显式映射。 */
    private Map<String, RiskLevel> riskOverrides = new HashMap<>();
}
