package com.personaos.security;

import com.personaos.config.NetworkProperties;
import java.io.IOException;
import java.net.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import okhttp3.*;
import okio.*;
import org.springframework.stereotype.Component;

/**
 * 可配置 URL 的公共出口：校验 HTTP 协议、禁止用户信息、重定向和透明重试；在实际 DNS 查询时检查地址。 DNS
 * 校验与连接使用同一组解析结果，避免“检查一次域名，连接时再解析”的私网重绑定窗口。 响应大小限制覆盖解压后的流，服务端不能用无限 chunked body 占满内存。
 */
@Component
@RequiredArgsConstructor
public class OutboundHttp {
  private final NetworkProperties config;

  public OkHttpClient.Builder harden(OkHttpClient.Builder builder) {
    return builder
        .proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(
            host -> {
              var addresses = Dns.SYSTEM.lookup(host);
              for (var address : addresses) validateAddress(host, address);
              return addresses;
            })
        .addInterceptor(
            chain -> {
              var url = chain.request().url();
              if (!Set.of("http", "https").contains(url.scheme())
                  || !url.username().isEmpty()
                  || !url.password().isEmpty()) throw new IOException("outbound URL rejected");
              Response response = chain.proceed(chain.request());
              ResponseBody body = response.body();
              if (body == null) return response;
              int limit = Math.max(1024, Math.min(config.getMaxResponseBytes(), 16777216));
              if (body.contentLength() > limit) {
                response.close();
                throw new IOException("outbound response exceeds limit");
              }
              BufferedSource source =
                  Okio.buffer(
                      new ForwardingSource(body.source()) {
                        private long total;

                        @Override
                        public long read(Buffer sink, long bytes) throws IOException {
                          long n = super.read(sink, Math.min(bytes, limit - total + 1));
                          if (n > 0) {
                            total += n;
                            if (total > limit)
                              throw new IOException("outbound response exceeds limit");
                          }
                          return n;
                        }
                      });
              return response
                  .newBuilder()
                  .body(
                      new ResponseBody() {
                        public MediaType contentType() {
                          return body.contentType();
                        }

                        public long contentLength() {
                          return body.contentLength();
                        }

                        public BufferedSource source() {
                          return source;
                        }
                      })
                  .build();
            });
  }

  public void validateAddress(String host, InetAddress address) throws UnknownHostException {
    String normalized = host.toLowerCase(Locale.ROOT).replaceAll("^\\[|\\]$", "");
    boolean allowed =
        config.getAllowedPrivateHosts().stream().anyMatch(h -> h.equalsIgnoreCase(normalized));
    byte[] bytes = address.getAddress();
    boolean special =
        address.isAnyLocalAddress()
            || address.isLoopbackAddress()
            || address.isLinkLocalAddress()
            || address.isSiteLocalAddress()
            || address.isMulticastAddress()
            || (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc)
            || (bytes.length == 4
                && ((bytes[0] & 255) == 0
                    || ((bytes[0] & 255) == 100
                        && (bytes[1] & 255) >= 64
                        && (bytes[1] & 255) <= 127)));
    if (special && !allowed)
      throw new UnknownHostException("private outbound address requires explicit allowlist");
  }

  public TextResponse send(java.net.http.HttpRequest request) throws IOException {
    long timeout =
        Math.max(
            1000, Math.min(120000, request.timeout().orElse(Duration.ofSeconds(30)).toMillis()));
    OkHttpClient client =
        harden(
                new OkHttpClient.Builder()
                    .callTimeout(timeout, TimeUnit.MILLISECONDS)
                    .connectTimeout(Math.min(timeout, 10000), TimeUnit.MILLISECONDS))
            .build();
    Request.Builder builder = new Request.Builder().url(request.uri().toString()).get();
    request
        .headers()
        .map()
        .forEach((name, values) -> values.forEach(value -> builder.addHeader(name, value)));
    try (Response response = client.newCall(builder.build()).execute()) {
      return new TextResponse(
          response.code(), response.body() == null ? "" : response.body().string());
    }
  }

  public record TextResponse(int statusCode, String body) {}
}
