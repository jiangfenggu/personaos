package com.personaos.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.personaos.config.PersonaProperties;
import com.personaos.infra.ApiProblemException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Telegram webhook 认证使用平台专用 secret token；不接受后台管理令牌代替。 */
@RestController
@RequestMapping("/api/telegram")
@RequiredArgsConstructor
public class TelegramWebhookController {
  private final PersonaProperties properties;
  private final TelegramInboundService inbound;

  @PostMapping("/webhook")
  public Map<String, Object> webhook(
      @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
      @RequestBody JsonNode update) {
    var config = properties.getTelegram();
    if (!config.isInboundEnabled()
        || !"webhook".equals(config.getInboundMode())
        || config.getWebhookSecret() == null
        || config.getWebhookSecret().isBlank())
      throw new ApiProblemException(503, "CHANNEL_DISABLED", "Telegram webhook 未配置");
    if (secret == null
        || !MessageDigest.isEqual(
            secret.getBytes(StandardCharsets.UTF_8),
            config.getWebhookSecret().getBytes(StandardCharsets.UTF_8)))
      throw new ApiProblemException(403, "INGRESS_DENIED", "Telegram webhook 认证失败");
    inbound.accept(update);
    return Map.of("ok", true);
  }
}
