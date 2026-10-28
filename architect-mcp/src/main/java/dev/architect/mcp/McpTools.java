package dev.architect.mcp;

import java.util.*;

/**
 * A transport-independent set of Architect MCP tools: the UML tools of a format-1 model ({@link
 * ModelTools}) or the profile-driven tools of a format-2 model ({@link ProfileTools}). {@link
 * ArchitectMcp} binds either to stdio or HTTP with the same access rules: tools a client may not
 * use are not listed, and {@link #call} refuses them again with {@code ACCESS_DENIED}.
 */
public interface McpTools {
  /**
   * A tool as servers list it: its name, the access it requires, and its title, description and
   * JSON input schema; {@code destructive} tools may remove model content.
   */
  record Spec(
      String id,
      AccessMode required,
      String title,
      String description,
      String schema,
      boolean destructive) {}

  /** The tools a client with {@code mode} is shown. */
  List<Spec> specs(AccessMode mode);

  /** The most this server ever allows; read-only for a disk snapshot. */
  AccessMode maximum();

  /** Runs one tool call; throws {@link ToolError} with a stable code. */
  Map<String, Object> call(AgentClient client, String name, Map<String, Object> arguments);

  /** The server instructions agents receive at initialization. */
  String instructions();

  ActivityLog activity();
}
