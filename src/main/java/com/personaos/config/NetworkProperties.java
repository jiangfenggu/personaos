package com.personaos.config;

import java.util.*;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 私网目的地需要服务端显式配置；管理 API 中提供 URL 不等于扩大网络访问域。 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.network")
public class NetworkProperties {
  private List<String> allowedPrivateHosts =
      new ArrayList<>(
          List.of(
              "localhost", "127.0.0.1", "::1", "host.docker.internal", "media", "minio", "ollama"));
  private int maxResponseBytes = 2097152;
}
