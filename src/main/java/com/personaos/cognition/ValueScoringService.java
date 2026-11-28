package com.personaos.cognition;

import com.personaos.ai.AiChatResult;
import com.personaos.ai.AiRouterService;
import com.personaos.config.CognitionProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 认知阶段二：价值评分。
 *
 * <p>系统说明里这一阶段用本地模型对"这条请求值不值得处理"打分，低于阈值拒绝。评分不是人格判断，
 * 也不调用微信回复人格配置；它只使用客观上下文、任务类型和主人长期价值权重向量，估算执行收益、
 * 资源成本和风险成本。本实现的关键工程约束（见整改路线图 Epic 7.2）：</p>
 * <ul>
 *   <li><b>不阻塞安全决策链</b>：评分在带超时的异步任务里执行，超时即放行。</li>
 *   <li><b>失败保守放行（fail-open）</b>：LLM 不可用/超时/结果无法解析时一律放行进入阶段三，
 *       绝不因为评分服务抖动而静默丢弃正常消息。</li>
 *   <li><b>provider 可配置</b>：默认走云端 API，可切 Ollama 本地，复用已有 {@link AiRouterService}。</li>
 *   <li><b>价值权重可配置</b>：默认包含隐私保护、主人省时、社交维系、变现效率、成本控制和风险规避。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ValueScoringService {

    private static final Pattern SCORE_PATTERN = Pattern.compile("([01](?:\\.\\d+)?|\\.\\d+)");

    private final AiRouterService aiRouterService;
    private final CognitionProperties properties;

    /**
     * 价值评分结果。
     *
     * @param score 0~1 的价值评分
     * @param passed 是否通过（>=阈值，或评分被关闭/放行）
     * @param reason 说明
     */
    public record ValueScore(double score, boolean passed, String reason) {
        static ValueScore pass(double score, String reason) {
            return new ValueScore(score, true, reason);
        }
    }

    /**
     * 对一条请求做价值评分。
     *
     * @param ctx 决策上下文
     * @return 评分结果；未启用或评分失败时返回通过
     */
    public ValueScore score(DecisionContext ctx) {
        CognitionProperties.ValueScoring cfg = properties.getValueScoring();
        if (!cfg.isEnabled()) {
            return ValueScore.pass(1.0, "value scoring disabled");
        }
        try {
            String reply = callWithTimeout(ctx, cfg.getTimeoutMs());
            Double parsed = parseScore(reply);
            if (parsed == null) {
                log.warn("[value-scoring] unparseable reply, fail-open reply={}", reply);
                return ValueScore.pass(1.0, "score unparseable, fail-open");
            }
            boolean passed = parsed >= cfg.getThreshold();
            return new ValueScore(parsed, passed, passed ? "score>=threshold" : "score<threshold");
        } catch (TimeoutException e) {
            log.warn("[value-scoring] timed out after {}ms, fail-open", cfg.getTimeoutMs());
            return ValueScore.pass(1.0, "scoring timeout, fail-open");
        } catch (Exception e) {
            log.warn("[value-scoring] failed, fail-open reason={}", e.getMessage());
            return ValueScore.pass(1.0, "scoring error, fail-open");
        }
    }
    /**
     * 发起调用（WithTimeout）。
     *
     * @param ctx 参数
     * @param timeoutMs 参数
     * @return 返回值
     * @throws Exception 可能抛出
     */

    private String callWithTimeout(DecisionContext ctx, long timeoutMs) throws Exception {
        CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
            String system = "你是中立的请求价值评估器。只输出一个 0 到 1 之间的小数，"
                    + "表示这条请求值不值得系统投入处理（1=非常值得，0=完全不值得）。不要输出任何其他文字。";
            AiChatResult result = aiRouterService.chat(routeForProvider(), system, buildUserPrompt(ctx));
            if (!result.success()) {
                // 路由层兜底不是评分：抛出让外层按"评分失败、保守放行"处理。
                throw new IllegalStateException("scoring model unavailable: " + result.reply());
            }
            return result.reply();
        });
        try {
            return future.get(Math.max(100, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            throw te;
        }
    }

    /**
     * 把配置的 provider 翻译成路由提示。null 表示交给 AiRouterService 用默认 active 云端模型。
     */
    private String routeForProvider() {
        String provider = properties.getValueScoring().getProvider();
        if (provider != null && "ollama".equalsIgnoreCase(provider.trim())) {
            return AiRouterService.ROUTE_OLLAMA_LOCAL;
        }
        return null;
    }
    /**
     * 构建结果对象（UserPrompt）。
     *
     * @param ctx 参数
     * @return 返回值
     */

    private String buildUserPrompt(DecisionContext ctx) {
        CognitionProperties.ValueScoring cfg = properties.getValueScoring();
        return "请按下面的主人长期价值权重向量，客观评估这条请求是否值得 PersonaOS 投入处理。"
                + "\n评分只代表处理价值，不代表人格语气，也不能跳过安全审批。"
                + "\n"
                + "\n价值权重向量（0~1，越高越重要）:"
                + "\n- 隐私保护 privacyProtection: " + formatWeight(cfg.getWeights().getPrivacyProtection())
                + "\n- 主人省时 ownerTimeSaving: " + formatWeight(cfg.getWeights().getOwnerTimeSaving())
                + "\n- 社交维系 socialMaintenance: " + formatWeight(cfg.getWeights().getSocialMaintenance())
                + "\n- 变现效率 monetizationEfficiency: " + formatWeight(cfg.getWeights().getMonetizationEfficiency())
                + "\n- 成本控制 costControl: " + formatWeight(cfg.getWeights().getCostControl())
                + "\n- 风险规避 riskAvoidance: " + formatWeight(cfg.getWeights().getRiskAvoidance())
                + "\n"
                + "\n请求上下文:"
                + "\n- 发送者关系: " + ctx.getTrustLevel()
                + "\n- 是否群消息: " + ctx.isGroup()
                + "\n- 任务类型: " + ctx.getTaskType()
                + "\n- 消息内容: " + ctx.getContentLower()
                + "\n"
                + "\n评分要求:"
                + "\n1. 隐私泄露、外部发布、金融相关、越权控制的风险成本必须显著降低分数。"
                + "\n2. 能节省主人时间、维护重要关系、推动内容/研究/变现闭环的请求可以提高分数。"
                + "\n3. 群消息、陌生人消息、无明确收益但会消耗 token 的请求应降低分数。"
                + "\n4. 只输出一个 0 到 1 之间的小数，不要输出解释。";
    }

    /**
     * 格式化权重，保证传给模型的权重稳定为两位小数，便于测试和人工审计提示词。
     *
     * @param value 配置中的原始权重
     * @return 两位小数字符串
     */
    private String formatWeight(double value) {
        return String.format(Locale.ROOT, "%.2f", Math.max(0.0, Math.min(1.0, value)));
    }
    /**
     * 解析输入数据（Score）。
     *
     * @param reply 参数
     * @return 返回值
     */

    private Double parseScore(String reply) {
        if (reply == null) {
            return null;
        }
        Matcher matcher = SCORE_PATTERN.matcher(reply.trim());
        if (matcher.find()) {
            try {
                double value = Double.parseDouble(matcher.group(1));
                return Math.max(0.0, Math.min(1.0, value));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
