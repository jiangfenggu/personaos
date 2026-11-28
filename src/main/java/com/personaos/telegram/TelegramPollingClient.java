package com.personaos.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.approval.risk.RiskReviewService;
import com.personaos.config.PersonaProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 本地长轮询不占用 Spring 的恢复任务调度线程。仅在消息已持久化接收后推进 offset；崩溃重投复用请求键。 Bot Token 会出现在 Telegram URL
 * 中，因此异常日志只记录类型，不输出请求对象或原始异常正文。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TelegramPollingClient {
  private final PersonaProperties properties;
  private final TelegramInboundService inbound;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final ScheduledExecutorService executor =
      Executors.newSingleThreadScheduledExecutor(
          r -> {
            var t = new Thread(r, "telegram-poll");
            t.setDaemon(true);
            return t;
          });
  private final OkHttpClient client =
      new OkHttpClient.Builder()
          .callTimeout(35, TimeUnit.SECONDS)
          .readTimeout(30, TimeUnit.SECONDS)
          .retryOnConnectionFailure(false)
          .followRedirects(false)
          .build();

  @PostConstruct
  public void start() {
    var c = properties.getTelegram();
    if (c.isInboundEnabled()
        && "polling".equals(c.getInboundMode())
        && c.getBotToken() != null
        && !c.getBotToken().isBlank())
      executor.scheduleWithFixedDelay(this::poll, 1, 2, TimeUnit.SECONDS);
  }

  @PreDestroy
  public void stop() {
    executor.shutdownNow();
    client.dispatcher().cancelAll();
    client.connectionPool().evictAll();
  }

  public void poll() {
    var c = properties.getTelegram();
    String key = "telegram:" + RiskReviewService.fingerprint(c.getBotToken());
    try {
      jdbc.update("INSERT INTO channel_cursor(channel_key) VALUES (?) ON CONFLICT DO NOTHING", key);
      long offset =
          jdbc.queryForObject(
              "SELECT cursor_value FROM channel_cursor WHERE channel_key=?", Long.class, key);
      String base = c.getBaseUrl().replaceAll("/+$", "");
      HttpUrl url =
          HttpUrl.get(base + "/bot" + c.getBotToken() + "/getUpdates")
              .newBuilder()
              .addQueryParameter("offset", String.valueOf(offset))
              .addQueryParameter("timeout", "25")
              .addQueryParameter("allowed_updates", "[\"message\"]")
              .build();
      try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
        if (!response.isSuccessful() || response.body() == null)
          throw new IllegalStateException("poll failed");
        byte[] bytes = response.body().byteStream().readNBytes(2097153);
        if (bytes.length > 2097152) throw new IllegalStateException("poll too large");
        var root = json.readTree(bytes);
        if (!root.path("ok").asBoolean() || !root.path("result").isArray())
          throw new IllegalStateException("poll invalid");
        for (var update : root.path("result")) {
          inbound.accept(update);
          jdbc.update(
              "UPDATE channel_cursor SET"
                  + " cursor_value=GREATEST(cursor_value,?),updated_at=CURRENT_TIMESTAMP WHERE"
                  + " channel_key=?",
              update.path("update_id").asLong() + 1,
              key);
        }
      }
    } catch (Exception e) {
      log.warn("[telegram] polling deferred failureType={}", e.getClass().getSimpleName());
    }
  }
}
