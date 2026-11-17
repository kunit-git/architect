package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.CommitResult;
import dev.architect.commands.generic.Session;
import dev.architect.commands.generic.Transaction;
import dev.architect.mcp.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * Agent access to the desktop's open model: the opt-in local MCP endpoint, its authorized clients
 * and their activity. Agents attach to the workspace's own {@link Session}, so they see unsaved
 * edits and share the command engine and undo history; there is never a second writable copy. They
 * use the profile tools of the model's language.
 *
 * <p>The endpoint is scoped to one open model. Closing or switching the model stops it, which
 * invalidates every credential. Credentials exist only in memory and are shown once.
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
  private Session bound;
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
            // Agents keep their model while another open model becomes active.
            if (endpoint != null && (bound == null || bound.status() == Session.Status.CLOSED))
              disable();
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

  /** Starts the endpoint for the open model. */
  public void enable() throws Exception {
    if (endpoint != null) return;
    var session = workspace.session();
    var tools =
        new ProfileTools(
            ProfileSource.live(session, "desktop-session"),
            AccessMode.READ_WRITE,
            new ActivityLog(),
            workspace.runtime());
    endpoint = new LocalEndpoint(tools, port, Clock.systemUTC());
    bound = session;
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
    var label =
        workspace.session().editor().history().stream()
            .filter(t -> t.id().equals(entry.transactionId()))
            .findFirst()
            .map(Transaction::label)
            .orElse("agent change");
    return workspace.session().undoTransaction(entry.transactionId(), "Undo " + label, null);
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

        The credential works only while this model stays open and agent access is enabled.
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
