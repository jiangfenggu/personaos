package com.personaos.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.personaos.config.PersonaProperties;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AiRouterServiceTest {

  @Test
  void fallbackUsageDoesNotPretendTheFailedAttemptConsumedNothing() {
    PersonaProperties configuration = new PersonaProperties();
    configuration.getAi().setActive("deepseek");
    AiProvider first = org.mockito.Mockito.mock(AiProvider.class),
        second = org.mockito.Mockito.mock(AiProvider.class);
    org.mockito.Mockito.when(first.providerName()).thenReturn("deepseek");
    org.mockito.Mockito.when(first.routeName()).thenReturn("DEEPSEEK_DEFAULT");
    org.mockito.Mockito.when(second.providerName()).thenReturn("openai");
    org.mockito.Mockito.when(second.routeName()).thenReturn("OPENAI");
    org.mockito.Mockito.when(first.supports(org.mockito.ArgumentMatchers.any())).thenReturn(true);
    org.mockito.Mockito.when(second.supports(org.mockito.ArgumentMatchers.any())).thenReturn(true);
    org.mockito.Mockito.when(first.complete(org.mockito.ArgumentMatchers.any()))
        .thenThrow(new IllegalStateException("response lost after dispatch"));
    org.mockito.Mockito.when(second.complete(org.mockito.ArgumentMatchers.any()))
        .thenReturn(new AiCompletion("valid fallback", 10L, 5L));
    var result =
        new AiRouterService(List.of(first, second), configuration).chat(null, "system", "test");
    assertTrue(result.success());
    assertEquals("valid fallback", result.reply());
    org.junit.jupiter.api.Assertions.assertNull(result.inputTokens());
    org.junit.jupiter.api.Assertions.assertNull(result.outputTokens());
  }

  private final PersonaProperties properties = new PersonaProperties();

  @Test
  void suggestedClaudeRouteUsesClaudeProvider() {
    FakeProvider claude =
        new FakeProvider("claude", AiRouterService.ROUTE_CLAUDE_DIRECT, "claude-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(deepseek, claude), properties);

    AiChatResult result = router.chat(AiRouterService.ROUTE_CLAUDE_DIRECT, "system", "hello");

    assertEquals("claude-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_CLAUDE_DIRECT, result.route());
  }

  @Test
  void preferredProviderFailureFallsBackToAvailableProvider() {
    properties.getAi().setActive("claude");
    FakeProvider claude =
        new FakeProvider("claude", AiRouterService.ROUTE_CLAUDE_DIRECT, "unused", true, true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(claude, deepseek), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("deepseek-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_DEEPSEEK_DEFAULT, result.route());
  }

  @Test
  void activeOllamaUsesLocalProvider() {
    properties.getAi().setActive("ollama");
    FakeProvider ollama =
        new FakeProvider("ollama", AiRouterService.ROUTE_OLLAMA_LOCAL, "local-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(deepseek, ollama), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("local-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_OLLAMA_LOCAL, result.route());
  }

  @Test
  void activeGatewayPoolUsesDynamicPoolProvider() {
    properties.getAi().setActive("gateway_pool");
    FakeProvider gatewayPool =
        new FakeProvider("gateway_pool", AiRouterService.ROUTE_GATEWAY_POOL, "gateway-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(deepseek, gatewayPool), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("gateway-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_GATEWAY_POOL, result.route());
  }

  @Test
  void activeOpenAiUsesOpenAiProvider() {
    properties.getAi().setActive("openai");
    FakeProvider openai =
        new FakeProvider("openai", AiRouterService.ROUTE_OPENAI, "openai-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(deepseek, openai), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("openai-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_OPENAI, result.route());
  }

  @Test
  void activeGeminiUsesGeminiProvider() {
    properties.getAi().setActive("gemini");
    FakeProvider gemini =
        new FakeProvider("gemini", AiRouterService.ROUTE_GEMINI, "gemini-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(deepseek, gemini), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("gemini-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_GEMINI, result.route());
  }

  @Test
  void activeGlmUsesGlmProvider() {
    properties.getAi().setActive("glm");
    FakeProvider glm = new FakeProvider("glm", AiRouterService.ROUTE_GLM, "glm-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(deepseek, glm), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("glm-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_GLM, result.route());
  }

  @Test
  void fallbackOrderDoesNotDependOnProviderInjectionOrder() {
    properties.getAi().setActive("claude");
    FakeProvider claude =
        new FakeProvider("claude", AiRouterService.ROUTE_CLAUDE_DIRECT, "unused", true, true);
    FakeProvider openai =
        new FakeProvider("openai", AiRouterService.ROUTE_OPENAI, "openai-reply", true);
    FakeProvider deepseek =
        new FakeProvider(
            "deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "deepseek-reply", true);
    AiRouterService router = new AiRouterService(List.of(openai, claude, deepseek), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertEquals("deepseek-reply", result.reply());
    assertEquals(AiRouterService.ROUTE_DEEPSEEK_DEFAULT, result.route());
  }

  @Test
  void unavailableProvidersReturnStructuredFailure() {
    FakeProvider deepseek =
        new FakeProvider("deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "unused", false);
    AiRouterService router = new AiRouterService(List.of(deepseek), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    // 关键断言：失败以 success=false 表达，调用方不再需要匹配兜底文案字符串。
    assertFalse(result.success());
    assertEquals(AiRouterService.ROUTE_DEEPSEEK_DEFAULT, result.route());
  }

  @Test
  void successfulReplyIsMarkedSuccess() {
    FakeProvider deepseek =
        new FakeProvider("deepseek", AiRouterService.ROUTE_DEEPSEEK_DEFAULT, "hi", true);
    AiRouterService router = new AiRouterService(List.of(deepseek), properties);

    AiChatResult result = router.chat(null, "system", "hello");

    assertTrue(result.success());
  }

  private static class FakeProvider implements AiProvider {
    private final String providerName;
    private final String routeName;
    private final String reply;
    private final boolean available;
    private final boolean fail;

    private FakeProvider(String providerName, String routeName, String reply, boolean available) {
      this(providerName, routeName, reply, available, false);
    }

    private FakeProvider(
        String providerName, String routeName, String reply, boolean available, boolean fail) {
      this.providerName = providerName;
      this.routeName = routeName;
      this.reply = reply;
      this.available = available;
      this.fail = fail;
    }

    @Override
    public String providerName() {
      return providerName;
    }

    @Override
    public String routeName() {
      return routeName;
    }

    @Override
    public String model() {
      return providerName + "-model";
    }

    @Override
    public boolean cloud() {
      return true;
    }

    @Override
    public Set<AiCapability> capabilities() {
      return Set.of(AiCapability.CHAT);
    }

    @Override
    public boolean supports(AiRequest request) {
      return available && AiProvider.super.supports(request);
    }

    @Override
    public String chat(AiRequest request) {
      if (fail) {
        throw new IllegalStateException("provider down");
      }
      return reply;
    }
  }
}
