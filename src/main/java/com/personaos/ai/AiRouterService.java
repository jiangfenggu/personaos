package com.personaos.ai;

import com.personaos.config.PersonaProperties;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * AI 路由服务。
 *
 * <p>路由器负责在 6 家核心供应方（DeepSeek、OpenAI、Claude、GLM、Gemini、Ollama） 和特殊动态中转池之间选择可用 Provider。它不拼接具体 HTTP
 * 报文，只做路由解析、 可用性筛选、失败 fallback 和调用结果标记。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiRouterService {

  public static final String ROUTE_DEEPSEEK_REASONING = "DEEPSEEK_REASONING";
  public static final String ROUTE_DEEPSEEK_DEFAULT = "DEEPSEEK_DEFAULT";
  public static final String ROUTE_OPENAI = "OPENAI";
  public static final String ROUTE_CLAUDE_DIRECT = "CLAUDE_DIRECT";
  public static final String ROUTE_GEMINI = "GEMINI";
  public static final String ROUTE_GLM = "GLM";
  public static final String ROUTE_OLLAMA_LOCAL = "OLLAMA_LOCAL";
  public static final String ROUTE_GATEWAY_POOL = "GATEWAY_POOL";

  private static final List<String> FALLBACK_PROVIDER_ORDER =
      List.of("deepseek", "openai", "claude", "glm", "gemini", "ollama", "gateway_pool");

  private final List<AiProvider> providers;
  private final PersonaProperties properties;

  /**
   * 发起一次聊天请求。
   *
   * <p>如果调用方提供 suggestedPath，则优先尝试该路由；否则使用 {@code personaos.ai.active}。首选 Provider 失败后，按确定性
   * fallback 顺序尝试其他已配置 Provider，避免 Spring Bean 注入顺序影响模型选择。
   * 本方法在数据库事务外调用；上层负责时间预算和持久化，线程中断后不继续尝试其他供应方。
   *
   * @param suggestedPath 建议路由，可为空
   * @param systemPrompt 系统提示词
   * @param userMessage 用户消息
   * @return 成功状态、回复、实际路由与已知用量；失败不伪造模型回复，用量不完整时保留 null
   */
  public AiChatResult chat(String suggestedPath, String systemPrompt, String userMessage) {
    AiRequest request = AiRequest.cloudChat(systemPrompt, userMessage);
    String preferredRoute = resolveRoute(suggestedPath);
    Optional<AiProvider> preferredProvider = findProvider(preferredRoute, request);

    if (preferredProvider.isPresent()) {
      AiProvider provider = preferredProvider.get();
      try {
        log.info(
            "[AI router] route={} provider={} model={}",
            preferredRoute,
            provider.providerName(),
            provider.model());
        return AiChatResult.ok(provider.complete(request), routeFor(preferredRoute, provider));
      } catch (Exception e) {
        log.warn(
            "[AI router] preferred provider failed route={} provider={} reason={}",
            preferredRoute,
            provider.providerName(),
            e.getMessage());
        return fallback(request, provider);
      }
    }

    return fallbackResult(request, null)
        .orElseGet(() -> AiChatResult.failure("AI 尚未配置可用模型，请检查 personaos.ai 配置", preferredRoute));
  }

  /**
   * 根据白名单路由找到具备本次请求能力的已配置供应方。
   *
   * @param route 已解析的路由标识，不是可执行类名或任意 URL
   * @param request 本次聊天所需能力与输入
   * @return 支持请求的供应方；缺少配置时返回空，由调用者决定回退
   */
  private Optional<AiProvider> findProvider(String route, AiRequest request) {
    String providerName = providerNameForRoute(route);
    return providers.stream()
        .filter(provider -> provider.providerName().equals(providerName))
        .filter(provider -> provider.supports(request))
        .findFirst();
  }

  private AiChatResult fallback(AiRequest request, AiProvider failedProvider) {
    if (Thread.currentThread().isInterrupted())
      return AiChatResult.failure("AI request interrupted", "unknown");
    return fallbackResult(request, failedProvider)
        .orElseGet(
            () ->
                AiChatResult.failure(
                    "AI 暂时不可用，请稍后再试",
                    failedProvider == null ? "unknown" : failedProvider.routeName()));
  }

  private Optional<AiChatResult> fallbackResult(AiRequest request, AiProvider failedProvider) {
    List<AiProvider> candidates = orderedCandidates(request, failedProvider);
    boolean priorFailure = failedProvider != null;

    for (AiProvider provider : candidates) {
      if (Thread.currentThread().isInterrupted()) return Optional.empty();
      try {
        log.info(
            "[AI router] fallback provider={} model={}", provider.providerName(), provider.model());
        var completion = provider.complete(request);
        // 前一次失败也可能已产生费用。只拿最后成功响应的 usage 作为整次请求用量，会低估预算；
        // 因而保留回复，但将总用量标为未知。不能用 0 代替供应方没有报告的测量。
        return Optional.of(
            priorFailure
                ? new AiChatResult(completion.text(), provider.routeName(), true)
                : AiChatResult.ok(completion, provider.routeName()));
      } catch (Exception e) {
        priorFailure = true;
        log.warn(
            "[AI router] fallback provider failed provider={} reason={}",
            provider.providerName(),
            e.getMessage());
      }
    }

    return Optional.empty();
  }

  /**
   * 接受已知路由提示，否则按服务端 active 配置选择默认路由。
   *
   * @param suggestedPath 调用方给出的可选路由；未知值不用于动态发现供应方
   * @return 白名单内的路由标识，配置未匹配时使用 DeepSeek 默认路由
   */
  private String resolveRoute(String suggestedPath) {
    if (ROUTE_DEEPSEEK_DEFAULT.equals(suggestedPath)
        || ROUTE_CLAUDE_DIRECT.equals(suggestedPath)
        || ROUTE_DEEPSEEK_REASONING.equals(suggestedPath)
        || ROUTE_OPENAI.equals(suggestedPath)
        || ROUTE_GEMINI.equals(suggestedPath)
        || ROUTE_GLM.equals(suggestedPath)
        || ROUTE_OLLAMA_LOCAL.equals(suggestedPath)
        || ROUTE_GATEWAY_POOL.equals(suggestedPath)) {
      return suggestedPath;
    }

    String active = properties.getAi().getActive();
    if (StringUtils.hasText(active) && "gateway_pool".equals(active.toLowerCase(Locale.ROOT))) {
      return ROUTE_GATEWAY_POOL;
    }
    if (StringUtils.hasText(active) && "openai".equals(active.toLowerCase(Locale.ROOT))) {
      return ROUTE_OPENAI;
    }
    if (StringUtils.hasText(active) && "ollama".equals(active.toLowerCase(Locale.ROOT))) {
      return ROUTE_OLLAMA_LOCAL;
    }
    if (StringUtils.hasText(active) && "claude".equals(active.toLowerCase(Locale.ROOT))) {
      return ROUTE_CLAUDE_DIRECT;
    }
    if (StringUtils.hasText(active) && "gemini".equals(active.toLowerCase(Locale.ROOT))) {
      return ROUTE_GEMINI;
    }
    if (StringUtils.hasText(active) && "glm".equals(active.toLowerCase(Locale.ROOT))) {
      return ROUTE_GLM;
    }
    return ROUTE_DEEPSEEK_DEFAULT;
  }

  private String providerNameForRoute(String route) {
    if (ROUTE_OPENAI.equals(route)) {
      return "openai";
    }
    if (ROUTE_CLAUDE_DIRECT.equals(route)) {
      return "claude";
    }
    if (ROUTE_GEMINI.equals(route)) {
      return "gemini";
    }
    if (ROUTE_GLM.equals(route)) {
      return "glm";
    }
    if (ROUTE_OLLAMA_LOCAL.equals(route)) {
      return "ollama";
    }
    if (ROUTE_GATEWAY_POOL.equals(route)) {
      return "gateway_pool";
    }
    return "deepseek";
  }

  private List<AiProvider> orderedCandidates(AiRequest request, AiProvider failedProvider) {
    return FALLBACK_PROVIDER_ORDER.stream()
        .map(
            name ->
                providers.stream()
                    .filter(provider -> provider.providerName().equals(name))
                    .findFirst())
        .flatMap(Optional::stream)
        .filter(
            provider ->
                failedProvider == null
                    || !provider.providerName().equals(failedProvider.providerName()))
        .filter(provider -> provider.supports(request))
        .toList();
  }

  private String routeFor(String preferredRoute, AiProvider provider) {
    if ("deepseek".equals(provider.providerName())
        && ROUTE_DEEPSEEK_REASONING.equals(preferredRoute)) {
      return ROUTE_DEEPSEEK_REASONING;
    }
    return provider.routeName();
  }
}
