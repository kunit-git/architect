package dev.architect.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.*;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;

/**
 * Binds {@link McpTools} (the profile tools of a model) to the MCP Java SDK (protocol {@value
 * #PROTOCOL}). The SDK owns the lifecycle, JSON-RPC and protocol errors; this class only declares
 * tools and maps results.
 *
 * <p>Authorization never relies on discovery: tools a client may not use are hidden from its {@code
 * tools/list}, and {@link McpTools#call} rejects them again with {@code ACCESS_DENIED} if called
 * directly. A read-only stdio server does not register mutation tools at all.
 */
public final class ArchitectMcp {
  public static final String PROTOCOL = "2025-11-25";

  /** Transport-context key holding the authenticated {@link AgentClient}. */
  public static final String CLIENT = "architect.client";

  /** The server version announced at initialization. */
  public static final String SERVER_VERSION = "0.1.1";

  private ArchitectMcp() {}

  /** A stdio server for one client whose mode is fixed at launch. */
  public static McpSyncServer stdio(
      McpServerTransportProvider transport, McpTools tools, AgentClient client) {
    var visible = tools.specs(client.mode());
    return McpServer.sync(transport)
        .serverInfo("architect", SERVER_VERSION)
        .instructions(tools.instructions())
        .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
        .tools(specifications(tools, visible, exchange -> client))
        .build();
  }

  /**
   * A Streamable HTTP server shared by several clients; {@code clients} resolves the authenticated
   * client from a request's transport context, or null.
   */
  public static McpSyncServer http(
      McpStreamableServerTransportProvider transport,
      McpTools tools,
      Function<McpTransportContext, AgentClient> clients) {
    return McpServer.sync(transport)
        .serverInfo("architect", SERVER_VERSION)
        .instructions(tools.instructions())
        .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
        .addToolFilter(
            (context, tool) -> {
              var client = clients.apply(context);
              return client != null
                  && !client.isRevoked()
                  && client.isActive()
                  && tools.specs(client.mode()).stream().anyMatch(s -> s.id().equals(tool.name()));
            })
        .tools(
            specifications(
                tools,
                tools.specs(tools.maximum()),
                exchange -> clients.apply(exchange.transportContext())))
        .build();
  }

  private static List<McpServerFeatures.SyncToolSpecification> specifications(
      McpTools tools,
      List<McpTools.Spec> visible,
      Function<McpSyncServerExchange, AgentClient> client) {
    var out = new ArrayList<McpServerFeatures.SyncToolSpecification>();
    for (var tool : visible)
      out.add(
          McpServerFeatures.SyncToolSpecification.builder()
              .tool(definition(tool))
              .callHandler(
                  (exchange, request) -> {
                    var caller = client.apply(exchange);
                    if (caller == null)
                      return error(new ToolError("ACCESS_DENIED", "Not authenticated"));
                    try {
                      return success(tools.call(caller, tool.id(), request.arguments()));
                    } catch (ToolError e) {
                      return error(e);
                    }
                  })
              .build());
    return out;
  }

  private static McpSchema.CallToolResult success(Map<String, Object> result) {
    return McpSchema.CallToolResult.builder()
        .structuredContent(result)
        .addTextContent(text(result))
        .isError(false)
        .build();
  }

  private static McpSchema.CallToolResult error(ToolError e) {
    var body =
        Map.<String, Object>of("schemaVersion", ProfileTools.SCHEMA_VERSION, "error", e.toJson());
    return McpSchema.CallToolResult.builder()
        .structuredContent(body)
        .addTextContent(text(body))
        .isError(true)
        .build();
  }

  static String text(Object value) {
    try {
      return McpJsonDefaults.getMapper().writeValueAsString(value);
    } catch (IOException e) {
      throw new IllegalStateException("Cannot serialize a tool result", e);
    }
  }

  static McpSchema.Tool definition(McpTools.Spec spec) {
    var readOnly = spec.required() == AccessMode.READ_ONLY;
    return McpSchema.Tool.builder()
        .name(spec.id())
        .title(spec.title())
        .description(spec.description())
        .inputSchema(McpJsonDefaults.getMapper(), spec.schema())
        .annotations(
            new McpSchema.ToolAnnotations(
                spec.title(), readOnly, spec.destructive(), !readOnly, false, null))
        .build();
  }
}
