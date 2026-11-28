import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.ai.AiRouterService;
import com.personaos.ai.DeepSeekService;
import com.personaos.config.NetworkProperties;
import com.personaos.config.PersonaProperties;
import com.personaos.security.OutboundHttp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/**
 * 明确授权后运行的三人沟通画像入口：复用生产路由，但不启动消息消费者或数据库任务。
 *
 * <p>只接受固定 schema 的粗化统计。输入没有可透传提示词、姓名、账号或原文的字段；
 * 出口固定为 DeepSeek，供应方列表仅含 DeepSeek，故路由失败不能回退到未经授权的网站。
 * 此入口不属于默认构建测试，只有显式执行 main 才产生调用费用。凭据仅从子进程环境读取。
 */
public final class MinimizedProfileRun {
  private static final Set<String> BANDS = Set.of("0", "1-4", "5-9", "10-19", "20-49",
      "50-99", "100-199", "200-499", "500-999", "1000-1999", "2000-4999", "5000-9999",
      "10000-19999", "20000-49999", "50000+");
  private static final Set<String> COUNTS = Set.of("totalMessages", "contactTextMessages",
      "activeDays", "messagesLast30Days", "messagesLast90Days", "topicEligibleTexts");
  private static final Set<String> TOPICS = Set.of("软件与技术", "人工智能", "学习交流", "游戏娱乐",
      "运动休闲", "影音阅读", "出行安排", "日常饮食", "工作协作");
  private static final String SYSTEM = """
      你是谨慎的沟通观察助手。只依据用户提供的粗化统计生成一份中文、待审核的沟通画像。
      这些数据没有聊天原文：绝不能假装读过完整对话，也不能补充情节、身份、姓名、职业、地址或关系类型。
      不推断健康、财务、政治、宗教、性取向、心理诊断；不做MBTI或大五人格评分，不作内向外向等人格定论。
      消息多不等于关心、信任或亲密；短句不等于偏好短回复、没耐心或高效率。
      发言时段不是作息、空闲时段或联系许可；发言比例不是谁主动，也不是谁更投入。
      topicSignal来自对方文本的关键词匹配，不是语义理解。低命中比例必须明说线索稀疏，不能称主要兴趣。
      计数为区间，比例取整，可能相加不等于100。不得计算精确增长或回复速度。
      区分事实、替代解释与可尝试的建议。每个观察/解释/建议引用输入F编号，不能新增证据。
      写得具体但克制；允许解释为空。建议给可执行的小动作和可验证方式，不操纵、不替对方作决定。
      仅输出JSON，无Markdown围栏。严格字段：
      {"code":"输入code","summary":"120字内概括证据及限制",
       "observations":[{"text":"观察与适用范围","evidence":["F01"]}],
       "hypotheses":[{"text":"待验证解释，写明也可能是什么","evidence":["F01"]}],
       "suggestions":[{"text":"可尝试的方法及验证方式，不说对方一定喜欢","evidence":["F01"]}],
       "questions":["自然、非诱导的确认问题"],"limitations":["具体证据缺口"]}
      observations写3至5项，hypotheses写0至2项，suggestions写3至4项，questions写2项，limitations写3项。
      每项简洁，整份约600至900中文字。summary不得添加未被observations支持的结论。
      """;

  /**
   * 校验全包后顺序调用；成功结果按代号单独落盘，恢复时不重复调用已有成功对象。
   *
   * @param args 经白名单投影的JSON路径、私有输出目录；都不含凭据
   * @throws Exception 输入、凭据或模型失败时停止，调用方只记录异常类型，不打印数据
   */
  public static void main(String[] args) throws Exception {
    if (args.length != 2) throw new IllegalArgumentException("TWO_PATHS_REQUIRED");
    String key = System.getenv("PERSONAOS_AI_DEEPSEEK_API_KEY");
    if (key == null || key.isBlank()) throw new IllegalStateException("CREDENTIAL_REQUIRED");
    ObjectMapper json = new ObjectMapper();
    byte[] bytes = Files.readAllBytes(Path.of(args[0]));
    if (bytes.length > 32768) throw new IllegalArgumentException("INPUT_TOO_LARGE");
    JsonNode packet = json.readTree(bytes);
    fields(packet, Set.of("version", "profiles"));
    if (!"minimized-communication-v1".equals(packet.path("version").asText())
        || !packet.path("profiles").isArray() || packet.path("profiles").size() != 3)
      throw new IllegalArgumentException("INVALID_PACKET");
    Set<String> codes = new HashSet<>();
    for (JsonNode profile : packet.path("profiles")) {
      validateProfile(profile);
      if (!codes.add(profile.path("code").asText())) throw new IllegalArgumentException("DUPLICATE_CODE");
    }
    PersonaProperties config = new PersonaProperties();
    config.getAi().setActive("deepseek");
    config.getAi().getDeepseek().setApiKey(key);
    config.getAi().getDeepseek().setBaseUrl("https://api.deepseek.com/v1");
    config.getAi().getDeepseek().setModel("deepseek-chat");
    config.getAi().getDeepseek().setTemperature(0.0);
    config.getAi().getDeepseek().setMaxTokens(2600);
    var provider = new DeepSeekService(config, json, new OutboundHttp(new NetworkProperties()));
    var router = new AiRouterService(List.of(provider), config);
    Path output = Path.of(args[1]);
    Files.createDirectories(output);
    for (JsonNode profile : packet.path("profiles")) {
      String code = profile.path("code").asText();
      Path destination = output.resolve(code + ".json");
      if (Files.exists(destination)) {
        // 仅跳过已保存且对应相同输入的成功结果；不同数据不能沿用旧画像。
        JsonNode existing = json.readTree(Files.readAllBytes(destination));
        if (existing.path("success").asBoolean() && existing.path("input").equals(profile)) continue;
        throw new IllegalStateException("EXISTING_RESULT_CONFLICT");
      }
      long start = System.nanoTime();
      var result = router.chat(AiRouterService.ROUTE_DEEPSEEK_DEFAULT, SYSTEM, json.writeValueAsString(profile));
      var record = new LinkedHashMap<String, Object>();
      record.put("success", result.success());
      record.put("model", provider.model());
      record.put("route", result.route());
      record.put("inputTokens", result.inputTokens());
      record.put("outputTokens", result.outputTokens());
      record.put("elapsedMs", (System.nanoTime() - start) / 1_000_000);
      record.put("input", profile);
      record.put("response", result.reply());
      Files.writeString(destination, json.writerWithDefaultPrettyPrinter().writeValueAsString(record),
          StandardOpenOption.CREATE_NEW);
      if (!result.success()) throw new IllegalStateException("MODEL_UNAVAILABLE");
      System.out.println(code + ": MODEL_RESPONSE_SAVED");
    }
  }

  /** 拒绝任何未注册字段，防止自由文本或身份通过旁路字段出站。 */
  private static void fields(JsonNode node, Set<String> expected) {
    if (!node.isObject()) throw new IllegalArgumentException("OBJECT_REQUIRED");
    Set<String> actual = new HashSet<>();
    node.fieldNames().forEachRemaining(actual::add);
    if (!actual.equals(expected)) throw new IllegalArgumentException("UNEXPECTED_FIELDS");
  }

  /** 校验白名单值域；即使绕过Python准备步骤，也无法传入聊天正文。 */
  private static void validateProfile(JsonNode profile) {
    fields(profile, Set.of("code", "facts"));
    if (!Set.of("A", "B", "C").contains(profile.path("code").asText())
        || !profile.path("facts").isArray() || profile.path("facts").size() < 7
        || profile.path("facts").size() > 30) throw new IllegalArgumentException("INVALID_PROFILE");
    int index = 1;
    for (JsonNode fact : profile.path("facts")) {
      fields(fact, Set.of("id", "kind", "value"));
      if (!fact.path("id").asText().equals("F%02d".formatted(index++)))
        throw new IllegalArgumentException("INVALID_REFERENCE");
      String kind = fact.path("kind").asText();
      JsonNode value = fact.path("value");
      boolean valid;
      if (COUNTS.contains(kind)) valid = value.isTextual() && BANDS.contains(value.asText());
      else if (kind.equals("contactMessageSharePercentApprox")) valid = percentage(value);
      else if (kind.equals("twoWay")) valid = value.isBoolean();
      else if (kind.equals("dominantTextLength")) valid = Set.of("短句", "中等长度", "较长文本").contains(value.asText());
      else if (kind.equals("contactTextTimeShareApprox")) {
        fields(value, Set.of("period", "percent"));
        valid = Set.of("凌晨", "上午", "下午", "晚上").contains(value.path("period").asText())
            && percentage(value.path("percent"));
      } else if (kind.equals("topicSignal")) {
        fields(value, Set.of("topic", "hits", "days", "eligibleTextShare"));
        valid = TOPICS.contains(value.path("topic").asText()) && BANDS.contains(value.path("hits").asText())
            && BANDS.contains(value.path("days").asText())
            && Set.of("<1%", "1-5%", "5-20%", ">20%").contains(value.path("eligibleTextShare").asText());
      } else valid = false;
      if (!valid) throw new IllegalArgumentException("INVALID_FACT");
    }
  }

  /** 近似百分比必须为十的倍数，不接受任意文字或精确数字。 */
  private static boolean percentage(JsonNode node) {
    return node.isIntegralNumber() && node.asInt() >= 0 && node.asInt() <= 100 && node.asInt() % 10 == 0;
  }
}
