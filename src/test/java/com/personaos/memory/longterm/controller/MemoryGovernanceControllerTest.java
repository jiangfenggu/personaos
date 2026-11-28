package com.personaos.memory.longterm.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personaos.config.AdminProperties;
import com.personaos.memory.longterm.model.ExternalIdentity;
import com.personaos.memory.longterm.model.MemoryItem;
import com.personaos.memory.longterm.model.MemoryRecallLog;
import com.personaos.memory.longterm.service.MemoryGovernanceService;
import com.personaos.memory.longterm.service.MemoryNotFoundException;
import com.personaos.security.AdminHttpGuard;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

@SuppressWarnings("unchecked")
class MemoryGovernanceControllerTest {

  private final MemoryGovernanceService service = mock(MemoryGovernanceService.class);
  private final AdminProperties adminProperties = new AdminProperties();
  private final MemoryGovernanceController controller =
      new MemoryGovernanceController(
          service,
          new AdminHttpGuard(adminProperties),
          new com.personaos.owner.OwnerIdentityService(
              new com.personaos.config.PersonaProperties()));

  MemoryGovernanceControllerTest() {
    adminProperties.setToken("admin");
  }

  @Test
  void listsMemoryItems() {
    when(service.listItems("owner", "CONTACT", null, "ACTIVE", 20))
        .thenReturn(List.of(MemoryItem.builder().id(1L).build()));

    ResponseEntity<?> response =
        controller.listItems("admin", "owner", "CONTACT", null, "ACTIVE", 20);
    List<MemoryItem> items = (List<MemoryItem>) response.getBody();

    assertEquals(200, response.getStatusCode().value());
    assertEquals(1, items.size());
    verify(service).listItems("owner", "CONTACT", null, "ACTIVE", 20);
  }

  @Test
  void updatesMemoryStatus() {
    MemoryItem updated = MemoryItem.builder().id(7L).status("DELETED").build();
    when(service.updateStatus(7L, "DELETED")).thenReturn(updated);

    ResponseEntity<?> response =
        controller.updateStatus(
            "admin", 7L, new MemoryGovernanceController.UpdateStatusRequest("DELETED"));
    MemoryItem result = (MemoryItem) response.getBody();

    assertEquals("DELETED", result.getStatus());
    verify(service).updateStatus(7L, "DELETED");
  }

  @Test
  void rejectsMissingStatus() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            controller.updateStatus(
                "admin", 7L, new MemoryGovernanceController.UpdateStatusRequest("")));
  }

  @Test
  void listsRecallLogs() {
    when(service.listRecallLogs("task-1", null, 10))
        .thenReturn(List.of(MemoryRecallLog.builder().taskId("task-1").build()));

    ResponseEntity<?> response = controller.listRecallLogs("admin", "task-1", null, 10);
    List<MemoryRecallLog> logs = (List<MemoryRecallLog>) response.getBody();

    assertEquals(1, logs.size());
    verify(service).listRecallLogs("task-1", null, 10);
  }

  @Test
  void mapsNotFoundTo404() {
    ResponseEntity<Map<String, Object>> response =
        controller.handleMemoryNotFound(new MemoryNotFoundException(99L));

    assertEquals(404, response.getStatusCode().value());
    assertEquals("MEMORY_NOT_FOUND", response.getBody().get("code"));
  }

  @Test
  void upsertsIdentityMapping() {
    MemoryGovernanceController.IdentityMappingRequest request =
        new MemoryGovernanceController.IdentityMappingRequest(
            "owner", "CONTACT", "contact:alice", "TELEGRAM", "user-7", "Alice");
    when(service.upsertIdentity(
            new MemoryGovernanceService.IdentityMappingCommand(
                "default-owner", "CONTACT", "contact:alice", "TELEGRAM", "user-7", "Alice")))
        .thenReturn(ExternalIdentity.builder().subjectId("contact:alice").build());

    ResponseEntity<?> response = controller.upsertIdentity("admin", request);
    ExternalIdentity result = (ExternalIdentity) response.getBody();

    assertEquals("contact:alice", result.getSubjectId());
  }

  @Test
  void updatesIdentityStatus() {
    when(service.updateIdentityStatus(3L, "DISABLED", "default-owner"))
        .thenReturn(ExternalIdentity.builder().id(3L).status("DISABLED").build());

    ResponseEntity<?> response =
        controller.updateIdentityStatus(
            "admin", 3L, new MemoryGovernanceController.UpdateStatusRequest("DISABLED"));
    ExternalIdentity result = (ExternalIdentity) response.getBody();

    assertEquals("DISABLED", result.getStatus());
    verify(service).updateIdentityStatus(3L, "DISABLED", "default-owner");
  }

  @Test
  void rejectsInvalidAdminTokenBeforeServiceCall() {
    ResponseEntity<?> response = controller.listItems("wrong", null, null, null, null, 20);

    assertEquals(403, response.getStatusCode().value());
    verify(service, never()).listItems(null, null, null, null, 20);
  }
}
