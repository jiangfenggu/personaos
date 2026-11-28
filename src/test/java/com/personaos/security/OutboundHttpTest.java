package com.personaos.security;

import static org.junit.jupiter.api.Assertions.*;

import com.personaos.config.NetworkProperties;
import java.net.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutboundHttpTest {
  @Test
  void rejectsPrivateResolutionUnlessTheHostWasExplicitlyAllowed() throws Exception {
    var config = new NetworkProperties();
    config.setAllowedPrivateHosts(List.of("local-model"));
    var policy = new OutboundHttp(config);
    assertThrows(
        UnknownHostException.class,
        () -> policy.validateAddress("untrusted.example", InetAddress.getByName("127.0.0.1")));
    assertThrows(
        UnknownHostException.class,
        () ->
            policy.validateAddress("untrusted.example", InetAddress.getByName("169.254.169.254")));
    assertThrows(
        UnknownHostException.class,
        () -> policy.validateAddress("untrusted.example", InetAddress.getByName("fc00::1")));
    assertDoesNotThrow(
        () -> policy.validateAddress("local-model", InetAddress.getByName("10.0.0.5")));
    assertDoesNotThrow(
        () -> policy.validateAddress("public.example", InetAddress.getByName("8.8.8.8")));
  }
}
