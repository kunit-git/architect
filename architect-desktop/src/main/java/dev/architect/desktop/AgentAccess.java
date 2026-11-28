package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.CommitResult;
import dev.architect.commands.generic.Session;
import dev.architect.mcp.*;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * create and close its models, which appear in the window. Each project has its own agent
 * configuration ({@link ProjectAgents}): a port, fixed once the user chooses it; whether access is
 * on; and its clients, each with its mode, whether it is active and its credential's hash. So an
 * agent configured once reconnects whenever the project is open, and access the user left on starts
 * again when the project is opened. Closing the project stops the endpoint without changing that
 * configuration; turning access off is remembered.
 *
 * <p>The configuration is the user's, kept in their settings ({@link AgentStore}) for the project's
 * folder and ID, never in the project: a folder from someone else brings no grants. Settings that
 * might belong to the project but that the user has not confirmed (left in the folder by an earlier
 * version, kept for another project in this folder, or kept for this project in a folder it has
 * left) are only {@link #offer() offered}: they apply once the user accepts them.
 *
 * <p>A standalone model is served alone, on any free port, while it stays open: its clients and
 * credentials exist only in memory and die with the endpoint.
 *
 * <p>Call methods on the event dispatch thread; listeners are notified there, including for
 * requests that arrive on server threads.
 */
public final class AgentAccess implements AutoCloseable {
  /** Receives agent access notifications on the event dispatch thread. */
  public interface Listener {
    /** The endpoint started or stopped, or a client was added, changed, removed or connected. */
    default void accessChanged() {}

    /** An agent tool call was recorded. */
    default void activity(ActivityLog.Entry entry) {}
  }

  /**
   * Agent settings that need the user's decision before they apply to the open project.
   *
   * @param kind where they come from
   * @param agents the settings
   * @param from the folder they were kept for: the project's own, or where the project was before
   */
  public record Offer(Kind kind, ProjectAgents agents, Path from) {
    public enum Kind {
      /** Left in the project folder by an earlier version; may have come with the folder. */
      LEGACY,
      /** Kept for this folder, but for a project with another ID that was there before. */
      OTHER_PROJECT,
      /** Kept for this project in another folder that no longer holds it: the project moved. */
      MOVED
    }
  }

  private final ProfileModelWorkspace workspace;
  private final AgentStore store;
  private final Clock clock;
  private final List<Listener> listeners = new CopyOnWriteArrayList<>();
  private LocalEndpoint endpoint;

  /** What the endpoint serves: a standalone model's session, or the project's folder. */
  private Session bound;

  private Path boundProject;

  /** The open project's folder (resolved), ID and agent configuration; null outside a project. */
  private Path configRoot;

  private UUID projectId;
  private ProjectAgents config;

  /** Settings that await the user's decision, or null. */
  private Offer offer;

  /** Why the project's configuration could not be read, or access could not start again. */
  private String problem;

  private final java.util.function.Consumer<LocalEndpoint> endpointListener =
      e -> onEdt(this::fireAccessChanged);
  private final java.util.function.Consumer<ActivityLog.Entry> activityListener =
      entry -> onEdt(() -> fireActivity(entry));

  AgentAccess(ProfileModelWorkspace workspace, AgentStore store) {
    this(workspace, store, Clock.systemUTC());
  }

  AgentAccess(ProfileModelWorkspace workspace, AgentStore store, Clock clock) {
    this.workspace = Objects.requireNonNull(workspace);
    this.store = Objects.requireNonNull(store);
    this.clock = Objects.requireNonNull(clock);
    workspace.addListener(
        new ProfileModelWorkspace.Listener() {
          @Override
          public void workspaceChanged() {
            followWorkspace();
          }
        });
    followWorkspace();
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

  /** Whether a project is open, whose agent configuration is kept. */
  public boolean isProject() {
    return config != null;
  }

  /** The open project's fixed port, or 0 outside a project or while none has been chosen. */
  public int port() {
    return config == null ? 0 : config.port();
  }

  /** Whether the open project needs a port chosen ({@link #setPort}) before access can start. */
  public boolean needsPort() {
    return config != null && config.port() == 0;
  }

  /** Why the project's agent configuration could not be read or access could not start, or null. */
  public String problem() {
    return problem;
  }

  /** Agent settings found for the open project that apply only once the user accepts them. */
  public Optional<Offer> offer() {
    return Optional.ofNullable(offer);
  }

  /**
   * Stops the endpoint when what it serves closed, and loads (and resumes) a newly open project.
   */
  private void followWorkspace() {
    if (endpoint != null && !stillServed()) stop();
    var project = workspace.project();
    var root = project == null ? null : AgentStore.canonical(project.root());
    var id = project == null ? null : project.manifest().id();
    if (Objects.equals(root, configRoot) && Objects.equals(id, projectId)) return;
    configRoot = root;
    projectId = id;
    config = null;
    offer = null;
    problem = null;
    if (root != null) {
      config = ProjectAgents.NONE;
      try {
        load();
      } catch (IOException e) {
        problem = "Could not read this project's agent settings: " + e.getMessage();
      }
      resume();
    }
    fireAccessChanged();
  }

  /**
   * The user's configuration for the open project, when it is kept for this folder and this
   * project; anything else that might be meant for it becomes the {@link #offer}.
   */
  private void load() throws IOException {
    var entry = store.find(configRoot);
    if (entry.isPresent()) {
      if (entry.get().projectId().equals(projectId)) config = entry.get().agents();
      else offer = new Offer(Offer.Kind.OTHER_PROJECT, entry.get().agents(), configRoot);
      return;
    }
    var legacy = ProjectAgents.legacy(configRoot);
    if (legacy.isPresent()) {
      offer = new Offer(Offer.Kind.LEGACY, legacy.get(), configRoot);
      return;
    }
    for (var e : store.entries())
      if (e.projectId().equals(projectId)
          && !e.root().equals(configRoot)
          && !holdsProject(e.root(), projectId)) {
        offer = new Offer(Offer.Kind.MOVED, e.agents(), e.root());
        return;
      }
  }

  /** Whether {@code root} still holds project {@code id}: a clone or worktree, not a move. */
  private static boolean holdsProject(Path root, UUID id) {
    try {
      if (!Project.isProject(root)) return false;
      var manifest = Files.readAllBytes(root.resolve(ProjectManifest.FILE));
      return ProjectManifest.read(manifest).id().equals(id);
    } catch (IOException | RuntimeException e) {
      return false;
    }
  }

  /** Starts access again when the user left it on for the open project. */
  private void resume() {
    if (config == null || !config.enabled() || config.port() == 0 || endpoint != null) return;
    try {
      start();
    } catch (Exception e) {
      problem =
          "Agent access could not start again on port "
              + config.port()
              + ", the port fixed for this project: "
              + reason(e);
    }
  }

  /**
   * Applies the {@link #offer}ed settings to the open project, replacing its current ones, and
   * starts access if they have it on. Settings left in the project folder are then deleted there;
   * those of the project's earlier folder are moved. Only while access is off.
   */
  public void acceptOffer() throws IOException {
    var accepted = requireOffer();
    if (endpoint != null) throw new IllegalStateException("Turn agent access off first");
    save(accepted.agents());
    offer = null;
    problem = null;
    try {
      switch (accepted.kind()) {
        case LEGACY -> ProjectAgents.deleteLegacy(configRoot);
        case MOVED -> store.delete(accepted.from());
        case OTHER_PROJECT -> {}
      }
    } catch (IOException e) {
      problem = "The settings apply, but the old copy could not be deleted: " + e.getMessage();
    }
    resume();
    fireAccessChanged();
  }

  /** Discards the {@link #offer}ed settings: they are deleted and never offered again. */
  public void discardOffer() throws IOException {
    var discarded = requireOffer();
    switch (discarded.kind()) {
      case LEGACY -> ProjectAgents.deleteLegacy(configRoot);
      case MOVED -> store.delete(discarded.from());
      case OTHER_PROJECT -> {
        if (store.find(configRoot).filter(e -> !e.projectId().equals(projectId)).isPresent())
          store.delete(configRoot);
      }
    }
    offer = null;
    fireAccessChanged();
  }

  private Offer requireOffer() {
    if (offer == null) throw new IllegalStateException("No agent settings to review");
    return offer;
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

  /** A free loopback port to suggest when the user chooses the project's port. */
  public static int freePort() {
    try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    } catch (IOException e) {
      return 0;
    }
  }

  /**
   * Chooses the open project's port. It stays fixed for the project: agents configured with it keep
   * reaching the endpoint. It can be changed only while access is off, and agents must then be
   * configured with the new URL.
   */
  public void setPort(int port) throws IOException {
    if (config == null) throw new IllegalStateException("Only a project keeps a port");
    if (endpoint != null) throw new IllegalStateException("Turn agent access off first");
    save(config.withPort(port));
    fireAccessChanged();
  }

  /**
   * Starts the endpoint for the window's project, on its fixed port, or else for its open model, on
   * any free port. A project remembers that access is on.
   */
  public void enable() throws Exception {
    if (endpoint != null) return;
    if (needsPort()) throw new IllegalStateException("Choose a port for this project first");
    try {
      start();
    } catch (Exception e) {
      if (config != null && inUse(e))
        throw new IOException(
            "port " + config.port() + ", fixed for this project, is in use by another program", e);
      throw e;
    }
    problem = null;
    if (config != null && !config.enabled()) {
      try {
        save(config.withEnabled(true));
      } catch (IOException e) {
        problem = "Agent access is on, but could not be remembered: " + e.getMessage();
      }
    }
    fireAccessChanged();
  }

  private void start() throws Exception {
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
    var started = new LocalEndpoint(tools, project == null ? 0 : config.port(), clock);
    if (project != null)
      try {
        for (var c : config.clients())
          started.restoreClient(c.toAgentClient(), c.credentialSha256());
      } catch (RuntimeException e) {
        started.close();
        throw e;
      }
    endpoint = started;
    bound = session;
    boundProject = project == null ? null : project.root();
    endpoint.addListener(endpointListener);
    tools.activity().addListener(activityListener);
    fireAccessChanged();
  }

  /**
   * Turns access off: every client is disconnected. A project remembers that access is off and
   * keeps its clients, whose credentials work again when access is turned on; a standalone model's
   * credentials become invalid.
   */
  public void disable() {
    stop();
    if (config != null && config.enabled()) {
      try {
        save(config.withEnabled(false));
      } catch (IOException e) {
        problem = "Agent access is off, but could not be remembered: " + e.getMessage();
        fireAccessChanged();
      }
    }
  }

  /** Stops the endpoint without changing the project's configuration. */
  private void stop() {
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

  /**
   * Stops the endpoint when the window closes; a project's access stays on for its next opening.
   */
  @Override
  public void close() {
    stop();
  }

  /** Authorizes a new client; a project's client is remembered with its credential's hash. */
  public LocalEndpoint.Issued addClient(String name, AccessMode mode) {
    var issued = require().addClient(name, mode);
    if (config != null) {
      var c = issued.client();
      try {
        save(
            config.withClient(
                new ProjectAgents.Client(
                    c.id(), c.name(), c.mode(), true, issued.credentialSha256(), clock.instant())));
      } catch (IOException e) {
        endpoint.remove(c.id());
        throw new UncheckedIOException("Could not remember the client: " + e.getMessage(), e);
      }
    }
    return issued;
  }

  public void setMode(String clientId, AccessMode mode) {
    if (endpoint != null) endpoint.setMode(clientId, mode);
    if (config != null)
      update(
          clientId,
          c ->
              new ProjectAgents.Client(
                  c.id(), c.name(), mode, c.active(), c.credentialSha256(), c.added()));
  }

  /**
   * Activates or deactivates a client. A deactivated client keeps its credential, but every request
   * is refused until it is activated again; a project remembers the choice.
   */
  public void setActive(String clientId, boolean active) {
    if (endpoint != null) endpoint.setActive(clientId, active);
    if (config != null)
      update(
          clientId,
          c ->
              new ProjectAgents.Client(
                  c.id(), c.name(), c.mode(), active, c.credentialSha256(), c.added()));
  }

  /** Removes a client permanently: its credential never works again, even in the project. */
  public void remove(String clientId) {
    if (endpoint != null && endpoint.clients().stream().anyMatch(c -> c.id().equals(clientId)))
      endpoint.remove(clientId);
    if (config != null) update(clientId, c -> null);
  }

  private void update(
      String clientId, java.util.function.UnaryOperator<ProjectAgents.Client> change) {
    var current =
        config
            .client(clientId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown client " + clientId));
    try {
      save(config.replacing(clientId, change.apply(current)));
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Changed for now, but could not be remembered: " + e.getMessage(), e);
    } finally {
      fireAccessChanged();
    }
  }

  /** Keeps the open project's configuration in the user's settings, for its folder and ID. */
  private void save(ProjectAgents changed) throws IOException {
    store.save(new AgentStore.Entry(configRoot, projectId, changed));
    config = changed;
    // Another project's settings for this folder are replaced by these.
    if (offer != null && offer.kind() == Offer.Kind.OTHER_PROJECT) offer = null;
  }

  /**
   * The clients: the endpoint's while it runs, else the project's configured ones (none for a
   * standalone model).
   */
  public List<AgentClient> clients() {
    if (endpoint != null) return endpoint.clients();
    if (config == null) return List.of();
    return config.clients().stream().map(ProjectAgents.Client::toAgentClient).toList();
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
  public String instructions(LocalEndpoint.Issued issued) {
    return instructions(require(), issued, config != null);
  }

  /**
   * Setup text for a newly issued client.
   *
   * @param kept whether the client is a project's, which keeps working whenever the project is open
   */
  static String instructions(LocalEndpoint endpoint, LocalEndpoint.Issued issued, boolean kept) {
    var url = endpoint.url();
    var credential = issued.credential();
    return """
        Endpoint:       %s
        Transport:      Streamable HTTP (MCP %s)
        Header:         Authorization: Bearer %s
        Access:         %s (change, deactivate or remove it in Architect at any time)

        Claude Code:
          claude mcp add --transport http architect %s --header "Authorization: Bearer %s"

        Codex (~/.codex/config.toml):
          [mcp_servers.architect]
          url = "%s"
          http_headers = { Authorization = "Bearer %s" }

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

        %s
        Keep it private: it is shown only once and Architect stores only its hash.
        """
        .formatted(
            url,
            ArchitectMcp.PROTOCOL,
            credential,
            issued.client().mode().id(),
            url,
            credential,
            url,
            credential,
            url,
            credential,
            kept
                ? "This project keeps the client and its port: the credential works whenever the\n"
                    + "project is open with agent access on, until you deactivate or remove it."
                : "The credential works only while this model stays open and agent access is on.");
  }

  private static String reason(Exception e) {
    return inUse(e) ? "it is in use by another program" : String.valueOf(e.getMessage());
  }

  private static boolean inUse(Throwable e) {
    for (var t = e; t != null; t = t.getCause())
      if (t instanceof java.net.BindException) return true;
    return false;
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
