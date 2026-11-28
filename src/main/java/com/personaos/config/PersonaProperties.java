package com.personaos.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.stereotype.Component;

/**
 * PersonaOS 业务配置。
 *
 * <p>该类统一绑定 {@code personaos.*} 下的业务配置项，承载 AI、人格、 主人身份、微信网关以及多通道发送等能力。安全模块的专用配置仍由 {@link
 * SecurityProperties} 负责，这里保留 {@link SecurityConfig} 仅用于兼容项目里仍在使用的旧结构。
 */
@Data
@Component
@ConfigurationProperties(prefix = "personaos")
public class PersonaProperties {

  /** AI 模型相关配置。 */
  @NestedConfigurationProperty private AiConfig ai = new AiConfig();

  /** 人格提示词配置。 */
  private PersonaConfig persona = new PersonaConfig();

  /** 兼容旧结构的安全配置。 */
  private SecurityConfig security = new SecurityConfig();

  /** 主人跨平台身份配置。 */
  private OwnerConfig owner = new OwnerConfig();

  /** 微信接入配置。 */
  private WechatConfig wechat = new WechatConfig();

  /** Telegram 接入配置。 */
  private TelegramConfig telegram = new TelegramConfig();

  /** 飞书接入配置。 */
  private FeishuConfig feishu = new FeishuConfig();

  /** 草稿审批配置。 */
  private Draft draft = new Draft();

  /** 内容 Agent 编排配置。 */
  private ContentConfig content = new ContentConfig();

  /** 联系人画像外部分析配置。 */
  private ProfileAnalysisConfig profileAnalysis = new ProfileAnalysisConfig();

  /** 密钥加密配置。 */
  private SecretsConfig secrets = new SecretsConfig();

  @Data
  public static class Draft {
    /** 草稿在 Redis 中的 TTL，单位分钟。 */
    private Integer timeoutMinutes = 30;
  }

  @Data
  public static class ContentConfig {
    /** 视频合成 MCP 工具名。未知工具会进入审批队列，不会自动执行。 */
    private String videoToolName = "content_generate_video";

    /** 内容发布 MCP 工具名。发布属于外部写操作，必须审批。 */
    private String publishToolName = "content_publish";

    /** 默认发布平台，仅作为工具参数传递。 */
    private String defaultPlatform = "draft";
  }

  @Data
  public static class AiConfig {
    /** 当前默认 AI 路由。 */
    private String active = "deepseek";

    private ClaudeConfig claude = new ClaudeConfig();

    private OpenAiConfig openai = new OpenAiConfig();

    private DeepSeekConfig deepseek = new DeepSeekConfig();

    private GeminiConfig gemini = new GeminiConfig();

    private GlmConfig glm = new GlmConfig();

    private OllamaConfig ollama = new OllamaConfig();

    private GatewayPoolConfig gatewayPool = new GatewayPoolConfig();

    @Data
    public static class ClaudeConfig {
      private String apiKey;
      private String model = "claude-3-haiku-20240307";
      private Integer maxTokens = 1000;
    }

    @Data
    public static class OpenAiConfig {
      /** OpenAI API Key。为空时该 provider 自动跳过。 */
      private String apiKey;

      /** OpenAI-compatible 基础地址，默认官方 v1 地址。 */
      private String baseUrl = "https://api.openai.com/v1";

      /** 默认聊天模型。 */
      private String model = "gpt-4o-mini";

      /** 单次调用超时时间，单位毫秒。 */
      private Integer timeoutMs = 60000;
    }

    @Data
    public static class DeepSeekConfig {
      private String apiKey;
      private String baseUrl = "https://api.deepseek.com/v1";
      private String model = "deepseek-chat";
      private Integer maxTokens = 2048;
      private Double temperature = 0.7;
    }

    @Data
    public static class GeminiConfig {
      /** Google Gemini API Key。为空时该 provider 自动跳过。 */
      private String apiKey;

      /** Gemini 基础地址。 */
      private String baseUrl = "https://generativelanguage.googleapis.com/v1beta";

      /** 默认聊天模型。 */
      private String model = "gemini-1.5-flash";

      /** 单次调用超时时间，单位毫秒。 */
      private Integer timeoutMs = 60000;
    }

    @Data
    public static class GlmConfig {
      /** 智谱 GLM API Key。为空时该 provider 自动跳过。 */
      private String apiKey;

      /** 智谱 OpenAI-compatible 基础地址。 */
      private String baseUrl = "https://open.bigmodel.cn/api/paas/v4";

      /** 默认聊天模型。 */
      private String model = "glm-4-flash";

      /** 单次调用超时时间，单位毫秒。 */
      private Integer timeoutMs = 60000;
    }

    @Data
    public static class OllamaConfig {
      private boolean enabled = false;
      private String baseUrl = "http://localhost:11434";
      private String chatModel = "qwen2.5:7b";
      private String embeddingModel = "nomic-embed-text";
      private Integer timeoutSeconds = 60;
    }

    @Data
    public static class GatewayPoolConfig {
      /** 是否启用数据库动态中转池。 */
      private boolean enabled = true;

      /** 单次聊天最多尝试的中转数量。 */
      private Integer maxAttempts = 3;

      /** endpoint 连续失败到该阈值后进入熔断。 */
      private Integer failureThreshold = 3;

      /** 熔断持续时间，单位秒。 */
      private Integer circuitOpenSeconds = 120;

      /** 手动新增 endpoint 时的默认超时时间，单位毫秒。 */
      private Integer defaultTimeoutMs = 30000;
    }
  }

  @Data
  public static class SecretsConfig {
    /** 用于加密数据库中敏感密钥的主密钥，生产环境必须通过环境变量注入。 */
    private String masterKey;
  }

  @Data
  public static class PersonaConfig {
    private String name = "PersonaOS";
    private String style = "专业、简洁";
    private String systemPrompt;
    private List<String> rules = new ArrayList<>();
  }

  @Data
  public static class ProfileAnalysisConfig {
    /** 是否启用外部专业人格/画像分析服务。 */
    private boolean enabled = false;

    /** 服务名称，仅用于请求元数据和日志区分，例如 apply-magic-sauce、receptiviti、sentino。 */
    private String provider = "custom";

    /** 外部分析服务入口；为空时不会发起请求。 */
    private String endpoint;

    /** 外部分析服务 API Key；部分自建网关可为空。 */
    private String apiKey;

    /** 外部调用超时时间，单位毫秒。 */
    private Integer timeoutMs = 3000;

    /** 累计文本达到该长度后才调用外部分析，避免单句聊天误判。 */
    private Integer minTextLength = 600;
  }

  @Data
  public static class SecurityConfig {
    private boolean enabled = true;
    private List<String> whitelist = new ArrayList<>();
  }

  @Data
  public static class OwnerConfig {
    /** 主人默认接收通知的消息通道。 */
    private String defaultChannel = "WECHAT";

    /** 各平台上的主人外部 ID，key 使用大写通道名。 */
    private Map<String, String> identities = new HashMap<>();
  }

  @Data
  public static class WechatConfig {
    /** 入站网关共享令牌，与外发地址及管理员令牌相互独立。 */
    private String inboundToken;

    /** 发送到本机网关的独立令牌；不复用入站或管理员凭据。 */
    private String gatewayToken;

    /** 新网关启用后要求请求 ID 匹配且 status=SENT；默认关闭以兼容旧网关。 */
    private boolean gatewayStrictResponse = false;

    /** 网关明确支持 requestId 幂等后才允许自动重试外发请求。 */
    private boolean gatewayIdempotent = false;

    private String gatewayUrl;
    private String ownerId;

    /** 微信网关单次发送超时时间，单位毫秒。 */
    private Integer sendTimeoutMs = 5000;

    /** 微信网关最大尝试次数，包含首次发送。 */
    private Integer maxRetries = 3;
  }

  @Data
  public static class TelegramConfig {
    private boolean inboundEnabled = false;
    private String inboundMode = "polling";
    private String webhookSecret;

    /** 是否启用 Telegram 通道。 */
    private boolean enabled = false;

    /** Telegram Bot Token，后续真实接入 Bot API 时使用。 */
    private String botToken;

    /** 发送接口基地址，默认指向 Telegram 官方 API。 */
    private String baseUrl = "https://api.telegram.org";

    /** Telegram 单次发送超时时间，单位毫秒。 */
    private Integer sendTimeoutMs = 5000;
  }

  @Data
  public static class FeishuConfig {
    private boolean inboundEnabled = false;
    private String inboundMode = "websocket";
    private String verificationToken;
    private String encryptKey;

    /** 是否启用飞书通道。 */
    private boolean enabled = false;

    /** 飞书自建应用 App ID。 */
    private String appId;

    /** 飞书自建应用 App Secret。 */
    private String appSecret;

    /** 发送接口基地址，默认指向飞书开放平台。 */
    private String baseUrl = "https://open.feishu.cn";

    /** 接收者 ID 类型，默认 open_id。可选 open_id、union_id、user_id、email、chat_id。 */
    private String receiveIdType = "open_id";

    /** 飞书单次发送超时时间，单位毫秒。 */
    private Integer sendTimeoutMs = 5000;
  }
}
