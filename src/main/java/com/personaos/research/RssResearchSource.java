package com.personaos.research;

import com.personaos.config.ResearchProperties;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * 基于 RSS/Atom 的研究信息源实现。
 *
 * <p>该来源默认通过 {@code personaos.research.external.enabled=false} 关闭。开启后，
 * 它只读取已配置的订阅源，提取标题、链接、摘要、发布时间等轻量元数据，并最多返回 {@code maxItems} 条结果。它不持久化原始订阅源内容，也不调用任何 LLM。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RssResearchSource implements ResearchSource {

  private static final String SOURCE_NAME = "rss";
  private static final int MAX_DESCRIPTION_LENGTH = 180;

  private final ResearchProperties properties;
  private final com.personaos.security.OutboundHttp network;

  /**
   * 返回固定的信息源族名称。
   *
   * @return {@code rss}
   */
  @Override
  public String sourceName() {
    return SOURCE_NAME;
  }

  /**
   * 从已配置的 RSS 或 Atom 订阅源中采集条目。
   *
   * <p>外部采集总开关关闭、没有配置订阅源、或某个订阅源被单独关闭时，不会发起网络请求。 单个订阅源失败只会记录警告并跳过，避免影响其他来源。
   *
   * @param from 复盘窗口开始时间，包含该时间点
   * @param to 复盘窗口结束时间，不包含该时间点
   * @return 窗口内最新的订阅源条目，数量受配置上限限制
   */
  @Override
  public List<ResearchItem> collect(LocalDateTime from, LocalDateTime to) {
    ResearchProperties.External cfg = properties.getExternal();
    if (!cfg.isEnabled() || cfg.getRssFeeds().isEmpty()) {
      return List.of();
    }

    List<ResearchItem> items = new ArrayList<>();
    for (ResearchProperties.RssFeed sourceConfig : cfg.getRssFeeds()) {
      if (!sourceConfig.isEnabled() || !StringUtils.hasText(sourceConfig.getUrl())) {
        continue;
      }
      try {
        items.addAll(readFeed(sourceConfig, cfg.getTimeoutMs(), from, to));
      } catch (Exception e) {
        log.warn(
            "[research:rss] feed failed name={} url={} reason={}",
            sourceConfig.getName(),
            sourceConfig.getUrl(),
            e.getMessage());
      }
    }

    return items.stream()
        .sorted(
            Comparator.comparing(
                ResearchItem::publishedAt, Comparator.nullsLast(Comparator.reverseOrder())))
        .limit(Math.max(1, cfg.getMaxItems()))
        .toList();
  }

  /**
   * 读取一个已配置的 RSS 或 Atom 订阅源。
   *
   * @param sourceConfig 订阅源配置
   * @param timeoutMs HTTP 超时时间，单位毫秒
   * @param from 复盘窗口开始时间，包含该时间点
   * @param to 复盘窗口结束时间，不包含该时间点
   * @return 从该订阅源中匹配到的条目
   */
  private List<ResearchItem> readFeed(
      ResearchProperties.RssFeed sourceConfig, int timeoutMs, LocalDateTime from, LocalDateTime to)
      throws Exception {
    String xml = fetch(sourceConfig.getUrl(), timeoutMs);
    Document document = parseXml(xml);
    String source =
        StringUtils.hasText(sourceConfig.getName())
            ? sourceConfig.getName()
            : sourceConfig.getUrl();
    List<ResearchItem> rssItems = parseRssItems(document, source, from, to);
    if (!rssItems.isEmpty()) {
      return rssItems;
    }
    return parseAtomEntries(document, source, from, to);
  }

  /**
   * 使用 JDK HTTP 客户端下载订阅源 XML。
   *
   * @param url 订阅源 URL
   * @param timeoutMs 请求超时时间，单位毫秒
   * @return XML 响应体
   */
  private String fetch(String url, int timeoutMs) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofMillis(Math.max(1000, timeoutMs)))
            .header("User-Agent", "PersonaOS-ResearchAgent/1.0")
            .GET()
            .build();
    var response = network.send(request);
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new IllegalStateException("RSS status " + response.statusCode());
    }
    return response.body();
  }

  /**
   * 在禁用外部实体的前提下解析 XML。
   *
   * <p>RSS/Atom 来源来自外部网络，解析时必须关闭 DOCTYPE、外部通用实体和外部参数实体， 避免 XML 外部实体相关风险。
   *
   * @param xml 订阅源 XML
   * @return 解析后的 DOM 文档
   */
  private Document parseXml(String xml) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
    factory.setExpandEntityReferences(false);
    return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
  }

  /**
   * 解析传统 RSS 的 {@code item} 元素。
   *
   * @param document 已解析的订阅源文档
   * @param source 来源名称
   * @param from 复盘窗口开始时间，包含该时间点
   * @param to 复盘窗口结束时间，不包含该时间点
   * @return RSS 条目
   */
  private List<ResearchItem> parseRssItems(
      Document document, String source, LocalDateTime from, LocalDateTime to) {
    NodeList nodes = document.getElementsByTagName("item");
    List<ResearchItem> items = new ArrayList<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      Element item = (Element) nodes.item(i);
      LocalDateTime publishedAt = parseDate(text(item, "pubDate"));
      if (!insideWindow(publishedAt, from, to)) {
        continue;
      }
      items.add(
          new ResearchItem(
              source,
              text(item, "title"),
              text(item, "link"),
              compact(text(item, "description")),
              publishedAt));
    }
    return items;
  }

  /**
   * 解析 Atom 的 {@code entry} 元素。
   *
   * @param document 已解析的订阅源文档
   * @param source 来源名称
   * @param from 复盘窗口开始时间，包含该时间点
   * @param to 复盘窗口结束时间，不包含该时间点
   * @return Atom 条目
   */
  private List<ResearchItem> parseAtomEntries(
      Document document, String source, LocalDateTime from, LocalDateTime to) {
    NodeList nodes = document.getElementsByTagName("entry");
    List<ResearchItem> items = new ArrayList<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      Element entry = (Element) nodes.item(i);
      LocalDateTime publishedAt = parseDate(firstText(entry, "published", "updated"));
      if (!insideWindow(publishedAt, from, to)) {
        continue;
      }
      items.add(
          new ResearchItem(
              source,
              text(entry, "title"),
              atomLink(entry),
              compact(firstText(entry, "summary", "content")),
              publishedAt));
    }
    return items;
  }

  /**
   * 返回指定子标签的第一段文本内容。
   *
   * @param element 父元素
   * @param tag 子标签名称
   * @return 去除首尾空白后的文本；不存在时返回空字符串
   */
  private String text(Element element, String tag) {
    NodeList nodes = element.getElementsByTagName(tag);
    if (nodes.getLength() == 0) {
      return "";
    }
    Node node = nodes.item(0);
    return node == null || node.getTextContent() == null ? "" : node.getTextContent().trim();
  }

  /**
   * 返回多个候选标签中的第一段非空文本。
   *
   * @param element 父元素
   * @param tags 候选标签名称
   * @return 第一段非空文本；全部为空时返回空字符串
   */
  private String firstText(Element element, String... tags) {
    for (String tag : tags) {
      String value = text(element, tag);
      if (StringUtils.hasText(value)) {
        return value;
      }
    }
    return "";
  }

  /**
   * 从第一个 {@code link} 元素中提取 Atom 链接 URL。
   *
   * @param entry Atom entry 元素
   * @return {@code href} 属性；没有属性时返回链接文本
   */
  private String atomLink(Element entry) {
    NodeList links = entry.getElementsByTagName("link");
    if (links.getLength() == 0) {
      return "";
    }
    Element link = (Element) links.item(0);
    String href = link.getAttribute("href");
    return StringUtils.hasText(href) ? href : link.getTextContent();
  }

  /**
   * 解析常见 RSS 和 Atom 时间格式。
   *
   * @param raw 来源时间字符串
   * @return 转换到本机时区后的本地时间；为空或无法解析时返回 {@code null}
   */
  private LocalDateTime parseDate(String raw) {
    if (!StringUtils.hasText(raw)) {
      return null;
    }
    try {
      return ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
          .withZoneSameInstant(ZoneId.systemDefault())
          .toLocalDateTime();
    } catch (DateTimeParseException ignored) {
      try {
        return ZonedDateTime.parse(raw)
            .withZoneSameInstant(ZoneId.systemDefault())
            .toLocalDateTime();
      } catch (DateTimeParseException ignoredAgain) {
        return null;
      }
    }
  }

  /**
   * 判断条目是否属于当前复盘窗口。
   *
   * <p>部分订阅源不提供发布时间。为了不误删可能有价值的信息，未知发布时间的条目默认保留。
   *
   * @param publishedAt 条目发布时间；未知时为 {@code null}
   * @param from 复盘窗口开始时间，包含该时间点
   * @param to 复盘窗口结束时间，不包含该时间点
   * @return 应当进入报告时返回 true
   */
  private boolean insideWindow(LocalDateTime publishedAt, LocalDateTime from, LocalDateTime to) {
    return publishedAt == null || (!publishedAt.isBefore(from) && publishedAt.isBefore(to));
  }

  /**
   * 规范化订阅源描述文本，供报告展示使用。
   *
   * <p>来源描述可能包含简单 HTML 标签或过长正文。这里移除标签、压缩空白并截断， 保持日报摘要可读且不会被单条外部内容撑得过长。
   *
   * @param raw 来源描述
   * @return 压缩后的短描述
   */
  private String compact(String raw) {
    if (raw == null) {
      return "";
    }
    String normalized = raw.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    return normalized.length() <= MAX_DESCRIPTION_LENGTH
        ? normalized
        : normalized.substring(0, MAX_DESCRIPTION_LENGTH);
  }
}
