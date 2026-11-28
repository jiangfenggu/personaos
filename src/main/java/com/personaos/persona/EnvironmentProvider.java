package com.personaos.persona;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javax.xml.parsers.DocumentBuilderFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * 为 AI 提示词和聊天记录提供运行时环境上下文。
 *
 * <p>这个组件统一组装日期、时间、星期、地点、天气、节假日和今日新闻，避免不同调用方各自拼装 提示词上下文。时间字段来自当前 JVM 时区；位置来自本地配置；天气来自
 * WeatherAPI.com 并带 内存缓存；节假日来自公开节假日接口并缓存到次日零点；今日新闻通过公开 RSS 获取，并且采用 失败降级策略，避免外部网络问题阻断草稿生成。
 *
 * @author PersonaOS contributors
 */
@Slf4j
@Component
public class EnvironmentProvider {

  // 本地时间、外部请求和新闻抓取配置。常量名保留英文，便于 Java 代码中表达稳定含义。
  private static final ZoneId LOCAL_ZONE = ZoneId.systemDefault();
  private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
  private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss");
  private static final DateTimeFormatter LOCAL_TIME_FORMATTER =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
  private static final String WEATHER_API_URL = "https://api.weatherapi.com/v1/current.json";
  private static final String HOLIDAY_API_URL = "https://timor.tech/api/holiday/info/";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);
  private static final Duration NEWS_TIMEOUT = Duration.ofSeconds(8);
  private static final int NEWS_LIMIT = 5;
  private static final String WEATHER_UNAVAILABLE = "天气暂不可用。";
  private static final String HOLIDAY_UNAVAILABLE = "节假日信息暂不可用。";

  // 复用 HTTP 客户端，避免每次获取环境信息都重新创建连接配置。
  private final com.personaos.security.OutboundHttp network;

  public EnvironmentProvider(com.personaos.security.OutboundHttp network) {
    this.network = network;
  }

  private final ObjectMapper objectMapper = new ObjectMapper();

  // WeatherAPI.com 的密钥不写死在代码里，通过环境变量或配置文件注入。
  @Value("${personaos.weather.weatherapi.key:${PERSONAOS_WEATHERAPI_KEY:}}")
  private String weatherApiKey;

  // 当前默认位置来自配置；后续可以根据“我”或“对方”的画像切换。
  @Value("${personaos.location.name:${PERSONAOS_LOCATION_NAME:武汉}}")
  private String locationName;

  @Value("${personaos.location.latitude:${PERSONAOS_LOCATION_LATITUDE:30.5928}}")
  private String locationLatitude;

  @Value("${personaos.location.longitude:${PERSONAOS_LOCATION_LONGITUDE:114.3055}}")
  private String locationLongitude;

  // 天气查询位置可单独配置；为空时使用默认经纬度，避免城市重名。
  @Value("${personaos.weather.location:${PERSONAOS_WEATHER_LOCATION:}}")
  private String weatherLocation;

  // 天气缓存小时数。你的使用频率很低，默认 2 小时可以减少外部 API 调用。
  @Value("${personaos.weather.cache-hours:${PERSONAOS_WEATHER_CACHE_HOURS:2}}")
  private long weatherCacheHours;

  // 新闻 RSS 源默认使用 Google News 中文源；如需切换，可以通过配置改成其他 RSS 地址。
  @Value(
      "${personaos.news.rss-url:${PERSONAOS_NEWS_RSS_URL:https://news.google.com/rss?hl=zh-CN&gl=CN&ceid=CN:zh-Hans}}")
  private String newsRssUrl;

  private volatile CachedWeather cachedWeather;
  private volatile CachedHoliday cachedHoliday;
  private volatile CachedNews cachedNews;

  /**
   * 构建社交 AI 提示词使用的最新环境信息。
   *
   * @return 包含日期、时间、星期、地点、天气、节假日和今日新闻的环境信息
   */
  public Map<String, Object> getCurrentEnv() {
    Map<String, Object> env = new HashMap<>();
    LocalDateTime now = LocalDateTime.now(LOCAL_ZONE);

    env.put("date", now.format(DATE_FORMATTER));
    env.put("time", now.format(TIME_FORMATTER));
    env.put("localTime", now.format(LOCAL_TIME_FORMATTER));
    env.put("dayOfWeek", getChineseDayOfWeek(now.getDayOfWeek().getValue()));
    env.put("timezone", LOCAL_ZONE.getId());
    env.put("location", locationName);
    env.put("latitude", locationLatitude);
    env.put("longitude", locationLongitude);

    env.put("weather", getWeatherWithCache());
    env.put("holidayInfo", getHolidayWithCache(now.toLocalDate()));

    String todayNews = getTodayNewsWithCache(now.toLocalDate());
    env.put("todayNews", todayNews);
    env.put("hotTopics", todayNews);

    return env;
  }

  /**
   * 获取今日新闻。优先返回未过期的内存缓存，缓存过期后再请求 RSS。
   *
   * <p>新闻对社交回复只需要小时级新鲜度，不需要每次组装环境上下文都访问外部服务。缓存时长复用 天气缓存配置，默认 2 小时。
   *
   * @param today 当前本地日期
   * @return 格式化后的今日新闻标题列表；新闻不可用时返回降级文案
   */
  private String getTodayNewsWithCache(LocalDate today) {
    LocalDateTime now = LocalDateTime.now(LOCAL_ZONE);
    CachedNews cache = cachedNews;
    if (cache != null && cache.date().equals(today) && cache.expiresAt().isAfter(now)) {
      return cache.news();
    }

    String news = fetchTodayNews(today);
    cachedNews = new CachedNews(today, news, now.plusHours(normalizedWeatherCacheHours()));
    return news;
  }

  /**
   * 获取节假日信息。当天结果缓存到次日零点，避免一次会话多次触发外部请求。
   *
   * @param today 当前本地日期
   * @return 当前日期对应的节假日、周末或调休信息
   */
  private String getHolidayWithCache(LocalDate today) {
    LocalDateTime now = LocalDateTime.now(LOCAL_ZONE);
    CachedHoliday cache = cachedHoliday;
    if (cache != null && cache.date().equals(today) && cache.expiresAt().isAfter(now)) {
      return cache.holidayInfo();
    }

    String holidayInfo = fetchHolidayFromApi(today);
    cachedHoliday = new CachedHoliday(today, holidayInfo, today.plusDays(1).atStartOfDay());
    return holidayInfo;
  }

  /**
   * 请求中国节假日接口，并格式化为适合注入提示词的中文文本。
   *
   * <p>接口会返回节假日、周末、工作日和调休信息。外部字段名属于 API 协议，因此代码中保留英文， 但输出给 AI 的内容统一是中文。
   *
   * @param today 当前本地日期
   * @return 当前日期的节假日说明；请求失败时返回降级文案
   */
  private String fetchHolidayFromApi(LocalDate today) {
    try {
      URI uri = URI.create(HOLIDAY_API_URL + today.format(DATE_FORMATTER));
      HttpRequest request =
          HttpRequest.newBuilder(uri)
              .timeout(REQUEST_TIMEOUT)
              .header("User-Agent", "PersonaOS/0.1")
              .GET()
              .build();
      var response = network.send(request);
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        log.warn("[环境感知] 节假日接口返回异常状态码: {}", response.statusCode());
        return fallbackHoliday(today);
      }
      return formatHoliday(response.body(), today);
    } catch (Exception e) {
      log.warn("[环境感知] 获取节假日信息失败: {}", e.getClass().getSimpleName());
      return fallbackHoliday(today);
    }
  }

  /**
   * 将节假日接口响应格式化为中文摘要。
   *
   * @param responseBody 节假日接口返回的原始响应体
   * @param today 当前本地日期
   * @return 适合注入提示词的中文节假日摘要
   * @throws Exception 响应解析失败时抛出
   */
  private String formatHoliday(String responseBody, LocalDate today) throws Exception {
    JsonNode root = objectMapper.readTree(responseBody);
    if (root.path("code").asInt(-1) != 0) {
      return fallbackHoliday(today);
    }

    String date = today.format(DATE_FORMATTER);
    String dayOfWeek = getChineseDayOfWeek(today.getDayOfWeek().getValue());
    JsonNode holiday = root.path("holiday");
    JsonNode type = root.path("type");

    if (holiday.isObject()) {
      String holidayName = firstText(holiday.path("name").asText(), "节假日");
      boolean isHoliday = holiday.path("holiday").asBoolean(false);
      if (isHoliday) {
        return String.format("今天是 %s，%s，%s，法定节假日。", date, dayOfWeek, holidayName);
      }
      return String.format("今天是 %s，%s，%s，调休工作日。", date, dayOfWeek, holidayName);
    }

    String typeName = firstText(type.path("name").asText(), dayOfWeek);
    int typeValue = type.path("type").asInt(-1);
    if (typeValue == 1) {
      return String.format("今天是 %s，%s，周末，非法定节假日。", date, typeName);
    }
    return String.format("今天是 %s，%s，工作日，非法定节假日。", date, typeName);
  }

  /**
   * 构建节假日接口不可用时的本地降级说明。
   *
   * @param today 当前本地日期
   * @return 基于星期几推断出的中文节假日说明
   */
  private String fallbackHoliday(LocalDate today) {
    String date = today.format(DATE_FORMATTER);
    String dayOfWeek = getChineseDayOfWeek(today.getDayOfWeek().getValue());
    boolean weekend = today.getDayOfWeek().getValue() >= 6;
    String dayType = weekend ? "周末" : "工作日";
    return String.format("今天是 %s，%s，%s。%s", date, dayOfWeek, dayType, HOLIDAY_UNAVAILABLE);
  }

  /**
   * 获取天气信息。优先返回未过期的内存缓存，缓存过期后再请求 WeatherAPI.com。
   *
   * <p>这里不使用 Redis，是因为当前部署形态和请求频率都很低，单 JVM 内存缓存已经足够。后续如果 系统扩展为多实例部署，再把缓存迁移到 Redis。
   *
   * @return 当前天气摘要；天气服务不可用时返回降级文案
   */
  private String getWeatherWithCache() {
    LocalDateTime now = LocalDateTime.now(LOCAL_ZONE);
    CachedWeather cache = cachedWeather;
    if (cache != null && cache.expiresAt().isAfter(now)) {
      return cache.weather();
    }

    String weather = fetchWeatherFromApi();
    cachedWeather = new CachedWeather(weather, now.plusHours(normalizedWeatherCacheHours()));
    return weather;
  }

  /**
   * 请求 WeatherAPI.com 实时天气接口，并格式化为适合注入 AI 提示词的中文文本。
   *
   * <p>WeatherAPI.com 的接口参数仍使用英文协议名，例如 {@code current.json}、{@code q}、 {@code aqi} 和 {@code
   * lang}。这些字段属于外部 API 协议，代码中保留英文，但这里统一说明 它们的含义：{@code q} 是位置，{@code aqi=yes} 表示返回空气质量，{@code
   * lang=zh} 表示 尽量返回中文天气描述。
   *
   * @return 当前天气摘要；配置缺失、请求失败或响应异常时返回降级文案
   */
  private String fetchWeatherFromApi() {
    if (!StringUtils.hasText(weatherApiKey)) {
      log.warn("[环境感知] 未配置 WeatherAPI 密钥，跳过实时天气获取");
      return WEATHER_UNAVAILABLE;
    }

    try {
      URI uri =
          URI.create(
              WEATHER_API_URL
                  + "?key="
                  + encode(weatherApiKey)
                  + "&q="
                  + encode(weatherQuery())
                  + "&aqi=yes"
                  + "&lang=zh");
      HttpRequest request =
          HttpRequest.newBuilder(uri)
              .timeout(REQUEST_TIMEOUT)
              .header("User-Agent", "PersonaOS/0.1")
              .GET()
              .build();
      var response = network.send(request);
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        log.warn("[环境感知] WeatherAPI 返回异常状态码: {}", response.statusCode());
        return WEATHER_UNAVAILABLE;
      }
      return formatWeather(response.body());
    } catch (Exception e) {
      log.warn("[环境感知] 获取实时天气失败: {}", e.getClass().getSimpleName());
      return WEATHER_UNAVAILABLE;
    }
  }

  /**
   * 将 WeatherAPI.com 的响应内容格式化为中文天气摘要。
   *
   * @param responseBody WeatherAPI.com 返回的原始响应体
   * @return 适合注入提示词的中文天气摘要
   * @throws Exception 响应解析失败时抛出
   */
  private String formatWeather(String responseBody) throws Exception {
    JsonNode root = objectMapper.readTree(responseBody);
    JsonNode location = root.path("location");
    JsonNode current = root.path("current");
    if (current.isMissingNode() || current.isEmpty()) {
      return WEATHER_UNAVAILABLE;
    }

    String city = firstText(location.path("name").asText(), locationName);
    String condition = firstText(current.path("condition").path("text").asText(), "天气状况未知");
    String updatedAt = current.path("last_updated").asText("");
    double temperature = current.path("temp_c").asDouble();
    double feelsLike = current.path("feelslike_c").asDouble();
    int humidity = current.path("humidity").asInt();
    double precipitation = current.path("precip_mm").asDouble();
    double windSpeed = current.path("wind_kph").asDouble();
    double visibility = current.path("vis_km").asDouble();
    double uv = current.path("uv").asDouble();
    String airQuality = formatAirQuality(current.path("air_quality"));

    return String.format(
        "%s，%s，%.1f°C，体感%.1f°C，湿度%d%%，降水%.1fmm，风速%.1fkm/h，能见度%.1fkm，紫外线指数%.1f，空气质量%s，更新时间%s",
        city,
        condition,
        temperature,
        feelsLike,
        humidity,
        precipitation,
        windSpeed,
        visibility,
        uv,
        airQuality,
        updatedAt);
  }

  /**
   * 格式化空气质量信息。字段名来自 WeatherAPI.com 协议，因此代码中保留英文。
   *
   * @param airQuality WeatherAPI.com 的空气质量节点
   * @return 中文空气质量摘要
   */
  private String formatAirQuality(JsonNode airQuality) {
    if (airQuality == null || airQuality.isMissingNode() || airQuality.isEmpty()) {
      return "暂不可用";
    }
    double pm25 = airQuality.path("pm2_5").asDouble();
    int usEpaIndex = airQuality.path("us-epa-index").asInt();
    return String.format("PM2.5 %.1f，美国 EPA 指数 %d", pm25, usEpaIndex);
  }

  private long normalizedWeatherCacheHours() {
    if (weatherCacheHours < 1 || weatherCacheHours > 3) {
      return 2;
    }
    return weatherCacheHours;
  }

  private String firstText(String value, String fallback) {
    return StringUtils.hasText(value) ? value : fallback;
  }

  /**
   * 构建 WeatherAPI.com 的位置查询参数。
   *
   * <p>如果显式配置了天气查询位置，优先使用该位置；否则使用默认经纬度。经纬度比城市名更稳定， 后续接入联系人画像时也可以直接返回对方所在城市或经纬度。
   *
   * @return WeatherAPI.com 的位置查询参数
   */
  private String weatherQuery() {
    if (StringUtils.hasText(weatherLocation)) {
      return weatherLocation;
    }
    return locationLatitude + "," + locationLongitude;
  }

  private String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  /**
   * 从 RSS 获取今日新闻标题，并格式化为可以注入提示词的文本。
   *
   * <p>方法会优先选择 {@code pubDate} 落在本地日期内的新闻；如果 RSS 没有日期，或者当天没有
   * 新闻，则降级使用最新标题。任何获取或解析失败都会返回简短的中性占位文案，不把异常继续抛给 AI 生成流程。
   *
   * @param today 用于筛选新闻的本地日期
   * @return 格式化后的新闻标题列表；新闻不可用时返回占位文案
   */
  private String fetchTodayNews(LocalDate today) {
    try {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(newsRssUrl))
              .timeout(NEWS_TIMEOUT)
              .header("User-Agent", "PersonaOS/0.1")
              .GET()
              .build();
      var response = network.send(request);
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        log.warn("[环境感知] 新闻 RSS 返回异常状态码: {}", response.statusCode());
        return "今日新闻暂不可用。";
      }
      return parseNews(response.body(), today);
    } catch (Exception e) {
      log.warn("[环境感知] 获取今日新闻失败: {}", e.getClass().getSimpleName());
      return "今日新闻暂不可用。";
    }
  }

  /**
   * 将 RSS XML 解析成简短的编号新闻标题列表。
   *
   * @param rssBody 原始 RSS XML 响应体
   * @param today 用于优先选择当天新闻的本地日期
   * @return 格式化后的新闻标题列表；没有标题时返回占位文案
   * @throws Exception XML 解析失败时抛出
   */
  private String parseNews(String rssBody, LocalDate today) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);

    Document document =
        factory.newDocumentBuilder().parse(new InputSource(new StringReader(rssBody)));
    NodeList items = document.getElementsByTagName("item");

    StringBuilder sameDayHeadlines = new StringBuilder();
    StringBuilder fallbackHeadlines = new StringBuilder();
    int sameDayCount = 0;
    int fallbackCount = 0;

    for (int i = 0; i < items.getLength(); i++) {
      Element item = (Element) items.item(i);
      String title = childText(item, "title").orElse("").trim();
      if (title.isBlank()) {
        continue;
      }

      String normalizedTitle = normalizeHeadline(title);
      // RSS 的 pubDate 是英文协议字段，只在这里解析成系统本地日期。
      Optional<LocalDate> pubDate = childText(item, "pubDate").flatMap(this::parseRssDate);

      if (fallbackCount < NEWS_LIMIT) {
        fallbackCount++;
        appendHeadline(fallbackHeadlines, fallbackCount, normalizedTitle);
      }

      if (sameDayCount < NEWS_LIMIT && pubDate.filter(today::equals).isPresent()) {
        sameDayCount++;
        appendHeadline(sameDayHeadlines, sameDayCount, normalizedTitle);
      }

      if (sameDayCount >= NEWS_LIMIT && fallbackCount >= NEWS_LIMIT) {
        break;
      }
    }

    if (!sameDayHeadlines.isEmpty()) {
      return sameDayHeadlines.toString();
    }
    if (!fallbackHeadlines.isEmpty()) {
      return fallbackHeadlines.toString();
    }
    return "今日新闻暂不可用。";
  }

  private Optional<String> childText(Element item, String tagName) {
    NodeList nodes = item.getElementsByTagName(tagName);
    if (nodes.getLength() == 0 || nodes.item(0) == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(nodes.item(0).getTextContent());
  }

  /**
   * 解析输入数据（RssDate）。
   *
   * @param value 参数
   * @return 返回值
   */
  private Optional<LocalDate> parseRssDate(String value) {
    try {
      return Optional.of(
          ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
              .withZoneSameInstant(LOCAL_ZONE)
              .toLocalDate());
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
  }

  /**
   * 规范化输入值（Headline）。
   *
   * @param title 参数
   * @return 返回值
   */
  private String normalizeHeadline(String title) {
    return title.replaceAll("\\s+-\\s+[^-]+$", "").trim();
  }

  private void appendHeadline(StringBuilder builder, int index, String title) {
    if (!builder.isEmpty()) {
      builder.append('\n');
    }
    builder.append(index).append(". ").append(title);
  }

  private String getChineseDayOfWeek(int value) {
    String[] days = {"", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};
    return days[value];
  }

  /**
   * 天气内存缓存。
   *
   * @param weather 已格式化的天气摘要
   * @param expiresAt 缓存过期时间
   */
  private record CachedWeather(String weather, LocalDateTime expiresAt) {}

  /**
   * 节假日内存缓存。
   *
   * @param date 缓存对应的本地日期
   * @param holidayInfo 已格式化的节假日摘要
   * @param expiresAt 缓存过期时间
   */
  private record CachedHoliday(LocalDate date, String holidayInfo, LocalDateTime expiresAt) {}

  /**
   * 今日新闻内存缓存。
   *
   * @param date 缓存对应的本地日期
   * @param news 已格式化的新闻标题列表
   * @param expiresAt 缓存过期时间
   */
  private record CachedNews(LocalDate date, String news, LocalDateTime expiresAt) {}
}
