package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 认知内核配置。
 *
 * <p>当前承载阶段二"价值评分"的开关、provider 选择和价值权重向量。价值评分会对每条消息
 * 额外调用一次 LLM，因此默认<b>关闭</b>，避免在未准备好时给主链路增加成本和延迟；启用后默认
 * 走云端 API（{@code provider=api}），也可切换到本地 Ollama（{@code provider=ollama}）。</p>
 *
 * <p>权重向量来自 PersonaOS 的系统定义：系统决策必须客观中立，不能套用人格配置；权重只表达
 * 主人长期偏好的优先级，例如隐私保护、关系维系、变现效率等。{@code ValueScoringService}
 * 会把这些权重写入评分提示词，要求模型按结构化维度估算收益和成本。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.cognition")
public class CognitionProperties {

    private ValueScoring valueScoring = new ValueScoring();

    @Data
    public static class ValueScoring {
        /** 是否启用阶段二价值评分。默认关闭：行为与"直接通过"一致。 */
        private boolean enabled = false;
        /** 评分使用的 provider：api（默认，走 active 云端模型）| ollama（本地）。 */
        private String provider = "api";
        /** 通过阈值，评分低于该值则拒绝。 */
        private double threshold = 0.5;
        /** 单次评分超时毫秒。超时按保守策略放行，避免拖死安全决策链。 */
        private long timeoutMs = 2000;
        /** 价值评分使用的主人长期价值权重向量。 */
        private Weights weights = new Weights();
    }

    @Data
    public static class Weights {
        /** 隐私保护权重。越高表示越倾向拒绝泄露隐私、读取敏感信息或扩大数据暴露面的请求。 */
        private double privacyProtection = 0.95;
        /** 主人省时权重。越高表示越重视能否替主人减少重复劳动、上下文切换和手工确认成本。 */
        private double ownerTimeSaving = 0.85;
        /** 社交维系权重。越高表示越重视关系温度、回复必要性和对重要联系人体验的保护。 */
        private double socialMaintenance = 0.80;
        /** 变现效率权重。越高表示越重视内容生产、研究复盘、商业机会等能带来复利的任务。 */
        private double monetizationEfficiency = 0.70;
        /** 成本控制权重。越高表示越重视 token、外部 API、时间延迟和运维资源的消耗。 */
        private double costControl = 0.65;
        /** 风险规避权重。越高表示越重视金融、发布、外部写入、法律合规等高风险操作的谨慎处理。 */
        private double riskAvoidance = 0.90;
    }
}
