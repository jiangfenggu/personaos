package com.personaos.content;

import com.personaos.security.AdminHttpGuard;
import java.io.IOException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 资产下载需要请求头凭据；前端取 Blob 后预览，不把令牌拼进 URL。 */
@RestController
@RequestMapping("/api/assets")
@RequiredArgsConstructor
public class AssetController {
  private final AdminHttpGuard guard;
  private final AssetService assets;

  @GetMapping
  public List<Map<String, Object>> list(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @RequestParam(required = false) String before,
      @RequestParam(defaultValue = "50") int limit) {
    guard.require(token);
    return assets.list(before, limit);
  }

  @PostMapping("/synchronize")
  public Map<String, Object> sync(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token) {
    guard.require(token);
    return Map.of("imported", assets.synchronize());
  }

  @GetMapping("/{id}")
  public Map<String, Object> get(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String id) {
    guard.require(token);
    return assets.get(id);
  }

  @GetMapping("/{id}/content")
  public ResponseEntity<InputStreamResource> content(
      @RequestHeader(value = AdminHttpGuard.HEADER, required = false) String token,
      @PathVariable String id)
      throws IOException {
    guard.require(token);
    var asset = assets.get(id);
    return ResponseEntity.ok()
        .contentType(MediaType.valueOf("video/mp4"))
        .contentLength(((Number) asset.get("size_bytes")).longValue())
        .header("Content-Disposition", "inline; filename=\"" + id + ".mp4\"")
        .header("X-Content-Type-Options", "nosniff")
        .cacheControl(CacheControl.noStore())
        .body(new InputStreamResource(assets.download(id)));
  }
}
