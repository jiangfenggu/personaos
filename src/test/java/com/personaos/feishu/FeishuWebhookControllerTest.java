package com.personaos.feishu;

import static org.junit.jupiter.api.Assertions.*;

import com.personaos.infra.ApiProblemException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class FeishuWebhookControllerTest {
  @Test
  void signatureBindsRawBodyAndRejectsOldTimestamp() throws Exception {
    byte[] body = "{\"event\":{}}".getBytes(StandardCharsets.UTF_8);
    long time = 1800000000;
    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Lark-Request-Timestamp", String.valueOf(time));
    headers.set("X-Lark-Request-Nonce", "nonce");
    var hash = MessageDigest.getInstance("SHA-256");
    hash.update((time + "nonce" + "encrypt-key").getBytes(StandardCharsets.UTF_8));
    headers.set("X-Lark-Signature", HexFormat.of().formatHex(hash.digest(body)));
    assertDoesNotThrow(() -> FeishuWebhookController.verify(headers, body, "encrypt-key", time));
    assertThrows(
        ApiProblemException.class,
        () -> FeishuWebhookController.verify(headers, "changed".getBytes(), "encrypt-key", time));
    assertThrows(
        ApiProblemException.class,
        () -> FeishuWebhookController.verify(headers, body, "encrypt-key", time + 301));
  }
}
