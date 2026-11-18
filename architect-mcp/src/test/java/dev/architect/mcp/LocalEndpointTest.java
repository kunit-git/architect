package dev.architect.mcp;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.Session;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlSamples;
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

  static Session session(Path dir) throws java.io.IOException {
    return Session.open(
        UmlSamples.write(dir, UmlSamples.orders()),
        UmlSamples.capabilities(),
        UUID::randomUUID,
        Editor.DEFAULT_HISTORY_LIMIT);
  }

  static Map<String, Object> rename(String name) {
    return Map.of("op", "set", "id", ORDER.toString(), "path", "name", "value", name);
  }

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
    try (var session = session(temp.resolve("m"));
        var endpoint =
            new LocalEndpoint(
                new ProfileTools(
                    ProfileSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog(),
                    UmlProfileToolsTest.runtime()),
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
        assertTrue(readTools.contains("plan_profile_upgrade"));
        assertFalse(readTools.contains("apply_profile_upgrade"));
        assertEquals(16, readTools.size());
        assertEquals(23, writeTools.size());

        // Unsaved desktop edits are visible.
        session.execute(SetValue.of(ORDER, "name", new Value.Text("Visible from desktop")));
        var info =
            readClient.callTool(
                new McpSchema.CallToolRequest(
                    "get_items", Map.of("ids", List.of(ORDER.toString()))));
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
                        List.of(rename("Forged")),
                        "expectedSessionId",
                        state.sessionId().toString(),
                        "expectedRevision",
                        state.revision(),
                        "idempotencyKey",
                        "f1")));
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
                        List.of(rename("By agent")),
                        "expectedSessionId",
                        state.sessionId().toString(),
                        "expectedRevision",
                        state.revision(),
                        "idempotencyKey",
                        "w1")));
        assertFalse(applied.isError(), applied.toString());
        assertTrue(session.editor().nextUndo().orElseThrow().label().startsWith("Agent Writer: "));
        session.undo();
        assertEquals(
            new Value.Text("Visible from desktop"),
            session.state().snapshot().item(ORDER).orElseThrow().get("name").orElseThrow(),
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
    try (var session = session(temp.resolve("m"));
        var endpoint =
            new LocalEndpoint(
                new ProfileTools(
                    ProfileSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog(),
                    UmlProfileToolsTest.runtime()),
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
    try (var session = session(temp.resolve("m"));
        var endpoint =
            new LocalEndpoint(
                new ProfileTools(
                    ProfileSource.live(session, "desktop-session"),
                    AccessMode.READ_WRITE,
                    new ActivityLog(),
                    UmlProfileToolsTest.runtime()),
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

  @Test
  void rememberedClientsAreRestoredDeactivatedAndRemoved() throws Exception {
    String credential;
    String hash;
    String id;
    try (var session = session(temp.resolve("m"))) {
      try (var first = endpoint(session)) {
        var issued = first.addClient("Agent", AccessMode.READ_WRITE);
        credential = issued.credential();
        hash = issued.credentialSha256();
        id = issued.client().id();
      }
      var initialize =
          """
          {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",\
          "capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""";
      try (var second = endpoint(session);
          var http = HttpClient.newHttpClient()) {
        // A new endpoint knows the client only by its credential's hash.
        assertEquals(
            401,
            http.send(post(second, credential, initialize), HttpResponse.BodyHandlers.discarding())
                .statusCode());
        second.restoreClient(new AgentClient(id, "Agent", AccessMode.READ_WRITE), hash);
        assertEquals(
            200,
            http.send(post(second, credential, initialize), HttpResponse.BodyHandlers.discarding())
                .statusCode());
        assertEquals(1, second.sessionCount(id));

        second.setActive(id, false);
        assertEquals(0, second.sessionCount(id), "deactivation ends the client's sessions");
        assertEquals(
            403,
            http.send(post(second, credential, initialize), HttpResponse.BodyHandlers.discarding())
                .statusCode());
        var client = second.clients().getFirst();
        assertEquals(
            "ACCESS_DENIED",
            assertThrows(
                    ToolError.class, () -> second.tools().call(client, "get_model_info", Map.of()))
                .code());

        second.setActive(id, true);
        assertEquals(
            200,
            http.send(post(second, credential, initialize), HttpResponse.BodyHandlers.discarding())
                .statusCode());

        second.remove(id);
        assertTrue(second.clients().isEmpty());
        assertEquals(
            401,
            http.send(post(second, credential, initialize), HttpResponse.BodyHandlers.discarding())
                .statusCode());
        assertThrows(
            IllegalArgumentException.class,
            () -> second.restoreClient(new AgentClient(id, "A", AccessMode.READ_ONLY), "nothex"));
      }
    }
  }

  private static LocalEndpoint endpoint(Session session) throws Exception {
    return new LocalEndpoint(
        new ProfileTools(
            ProfileSource.live(session, "desktop-session"),
            AccessMode.READ_WRITE,
            new ActivityLog(),
            UmlProfileToolsTest.runtime()),
        0,
        Clock.systemUTC());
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
