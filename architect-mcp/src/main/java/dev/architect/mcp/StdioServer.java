package dev.architect.mcp;

import dev.architect.storage.ModelLockedException;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import java.io.*;
import java.nio.file.Path;

/**
 * {@code architect mcp --model <dir> --mode read-only|read-write}, or {@code --project <dir>
 * [--model <key>]}: one agent on stdin/stdout, serving one model or a project's models. Stdout
 * carries only protocol messages; diagnostics go to stderr.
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
  public static StdioServer start(
      Path model,
      AccessMode mode,
      InputStream in,
      OutputStream out,
      dev.architect.application.ApplicationRuntime runtime)
      throws IOException {
    var version = dev.architect.storage.GenericReader.formatVersion(model);
    if (version.isEmpty())
      throw new IOException(model + " is not an Architect model folder (no readable manifest)");
    if (version.getAsInt() != 2)
      throw new IOException(
          "UNSUPPORTED_FORMAT_VERSION: "
              + model
              + " uses native format "
              + version.getAsInt()
              + ", which this Architect does not serve; the folder was not changed");
    return startProfile(model, mode, in, out, runtime);
  }

  /**
   * The profile tools over a live {@link dev.architect.commands.generic.Session} (read-write) or
   * verified disk snapshots (read-only).
   */
  public static StdioServer startProfile(
      Path model,
      AccessMode mode,
      InputStream in,
      OutputStream out,
      dev.architect.application.ApplicationRuntime runtime)
      throws IOException {
    dev.architect.commands.generic.Session session = null;
    ProfileSource source;
    if (mode == AccessMode.READ_WRITE) {
      try {
        // The model's project, if any, resolves its references to the project's other models.
        session = new dev.architect.application.ModelSessions(runtime).open(model);
      } catch (ModelLockedException e) {
        throw new IOException(
            "The model is open in another Architect process. To let an agent edit it there,"
                + " enable agent access in that desktop window (Model › Agent Access) and attach"
                + " over HTTP; or close it, or use --mode read-only. ("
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

  /**
   * The tools of a project (docs/mcp.md): its models are opened, created and closed by the agent;
   * {@code initial}, when not null, is opened at startup. Read-write opens editing sessions with
   * the models' writer locks; read-only serves verified disk snapshots.
   *
   * @throws IOException if the project or the initial model cannot be opened; the message explains
   *     what to do
   */
  public static StdioServer startProject(
      Path projectRoot,
      java.util.UUID initial,
      AccessMode mode,
      InputStream in,
      OutputStream out,
      dev.architect.application.ApplicationRuntime runtime)
      throws IOException {
    dev.architect.project.Project project;
    try {
      project = dev.architect.project.Project.open(projectRoot);
    } catch (dev.architect.project.ProjectException e) {
      throw new IOException(e.getMessage(), e);
    }
    ProjectTools.Host host;
    ProjectHosts.Live live = null;
    if (mode == AccessMode.READ_WRITE) {
      live =
          new ProjectHosts.Live(
              new dev.architect.application.OpenModels(
                  project, new dev.architect.application.ModelSessions(runtime)));
      host = live;
    } else host = new ProjectHosts.Disk(project, runtime);
    try {
      if (initial != null) {
        try {
          host.open(initial);
        } catch (ModelLockedException e) {
          throw new IOException(
              "The model is open in another Architect process. To let an agent edit it there,"
                  + " enable agent access in that desktop window (Model › Agent Access) and"
                  + " attach over HTTP; or close it, or use --mode read-only. ("
                  + e.getMessage()
                  + ")",
              e);
        }
      }
      var tools = new ProjectTools(host, mode, new ActivityLog(), runtime);
      var client = new AgentClient("stdio", "stdio", mode);
      var transport =
          new StdioServerTransportProvider(McpJsonDefaults.getMapper(), in, out, MAX_MESSAGE);
      var opened = live;
      return new StdioServer(
          ArchitectMcp.stdio(transport, tools, client),
          live,
          () -> opened != null && opened.dirty(),
          tools);
    } catch (IOException | RuntimeException e) {
      if (live != null) live.close();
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
  public static void run(
      Path model,
      AccessMode mode,
      PrintStream err,
      dev.architect.application.ApplicationRuntime runtime)
      throws IOException {
    var server = start(model, mode, System.in, System.out, runtime);
    serve(server, model.toAbsolutePath().toString(), mode, err);
  }

  /**
   * Serves a project on System.in/System.out until the process ends, with {@code initial} (or no
   * model) open.
   */
  public static void runProject(
      Path project,
      java.util.UUID initial,
      AccessMode mode,
      PrintStream err,
      dev.architect.application.ApplicationRuntime runtime)
      throws IOException {
    var server = startProject(project, initial, mode, System.in, System.out, runtime);
    serve(server, "project " + project.toAbsolutePath(), mode, err);
  }

  private static void serve(StdioServer server, String what, AccessMode mode, PrintStream err) {
    err.println(
        "Architect MCP server ("
            + mode.id()
            + ", protocol "
            + ArchitectMcp.PROTOCOL
            + ") serving "
            + what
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
