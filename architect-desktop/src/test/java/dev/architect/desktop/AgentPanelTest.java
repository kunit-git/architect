package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.mcp.AccessMode;
import dev.architect.model.ElementProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Agent access from the desktop: enable, authorize, live edits, undo, downgrade and revoke. */
class AgentPanelTest {
  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  @BeforeEach
  void setUp() throws Exception {
    Fixtures.orders(temp.resolve("m"));
    workspace = new Workspace(-1);
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs);
          assertTrue(panel.actions().openPath(temp.resolve("m")));
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  static McpSyncClient connect(String url, String credential) {
    var uri = URI.create(url);
    var transport =
        HttpClientStreamableHttpTransport.builder("http://" + uri.getAuthority())
            .endpoint(uri.getPath())
            .addHttpRequestCustomizer(
                (builder, method, u, body, context) ->
                    builder.header("Authorization", "Bearer " + credential))
            .build();
    var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
    client.initialize();
    return client;
  }

  /** Adds a client through the panel's dialogs and returns its credential. */
  String addClient(String name, int mode) throws Exception {
    dialogs.then(name, mode);
    Edt.run(() -> panel.agents().addClient());
    var instructions = dialogs.shownTexts.getLast();
    var matcher = Pattern.compile("Bearer (arch_[A-Za-z0-9_-]+)").matcher(instructions);
    assertTrue(matcher.find(), instructions);
    return matcher.group(1);
  }

  String name(UUID id) throws Exception {
    return Edt.call(
        () ->
            (String) ElementProperties.get(workspace.state().snapshot().element(id).get(), "name"));
  }

  @Test
  void anAttachedAgentEditsTheLiveSessionAndTheUserControlsItsAccess() throws Exception {
    assertTrue(Edt.call(() -> panel.agents().stateText()).contains("off"));
    Edt.run(() -> panel.action("Agent access…").actionPerformed(null));
    var url = Edt.call(() -> panel.agentAccess().endpoint().orElseThrow().url());
    assertTrue(Edt.call(() -> panel.agents().stateText()).contains(url));
    var credential = addClient("Claude", 1);
    assertTrue(dialogs.shownTexts.getLast().contains("claude mcp add --transport http"));

    // Unsaved desktop edits are visible to the agent; its edits reach the desktop.
    Edt.run(() -> workspace.execute(new dev.architect.commands.Rename(CUSTOMER, "Client")));
    var agent = connect(url, credential);
    try {
      var info = agent.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of()));
      var revision = ((Map<?, ?>) info.structuredContent()).get("revision");
      var applied =
          agent.callTool(
              new McpSchema.CallToolRequest(
                  "apply_change_set",
                  Map.of(
                      "operations",
                      List.of(Map.of("op", "rename", "id", ORDER.toString(), "name", "Bestellung")),
                      "expectedRevision",
                      revision,
                      "idempotencyKey",
                      "desktop-1")));
      assertFalse(applied.isError(), applied.toString());
      assertEquals("Bestellung", name(ORDER));
      assertEquals(
          "Undo Agent Claude: Rename to 'Bestellung'",
          Edt.call(() -> panel.action("Undo").getValue(javax.swing.Action.NAME)));
      assertTrue(Edt.call(() -> workspace.session().isDirty()));

      // The user undoes the agent's change from the activity view; the user's own edit stays.
      Edt.run(
          () -> {
            var table = panel.agents().activityTable();
            for (int row = 0; row < table.getRowCount(); row++)
              if (table.getValueAt(row, 3).equals("applied"))
                table.setRowSelectionInterval(row, row);
            panel.agents().undoSelected();
          });
      assertEquals("Order", name(ORDER));
      assertEquals("Client", name(CUSTOMER));

      // Downgrade to read-only: the next edit is refused, reads still work.
      Edt.run(
          () -> {
            panel.agents().clientsTable().setRowSelectionInterval(0, 0);
            panel.agents().setSelectedMode(AccessMode.READ_ONLY);
          });
      var denied = agent.callTool(new McpSchema.CallToolRequest("save_model", Map.of()));
      assertTrue(denied.isError());
      assertFalse(
          agent.listTools().tools().stream().anyMatch(t -> t.name().equals("apply_change_set")));

      // Revoke: the credential stops working at once.
      dialogs.then(true);
      Edt.run(() -> panel.agents().revokeSelected());
      assertEquals("revoked", Edt.call(() -> panel.agents().clientsTable().getValueAt(0, 1)));
      assertThrows(
          Exception.class,
          () -> agent.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of())));
    } finally {
      try {
        agent.closeGracefully();
      } catch (RuntimeException ignored) {
        // The revoked credential can no longer end its session.
      }
    }
  }

  @Test
  void closingTheModelStopsTheEndpointAndInvalidatesCredentials() throws Exception {
    Edt.run(() -> panel.agents().toggle());
    var url = Edt.call(() -> panel.agentAccess().endpoint().orElseThrow().url());
    addClient("Reader", 0);
    var port = URI.create(url).getPort();
    Edt.run(workspace::close);
    assertFalse(Edt.call(() -> panel.agentAccess().isEnabled()));
    assertTrue(Edt.call(() -> panel.agents().stateText()).contains("Open a model"));
    assertThrows(Exception.class, () -> new Socket("127.0.0.1", port).close());
    assertFalse(Edt.call(() -> panel.action("Agent access…").isEnabled()));
  }

  @Test
  void disablingWithClientsAsksFirst() throws Exception {
    Edt.run(() -> panel.agents().toggle());
    addClient("Reader", 0);
    dialogs.then(false);
    Edt.run(() -> panel.agents().toggle());
    assertTrue(Edt.call(() -> panel.agentAccess().isEnabled()));
    dialogs.then(true);
    Edt.run(() -> panel.agents().toggle());
    assertFalse(Edt.call(() -> panel.agentAccess().isEnabled()));
  }
}
