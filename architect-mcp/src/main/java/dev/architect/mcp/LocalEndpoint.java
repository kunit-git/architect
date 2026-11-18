package dev.architect.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.eclipse.jetty.ee10.servlet.*;
import org.eclipse.jetty.server.*;

/**
 * The opt-in local Streamable HTTP endpoint through which agents attach to a live model session
 * (normally the desktop's), sharing its unsaved edits, command queue and undo history.
 *
 * <ul>
 *   <li>Binds IPv4 loopback only; requests must name exactly that host and port, and browser
 *       origins other than the endpoint itself are refused (DNS-rebinding protection).
 *   <li>Every request needs {@code Authorization: Bearer <credential>}. Credentials are issued per
 *       client by trusted UI, shown once, and kept only as SHA-256 hashes: never in model files,
 *       settings or logs. A client the UI remembers (a project's, see {@link ProjectAgents}) is
 *       restored from its hash with {@link #restoreClient}; any other dies with the endpoint.
 *   <li>Each client has a granted mode that the UI can change, deactivate, revoke or remove at any
 *       time; the change applies to the next request and to queued mutations (see {@link
 *       ProfileTools}).
 *   <li>Sessions are bounded: at most {@value #MAX_SESSIONS_PER_CLIENT} open protocol sessions per
 *       client; a client ends one with HTTP DELETE, and stopping the endpoint ends all.
 * </ul>
 */
public final class LocalEndpoint implements AutoCloseable {
  public static final String PATH = "/mcp";
  static final int MAX_CLIENTS = 32;
  static final int MAX_SESSIONS_PER_CLIENT = 8;
  static final int MAX_REQUEST = 1 << 20;
  private static final String SESSION_HEADER = "Mcp-Session-Id";

  /** A newly authorized client and its credential, which is not retrievable later. */
  public record Issued(AgentClient client, String credential) {
    /** The SHA-256 hash (lowercase hex) of the credential: what may be stored to restore it. */
    public String credentialSha256() {
      return Json.sha256(credential);
    }
  }

  private final Server server = new Server();
  private final ServerConnector connector = new ServerConnector(server);
  private final McpTools tools;
  private final McpSyncServer mcp;
  private final Clock clock;
  private final Map<String, AgentClient> byCredentialHash = new ConcurrentHashMap<>();
  private final Map<String, AgentClient> clients =
      Collections.synchronizedMap(new LinkedHashMap<>());
  private final Map<String, Set<String>> sessions = new ConcurrentHashMap<>();
  private final List<Consumer<LocalEndpoint>> listeners = new CopyOnWriteArrayList<>();
  private final SecureRandom random = new SecureRandom();

  /**
   * Starts listening.
   *
   * @param port the loopback port, or 0 for any free port
   */
  public LocalEndpoint(McpTools tools, int port, Clock clock) throws Exception {
    this.tools = Objects.requireNonNull(tools);
    this.clock = Objects.requireNonNull(clock);
    connector.setHost("127.0.0.1");
    connector.setPort(port);
    server.addConnector(connector);
    var context = new ServletContextHandler();
    context.setContextPath("/");
    // SDK 2.1.0 leaks its private session-sweeper scheduler on close, so idle sessions are not
    // swept; instead the filter bounds sessions per client and stopping the endpoint ends them.
    var transport =
        HttpServletStreamableServerTransportProvider.builder()
            .mcpEndpoint(PATH)
            .sessionSweepInterval(null)
            .maxRequestSize(MAX_REQUEST)
            .contextExtractor(
                request ->
                    request.getAttribute(ArchitectMcp.CLIENT) instanceof AgentClient c
                        ? McpTransportContext.create(Map.of(ArchitectMcp.CLIENT, c))
                        : McpTransportContext.EMPTY)
            .build();
    mcp = ArchitectMcp.http(transport, tools, LocalEndpoint::client);
    var filter = new FilterHolder(new Guard());
    filter.setAsyncSupported(true);
    context.addFilter(filter, "/*", EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC));
    var servlet = new ServletHolder(transport);
    servlet.setAsyncSupported(true);
    context.addServlet(servlet, PATH);
    server.setHandler(context);
    try {
      server.start();
    } catch (Exception e) {
      mcp.close();
      server.stop();
      throw e;
    }
  }

  private static AgentClient client(McpTransportContext context) {
    return context.get(ArchitectMcp.CLIENT) instanceof AgentClient c ? c : null;
  }

  public McpTools tools() {
    return tools;
  }

  /** The URL agents connect to. */
  public String url() {
    return "http://127.0.0.1:" + connector.getLocalPort() + PATH;
  }

  public int port() {
    return connector.getLocalPort();
  }

  /** Authorizes a new client. Show the credential once, in trusted local UI only. */
  public Issued addClient(String name, AccessMode mode) {
    var clean = Objects.requireNonNull(name).strip();
    if (clean.isEmpty() || clean.length() > 80)
      throw new IllegalArgumentException("Client names need 1 to 80 characters");
    if (mode == AccessMode.READ_WRITE && tools.maximum() != AccessMode.READ_WRITE)
      throw new IllegalArgumentException("This endpoint is read-only");
    AgentClient client;
    String credential;
    synchronized (clients) {
      if (clients.values().stream().filter(c -> !c.isRevoked()).count() >= MAX_CLIENTS)
        throw new IllegalStateException("At most " + MAX_CLIENTS + " clients; revoke one first");
      var bytes = new byte[32];
      random.nextBytes(bytes);
      credential = "arch_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
      var id = HexFormat.of().formatHex(bytes, 0, 4);
      while (clients.containsKey(id)) id = Integer.toHexString(random.nextInt());
      client = new AgentClient(id, clean, mode);
      clients.put(id, client);
      byCredentialHash.put(Json.sha256(credential), client);
    }
    fire();
    return new Issued(client, credential);
  }

  /**
   * Authorizes a client remembered from an earlier endpoint by the SHA-256 hash of its credential,
   * so an agent configured once reconnects with the same credential.
   */
  public void restoreClient(AgentClient client, String credentialSha256) {
    Objects.requireNonNull(client);
    if (!credentialSha256.matches("[0-9a-f]{64}"))
      throw new IllegalArgumentException("Not a SHA-256 credential hash");
    if (client.mode() == AccessMode.READ_WRITE && tools.maximum() != AccessMode.READ_WRITE)
      throw new IllegalArgumentException("This endpoint is read-only");
    synchronized (clients) {
      if (clients.containsKey(client.id()))
        throw new IllegalArgumentException("Duplicate client " + client.id());
      if (byCredentialHash.containsKey(credentialSha256))
        throw new IllegalArgumentException("Duplicate credential of client " + client.id());
      clients.put(client.id(), client);
      byCredentialHash.put(credentialSha256, client);
    }
    fire();
  }

  /** Changes a client's mode; a downgrade applies to its next request and to queued edits. */
  public void setMode(String clientId, AccessMode mode) {
    var client = require(clientId);
    if (client.isRevoked()) throw new IllegalStateException("The client was revoked");
    if (mode == AccessMode.READ_WRITE && tools.maximum() != AccessMode.READ_WRITE)
      throw new IllegalArgumentException("This endpoint is read-only");
    client.setMode(mode);
    fire();
  }

  /**
   * Activates or deactivates a client. A deactivated client keeps its credential, but its requests
   * are refused (403), its sessions end and its queued edits are rejected until it is activated.
   */
  public void setActive(String clientId, boolean active) {
    var client = require(clientId);
    if (client.isRevoked()) throw new IllegalStateException("The client was revoked");
    client.setActive(active);
    if (!active) sessions.remove(clientId);
    fire();
  }

  /** Revokes and forgets a client: its credential never works again and it leaves the list. */
  public void remove(String clientId) {
    var client = require(clientId);
    client.revoke();
    byCredentialHash.values().removeIf(c -> c == client);
    sessions.remove(clientId);
    clients.remove(clientId);
    fire();
  }

  /** Revokes a client immediately: its credential stops working and queued edits are rejected. */
  public void revoke(String clientId) {
    var client = require(clientId);
    client.revoke();
    byCredentialHash.values().removeIf(c -> c == client);
    sessions.remove(clientId);
    fire();
  }

  private AgentClient require(String clientId) {
    var client = clients.get(clientId);
    if (client == null) throw new IllegalArgumentException("Unknown client " + clientId);
    return client;
  }

  /** Authorized clients in the order they were added, including revoked ones. */
  public List<AgentClient> clients() {
    synchronized (clients) {
      return List.copyOf(clients.values());
    }
  }

  /** Number of open protocol sessions of a client. */
  public int sessionCount(String clientId) {
    return sessions.getOrDefault(clientId, Set.of()).size();
  }

  /** Called on an arbitrary thread when clients, grants or connections change. */
  public void addListener(Consumer<LocalEndpoint> listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(Consumer<LocalEndpoint> listener) {
    listeners.remove(listener);
  }

  private void fire() {
    for (var l : listeners) l.accept(this);
  }

  /** Stops listening and ends every session; all credentials become invalid. */
  @Override
  public void close() throws Exception {
    for (var c : clients()) c.revoke();
    byCredentialHash.clear();
    try {
      mcp.close();
    } finally {
      server.stop();
      fire();
    }
  }

  /** Host, origin and credential checks before anything reaches the protocol layer. */
  private final class Guard implements Filter {
    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
        throws IOException, ServletException {
      var request = (HttpServletRequest) req;
      var response = (HttpServletResponse) res;
      var authority = "127.0.0.1:" + connector.getLocalPort();
      var origin = request.getHeader("Origin");
      if (!authority.equals(request.getHeader("Host"))
          || (origin != null && !("http://" + authority).equals(origin))) {
        response.sendError(403, "Host or origin not allowed");
        return;
      }
      var auth = request.getHeader("Authorization");
      var client =
          auth != null && auth.startsWith("Bearer ")
              ? byCredentialHash.get(Json.sha256(auth.substring(7)))
              : null;
      if (client == null || client.isRevoked()) {
        response.setHeader("WWW-Authenticate", "Bearer");
        response.sendError(401, "Missing, unknown or revoked credential");
        return;
      }
      if (!client.isActive()) {
        response.sendError(403, "Access for this client is deactivated in Architect");
        return;
      }
      var session = request.getHeader(SESSION_HEADER);
      var open = sessions.computeIfAbsent(client.id(), k -> ConcurrentHashMap.newKeySet());
      if (session == null
          && "POST".equals(request.getMethod())
          && open.size() >= MAX_SESSIONS_PER_CLIENT) {
        response.sendError(
            429,
            "Too many open sessions for this client; end one with DELETE or ask the user to"
                + " revoke and re-add the client");
        return;
      }
      var first = client.lastSeen() == null;
      client.seen(clock.instant());
      request.setAttribute(ArchitectMcp.CLIENT, client);
      chain.doFilter(req, res);
      var created = response.getHeader(SESSION_HEADER);
      var changed = first;
      if (session == null && created != null) changed |= open.add(created);
      if (session != null && "DELETE".equals(request.getMethod()) && response.getStatus() < 300)
        changed |= open.remove(session);
      if (changed) fire();
    }
  }
}
