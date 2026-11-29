package com.personaos.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.config.AdminProperties;
import com.personaos.config.McpProperties;
import com.personaos.infra.ApiProblemAdvice;
import com.personaos.mcp.McpController;
import com.personaos.mcp.McpToolService;
import com.personaos.mcp.ToolApprovalService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;

class ConsoleSessionTest {
  final AdminProperties admin = new AdminProperties();
  final McpProperties mcp = new McpProperties();
  final MockEnvironment environment = new MockEnvironment().withProperty("server.address", "127.0.0.1");
  final ObjectMapper json = new ObjectMapper();
  ConsoleSessionService sessions;
  MockMvc mvc;

  @BeforeEach
  void setup() {
    admin.setToken("synthetic-admin");
    mcp.setApprovalToken("synthetic-approval");
    mcp.setEnabled(true);
    environment.setActiveProfiles("dev");
    sessions = new ConsoleSessionService(admin, mcp, environment);
    var guard = new AdminHttpGuard(admin);
    mvc = MockMvcBuilders.standaloneSetup(new ConsoleSessionController(sessions), new ProtectedRoutes(guard),
        new McpController(mock(McpToolService.class), mock(ToolApprovalService.class), mcp))
        .setControllerAdvice(new ApiProblemAdvice())
        .addFilters(new ConsoleSessionFilter(sessions, json), new SensitiveQueryFilter(guard, json)).build();
  }

  MockHttpSession login(String approval) throws Exception {
    var result = mvc.perform(post("/api/console/session").contentType("application/json")
        .content(json.writeValueAsString(Map.of("adminToken", "synthetic-admin", "approvalToken", approval))))
        .andExpect(status().isOk()).andExpect(jsonPath("$.authenticated").value(true)).andReturn();
    return (MockHttpSession) result.getRequest().getSession(false);
  }

  String csrf(MockHttpSession session) throws Exception {
    return json.readTree(mvc.perform(get("/api/console/session").session(session)).andReturn()
        .getResponse().getContentAsString()).path("csrfToken").asText();
  }

  @Test
  void credentialsAreActuallyVerifiedBeforeLogin() throws Exception {
    mvc.perform(post("/api/console/session").contentType("application/json")
        .content("{\"adminToken\":\"wrong\"}"))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
    mvc.perform(get("/api/tasks")).andExpect(status().isForbidden());
    mvc.perform(get("/api/console/session")).andExpect(jsonPath("$.authenticated").value(false))
        .andExpect(jsonPath("$.csrfToken").value(""));
  }

  @Test
  void browserSessionWorksAcrossRequestsButDoesNotGrantApprovalScope() throws Exception {
    var session = login("");
    mvc.perform(get("/api/tasks").session(session)).andExpect(status().isOk());
    mvc.perform(get("/api/test-read").session(session)).andExpect(status().isOk());
    mvc.perform(get("/api/console/session").session(session))
        .andExpect(jsonPath("$.approvalAuthenticated").value(false));
    mvc.perform(get("/api/mcp/pending").session(session)).andExpect(status().isForbidden());
  }

  @Test
  void approvalCredentialIsIndependentAndWrongValueFailsLogin() throws Exception {
    mvc.perform(post("/api/console/session").contentType("application/json")
        .content("{\"adminToken\":\"synthetic-admin\",\"approvalToken\":\"wrong\"}"))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MCP_APPROVAL_TOKEN_INVALID"));
    var session = login("synthetic-approval");
    mvc.perform(get("/api/mcp/pending").session(session)).andExpect(status().isOk());
    mcp.setApprovalToken("rotated-approval");
    mvc.perform(get("/api/mcp/pending").session(session)).andExpect(status().isForbidden());
    mvc.perform(get("/api/tasks").session(session)).andExpect(status().isOk());
  }

  @Test
  void browserWritesRequireCsrfAndLogoutInvalidatesSession() throws Exception {
    var session = login("");
    mvc.perform(post("/api/test-write").session(session)).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("CONSOLE_CSRF_INVALID"));
    String csrf = csrf(session);
    mvc.perform(post("/api/test-write").session(session).header("X-PersonaOS-CSRF", csrf)).andExpect(status().isOk());
    mvc.perform(delete("/api/console/session").session(session).header("X-PersonaOS-CSRF", csrf)).andExpect(status().isOk());
    assertTrue(session.isInvalid());
    mvc.perform(get("/api/tasks")).andExpect(status().isForbidden());
  }

  @Test
  void tokenRotationAndSessionReplacementRemoveOldAuthority() throws Exception {
    var original = login("");
    mvc.perform(post("/api/console/session").session(original).contentType("application/json")
        .content("{\"adminToken\":\"synthetic-admin\"}"))
        .andExpect(status().isOk());
    assertTrue(original.isInvalid());
    var current = login("");
    admin.setToken("rotated-admin");
    mvc.perform(get("/api/tasks").session(current)).andExpect(status().isForbidden());
  }

  @Test
  void directTokenClientsKeepWorkingWithoutBrowserSession() throws Exception {
    mvc.perform(post("/api/test-write").header(AdminHttpGuard.HEADER, "synthetic-admin")).andExpect(status().isOk());
    mvc.perform(get("/api/mcp/pending").header("X-PersonaOS-Approval-Token", "synthetic-approval"))
        .andExpect(status().isOk());
  }

  @Test
  void crossSiteLoginAndSessionRequestsAreRejected() throws Exception {
    mvc.perform(post("/api/console/session").header("Origin", "https://hostile.example")
        .contentType("application/json").content("{\"adminToken\":\"synthetic-admin\"}"))
        .andExpect(status().isForbidden());
    var session = login("");
    mvc.perform(get("/api/tasks").session(session).header("Sec-Fetch-Site", "cross-site"))
        .andExpect(status().isForbidden());
  }

  @Test
  void localModeRequiresExplicitDevAndLoopbackBind() {
    admin.setLocalAccessEnabled(true);
    assertDoesNotThrow(sessions::validateLocalMode);
    environment.setProperty("server.address", "0.0.0.0");
    assertThrows(IllegalStateException.class, sessions::validateLocalMode);
    environment.setProperty("server.address", "127.0.0.1");
    environment.setProperty("server.forward-headers-strategy", "framework");
    assertThrows(IllegalStateException.class, sessions::validateLocalMode);
    environment.setProperty("server.forward-headers-strategy", "none");
    environment.setActiveProfiles("dev", "prod");
    assertThrows(IllegalStateException.class, sessions::validateLocalMode);
  }

  @Test
  void localModeAcceptsDirectLoopbackButRefusesRemoteProxyAndForeignOrigins() throws Exception {
    admin.setLocalAccessEnabled(true);
    mvc.perform(get("/api/tasks")).andExpect(status().isOk());
    mvc.perform(get("/api/mcp/pending")).andExpect(status().isOk());
    mvc.perform(get("/api/tasks").with(request -> { request.setRemoteAddr("192.0.2.8"); return request; }))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/tasks").header("X-Forwarded-For", "127.0.0.1"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/tasks").with(request -> { request.setServerName("hostile.example"); return request; }))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/tasks").header("Origin", "https://hostile.example"))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/test-write")).andExpect(status().isForbidden());
    var boot = mvc.perform(get("/api/console/session")).andExpect(jsonPath("$.mode").value("local"))
        .andReturn();
    var session = (MockHttpSession) boot.getRequest().getSession(false);
    mvc.perform(post("/api/test-write").session(session).header("X-PersonaOS-CSRF", csrf(session)))
        .andExpect(status().isOk());
  }

  @RestController
  @RequestMapping("/api")
  static class ProtectedRoutes {
    private final AdminHttpGuard guard;
    ProtectedRoutes(AdminHttpGuard guard) { this.guard = guard; }
    @GetMapping("/tasks") public Map<String, Object> tasks() { return Map.of("items", "synthetic"); }
    @GetMapping("/test-read") public Map<String, Object> read(@RequestHeader(value=AdminHttpGuard.HEADER,required=false) String token) {
      guard.require(token); return Map.of("ok", true);
    }
    @PostMapping("/test-write") public Map<String, Object> write(@RequestHeader(value=AdminHttpGuard.HEADER,required=false) String token) {
      guard.require(token); return Map.of("ok", true);
    }
  }
}
