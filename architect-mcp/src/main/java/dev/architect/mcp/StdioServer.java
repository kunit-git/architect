package dev.architect.mcp;

import dev.architect.commands.ModelSession;
import dev.architect.storage.ModelLockedException;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import java.io.*;
import java.nio.file.Path;

/**
 * {@code architect mcp --model <dir> --mode read-only|read-write}: one agent on stdin/stdout.
 * Stdout carries only protocol messages; diagnostics go to stderr.
 *
 * <p>Read-only serves verified disk snapshots without taking the model lock (unsaved desktop edits
 * are not visible). Read-write opens an editing session with the model's writer lock, exactly as
 * the desktop does; if another process holds it, startup fails with guidance to attach to that
 * process instead. Unsaved changes are discarded when the server stops.
 */
public final class StdioServer implements AutoCloseable {
  /** Largest accepted protocol message. */
  static final int MAX_MESSAGE = 1 << 20;

  private final McpSyncServer server;
  private final AutoCloseable session;
  private final java.util.function.BooleanSupplier dirty;
  private final McpTools tools;

  private StdioServer(
      McpSyncServer server,
      AutoCloseable session,
      java.util.function.BooleanSupplier dirty,
      McpTools tools) {
    this.server = server;
    this.session = session;
    this.dirty = dirty;
    this.tools = tools;
  }

  /**
   * @throws IOException if the model cannot be read, or (read-write) cannot be opened for editing;
   *     the message explains what to do
   */
  public static StdioServer start(Path model, AccessMode mode, InputStream in, OutputStream out)
      throws IOException {
    if (dev.architect.storage.GenericReader.formatVersion(model).orElse(1) == 2)
      return startProfile(
          model, mode, in, out, dev.architect.commands.generic.ProfileRuntime.standard());
    ModelSession session = null;
    ModelSource source;
    if (mode == AccessMode.READ_WRITE) {
      try {
        session = ModelSession.open(model);
      } catch (ModelLockedException e) {
        throw new IOException(
            "The model is open in another Architect process. To let an agent edit it there,"
                + " enable agent access in that desktop window (Model › Agent access) and attach"
                + " over HTTP; or close it, or use --mode read-only. ("
                + e.getMessage()
                + ")",
            e);
      }
      source = ModelSource.live(session, "standalone-session");
    } else {
      source = ModelSource.diskSnapshot(model);
      try {
        source.state();
      } catch (ToolError e) {
        throw new IOException(e.getMessage(), e);
      }
    }
    try {
      var tools = new ModelTools(source, mode, new ActivityLog());
      var client = new AgentClient("stdio", "stdio", mode);
      var transport =
          new StdioServerTransportProvider(McpJsonDefaults.getMapper(), in, out, MAX_MESSAGE);
      var opened = session;
      return new StdioServer(
          ArchitectMcp.stdio(transport, tools, client),
          session,
          () -> opened != null && opened.isDirty(),
          tools);
    } catch (RuntimeException e) {
      if (session != null) session.close();
      throw e;
    }
  }

  /**
   * The same for a format-2 model: the profile tools over a live {@link
   * dev.architect.commands.generic.Session} (read-write) or verified disk snapshots (read-only).
   */
  public static StdioServer startProfile(
      Path model,
      AccessMode mode,
      InputStream in,
      OutputStream out,
      dev.architect.commands.generic.ProfileRuntime runtime)
      throws IOException {
    dev.architect.commands.generic.Session session = null;
    ProfileSource source;
    if (mode == AccessMode.READ_WRITE) {
      try {
        session =
            dev.architect.commands.generic.Session.open(
                model,
                runtime.capabilities(),
                runtime.checks(),
                java.util.UUID::randomUUID,
                dev.architect.commands.generic.Editor.DEFAULT_HISTORY_LIMIT);
      } catch (ModelLockedException e) {
        throw new IOException(
            "The model is open in another Architect process; close it there, or use --mode"
                + " read-only. ("
                + e.getMessage()
                + ")",
            e);
      }
      source = ProfileSource.live(session, "standalone-session");
    } else {
      source = ProfileSource.disk(model, runtime);
      try {
        source.view();
      } catch (ToolError e) {
        throw new IOException(e.getMessage(), e);
      }
    }
    try {
      var tools = new ProfileTools(source, mode, new ActivityLog(), runtime);
      var client = new AgentClient("stdio", "stdio", mode);
      var transport =
          new StdioServerTransportProvider(McpJsonDefaults.getMapper(), in, out, MAX_MESSAGE);
      var opened = session;
      return new StdioServer(
          ArchitectMcp.stdio(transport, tools, client),
          session,
          () -> opened != null && opened.isDirty(),
          tools);
    } catch (RuntimeException e) {
      if (session != null) session.close();
      throw e;
    }
  }

  McpTools tools() {
    return tools;
  }

  /** Stops serving and, in read-write mode, releases the model lock without saving. */
  @Override
  public void close() throws IOException {
    try {
      server.close();
    } finally {
      if (session != null) {
        try {
          session.close();
        } catch (IOException | RuntimeException e) {
          throw e;
        } catch (Exception e) {
          throw new IOException(e);
        }
      }
    }
  }

  /** Runs on System.in/System.out until the process ends. */
  public static void run(Path model, AccessMode mode, PrintStream err) throws IOException {
    var server = start(model, mode, System.in, System.out);
    err.println(
        "Architect MCP server ("
            + mode.id()
            + ", protocol "
            + ArchitectMcp.PROTOCOL
            + ") serving "
            + model.toAbsolutePath()
            + (mode == AccessMode.READ_ONLY
                ? "; disk snapshots, unsaved desktop edits are not visible"
                : "; unsaved changes are lost unless save_model is called"));
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  try {
                    if (server.dirty.getAsBoolean())
                      err.println("Architect MCP server stopped with unsaved changes (discarded)");
                    server.close();
                  } catch (IOException | RuntimeException e) {
                    err.println("Closing the model failed: " + e.getMessage());
                  }
                }));
  }
}
