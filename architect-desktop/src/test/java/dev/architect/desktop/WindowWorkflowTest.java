package dev.architect.desktop;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.SetValue;
import dev.architect.interchange.uml.UmlXmi;
import dev.architect.mcp.AccessMode;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.Ids;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.Socket;
import java.net.URI;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.swing.JComponent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The window's model lifecycle (open errors, format 1 refused, recovery, unsaved changes, external
 * changes, recent models, save a copy, panels), standard-file import and export, and agent access,
 * on UML-profile models.
 */
class WindowWorkflowTest {
  @TempDir Path temp;
  ScriptedDialogs dialogs;
  UserSettings settings;
  ProfileModelPanel panel;

  @BeforeEach
  void setUp() throws Exception {
    dialogs = new ScriptedDialogs();
    settings = UserSettings.load(temp.resolve("config"));
    Edt.run(() -> panel = UmlWindows.panel(dialogs, settings));
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(() -> panel.workspace().close());
  }

  Snapshot snapshot() {
    return panel.workspace().state().snapshot();
  }

  // ---- lifecycle --------------------------------------------------------------------------

  @Test
  void openingExplainsMissingFoldersFormatOneLocksAndStorageErrors() throws Exception {
    var formatOne = Files.createDirectories(temp.resolve("legacy"));
    Files.writeString(
        formatOne.resolve("architect-model.json"),
        "{\n  \"format\": \"architect-model\",\n  \"formatVersion\": 1,\n  \"modelId\": \""
            + UUID.randomUUID()
            + "\"\n}\n");
    var before = DirectoryContents.read(formatOne);
    var shop = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          assertFalse(panel.open(temp.resolve("missing")));
          assertTrue(
              dialogs.errors.getLast().contains("not an Architect model"),
              dialogs.errors.toString());
          assertFalse(panel.open(formatOne));
          assertTrue(
              dialogs.errors.getLast().contains("UNSUPPORTED_FORMAT_VERSION"),
              dialogs.errors.getLast());
        });
    assertEquals(before.keySet(), DirectoryContents.read(formatOne).keySet(), "never modified");
    try (var other = GenericStore.open(shop, UmlSamples.capabilities())) {
      Edt.run(
          () -> {
            assertFalse(panel.open(shop));
            assertTrue(
                dialogs.errors.getLast().startsWith("Model is in use"), dialogs.errors.getLast());
          });
    }
    Files.writeString(
        shop.resolve(dev.architect.storage.ModelLayout.element(Ids.of("shop:class:Order"))),
        "{ broken");
    Edt.run(
        () -> {
          assertFalse(panel.open(shop));
          assertTrue(
              dialogs.errors.getLast().startsWith("Model cannot be edited"),
              dialogs.errors.getLast());
        });
  }

  @Test
  void theModelMenuAddsAStandardLibraryOnce() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("orders"));
    Edt.run(
        () -> {
          assertTrue(panel.open(dir));
          var menu = panel.libraryMenu().orElseThrow();
          assertEquals("Add Library", menu.getText());
          assertEquals(2, menu.getItemCount());
          var primitives = menu.getItem(0);
          assertEquals("UML primitive types", primitives.getText());
          assertTrue(primitives.isEnabled());
          primitives.doClick();
          var s = panel.workspace().state().snapshot();
          var library = s.environment().library("org.architect.uml:PrimitiveTypes").orElseThrow();
          var root = library.roots().getFirst().id();
          assertTrue(s.item(root).isPresent());
          assertEquals(root, UmlWindows.selected(panel), "the library is selected in the tree");
          assertFalse(
              panel.libraryMenu().orElseThrow().getItem(0).isEnabled(), "a library is added once");
          assertTrue(panel.libraryMenu().orElseThrow().getItem(1).isEnabled());
          panel.workspace().undo();
          assertTrue(panel.workspace().state().snapshot().item(root).isEmpty());
        });
  }

  @Test
  void closingAsksAboutUnsavedChangesAndSaveACopyKeepsTheModelOpen() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("orders"));
    Edt.run(
        () -> {
          assertTrue(panel.open(dir));
          panel.tryExecute(
              "Rename", List.of(SetValue.of(ORDER, "name", new Value.Text("Purchase"))));
          assertTrue(panel.workspace().session().isDirty());
        });
    var copy = temp.resolve("copy");
    dialogs.then(copy);
    Edt.run(
        () -> {
          panel.action("saveCopy").actionPerformed(null);
          assertTrue(panel.workspace().isOpen());
          assertTrue(panel.workspace().session().isDirty(), "the copy does not save the model");
        });
    assertEquals(
        "Purchase",
        UmlWindows.name(GenericReader.load(copy, UmlSamples.capabilities()).snapshot(), ORDER));
    dialogs.then(Dialogs.Unsaved.CANCEL, Dialogs.Unsaved.DISCARD);
    Edt.run(
        () -> {
          assertFalse(panel.closeModel(), "cancel keeps it open");
          assertTrue(panel.workspace().isOpen());
          assertTrue(panel.closeModel());
          assertFalse(panel.workspace().isOpen());
          assertFalse(panel.action("save").isEnabled());
        });
    assertEquals(
        "Order",
        UmlWindows.name(GenericReader.load(dir, UmlSamples.capabilities()).snapshot(), ORDER),
        "discarded");
    assertEquals(dir.toAbsolutePath().normalize(), settings.recentModels().getFirst());
  }

  @Test
  void externalChangesShowABannerAndReloadMergesThem() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("orders"));
    Edt.run(() -> assertTrue(panel.open(dir)));
    // Another process edits the files while the model is open.
    var other = UmlSamples.orders().edit();
    other.put(
        UmlSamples.orders().item(CUSTOMER).orElseThrow().with("name", new Value.Text("Kunde")));
    var renamed = other.build();
    var path = dev.architect.storage.ModelLayout.element(CUSTOMER);
    var encoded =
        dev.architect.model.json.StrictJson.write(
            dev.architect.storage.GenericCodec.encode(
                renamed.environment(), renamed.item(CUSTOMER).orElseThrow()));
    Files.write(dir.resolve(path), encoded);
    Edt.run(
        () -> {
          var changed = panel.workspace().session().checkDisk();
          assertEquals(Set.of(path), changed);
          panel.workspace();
          // The watcher's notification, delivered as it would be after the files settle.
          var method =
              ProfileModelPanel.class.getDeclaredMethod("showExternalChange", SortedSet.class);
          method.setAccessible(true);
          method.invoke(panel, new TreeSet<>(changed));
          assertTrue(panel.bannerText().contains("changed on disk"), panel.bannerText());
          panel.reload();
          assertEquals("", panel.bannerText());
          assertEquals("Kunde", UmlWindows.name(snapshot(), CUSTOMER));
        });
  }

  @Test
  void panelsAroundTheDiagramsCanBeHiddenAndShownAndAreRemembered() throws Exception {
    Edt.run(
        () -> {
          var docks = panel.docks();
          assertEquals(3, docks.size());
          for (var dock : docks) assertTrue(dock.isShown());
          // Ctrl+B, Ctrl+Alt+B and Ctrl+J (Cmd on macOS) toggle the panels.
          int cmd = ProfileModelPanel.MENU_SHORTCUT;
          var keys =
              List.of(
                  javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_B, cmd),
                  javax.swing.KeyStroke.getKeyStroke(
                      java.awt.event.KeyEvent.VK_B, cmd | java.awt.event.InputEvent.ALT_DOWN_MASK),
                  javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_J, cmd));
          for (int i = 0; i < 3; i++)
            assertEquals(
                keys.get(i),
                docks.get(i).toggleAction().getValue(javax.swing.Action.ACCELERATOR_KEY));
          docks.get(0).setShown(false);
          assertFalse(docks.get(0).isShown());
          assertTrue(panel.prepareExit());
        });
    var reloaded = UserSettings.load(temp.resolve("config"));
    assertEquals(0, reloaded.integer("panel.primary.visible").orElse(-1));
  }

  @Test
  void anInterruptedSaveIsRecoveredBeforeOpening() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("orders"));
    var added = UUID.randomUUID();
    // Leave a committed journal behind, as a crash during a save would.
    try (var store = GenericStore.open(dir, UmlSamples.capabilities())) {
      var edited =
          dev.architect.profile.uml.UmlModels.edit(store.snapshot())
              .add(added, MODEL, "Package", "name", "Recovered")
              .build();
      assertThrows(
          dev.architect.storage.StoreFaults.SimulatedCrash.class,
          () -> dev.architect.storage.StoreFaults.saveCrashingAfter(store, edited, "committed"));
    }
    dialogs.then(false);
    Edt.run(() -> assertFalse(panel.open(dir)));
    assertTrue(dialogs.last().startsWith("confirm: Interrupted save"), dialogs.last());
    dialogs.then(true);
    Edt.run(() -> assertTrue(panel.open(dir)));
    assertTrue(snapshot().contains(added), "the committed save was completed");
  }

  // ---- diagrams ---------------------------------------------------------------------------

  @Test
  void aPortOnlySlidesAlongItsComponentsBorder() throws Exception {
    var shop = UmlWindows.shop(temp.resolve("shop"));
    var structure = UUID.fromString("960b81a8-f620-44b7-a171-f8e3f2d081af");
    var port = UUID.fromString("05b2f18d-31fd-4512-ab75-2c9a6c184430");
    var component = UUID.fromString("effb7390-3ef0-4369-b588-242ad9f3019a");
    Edt.run(
        () -> {
          assertTrue(panel.open(shop));
          var canvas = panel.openDiagram(structure);
          var border = canvas.scene().node(component).orElseThrow().bounds();
          var start = canvas.scene().node(port).orElseThrow().bounds().center();
          assertEquals(border.x(), start.x(), 0.01, "drawn on the component's left side");

          // Dragged a little outside and down, it stays on the border, lower down.
          var near = start.plus(-10, 50);
          canvas.press(start, false);
          canvas.drag(near);
          canvas.release(near);
          assertEquals(Optional.of(component), canvas.scene().parent(port));
          var slid = canvas.scene().node(port).orElseThrow().bounds().center();
          assertEquals(border.x(), slid.x(), 0.01);
          assertEquals(start.y() + 50, slid.y(), 0.01);

          // Dragged well away, it still stays on the component's border, never free-standing.
          var far = slid.plus(-200, 0);
          canvas.press(slid, false);
          canvas.drag(far);
          canvas.release(far);
          assertEquals(Optional.of(component), canvas.scene().parent(port));
          var kept = canvas.scene().node(port).orElseThrow().bounds().center();
          assertEquals(border.x(), kept.x(), 0.01);
          assertEquals(slid.y(), kept.y(), 0.01);
        });
  }

  @Test
  void aLinesLabelIsMovedByHandAndResetFromTheDiagramMenu() throws Exception {
    var shop = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          assertTrue(panel.open(shop));
          var domain =
              snapshot().edges().values().stream()
                  .filter(e -> e.presentation().endsWith(":Association.line"))
                  .findFirst()
                  .orElseThrow()
                  .diagramId();
          var canvas = panel.openDiagram(domain);
          var label =
              canvas.scene().edgeLabels().stream()
                  .filter(l -> l.key().startsWith("end"))
                  .findFirst()
                  .orElseThrow();
          Function<String, dev.architect.diagrams.Pt> baseline =
              key ->
                  canvas.scene().edgeLabels().stream()
                      .filter(l -> l.view().equals(label.view()) && l.key().equals(key))
                      .findFirst()
                      .orElseThrow()
                      .mark()
                      .baseline();
          var start = baseline.apply(label.key());
          var grab = dev.architect.diagrams.profile.ProfileScene.extent(label.mark()).center();
          canvas.press(grab, false);
          assertEquals(
              List.of(label.view()), canvas.selection(), "pressing a label selects its line");
          canvas.drag(grab.plus(20, 10));
          canvas.release(grab.plus(20, 10));
          assertEquals(start.plus(20, 10), baseline.apply(label.key()));
          assertFalse(snapshot().edges().get(label.view()).labels().isEmpty());

          panel.action("resetLabels").actionPerformed(null);
          assertEquals(start, baseline.apply(label.key()), "back where it is drawn by default");
          assertTrue(snapshot().edges().get(label.view()).labels().isEmpty());
          panel.workspace().undo();
          assertEquals(start.plus(20, 10), baseline.apply(label.key()));
        });
  }

  // ---- standard files ---------------------------------------------------------------------

  @Test
  void exportThenReviewCancelAndApplyAnImportAsOneUndoStep() throws Exception {
    var shop = UmlWindows.shop(temp.resolve("shop"));
    var xmi = temp.resolve("shop.xmi");
    var target =
        UmlSamples.write(
            temp.resolve("target"),
            dev.architect.profile.uml.UmlModels.create(UUID.randomUUID(), "Target").build());
    Edt.run(
        () -> {
          assertTrue(panel.open(shop));
          dialogs.then(xmi);
          panel.action("exportModel").actionPerformed(null);
          assertTrue(panel.status().startsWith("Exported the model to"), panel.status());
          assertTrue(
              dialogs.shownTexts.stream().noneMatch(t -> t.contains("DIAGRAMS_NOT_EXPORTED")),
              "diagrams are exported as UMLDI");
        });
    assertArrayEquals(UmlXmi.INSTANCE.export(UmlSamples.shop()).bytes(), Files.readAllBytes(xmi));
    Edt.run(
        () -> {
          // Importing its own export finds every item again and changes nothing.
          dialogs.then(xmi);
          panel.action("import").actionPerformed(null);
          assertTrue(panel.status().startsWith("Nothing to import"), panel.status());
          assertFalse(panel.workspace().session().isDirty());
          assertTrue(panel.closeModel());
          assertTrue(panel.open(target));
          var revision = panel.workspace().state().revision();
          var rows = new int[1];
          Function<JComponent, Integer> cancel =
              p -> {
                rows[0] = ((ImportReviewPanel) p).report.getRowCount();
                return 1;
              };
          dialogs.then(xmi, cancel);
          panel.action("import").actionPerformed(null);
          assertEquals("panel: Import shop.xmi [Import, Cancel]", dialogs.last());
          assertEquals(
              revision, panel.workspace().state().revision(), "cancelling changes nothing");
          dialogs.then(xmi, 0);
          panel.action("import").actionPerformed(null);
          assertEquals(UmlSamples.shop().items().size(), snapshot().items().size());
          assertEquals(
              UmlSamples.shop().diagrams().size(),
              snapshot().diagrams().size(),
              "with the diagrams");
          assertTrue(panel.workspace().session().isDirty(), "imported but not saved");
          assertEquals(
              "Import shop.xmi",
              panel.workspace().session().editor().nextUndo().orElseThrow().label());
          assertTrue(panel.status().startsWith("Imported shop.xmi: "), panel.status());
          panel.workspace().undo();
          assertEquals(1, snapshot().items().size(), "one undo step");
          dialogs.then(ScriptedDialogs.NULL);
          panel.action("import").actionPerformed(null);
          assertEquals(1, snapshot().items().size(), "a cancelled file choice");
        });
  }

  @Test
  void unreadableFilesAreExplained() throws Exception {
    var shop = UmlWindows.shop(temp.resolve("shop"));
    var bad = temp.resolve("bad.xmi");
    Files.writeString(bad, "<!DOCTYPE x><x/>");
    Edt.run(
        () -> {
          assertTrue(panel.open(shop));
          dialogs.then(bad);
          panel.action("import").actionPerformed(null);
          assertTrue(
              dialogs.errors.getLast().startsWith("Cannot import: "), dialogs.errors.toString());
          assertFalse(panel.workspace().session().isDirty());
        });
  }

  // ---- agents -----------------------------------------------------------------------------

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

  String addClient(String name, int mode) throws Exception {
    dialogs.then(name, mode);
    Edt.run(() -> panel.agents().addClient());
    var instructions = dialogs.shownTexts.getLast();
    var matcher = Pattern.compile("Bearer (arch_[A-Za-z0-9_-]+)").matcher(instructions);
    assertTrue(matcher.find(), instructions);
    return matcher.group(1);
  }

  String name(UUID id) throws Exception {
    return Edt.call(() -> UmlWindows.name(snapshot(), id));
  }

  @Test
  void anAttachedAgentEditsTheLiveSessionAndTheUserControlsItsAccess() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("orders"));
    Edt.run(() -> assertTrue(panel.open(dir)));
    assertTrue(Edt.call(() -> panel.agents().stateText()).contains("off"));
    Edt.run(() -> panel.action("agentAccess").actionPerformed(null));
    var url = Edt.call(() -> panel.agentAccess().endpoint().orElseThrow().url());
    assertTrue(Edt.call(() -> panel.agents().stateText()).contains(url));
    var credential = addClient("Claude", 1);
    assertTrue(dialogs.shownTexts.getLast().contains("claude mcp add --transport http"));
    assertTrue(dialogs.shownTexts.getLast().contains("[mcp_servers.architect]"));

    Edt.run(
        () ->
            panel.tryExecute(
                "Rename", List.of(SetValue.of(CUSTOMER, "name", new Value.Text("Client")))));
    var agent = connect(url, credential);
    try {
      var info =
          agent.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of("catalog", false)));
      var revision = ((Map<?, ?>) info.structuredContent()).get("revision");
      var sessionId = ((Map<?, ?>) info.structuredContent()).get("sessionId");
      var applied =
          agent.callTool(
              new McpSchema.CallToolRequest(
                  "apply_change_set",
                  Map.of(
                      "operations",
                      List.of(
                          Map.of(
                              "op",
                              "set",
                              "id",
                              ORDER.toString(),
                              "path",
                              "name",
                              "value",
                              "Bestellung")),
                      "expectedSessionId",
                      sessionId,
                      "expectedRevision",
                      revision,
                      "idempotencyKey",
                      "desktop-1")));
      assertFalse(applied.isError(), applied.toString());
      assertEquals("Bestellung", name(ORDER));
      assertTrue(
          Edt.call(() -> panel.action("undo").getValue(javax.swing.Action.NAME))
              .toString()
              .startsWith("Undo Agent Claude: "));
      assertTrue(Edt.call(() -> panel.workspace().session().isDirty()));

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

      Edt.run(
          () -> {
            panel.agents().clientsTable().setRowSelectionInterval(0, 0);
            panel.agents().setSelectedMode(AccessMode.READ_ONLY);
          });
      var denied = agent.callTool(new McpSchema.CallToolRequest("save_model", Map.of()));
      assertTrue(denied.isError());
      assertFalse(
          agent.listTools().tools().stream().anyMatch(t -> t.name().equals("apply_change_set")));

      // Deactivation refuses requests but keeps the client and its credential.
      Edt.run(() -> panel.agents().toggleSelectedActive());
      assertEquals("inactive", Edt.call(() -> panel.agents().clientsTable().getValueAt(0, 2)));
      assertThrows(
          Exception.class,
          () -> agent.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of())));
      Edt.run(() -> panel.agents().toggleSelectedActive());
      assertEquals("active", Edt.call(() -> panel.agents().clientsTable().getValueAt(0, 2)));

      dialogs.then(true);
      Edt.run(() -> panel.agents().removeSelected());
      assertEquals(0, Edt.call(() -> panel.agents().clientsTable().getRowCount()));
      assertThrows(
          Exception.class,
          () -> agent.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of())));
    } finally {
      try {
        agent.closeGracefully();
      } catch (RuntimeException ignored) {
        // The removed credential can no longer end its session.
      }
    }
  }

  @Test
  void closingTheModelStopsTheEndpointAndInvalidatesCredentials() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("orders"));
    Edt.run(() -> assertTrue(panel.open(dir)));
    Edt.run(() -> panel.agents().toggle());
    var url = Edt.call(() -> panel.agentAccess().endpoint().orElseThrow().url());
    addClient("Reader", 0);
    var port = URI.create(url).getPort();
    Edt.run(() -> panel.workspace().close());
    assertFalse(Edt.call(() -> panel.agentAccess().isEnabled()));
    assertTrue(Edt.call(() -> panel.agents().stateText()).contains("Open a model"));
    assertThrows(Exception.class, () -> new Socket("127.0.0.1", port).close());
    assertFalse(Edt.call(() -> panel.action("agentAccess").isEnabled()));
  }
}
