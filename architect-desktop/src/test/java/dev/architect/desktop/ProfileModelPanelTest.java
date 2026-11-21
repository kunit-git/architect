package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.diagrams.Pt;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import dev.architect.storage.GenericReader;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.TestProfiles;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The independent services profile end to end in the desktop (docs/architecture.md): a new model
 * selecting the profile, palette tools binding their inputs from clicks, nesting drops with their
 * declared ownership effect, generated property forms, undo, SVG export, and the saved model
 * reopened from a copy without the profile folder. No step names a services stereotype in UI code.
 */
class ProfileModelPanelTest {
  @TempDir Path temp;
  final ScriptedDialogs dialogs = new ScriptedDialogs();

  ProfileModelPanel panel() {
    var panel =
        new ProfileModelPanel(new ProfileModelWorkspace(ApplicationRuntime.standard()), dialogs);
    panel.projectsOnly = false;
    return panel;
  }

  static DiagramType.Tool tool(ProfileModelCanvas canvas, String id) {
    return canvas.scene().type().palette().stream()
        .flatMap(g -> g.tools().stream())
        .filter(t -> t.id().equals(id))
        .findFirst()
        .orElseThrow();
  }

  static UUID itemNamed(ProfileModelPanel panel, String name) {
    return panel.workspace().state().snapshot().items().stream()
        .filter(i -> i.get("name").equals(Optional.of(new Text(name))))
        .map(Item::id)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no item " + name));
  }

  static UUID viewOf(ProfileModelCanvas canvas, UUID item) {
    return canvas.scene().viewsOf(item).getFirst();
  }

  static Pt centre(ProfileModelCanvas canvas, UUID item) {
    return canvas.scene().node(viewOf(canvas, item)).orElseThrow().bounds().center();
  }

  @Test
  void referenceCollectionsPickTargetsAndSupportCancelUndoAndReopen() throws Exception {
    var dir = temp.resolve("references");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    var ledger = dev.architect.testkit.ServicesModel.LEDGER;
    var invoices = dev.architect.testkit.ServicesModel.INVOICES;
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertTrue(panel.open(dir));
            panel.form().show(ledger);
            var before = panel.workspace().state().revision();
            dialogs.then(ScriptedDialogs.NULL);
            ((JButton) panel.form().editor("consumes+").orElseThrow()).doClick();
            assertEquals(before, panel.workspace().state().revision());
            dialogs.then(
                (java.util.function.Function<ScriptedDialogs.ReferenceQuestion, List<UUID>>)
                    q -> {
                      assertTrue(q.many(), "a list is chosen with check boxes");
                      assertFalse(q.allowNone());
                      assertEquals(List.of("Topic"), q.labels());
                      assertEquals(List.of(invoices), q.ids("Topic"));
                      assertEquals(List.of(), q.selected());
                      return List.of(invoices);
                    });
            ((JButton) panel.form().editor("consumes+").orElseThrow()).doClick();
            var expected = new Many(List.of(new Ref(invoices)));
            assertEquals(
                Optional.of(expected),
                panel.workspace().state().snapshot().item(ledger).orElseThrow().get("consumes"));
            panel.workspace().undo();
            assertTrue(
                panel
                    .workspace()
                    .state()
                    .snapshot()
                    .item(ledger)
                    .orElseThrow()
                    .get("consumes")
                    .isEmpty());
            panel.workspace().redo();
            assertTrue(panel.save());
            assertTrue(panel.closeModel());
            assertTrue(panel.open(dir));
            assertEquals(
                Optional.of(expected),
                panel.workspace().state().snapshot().item(ledger).orElseThrow().get("consumes"));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void singleReferencesAreChosenByKindAndCanBeClearedOrKept() throws Exception {
    var dir = temp.resolve("single-reference");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    var billing = dev.architect.testkit.ServicesModel.BILLING;
    var payments = dev.architect.testkit.ServicesModel.PAYMENTS;
    var platform = dev.architect.testkit.ServicesModel.PLATFORM;
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertTrue(panel.open(dir));
            panel.form().show(billing);
            var button = (JButton) panel.form().editor("onCall").orElseThrow();
            assertTrue(button.getText().startsWith("Payments"), button.getText());
            dialogs.then(
                (java.util.function.Function<ScriptedDialogs.ReferenceQuestion, List<UUID>>)
                    q -> {
                      assertFalse(q.many(), "a single reference selects one row");
                      assertTrue(q.allowNone(), "an optional reference can be cleared");
                      assertEquals(List.of("Team"), q.labels());
                      assertEquals(List.of(payments, platform), q.ids("Team"));
                      assertEquals(List.of(payments), q.selected());
                      return List.of(platform);
                    });
            button.doClick();
            assertEquals(
                Optional.of(new Ref(platform)),
                panel.workspace().state().snapshot().item(billing).orElseThrow().get("onCall"));

            var before = panel.workspace().state().revision();
            dialogs.then(ScriptedDialogs.NULL);
            ((JButton) panel.form().editor("onCall").orElseThrow()).doClick();
            assertEquals(before, panel.workspace().state().revision(), "cancel changes nothing");

            dialogs.then(List.of());
            ((JButton) panel.form().editor("onCall").orElseThrow()).doClick();
            assertTrue(
                panel
                    .workspace()
                    .state()
                    .snapshot()
                    .item(billing)
                    .orElseThrow()
                    .get("onCall")
                    .isEmpty(),
                "None clears the reference");
            assertTrue(
                ((JButton) panel.form().editor("onCall").orElseThrow())
                    .getText()
                    .startsWith("(none)"));

            // Unchecking a member of a list removes it; the list keeps its order.
            dialogs.then(List.of());
            ((JButton) panel.form().editor("consumes+").orElseThrow()).doClick();
            assertTrue(
                panel
                    .workspace()
                    .state()
                    .snapshot()
                    .item(billing)
                    .orElseThrow()
                    .get("consumes")
                    .map(v -> ((Many) v).values().isEmpty())
                    .orElse(true));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void calculatedListsDisableTheirEditingButtons() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("calculated"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(dir));
            var port =
                panel.workspace().state().snapshot().items().stream()
                    .filter(i -> i.stereotype().name().equals("Port"))
                    .filter(i -> i.get("name").equals(Optional.of(new Text("orders"))))
                    .findFirst()
                    .orElseThrow();
            panel.form().show(port.id());
            var buttons = new ArrayList<JButton>();
            collect(panel.form(), buttons);
            var remove =
                buttons.stream()
                    .filter(b -> named(b).startsWith("Remove Provided interfaces"))
                    .toList();
            assertFalse(remove.isEmpty(), "the calculated members are listed");
            assertTrue(remove.stream().noneMatch(JButton::isEnabled), "and cannot be removed");
            assertFalse(panel.form().editor("provided+").orElseThrow().isEnabled());
            assertTrue(
                panel.form().editor("redefinedPort+").orElseThrow().isEnabled(),
                "a stored list is still chosen");
          } finally {
            panel.workspace().close();
          }
        });
  }

  private static String named(JButton b) {
    var name = b.getAccessibleContext().getAccessibleName();
    return name == null ? "" : name;
  }

  private static void collect(Container c, List<JButton> out) {
    for (var child : c.getComponents()) {
      if (child instanceof JButton b) out.add(b);
      if (child instanceof Container k) collect(k, out);
    }
  }

  /** The label of the root the tree displays, not the one it keeps for rebuilds. */
  static String shownRoot(ProfileModelPanel panel) {
    return String.valueOf(panel.tree().getModel().getRoot());
  }

  @Test
  void theTreeShowsTheModelOpenedAfterNone() throws Exception {
    var dir = temp.resolve("shown");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertEquals("No model", shownRoot(panel));
            assertTrue(panel.open(dir));
            assertNotEquals("No model", shownRoot(panel));
            var shown = (javax.swing.tree.TreeNode) panel.tree().getModel().getRoot();
            assertTrue(shown.getChildCount() > 0, "the model's contents are shown");
            assertTrue(panel.closeModel());
            assertEquals("No model", shownRoot(panel));
            assertTrue(panel.open(dir));
            assertNotEquals("No model", shownRoot(panel));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void theDiagramsTabListsDiagramsByTypeAndOpensThem() throws Exception {
    var dir = temp.resolve("diagrams-tab");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    var map = dev.architect.testkit.ServicesModel.MAP;
    Edt.run(
        () -> {
          var panel = panel();
          try {
            var primary = panel.primaryTabs();
            assertEquals("Containment", primary.getTitleAt(0));
            assertEquals("Diagrams", primary.getTitleAt(1));
            assertEquals(List.of(), panel.diagramTree().labels());
            assertTrue(panel.open(dir));
            var labels = panel.diagramTree().labels();
            assertEquals(2, labels.size(), labels.toString());
            assertTrue(labels.get(0).startsWith("["), "a type group first: " + labels);
            assertEquals("Service map", labels.get(1));

            // Enter in the containment tree does what a double-click does: it opens a diagram row
            // and expands or collapses any other row.
            var tree = panel.tree();
            var enter =
                tree.getActionMap()
                    .get(
                        tree.getInputMap(JComponent.WHEN_FOCUSED)
                            .get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0)));
            tree.setSelectionRow(0);
            assertTrue(tree.isExpanded(0));
            enter.actionPerformed(new java.awt.event.ActionEvent(tree, 0, ""));
            assertFalse(tree.isExpanded(0));
            enter.actionPerformed(new java.awt.event.ActionEvent(tree, 0, ""));
            assertTrue(tree.isExpanded(0));
            tree.select(map);
            enter.actionPerformed(new java.awt.event.ActionEvent(tree, 0, ""));
            assertEquals(map, panel.activeCanvas().orElseThrow().scene().diagram().id());

            // Selecting a diagram selects it in the containment tree; Enter opens it.
            assertTrue(panel.diagramTree().select(map));
            assertEquals(map, panel.tree().selectedRow().id());
            var open =
                panel
                    .diagramTree()
                    .getInputMap(JComponent.WHEN_FOCUSED)
                    .get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0));
            panel
                .diagramTree()
                .getActionMap()
                .get(open)
                .actionPerformed(new java.awt.event.ActionEvent(panel.diagramTree(), 0, ""));
            assertEquals(map, panel.activeCanvas().orElseThrow().scene().diagram().id());

            // Navigating from elsewhere returns to the containment tab.
            primary.setSelectedIndex(1);
            panel.navigate(map);
            assertEquals(0, primary.getSelectedIndex());

            assertTrue(panel.closeModel());
            assertEquals(List.of(), panel.diagramTree().labels());
          } finally {
            panel.workspace().close();
          }
        });
  }

  static <T extends Component> T named(Container root, Class<T> type, String name) {
    for (var c : root.getComponents()) {
      if (type.isInstance(c) && name.equals(c.getName())) return type.cast(c);
      if (c instanceof Container inner) {
        var found = named(inner, type, name);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test
  void thePaletteIsAVerticalSideBarWithCollapsibleSectionsThatCanBeHidden() throws Exception {
    var dir = temp.resolve("palette");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertTrue(panel.open(dir));
            var canvas = panel.activeCanvas().orElseThrow();
            var editor =
                (JPanel) SwingUtilities.getAncestorOfClass(JScrollPane.class, canvas).getParent();
            var palette =
                (PalettePanel)
                    ((BorderLayout) editor.getLayout()).getLayoutComponent(BorderLayout.WEST);
            assertTrue(palette.isExpanded());

            var group = canvas.scene().type().palette().getFirst();
            var section = named(palette, JButton.class, "section:" + group.label());
            var tool = named(palette, JButton.class, "tool:" + group.tools().getFirst().id());
            assertTrue(tool.getParent().isVisible());
            section.doClick();
            assertFalse(tool.getParent().isVisible());
            section.doClick();
            assertTrue(tool.getParent().isVisible());

            tool.doClick();
            assertEquals(group.tools().getFirst(), canvas.tool());
            named(palette, JButton.class, "tool:select").doClick();
            assertNull(canvas.tool());

            named(palette, JButton.class, "palette:hide").doClick();
            assertFalse(palette.isExpanded());
            named(palette, JButton.class, "palette:show").doClick();
            assertTrue(palette.isExpanded());
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void movingASelectedDiagramIsIgnored() throws Exception {
    var dir = temp.resolve("move");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertTrue(panel.open(dir));
            panel.tree().select(dev.architect.testkit.ServicesModel.MAP);
            var before = panel.workspace().state().revision();
            panel.moveSelection();
            assertEquals(before, panel.workspace().state().revision());
            assertTrue(dialogs.asked.isEmpty(), dialogs.asked.toString());
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void changeTypeRetypesTheSelectionAndListsTheValuesItDrops() throws Exception {
    var dir = temp.resolve("change-type");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    var gateway = dev.architect.testkit.ServicesModel.GATEWAY;
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertTrue(panel.open(dir));
            panel.tree().select(gateway);
            dialogs.then(0);
            panel.changeTypeSelection();
            var asked = dialogs.asked.getLast();
            assertTrue(asked.contains("com.example.services:Service"), asked);
            assertTrue(asked.contains("vendor"), asked);
            var s = panel.workspace().state().snapshot();
            var item = s.item(gateway).orElseThrow();
            assertEquals("Service", item.stereotype().name());
            assertTrue(item.get("vendor").isEmpty());
            assertTrue(
                s.nodes().values().stream()
                    .filter(n -> n.itemId().equals(gateway))
                    .allMatch(n -> n.presentation().equals("com.example.services:Service.box")),
                s.nodes().toString());
            panel.workspace().undo();
            assertEquals(
                "ExternalService",
                panel
                    .workspace()
                    .state()
                    .snapshot()
                    .item(gateway)
                    .orElseThrow()
                    .stereotype()
                    .name());
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void focusModeFadesWhatIsNotConnectedToTheSelection() throws Exception {
    var dir = temp.resolve("focus");
    Edt.run(
        () -> {
          var panel = panel();
          try {
            dialogs.then(new Dialogs.NewModel("Focus", 0), TestProfiles.servicesDir(), dir);
            assertTrue(panel.newModel(), dialogs.asked.toString());
            var canvas = panel.activeCanvas().orElseThrow();
            canvas.useTool(tool(canvas, "team"));
            canvas.toolClick(new Pt(40, 40));
            var payments = itemNamed(panel, "Team");
            panel.form().set(ValuePath.of("name"), new Text("Payments"));
            canvas.useTool(tool(canvas, "service"));
            canvas.toolClick(new Pt(60, 90));
            var billing = itemNamed(panel, "Service");
            panel.form().set(ValuePath.of("name"), new Text("Billing"));
            canvas.useTool(tool(canvas, "service"));
            canvas.toolClick(new Pt(240, 90));
            var ledger = itemNamed(panel, "Service");
            panel.form().set(ValuePath.of("name"), new Text("Ledger"));
            canvas.useTool(tool(canvas, "team"));
            canvas.toolClick(new Pt(40, 700));
            var ops = itemNamed(panel, "Team");
            panel.form().set(ValuePath.of("name"), new Text("Ops"));
            canvas.useTool(tool(canvas, "dependsOn"));
            canvas.toolClick(centre(canvas, billing));
            canvas.toolClick(centre(canvas, ledger));
            var line = canvas.scene().edges().getFirst().id();
            canvas.cancelTool();

            canvas.select(List.of(viewOf(canvas, billing)));
            assertEquals(Set.of(), canvas.faded(canvas.scene()), "off by default");

            canvas.setFocusMode(true);
            assertEquals(
                Set.of(viewOf(canvas, ops)),
                canvas.faded(canvas.scene()),
                "the shape, its container, its line and the line's other end stay");

            canvas.select(List.of(line));
            assertEquals(
                Set.of(viewOf(canvas, ops), viewOf(canvas, payments)),
                canvas.faded(canvas.scene()),
                "a selected line keeps only itself and its ends");

            canvas.select(List.of(viewOf(canvas, payments)));
            assertEquals(
                Set.of(viewOf(canvas, ops)),
                canvas.faded(canvas.scene()),
                "a selected container keeps what is nested in it");

            canvas.select(List.of());
            assertEquals(
                Set.of(), canvas.faded(canvas.scene()), "nothing faded without a selection");
            canvas.select(List.of(viewOf(canvas, ops)));
            canvas.setFocusMode(false);
            assertEquals(Set.of(), canvas.faded(canvas.scene()));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void aCustomProfileModelIsBuiltDrawnEditedAndReopenedOffline() throws Exception {
    var dir = temp.resolve("landscape");
    var exported = temp.resolve("map.svg");
    var copy = temp.resolve("elsewhere").resolve("landscape");
    Edt.run(
        () -> {
          var panel = panel();
          var titles = new ArrayList<String>();
          panel.setTitleListener(titles::add);
          dialogs.then(new Dialogs.NewModel("Landscape", 0), TestProfiles.servicesDir(), dir);
          assertTrue(panel.newModel(), dialogs.asked.toString());
          assertFalse(panel.workspace().session().isDirty(), "the new model is saved");
          assertNotEquals("No model open", panel.git().branchText(), "the Git view shows it");
          assertTrue(titles.getLast().contains("Services 1.0.0"), titles.getLast());
          var canvas = panel.activeCanvas().orElseThrow();
          assertEquals("Service map", canvas.scene().diagram().name());

          // Palette tools bind their inputs from clicks; the diagram's owner needs no click.
          canvas.useTool(tool(canvas, "team"));
          canvas.toolClick(new Pt(40, 40));
          var payments = itemNamed(panel, "Team");
          panel.form().set(ValuePath.of("name"), new Text("Payments"));
          canvas.useTool(tool(canvas, "service"));
          canvas.toolClick(new Pt(900, 900));
          assertTrue(panel.status().contains("not accepted"), panel.status());
          canvas.toolClick(new Pt(60, 90));
          var billing = itemNamed(panel, "Service");
          assertEquals(
              payments, panel.workspace().state().snapshot().item(billing).orElseThrow().ownerId());
          assertEquals(
              Optional.of(viewOf(canvas, payments)),
              canvas.scene().parent(viewOf(canvas, billing)),
              "drawn inside the team it was created in");
          panel.form().show(billing);
          panel.form().set(ValuePath.of("name"), new Text("Billing"));
          canvas.useTool(tool(canvas, "service"));
          assertEquals(
              Set.of(viewOf(canvas, billing)),
              canvas.dimmed(canvas.scene()),
              "a new service goes in the team, not in another service");
          canvas.toolClick(new Pt(240, 90));
          var ledger = itemNamed(panel, "Service");
          panel.form().show(ledger);
          panel.form().set(ValuePath.of("name"), new Text("Ledger"));

          // A connection tool takes two clicks; its line is drawn between the shapes.
          canvas.useTool(tool(canvas, "dependsOn"));
          assertTrue(panel.status().contains("client"), panel.status());
          // Shapes the next click cannot use are greyed out.
          assertEquals(
              Set.of(viewOf(canvas, payments)),
              canvas.dimmed(canvas.scene()),
              "only the services can be the client");
          canvas.toolClick(centre(canvas, billing));
          canvas.toolClick(centre(canvas, ledger));
          var dependency =
              panel.workspace().state().snapshot().items().stream()
                  .filter(i -> i.stereotype().name().equals("DependsOn"))
                  .findFirst()
                  .orElseThrow();
          assertEquals(billing, dependency.ownerId(), "owned by its client");
          assertEquals(1, canvas.scene().edges().size());

          // Keyboard creation binds the same inputs from the selection.
          canvas.select(List.of(viewOf(canvas, billing), viewOf(canvas, ledger)));
          canvas.createFromSelection(tool(canvas, "bus"));
          var bus =
              panel.workspace().state().snapshot().items().stream()
                  .filter(i -> i.stereotype().name().equals("Bus"))
                  .findFirst()
                  .orElseThrow(() -> new AssertionError(panel.status()));
          assertEquals(1, canvas.scene().viewsOf(bus.id()).size(), "the bus is drawn");
          assertEquals(2, canvas.scene().edges().size());

          // The generated form edits structured members.
          panel.form().show(billing);
          var port = (JTextField) panel.form().editor("endpoints[0].port").orElseThrow();
          assertEquals("8080", port.getText());
          port.setText("9443");
          port.postActionEvent();
          ((JButton) panel.form().editor("endpoints+").orElseThrow()).doClick();
          var endpoints =
              (Many)
                  panel
                      .workspace()
                      .state()
                      .snapshot()
                      .item(billing)
                      .orElseThrow()
                      .get("endpoints")
                      .orElseThrow();
          assertEquals(2, endpoints.values().size());
          assertEquals(Int.of(9443), ((Struct) endpoints.values().getFirst()).fields().get("port"));
          panel.form().set(ValuePath.parse("endpoints[1].port"), Int.of(9443));
          assertTrue(
              panel.form().problemText().contains("DUPLICATE_PORT"),
              "the profile's structural rule rejects a port used twice: "
                  + panel.form().problemText());

          // Dropping a service into another team moves it there, as the nesting declares.
          canvas.select(List.of());
          canvas.useTool(tool(canvas, "team"));
          canvas.toolClick(new Pt(600, 40));
          var platform = itemNamed(panel, "Team");
          var target = centre(canvas, platform);
          var start = centre(canvas, ledger);
          canvas.press(start, false);
          canvas.drag(target);
          canvas.release(target);
          assertEquals(
              platform, panel.workspace().state().snapshot().item(ledger).orElseThrow().ownerId());
          assertEquals(
              Optional.of(viewOf(canvas, platform)), canvas.scene().parent(viewOf(canvas, ledger)));
          panel.workspace().undo();
          assertEquals(
              payments, panel.workspace().state().snapshot().item(ledger).orElseThrow().ownerId());
          panel.workspace().redo();

          // Tree, problems and profile information come from the profile.
          assertTrue(
              panel
                  .tree()
                  .labels()
                  .containsAll(List.of("Landscape", "Payments", "Billing", "Service map")));
          var info = panel.profileText(panel.workspace().state().snapshot());
          assertTrue(info.contains("com.example.services"), info);
          assertTrue(info.contains(panel.workspace().state().environment()), info);
          panel.tree().select(panel.workspace().state().snapshot().modelId());
          var creation = panel.creations().stream().map(ProfileModelPanel.Creation::label).toList();
          assertTrue(
              creation.containsAll(List.of("Team", "Topic", "Service map")), creation.toString());

          dialogs.then(exported);
          panel.exportSvg();
          panel.copyImage();
          var copied =
              new ProfileModelPanel.ImageSelection(new java.awt.image.BufferedImage(1, 1, 1));
          assertTrue(copied.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.imageFlavor));
          assertFalse(copied.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor));
          assertTrue(panel.save());
          assertTrue(panel.closeModel());
        });
    var svg = Files.readString(exported);
    assertTrue(svg.contains("<title>Service Billing, tier core</title>"), svg);

    // Another installation: a copy of the model alone, without the profile folder.
    DirectoryContents.copy(dir, copy);
    Files.walk(copy.resolve(".architect-local"))
        .sorted(Comparator.reverseOrder())
        .forEach(p -> p.toFile().delete());
    var load = GenericReader.load(copy);
    assertTrue(load.writable(), load.diagnostics().toString());
    Edt.run(
        () -> {
          var panel = panel();
          assertTrue(panel.open(copy), dialogs.asked.toString());
          var canvas = panel.activeCanvas().orElseThrow();
          assertEquals(4, canvas.scene().nodes().size());
          assertEquals(2, canvas.scene().edges().size());
          assertEquals(List.of(), canvas.scene().problems());
          assertTrue(panel.tree().labels().contains("Billing"));
          assertTrue(panel.closeModel());
        });
  }

  @Test
  void theTreeContextMenuOpensFromTheKeyboard() throws Exception {
    Edt.run(
        () -> {
          var tree = panel().tree();
          var keys = tree.getInputMap(JComponent.WHEN_FOCUSED);
          for (var stroke :
              List.of(
                  KeyStroke.getKeyStroke(
                      java.awt.event.KeyEvent.VK_F10, java.awt.event.InputEvent.SHIFT_DOWN_MASK),
                  KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_CONTEXT_MENU, 0))) {
            var name = keys.get(stroke);
            assertNotNull(name, stroke + " is unbound");
            assertNotNull(tree.getActionMap().get(name), stroke + " has no action");
          }
          var rename = keys.get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F2, 0));
          assertEquals("architect-rename", rename, "F2 must rename, not start inline editing");
        });
  }

  static List<String> labels(JPopupMenu menu) {
    return Arrays.stream(menu.getComponents())
        .filter(c -> c instanceof JMenuItem)
        .map(c -> ((JMenuItem) c).getText())
        .toList();
  }

  @Test
  void theDiagramContextMenuSelectsWhatItPointsAt() throws Exception {
    Edt.run(
        () -> {
          var panel = panel();
          dialogs.then(TestProfiles.servicesDir());
          panel.previewProfile();
          var canvas = panel.activeCanvas().orElseThrow();
          var scene = canvas.scene();
          // Shapes whose centre picks the shape itself, not a shape drawn inside it.
          var shapes =
              scene.nodes().stream()
                  .filter(n -> scene.hit(n.bounds().center(), 1).equals(Optional.of(n.id())))
                  .toList();
          assertTrue(shapes.size() >= 2, "the preview draws shapes");
          var first = shapes.get(0);
          var second = shapes.get(1);

          // A context click on a shape selects it and offers to edit it.
          canvas.selectForContextMenu(first.bounds().center());
          assertEquals(List.of(first.id()), canvas.selection());
          var menu = labels(panel.canvasMenu(canvas));
          assertTrue(
              menu.containsAll(
                  List.of("Rename…", "Find Usages", "Remove from Diagram", "Delete from Model…")),
              menu.toString());

          // On a shape of the selection it keeps the whole selection.
          canvas.select(List.of(first.id(), second.id()));
          canvas.selectForContextMenu(second.bounds().center());
          assertEquals(List.of(first.id(), second.id()), canvas.selection());
          var align =
              Arrays.stream(panel.canvasMenu(canvas).getComponents())
                  .anyMatch(c -> c instanceof JMenu m && m.getText().equals("Align"));
          assertTrue(align, "several shapes can be aligned");

          // On empty space it clears the selection and offers what applies to the diagram.
          var extent = scene.drawnExtent();
          canvas.selectForContextMenu(new Pt(extent.maxX() + 200, extent.maxY() + 200));
          assertEquals(List.of(), canvas.selection());
          menu = labels(panel.canvasMenu(canvas));
          assertTrue(menu.contains("Select All in Diagram"), menu.toString());
          assertFalse(menu.contains("Delete from Model…"), menu.toString());

          var keys = canvas.getInputMap(JComponent.WHEN_FOCUSED);
          for (var stroke :
              List.of(
                  KeyStroke.getKeyStroke(
                      java.awt.event.KeyEvent.VK_F10, java.awt.event.InputEvent.SHIFT_DOWN_MASK),
                  KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_CONTEXT_MENU, 0)))
            assertNotNull(keys.get(stroke), stroke + " is unbound on the diagram");
          assertTrue(panel.closeModel());
        });
  }

  @Test
  void aDraftProfileIsValidatedAndPreviewedInATemporaryModel() throws Exception {
    Edt.run(
        () -> {
          var panel = panel();
          dialogs.then(TestProfiles.servicesDir());
          panel.validateProfile();
          assertEquals("Profile is valid", dialogs.last().substring("text shown: ".length()));
          assertTrue(dialogs.shownTexts.getLast().contains("is valid"));

          dialogs.then(TestProfiles.servicesDir());
          panel.previewProfile();
          assertTrue(panel.workspace().isOpen());
          var preview = panel.workspace().session().root();
          assertTrue(
              dialogs.shownTexts.getLast().contains("dependsOn: ran"),
              dialogs.shownTexts.getLast());
          assertFalse(panel.activeCanvas().orElseThrow().scene().nodes().isEmpty());
          assertTrue(panel.closeModel());
          assertFalse(Files.exists(preview), "the preview folder is deleted when closed");
        });
  }

  @Test
  void aBrokenProfileIsReportedAndNoModelIsCreated() throws Exception {
    var broken = temp.resolve("broken");
    DirectoryContents.copy(TestProfiles.servicesDir(), broken);
    Files.writeString(
        broken.resolve("assets/cloud.svg"), "<svg viewBox='0 0 1 1'><text>x</text></svg>");
    Edt.run(
        () -> {
          var panel = panel();
          dialogs.then(new Dialogs.NewModel("Broken", 0), broken);
          assertFalse(panel.newModel());
          assertTrue(
              dialogs.shownTexts.getLast().contains("UNSUPPORTED_SYMBOL"),
              dialogs.shownTexts.getLast());
          assertFalse(panel.workspace().isOpen());
        });
  }
}
