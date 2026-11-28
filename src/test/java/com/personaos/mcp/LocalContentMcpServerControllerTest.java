package com.personaos.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalContentMcpServerControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LocalContentMcpServerController controller =
            new LocalContentMcpServerController(objectMapper);

    @Test
    void toolsListReturnsContentVideoAndPublishTools() throws Exception {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/list");

        ResponseEntity<ObjectNode> response = controller.handle(request);

        assertEquals(200, response.getStatusCode().value());
        JsonNode tools = response.getBody().path("result").path("tools");
        assertEquals(2, tools.size());
        assertEquals("content_generate_video", tools.get(0).path("name").asText());
        assertEquals("content_publish", tools.get(1).path("name").asText());
    }

    @Test
    void generateVideoReturnsLocalVideoUrl() throws Exception {
        ObjectNode request = toolCall("content_generate_video");
        arguments(request).put("contentPieceId", 42L);

        ResponseEntity<ObjectNode> response = controller.handle(request);

        JsonNode result = response.getBody().path("result");
        assertFalse(result.path("isError").asBoolean(false));
        assertEquals("local-video://content/42", result.path("content").get(0).path("text").asText());
    }

    @Test
    void publishReturnsLocalPublishUrl() throws Exception {
        ObjectNode request = toolCall("content_publish");
        ObjectNode args = arguments(request);
        args.put("contentPieceId", 42L);
        args.put("platform", "draft");

        ResponseEntity<ObjectNode> response = controller.handle(request);

        assertEquals("local-publish://draft/content/42",
                response.getBody().path("result").path("content").get(0).path("text").asText());
    }

    @Test
    void missingContentPieceIdReturnsToolErrorResult() throws Exception {
        ObjectNode request = toolCall("content_generate_video");

        ResponseEntity<ObjectNode> response = controller.handle(request);

        JsonNode result = response.getBody().path("result");
        assertTrue(result.path("isError").asBoolean(false));
        assertTrue(result.path("content").get(0).path("text").asText().contains("contentPieceId"));
    }

    private ObjectNode toolCall(String toolName) {
        ObjectNode request = objectMapper.createObjectNode();
        ObjectNode params = request.putObject("params");
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        params.put("name", toolName);
        params.set("arguments", objectMapper.createObjectNode());
        return request;
    }

    private ObjectNode arguments(ObjectNode request) {
        return (ObjectNode) request.path("params").path("arguments");
    }
}
