package com.personaos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 安全模块配置
 * * <p>对应 application.yml 中的 personaos.security 节点</p>
 *
 * @author PersonaOS contributors
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos.security")
public class SecurityProperties {

    /**
     * 是否启用安全过滤器
     */
    private boolean enabled = true;

    /**
     * 微信白名单（支持用户ID或群聊ID）
     * 初始化为空列表，防止空指针异常
     */
    private List<String> whitelist = new ArrayList<>();

    /**
     * 额外拦截关键词
     */
    private List<String> customBlacklist = new ArrayList<>();

    /**
     * 单条消息最大字符长度限制
     */
    private Integer maxContentLength = 2000;
}
