package com.personaos.config;

import java.util.*;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 主动发现仅生成建议；启用调度不会授予发送消息或发布内容的权限。 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.proactive")
public class ProactiveProperties {
  private boolean enabled = false;
  private int inactivityDays = 14;
  private int cooldownDays = 7;
  private int dailyLimit = 5;
  private List<String> topics = new ArrayList<>();
}
