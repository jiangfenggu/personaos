package com.personaos.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.config.AssetProperties;
import com.personaos.infra.ApiProblemException;
import com.personaos.owner.OwnerIdentityService;
import io.minio.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 媒体服务的文件结果不是自动可信的业务事实：校验 manifest、大小、实际摘要和内容归属后才登记。 存储 I/O 在数据库写入之前完成。只导入已由内容审批链返回的 asset://
 * 标识，不能上传任意服务器文件。
 */
@Service
@RequiredArgsConstructor
public class AssetService {
  private final AssetProperties config;
  private final OwnerIdentityService owners;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  public int synchronize() {
    int imported = 0;
    for (var piece :
        jdbc.queryForList(
            "SELECT id,video_url FROM content_piece WHERE video_url LIKE 'asset://%' ORDER BY id"
                + " DESC LIMIT 200")) {
      String id = String.valueOf(piece.get("video_url")).substring(8);
      checkId(id);
      if (Boolean.TRUE.equals(
          jdbc.queryForObject(
              "SELECT EXISTS(SELECT 1 FROM media_asset WHERE id=?)", Boolean.class, id))) continue;
      try (InputStream manifest = open(id + ".json")) {
        byte[] bytes = manifest.readNBytes(65537);
        if (bytes.length > 65536) throw new IOException("manifest too large");
        var metadata = json.readTree(bytes);
        long size = metadata.path("size").asLong();
        if (!id.equals(metadata.path("id").asText())
            || !(id + ".mp4").equals(metadata.path("filename").asText())
            || metadata.path("contentPieceId").asLong() != ((Number) piece.get("id")).longValue()
            || !"video/mp4".equals(metadata.path("mediaType").asText())
            || size <= 0
            || size > 104857600) throw new IOException("invalid asset metadata");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long read = 0;
        try (InputStream content = open(id + ".mp4")) {
          byte[] block = new byte[65536];
          int n;
          while ((n = content.read(block)) != -1) {
            read += n;
            if (read > 104857600) throw new IOException("asset too large");
            digest.update(block, 0, n);
          }
        }
        String hash = HexFormat.of().formatHex(digest.digest());
        if (read != size || !hash.equals(metadata.path("sha256").asText()))
          throw new IOException("asset checksum mismatch");
        imported +=
            jdbc.update(
                "INSERT INTO"
                    + " media_asset(id,owner_id,content_piece_id,title,media_type,size_bytes,sha256,storage_key,storage_mode,duration_seconds)"
                    + " VALUES (?,?,?,?,'video/mp4',?,?,?,?,?) ON CONFLICT DO NOTHING",
                id,
                owners.ownerKey(),
                piece.get("id"),
                metadata.path("title").asText(),
                size,
                hash,
                id + ".mp4",
                config.getMode(),
                metadata.path("durationSeconds").asInt());
      } catch (Exception e) {
        throw new ApiProblemException(503, "ASSET_UNAVAILABLE", "资产尚不可读取或未通过完整性校验");
      }
    }
    return imported;
  }

  public List<Map<String, Object>> list(String before, int limit) {
    return jdbc.queryForList(
        "SELECT * FROM media_asset WHERE owner_id=? AND (?::text IS NULL OR id<?) ORDER BY id DESC"
            + " LIMIT ?",
        owners.ownerKey(),
        before,
        before,
        Math.max(1, Math.min(limit, 100)));
  }

  public Map<String, Object> get(String id) {
    checkId(id);
    var rows =
        jdbc.queryForList(
            "SELECT * FROM media_asset WHERE id=? AND owner_id=?", id, owners.ownerKey());
    if (rows.isEmpty()) throw ApiProblemException.missing("资产不存在");
    return rows.get(0);
  }

  public InputStream download(String id) throws IOException {
    var asset = get(id);
    if (!config.getMode().equals(asset.get("storage_mode")))
      throw ApiProblemException.conflict("资产存储模式已改变，请先迁移资产");
    return open(String.valueOf(asset.get("storage_key")));
  }

  private InputStream open(String key) throws IOException {
    if (!key.matches("[a-f0-9]{64}\\.(mp4|json)")) throw ApiProblemException.invalid("资产路径无效");
    if ("filesystem".equals(config.getMode())) {
      Path root = Path.of(config.getRoot()).toAbsolutePath().normalize();
      Path file = root.resolve(key);
      if (Files.isSymbolicLink(file) || !file.toRealPath().getParent().equals(root.toRealPath()))
        throw new IOException("asset outside root");
      return Files.newInputStream(file);
    }
    if (!"s3".equals(config.getMode())) throw new IOException("unsupported storage mode");
    try {
      return MinioClient.builder()
          .endpoint(config.getEndpoint())
          .credentials(config.getAccessKey(), config.getSecretKey())
          .region(config.getRegion())
          .build()
          .getObject(GetObjectArgs.builder().bucket(config.getBucket()).object(key).build());
    } catch (Exception e) {
      throw new IOException("S3 asset unavailable", e);
    }
  }

  private static void checkId(String id) {
    if (id == null || !id.matches("[a-f0-9]{64}")) throw ApiProblemException.invalid("资产 ID 无效");
  }
}
