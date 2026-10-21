package dev.architect.mcp;

import dev.architect.commands.PrototypeSession;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.eclipse.jetty.ee10.servlet.*;
import org.eclipse.jetty.server.*;

/** Opt-in, read-only attachment to the exact session owned by the desktop. */
public final class LocalAttachment implements AutoCloseable {
  private final Server server = new Server();
  private final ServerConnector connector = new ServerConnector(server);
  private final McpSyncServer mcp;
  private final String token;

  public LocalAttachment(PrototypeSession session) throws Exception {
    byte[] random = new byte[32];
    new SecureRandom().nextBytes(random);
    token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    connector.setHost("127.0.0.1");
    connector.setPort(0);
    server.addConnector(connector);
    var context = new ServletContextHandler();
    context.setContextPath("/");
    var transport =
        HttpServletStreamableServerTransportProvider.builder()
            .mcpEndpoint("/mcp")
            // SDK 2.1.0 leaks its private sweeper scheduler on close. This short-lived
            // prototype retains sessions until disconnect/disable; revisit before Phase 2A.
            .sessionSweepInterval(null)
            .maxRequestSize(65536)
            .build();
    mcp = PrototypeMcp.start(transport, session);
    var filter =
        new FilterHolder(
            new Filter() {
              @Override
              public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                  throws IOException, ServletException {
                var request = (HttpServletRequest) req;
                var response = (HttpServletResponse) res;
                String authority = "127.0.0.1:" + connector.getLocalPort();
                String origin = request.getHeader("Origin");
                if (!authority.equals(request.getHeader("Host"))
                    || (origin != null && !("http://" + authority).equals(origin))) {
                  response.sendError(403);
                  return;
                }
                String auth = request.getHeader("Authorization");
                if (auth == null
                    || !MessageDigest.isEqual(
                        ("Bearer " + token).getBytes(StandardCharsets.UTF_8),
                        auth.getBytes(StandardCharsets.UTF_8))) {
                  response.sendError(401);
                  return;
                }
                chain.doFilter(req, res);
              }
            });
    filter.setAsyncSupported(true);
    context.addFilter(filter, "/*", EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC));
    var servlet = new ServletHolder(transport);
    servlet.setAsyncSupported(true);
    context.addServlet(servlet, "/mcp");
    server.setHandler(context);
    try {
      server.start();
    } catch (Exception ex) {
      mcp.close();
      server.stop();
      throw ex;
    }
  }

  public String endpoint() {
    return "http://127.0.0.1:" + connector.getLocalPort() + "/mcp";
  }

  /** Display only in trusted local UI; never log or persist. */
  public String credential() {
    return token;
  }

  @Override
  public void close() throws Exception {
    try {
      mcp.close();
    } finally {
      server.stop();
    }
  }
}
