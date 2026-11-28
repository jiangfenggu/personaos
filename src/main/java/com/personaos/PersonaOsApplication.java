package com.personaos;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * PersonaOS 启动入口
 *
 * <p>第一周目标： 微信消息 → 安全过滤 → 认知决策 → 生成草稿 → 推给你确认 → 发送
 *
 * @author PersonaOS contributors
 */
@Slf4j
@SpringBootApplication
public class PersonaOsApplication {
  /**
   * 应用启动入口。
   *
   * @param args 命令行参数
   */
  public static void main(String[] args) {
    SpringApplication.run(PersonaOsApplication.class, args);
    log.info("=========================================");
    log.info("  PersonaOS 启动成功，等待微信消息...");
    log.info("=========================================");
  }
}
