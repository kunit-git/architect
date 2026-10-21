package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.PrototypeSession;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LocalAttachmentTest {
  @Test
  void protocolReadsLiveSessionWithoutMutationAndDeniesForgedTools() throws Exception {
    var session = new PrototypeSession();
    try (var endpoint = new LocalAttachment(session)) {
      var uri = URI.create(endpoint.endpoint());
      var transport =
          HttpClientStreamableHttpTransport.builder("http://" + uri.getAuthority())
              .endpoint("/mcp")
              .addHttpRequestCustomizer(
                  (builder, method, u, body, context) ->
                      builder.header("Authorization", "Bearer " + endpoint.credential()))
              .build();
      var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
      try {
        assertEquals(PrototypeMcp.PROTOCOL, client.initialize().protocolVersion());
        assertEquals(1, client.listTools().tools().size());
        var before = session.snapshot();
        var result = client.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of()));
        assertFalse(Boolean.TRUE.equals(result.isError()));
        assertEquals(before, session.snapshot());
        session.rename(before.elements().get(1).id(), "Visible from desktop");
        result = client.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of()));
        assertTrue(
            ((McpSchema.TextContent) result.content().getFirst())
                .text()
                .contains("Visible from desktop"));
        var changed = session.snapshot();
        assertThrows(
            Exception.class,
            () -> client.callTool(new McpSchema.CallToolRequest("apply_change_set", Map.of())));
        var invalid =
            client.callTool(
                new McpSchema.CallToolRequest("get_model_info", Map.of("path", "/tmp")));
        assertTrue(Boolean.TRUE.equals(invalid.isError()));
        assertEquals(changed, session.snapshot());
      } finally {
        client.closeGracefully();
      }
    }
  }

  @Test
  void authenticationOriginAndHostAreCheckedBeforeProtocol() throws Exception {
    System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
    try (var endpoint = new LocalAttachment(new PrototypeSession());
        var http = HttpClient.newHttpClient()) {
      var uri = URI.create(endpoint.endpoint());
      for (String method : new String[] {"POST", "GET", "DELETE"}) {
        assertEquals(
            401,
            http.send(
                    HttpRequest.newBuilder(uri)
                        .method(method, HttpRequest.BodyPublishers.noBody())
                        .build(),
                    HttpResponse.BodyHandlers.discarding())
                .statusCode());
        assertEquals(
            403,
            http.send(
                    HttpRequest.newBuilder(uri)
                        .header("Origin", "https://untrusted.example")
                        .header("Authorization", "Bearer " + endpoint.credential())
                        .method(method, HttpRequest.BodyPublishers.noBody())
                        .build(),
                    HttpResponse.BodyHandlers.discarding())
                .statusCode());
      }
      assertEquals(
          401,
          http.send(
                  HttpRequest.newBuilder(uri).header("Authorization", "Bearer wrong").GET().build(),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode());
      // Use a raw socket so the test does not depend on restricted-header JDK properties.
      try (var socket = new Socket("127.0.0.1", uri.getPort())) {
        socket.setSoTimeout(5000);
        socket
            .getOutputStream()
            .write(
                ("GET /mcp HTTP/1.1\r\nHost: attacker.example\r\nAuthorization: Bearer "
                        + endpoint.credential()
                        + "\r\nConnection: close\r\n\r\n")
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertTrue(
            new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream()))
                .readLine()
                .contains("403"));
      }
    }
  }
}
