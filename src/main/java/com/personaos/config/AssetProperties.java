package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 只暴露固定资产根目录/桶；请求不能改变文件系统路径、S3 endpoint 或凭据。 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.assets")
public class AssetProperties {
  private String mode = "filesystem";
  private String root = "data/assets";
  private String endpoint;
  private String bucket = "personaos-assets";
  private String accessKey;
  private String secretKey;
  private String region = "us-east-1";
}
