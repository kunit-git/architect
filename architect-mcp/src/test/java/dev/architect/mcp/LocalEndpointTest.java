package dev.architect.mcp;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalEndpointTest {
  @TempDir Path temp;

  static McpSyncClient client(LocalEndpoint endpoint, String credential) {
    var uri = URI.create(endpoint.url());
    var transport =
        HttpClientStreamableHttpTransport.builder("http://" + uri.getAuthority())
            .endpoint(LocalEndpoint.PATH)
            .addHttpRequestCustomizer(
                (builder, method, u, body, context) ->
                    builder.header("Authorization", "Bearer " + credential))
            .build();
    return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
  }

  static Map<?, ?> structured(McpSchema.CallToolResult result) {
    return (Map<?, ?>) result.structuredContent();
  }

  static List<String> toolNames(McpSyncClient client) {
    return client.listTools().tools().stream().map(McpSchema.Tool::name).sorted().toList();
  }

  @Test
  void clientsShareTheLiveSessionWithPerClientModes() throws Exception {
    try (var session = ModelSession.open(ModelToolsTest.orders(temp.resolve("m")));
        var endpoint =
            new LocalEndpoint(
                new ModelTools(
                    ModelSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog()),
                0,
                Clock.systemUTC())) {
      var reader = endpoint.addClient("Reader", AccessMode.READ_ONLY);
      var writer = endpoint.addClient("Writer", AccessMode.READ_WRITE);
      var readClient = client(endpoint, reader.credential());
      var writeClient = client(endpoint, writer.credential());
      try {
        assertEquals(ArchitectMcp.PROTOCOL, readClient.initialize().protocolVersion());
        writeClient.initialize();
        var readTools = toolNames(readClient);
        var writeTools = toolNames(writeClient);
        assertFalse(readTools.contains("apply_change_set"));
        assertEquals(11, readTools.size());
        assertEquals(15, writeTools.size());

        // Unsaved desktop edits are visible.
        session.execute(new Rename(ORDER, "Visible from desktop"));
        var info =
            readClient.callTool(
                new McpSchema.CallToolRequest(
                    "get_elements", Map.of("ids", List.of(ORDER.toString()))));
        assertFalse(Boolean.TRUE.equals(info.isError()));
        assertTrue(
            ((McpSchema.TextContent) info.content().getFirst())
                .text()
                .contains("Visible from desktop"));

        // A forged call to a hidden tool is rejected by the server, not just hidden.
        var state = session.state();
        var forged =
            readClient.callTool(
                new McpSchema.CallToolRequest(
                    "apply_change_set",
                    Map.of(
                        "operations",
                            List.of(
                                Map.of("op", "rename", "id", ORDER.toString(), "name", "Forged")),
                        "expectedRevision", state.revision(),
                        "idempotencyKey", "f1")));
        assertTrue(forged.isError());
        assertEquals("ACCESS_DENIED", ((Map<?, ?>) structured(forged).get("error")).get("code"));
        assertSame(state, session.state());

        // The writer edits the shared session: the edit is one undo entry in the desktop history.
        var applied =
            writeClient.callTool(
                new McpSchema.CallToolRequest(
                    "apply_change_set",
                    Map.of(
                        "operations",
                            List.of(
                                Map.of("op", "rename", "id", ORDER.toString(), "name", "By agent")),
                        "expectedRevision", state.revision(),
                        "idempotencyKey", "w1")));
        assertFalse(applied.isError(), applied.toString());
        assertEquals(
            "Agent Writer: Rename to 'By agent'", session.nextUndo().orElseThrow().label());
        session.undo();
        assertEquals(
            "Visible from desktop",
            dev.architect.model.ElementProperties.get(
                session.state().snapshot().element(ORDER).get(), "name"),
            "the desktop can undo the agent's transaction");

        // Downgrade: the writer's next call is denied and its tool list shrinks.
        endpoint.setMode(writer.client().id(), AccessMode.READ_ONLY);
        assertEquals(readTools, toolNames(writeClient));
        var denied = writeClient.callTool(new McpSchema.CallToolRequest("save_model", Map.of()));
        assertTrue(denied.isError());

        // Revocation: the credential stops working at once.
        endpoint.revoke(reader.client().id());
        assertThrows(
            Exception.class,
            () -> readClient.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of())));
        assertTrue(
            endpoint.tools().activity().entries().stream()
                .anyMatch(e -> e.clientName().equals("Writer") && e.outcome().equals("applied")));
      } finally {
        writeClient.closeGracefully();
        readClient.closeGracefully();
      }
    }
  }

  @Test
  void authenticationOriginAndHostAreCheckedBeforeTheProtocol() throws Exception {
    try (var session = ModelSession.open(ModelToolsTest.orders(temp.resolve("m")));
        var endpoint =
            new LocalEndpoint(
                new ModelTools(
                    ModelSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog()),
                0,
                Clock.systemUTC());
        var http = HttpClient.newHttpClient()) {
      var credential = endpoint.addClient("Agent", AccessMode.READ_ONLY).credential();
      var uri = URI.create(endpoint.url());
      for (String method : new String[] {"POST", "GET", "DELETE"}) {
        assertEquals(
            401,
            status(
                http,
                HttpRequest.newBuilder(uri).method(method, HttpRequest.BodyPublishers.noBody())));
        assertEquals(
            403,
            status(
                http,
                HttpRequest.newBuilder(uri)
                    .header("Origin", "https://untrusted.example")
                    .header("Authorization", "Bearer " + credential)
                    .method(method, HttpRequest.BodyPublishers.noBody())));
      }
      assertEquals(
          401,
          status(
              http,
              HttpRequest.newBuilder(uri).header("Authorization", "Bearer arch_wrong").GET()));
      try (var socket = new Socket("127.0.0.1", uri.getPort())) {
        socket.setSoTimeout(5000);
        socket
            .getOutputStream()
            .write(
                ("GET /mcp HTTP/1.1\r\nHost: attacker.example\r\nAuthorization: Bearer "
                        + credential
                        + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
        assertTrue(
            new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream()))
                .readLine()
                .contains("403"));
      }
      assertTrue(endpoint.url().startsWith("http://127.0.0.1:"));
    }
  }

  @Test
  void sessionsPerClientAreBoundedAndClosingStopsListening() throws Exception {
    int port;
    try (var session = ModelSession.open(ModelToolsTest.orders(temp.resolve("m")));
        var endpoint =
            new LocalEndpoint(
                new ModelTools(
                    ModelSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog()),
                0,
                Clock.systemUTC());
        var http = HttpClient.newHttpClient()) {
      port = endpoint.port();
      var issued = endpoint.addClient("Agent", AccessMode.READ_ONLY);
      var initialize =
          """
          {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",\
          "capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""";
      var sessions = new ArrayList<String>();
      for (int i = 0; i < LocalEndpoint.MAX_SESSIONS_PER_CLIENT; i++) {
        var response =
            http.send(
                post(endpoint, issued.credential(), initialize),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        sessions.add(response.headers().firstValue("Mcp-Session-Id").orElseThrow());
      }
      assertEquals(
          LocalEndpoint.MAX_SESSIONS_PER_CLIENT, endpoint.sessionCount(issued.client().id()));
      assertEquals(
          429,
          http.send(
                  post(endpoint, issued.credential(), initialize),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode());
      var delete =
          HttpRequest.newBuilder(URI.create(endpoint.url()))
              .header("Authorization", "Bearer " + issued.credential())
              .header("Mcp-Session-Id", sessions.getFirst())
              .DELETE()
              .build();
      assertTrue(http.send(delete, HttpResponse.BodyHandlers.discarding()).statusCode() < 300);
      assertEquals(
          LocalEndpoint.MAX_SESSIONS_PER_CLIENT - 1, endpoint.sessionCount(issued.client().id()));
      assertEquals(
          200,
          http.send(
                  post(endpoint, issued.credential(), initialize),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode());
    }
    assertThrows(Exception.class, () -> new Socket("127.0.0.1", port).close());
  }

  private static HttpRequest post(LocalEndpoint endpoint, String credential, String body) {
    return HttpRequest.newBuilder(URI.create(endpoint.url()))
        .header("Authorization", "Bearer " + credential)
        .header("Content-Type", "application/json")
        .header("Accept", "application/json, text/event-stream")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
  }

  private static int status(HttpClient http, HttpRequest.Builder request) throws Exception {
    return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
  }
}
