package dev.architect.mcp;

import dev.architect.commands.PrototypeSession;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.*;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import java.io.IOException;
import java.util.Map;

/** Read-only transport spike exposing only the disposable sample session. */
public final class PrototypeMcp {
  public static final String PROTOCOL = "2025-11-25";

  private PrototypeMcp() {}

  private static McpServerFeatures.SyncToolSpecification info(PrototypeSession session) {
    return McpServerFeatures.SyncToolSpecification.builder()
        .tool(
            McpSchema.Tool.builder()
                .name("get_model_info")
                .description(
                    "Inspect the Phase 0 in-memory sample, including unsaved desktop renames. No disk model is open.")
                .inputSchema(
                    McpJsonDefaults.getMapper(),
                    "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}")
                .build())
        .callHandler(
            (exchange, request) -> {
              var snapshot = session.snapshot();
              var result =
                  Map.of(
                      "prototype",
                      true,
                      "mode",
                      "read-only",
                      "sessionId",
                      snapshot.sessionId().toString(),
                      "revision",
                      snapshot.revision(),
                      "elements",
                      snapshot.elements());
              try {
                return McpSchema.CallToolResult.builder()
                    .addTextContent(McpJsonDefaults.getMapper().writeValueAsString(result))
                    .isError(false)
                    .build();
              } catch (IOException ex) {
                throw new IllegalStateException("Cannot serialize sample", ex);
              }
            })
        .build();
  }

  public static McpSyncServer start(
      McpServerTransportProvider transport, PrototypeSession session) {
    return McpServer.sync(transport)
        .serverInfo("architect-phase0", "0.1.0")
        .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
        .tools(info(session))
        .build();
  }

  public static McpSyncServer start(
      McpStreamableServerTransportProvider transport, PrototypeSession session) {
    return McpServer.sync(transport)
        .serverInfo("architect-phase0", "0.1.0")
        .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
        .tools(info(session))
        .build();
  }

  public static void stdio() {
    var transport =
        new StdioServerTransportProvider(McpJsonDefaults.getMapper(), System.in, System.out, 65536);
    var server = start(transport, new PrototypeSession());
    Runtime.getRuntime().addShutdownHook(new Thread(server::close));
  }
}
