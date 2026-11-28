package com.personaos.feishu;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lark.oapi.core.request.EventReq;
import com.personaos.config.PersonaProperties;
import com.personaos.infra.ApiProblemException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 签名验证原始字节并限制时间窗口；解密/挑战响应由官方 SDK 处理，业务去重使用 event_id。 */
@RestController
@RequestMapping("/api/feishu")
@RequiredArgsConstructor
public class FeishuWebhookController {
  private final PersonaProperties properties;
  private final FeishuInboundService inbound;
  private final ObjectMapper json;

  @PostMapping("/webhook")
  public ResponseEntity<byte[]> webhook(
      @RequestHeader HttpHeaders headers, @RequestBody byte[] body) throws Throwable {
    var c = properties.getFeishu();
    if (!c.isInboundEnabled()
        || !"webhook".equals(c.getInboundMode())
        || blank(c.getVerificationToken())
        || blank(c.getEncryptKey()))
      throw new ApiProblemException(503, "CHANNEL_DISABLED", "飞书 webhook 认证未配置");
    if (body.length > 65536) throw ApiProblemException.invalid("事件过大");
    String raw = new String(body, StandardCharsets.UTF_8);
    String plain = inbound.dispatcher().decryptEvent(raw);
    boolean challenge = "url_verification".equals(json.readTree(plain).path("type").asText());
    if (!challenge) verify(headers, body, c.getEncryptKey(), Instant.now().getEpochSecond());
    var request = new EventReq();
    request.setBody(body);
    request.setHttpPath("/api/feishu/webhook");
    Map<String, List<String>> canonical = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    headers.forEach((k, v) -> canonical.put(k, List.copyOf(v)));
    request.setHeaders(canonical);
    var response = inbound.dispatcher().handle(request);
    return ResponseEntity.status(response.getStatusCode())
        .contentType(MediaType.APPLICATION_JSON)
        .body(response.getBody());
  }

  static void verify(HttpHeaders headers, byte[] body, String key, long now) {
    String timestamp = headers.getFirst("X-Lark-Request-Timestamp"),
        nonce = headers.getFirst("X-Lark-Request-Nonce"),
        signature = headers.getFirst("X-Lark-Signature");
    try {
      if (timestamp == null || nonce == null || signature == null || nonce.length() > 256)
        throw new IllegalArgumentException();
      long sent = Long.parseLong(timestamp);
      if (sent < now - 300 || sent > now + 300) throw new IllegalArgumentException();
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update((timestamp + nonce + key).getBytes(StandardCharsets.UTF_8));
      String expected = HexFormat.of().formatHex(digest.digest(body));
      if (!MessageDigest.isEqual(
          expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8)))
        throw new IllegalArgumentException();
    } catch (Exception e) {
      throw new ApiProblemException(403, "INGRESS_DENIED", "飞书签名无效或已过期");
    }
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }
}
