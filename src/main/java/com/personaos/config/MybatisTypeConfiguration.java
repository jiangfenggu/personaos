package com.personaos.config;

import com.baomidou.mybatisplus.autoconfigure.ConfigurationCustomizer;
import com.personaos.infra.UuidTypeHandler;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 在实体 ResultMap 构建前注册 UUID；只给字段加注解不能覆盖主键和自定义 Mapper 参数。 */
@Configuration
public class MybatisTypeConfiguration {
  @Bean
  public ConfigurationCustomizer uuidMapping() {
    return configuration ->
        configuration.getTypeHandlerRegistry().register(UUID.class, new UuidTypeHandler());
  }
}
