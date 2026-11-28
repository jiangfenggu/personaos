package com.personaos.feishu;

import com.lark.oapi.ws.Client;
import com.personaos.config.PersonaProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 官方 SDK 管理飞书长连接与重连；应用启动不等待外部平台，关闭时释放连接和启动线程。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class FeishuConnection {
  private final PersonaProperties properties;
  private final FeishuInboundService inbound;
  private final ExecutorService executor =
      Executors.newSingleThreadExecutor(
          r -> {
            var t = new Thread(r, "feishu-connect");
            t.setDaemon(true);
            return t;
          });
  private volatile Client client;

  @PostConstruct
  public void start() {
    var c = properties.getFeishu();
    if (!c.isInboundEnabled() || !"websocket".equals(c.getInboundMode())) return;
    if (c.getAppId() == null || c.getAppSecret() == null)
      throw new IllegalStateException("Feishu inbound requires app credentials");
    client =
        new Client.Builder(c.getAppId(), c.getAppSecret())
            .eventHandler(inbound.dispatcher())
            .autoReconnect(true)
            .build();
    executor.submit(
        () -> {
          try {
            client.start();
          } catch (Exception e) {
            log.warn(
                "[feishu] connection unavailable failureType={}", e.getClass().getSimpleName());
          }
        });
  }

  @PreDestroy
  public void close() {
    if (client != null) client.close();
    executor.shutdownNow();
  }
}
