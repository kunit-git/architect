package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.CommitResult;
import dev.architect.commands.generic.Session;
import dev.architect.mcp.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * Agent access to the desktop's models: the opt-in local MCP endpoint, its authorized clients and
 * their activity. Agents attach to the workspace's own {@link Session}s, so they see unsaved edits
 * and share the command engine and undo history; there is never a second writable copy. They use
 * the profile tools of each model's language.
 *
 * <p>Inside a project the endpoint serves the project ({@link ProjectTools}): agents list, open,
 * create and close its models, which appear in the window, and it lasts while the project stays
 * open. A standalone model is served alone, while it stays open. Closing the project (or that
 * model) stops the endpoint, which invalidates every credential. Credentials exist only in memory
 * and are shown once.
 *
 * <p>Call methods on the event dispatch thread; listeners are notified there, including for
 * requests that arrive on server threads.
 */
public final class AgentAccess implements AutoCloseable {
  /** Receives agent access notifications on the event dispatch thread. */
  public interface Listener {
    /** The endpoint started or stopped, or a client was added, changed, revoked or connected. */
    default void accessChanged() {}

    /** An agent tool call was recorded. */
    default void activity(ActivityLog.Entry entry) {}
  }

  private final ProfileModelWorkspace workspace;
  private final int port;
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private LocalEndpoint endpoint;

  /** What the endpoint serves: a standalone model's session, or the project's folder. */
  private Session bound;

  private java.nio.file.Path boundProject;
  private final java.util.function.Consumer<LocalEndpoint> endpointListener =
      e -> onEdt(this::fireAccessChanged);
  private final java.util.function.Consumer<ActivityLog.Entry> activityListener =
      entry -> onEdt(() -> fireActivity(entry));

  /**
   * @param port loopback port for the endpoint, or 0 for any free port
   */
  AgentAccess(ProfileModelWorkspace workspace, int port) {
    this.workspace = Objects.requireNonNull(workspace);
    this.port = port;
    workspace.addListener(
        new ProfileModelWorkspace.Listener() {
          @Override
          public void workspaceChanged() {
            if (endpoint != null && !stillServed()) disable();
          }
        });
  }

  public void addListener(Listener listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(Listener listener) {
    listeners.remove(listener);
  }

  public boolean isEnabled() {
    return endpoint != null;
  }

  public Optional<LocalEndpoint> endpoint() {
    return Optional.ofNullable(endpoint);
  }

  /** Whether what the endpoint serves is still open: the project, or the standalone model. */
  private boolean stillServed() {
    if (boundProject != null)
      return workspace.project() != null && workspace.project().root().equals(boundProject);
    return bound != null && bound.status() != Session.Status.CLOSED;
  }

  /** Whether {@link #enable()} has something to serve: a project, or an open model. */
  public boolean canEnable() {
    return workspace.project() != null || workspace.isOpen();
  }

  /** Starts the endpoint for the window's project, or else its open model. */
  public void enable() throws Exception {
    if (endpoint != null) return;
    McpTools tools;
    Session session = null;
    var project = workspace.project();
    if (project != null)
      tools =
          new ProjectTools(
              new DesktopModels(workspace),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              workspace.runtime());
    else {
      session = workspace.session();
      tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              workspace.runtime());
    }
    endpoint = new LocalEndpoint(tools, port, Clock.systemUTC());
    bound = session;
    boundProject = project == null ? null : project.root();
    endpoint.addListener(endpointListener);
    tools.activity().addListener(activityListener);
    fireAccessChanged();
  }

  /** Stops the endpoint: every client is disconnected and every credential becomes invalid. */
  public void disable() {
    if (endpoint == null) return;
    var stopping = endpoint;
    endpoint = null;
    bound = null;
    boundProject = null;
    stopping.removeListener(endpointListener);
    stopping.tools().activity().removeListener(activityListener);
    try {
      stopping.close();
    } catch (Exception e) {
      // Stopping is best effort; the credentials are already revoked.
    } finally {
      fireAccessChanged();
    }
  }

  @Override
  public void close() {
    disable();
  }

  public LocalEndpoint.Issued addClient(String name, AccessMode mode) {
    return require().addClient(name, mode);
  }

  public void setMode(String clientId, AccessMode mode) {
    require().setMode(clientId, mode);
  }

  public void revoke(String clientId) {
    require().revoke(clientId);
  }

  public List<AgentClient> clients() {
    return endpoint == null ? List.of() : endpoint.clients();
  }

  /** Agent activity since the endpoint started, oldest first. */
  public List<ActivityLog.Entry> activity() {
    return endpoint == null ? List.of() : endpoint.tools().activity().entries();
  }

  /**
   * Reverts an agent's transaction from the desktop, if no later edit touched the same records; see
   * {@link Session#undoTransaction}.
   *
   * @throws CommandException if it is no longer in the history or later edits conflict
   */
  public CommitResult undo(ActivityLog.Entry entry) {
    if (entry.transactionId() == null)
      throw new IllegalArgumentException("This activity made no undoable change");
    // The model whose history holds the transaction; the active one when none still does.
    var session = workspace.session();
    String label = null;
    for (var model : workspace.models()) {
      var found =
          model.session().editor().history().stream()
              .filter(t -> t.id().equals(entry.transactionId()))
              .findFirst();
      if (found.isPresent()) {
        session = model.session();
        label = found.get().label();
        break;
      }
    }
    return session.undoTransaction(
        entry.transactionId(), "Undo " + (label == null ? "agent change" : label), null);
  }

  /** Setup text for a newly issued client: URL, header and example configurations. */
  public static String instructions(LocalEndpoint endpoint, LocalEndpoint.Issued issued) {
    var url = endpoint.url();
    var credential = issued.credential();
    return """
        Endpoint:       %s
        Transport:      Streamable HTTP (MCP %s)
        Header:         Authorization: Bearer %s
        Access:         %s (change or revoke it in Architect at any time)

        Claude Code:
          claude mcp add --transport http architect %s --header "Authorization: Bearer %s"

        JSON client configuration (for example .mcp.json):
          {
            "mcpServers": {
              "architect": {
                "type": "http",
                "url": "%s",
                "headers": { "Authorization": "Bearer %s" }
              }
            }
          }

        The credential works only while this project (or model) stays open and agent access
        is enabled.
        Keep it private: it is shown only once and is never stored by Architect.
        """
        .formatted(
            url,
            ArchitectMcp.PROTOCOL,
            credential,
            issued.client().mode().id(),
            url,
            credential,
            url,
            credential);
  }

  private LocalEndpoint require() {
    if (endpoint == null) throw new IllegalStateException("Agent access is not enabled");
    return endpoint;
  }

  private void fireAccessChanged() {
    for (var l : listeners) l.accessChanged();
  }

  private void fireActivity(ActivityLog.Entry entry) {
    for (var l : listeners) l.activity(entry);
  }

  private static void onEdt(Runnable action) {
    if (SwingUtilities.isEventDispatchThread()) action.run();
    else SwingUtilities.invokeLater(action);
  }
}
