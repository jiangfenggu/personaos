package com.personaos.research;

import com.personaos.config.ProactiveProperties;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 网络采集与候选提交分开：慢 RSS 不占据数据库事务或联系人行锁。 */
@Service
@RequiredArgsConstructor
public class ProactiveDiscoveryService {
  private final ProactiveProperties config;
  private final ProactiveSuggestionStore suggestions;
  private final List<ResearchSource> sources;

  @Scheduled(
      cron = "${personaos.proactive.cron:0 0 8 * * *}",
      zone = "${personaos.time-zone:Asia/Shanghai}")
  public void scheduled() {
    if (config.isEnabled()) scan();
  }

  public Map<String, Object> scan() {
    int proposed = 0;
    LocalDateTime now = LocalDateTime.now();
    for (var contact : suggestions.contacts()) {
      if (!Boolean.TRUE.equals(contact.get("enabled")) || contact.get("last_interaction") == null)
        continue;
      LocalDateTime last = ((java.sql.Timestamp) contact.get("last_interaction")).toLocalDateTime();
      if (last.isAfter(now.minusDays(Math.max(1, config.getInactivityDays())))) continue;
      String title = "联系提醒：" + contact.get("display_name");
      if (suggestions.propose(
          "CONTACT_REMINDER",
          "contact:" + contact.get("id"),
          title,
          "为联系人“" + contact.get("display_name") + "”准备一份联系建议和待审核问候文案，仅生成报告，不直接发送。",
          Map.of(
              "watchId",
              contact.get("id"),
              "lastInteraction",
              last.toString(),
              "reason",
              "超过关注联系人的未互动阈值"))) proposed++;
    }
    List<String> failures = new ArrayList<>();
    for (var source : sources)
      try {
        for (var item : source.collect(now.minusDays(1), now))
          for (String topic : config.getTopics()) {
            if (topic == null
                || topic.isBlank()
                || item.title() == null
                || !item.title().toLowerCase(Locale.ROOT).contains(topic.toLowerCase(Locale.ROOT)))
              continue;
            String sourceKey = Objects.toString(item.url(), item.sourceName() + ":" + item.title());
            if (suggestions.propose(
                "TOPIC_OPPORTUNITY",
                "topic:" + topic + ":" + sourceKey,
                "关注主题：" + item.title(),
                "根据来源“" + sourceKey + "”研究主题“" + topic + "”，生成含来源和后续行动建议的报告。",
                Map.of(
                    "source",
                    Objects.toString(item.sourceName(), ""),
                    "title",
                    item.title(),
                    "url",
                    Objects.toString(item.url(), ""),
                    "matchedTopic",
                    topic))) proposed++;
          }
      } catch (Exception e) {
        failures.add(source.sourceName());
      }
    return Map.of("created", proposed, "failedSources", failures);
  }
}
