package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.SampleModels;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** The main panel driven like a user would, headless: tree, forms, menus and views. */
class ArchitectPanelTest {
  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;
  List<String> titles;

  @BeforeEach
  void setUp() throws Exception {
    Fixtures.orders(temp.resolve("m"));
    open(-1);
  }

  void open(long watch) throws Exception {
    workspace = new Workspace(watch);
    dialogs = new ScriptedDialogs();
    titles = new ArrayList<>();
    Edt.run(
        () -> {
          panel = new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs);
          panel.setTitleListener(titles::add);
          assertTrue(panel.actions().openPath(temp.resolve("m")));
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  static <T extends Component> List<T> all(Container root, Class<T> type) {
    var out = new ArrayList<T>();
    for (var child : root.getComponents()) {
      if (type.isInstance(child)) out.add(type.cast(child));
      if (child instanceof Container nested) out.addAll(all(nested, type));
    }
    return out;
  }

  /** Lays out {@code root} and its descendants, as validate() does for a shown window. */
  static void layOut(Container root) {
    root.doLayout();
    for (var child : root.getComponents()) if (child instanceof Container nested) layOut(nested);
  }

  static <T extends JComponent> T named(Container root, Class<T> type, String accessibleName) {
    return all(root, type).stream()
        .filter(c -> accessibleName.equals(c.getAccessibleContext().getAccessibleName()))
        .findFirst()
        .orElseThrow(
            () -> new AssertionError("No " + type.getSimpleName() + " named " + accessibleName));
  }

  Element element(UUID id) {
    return workspace.state().snapshot().elements().get(id);
  }

  @Test
  void theTreeShowsTheModelAndFollowsSelectionInTheProperties() throws Exception {
    Edt.run(
        () -> {
          var tree = panel.treePanel().tree();
          assertEquals(TreeRef.element(MODEL), tree.getModel().getRoot());
          assertEquals(List.of(TreeRef.element(MODEL)), panel.treePanel().selection());
          assertTrue(titles.getLast().startsWith("Orders — "), titles.getLast());
          panel.navigate(ORDER);
          assertEquals(TreeRef.element(ORDER), panel.properties().shown());
          var crumbs =
              all(panel.properties(), JButton.class).stream()
                  .map(b -> b.getAccessibleContext().getAccessibleName())
                  .toList();
          assertTrue(
              crumbs.containsAll(List.of("Go to Orders", "Go to Sales", "Go to Ordering")),
              crumbs.toString());
          // Breadcrumbs navigate to owners.
          all(panel.properties(), JButton.class).stream()
              .filter(b -> "Go to Sales".equals(b.getAccessibleContext().getAccessibleName()))
              .findFirst()
              .orElseThrow()
              .doClick();
          assertEquals(TreeRef.element(SALES), panel.properties().shown());
          panel.navigate(OVERVIEW);
          assertEquals(TreeRef.diagramRef(OVERVIEW), panel.properties().shown());
          var renderer =
              tree.getCellRenderer()
                  .getTreeCellRendererComponent(
                      tree, TreeRef.diagramRef(OVERVIEW), true, false, true, 0, false);
          assertEquals(
              "Class diagram Order overview", renderer.getAccessibleContext().getAccessibleName());
        });
  }

  @Test
  void inlineRenameInTheTreeIsOneUndoableCommand() throws Exception {
    Edt.run(
        () -> {
          var tree = panel.treePanel().tree();
          panel.navigate(ORDER);
          panel.action("Rename").actionPerformed(null);
          assertTrue(tree.isEditing());
          var field = all(tree, JTextField.class).getFirst();
          assertEquals("Order", field.getText(), "the editor starts from the raw name");
          field.setText("PurchaseOrder");
          tree.stopEditing();
          assertEquals("PurchaseOrder", Labels.name(workspace.state(), ORDER));
          assertEquals(
              List.of(TreeRef.element(ORDER)), panel.treePanel().selection(), "selection kept");
          assertTrue(titles.getLast().startsWith("*Orders"), "dirty in the title");
          assertEquals(
              "Undo Rename to 'PurchaseOrder'", panel.action("Undo").getValue(Action.NAME));
          panel.action("Undo").actionPerformed(null);
          assertEquals("Order", Labels.name(workspace.state(), ORDER));
          assertFalse(titles.getLast().startsWith("*"), "clean again after undo");
          // Generalizations have no name and cannot be renamed inline.
          var generalization = workspace.state().children(PRIORITY_ORDER).getFirst().id();
          panel.navigate(generalization);
          assertFalse(panel.action("Rename").isEnabled());
        });
  }

  @Test
  void propertyEditorsCommitThroughCommandsAndExplainInvalidValues() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER_NUMBER);
          var props = panel.properties();
          var name = named(props, JTextField.class, "Name");
          name.setText("orderNumber");
          name.postActionEvent();
          assertEquals("orderNumber", Labels.name(workspace.state(), ORDER_NUMBER));

          @SuppressWarnings("unchecked")
          var visibility = (JComboBox<Object>) named(props, JComboBox.class, "Visibility");
          visibility.setSelectedItem(Visibility.PUBLIC);
          assertEquals(Visibility.PUBLIC, ((UmlAttribute) element(ORDER_NUMBER)).visibility());

          var multiplicity = named(props, JTextField.class, "Multiplicity");
          var before = workspace.state();
          multiplicity.setText("1..1");
          multiplicity.postActionEvent();
          assertSame(before, workspace.state(), "invalid input is not applied");
          assertTrue(props.problemText().contains("multiplicity"), props.problemText());
          multiplicity.setText("0..*");
          multiplicity.postActionEvent();
          assertEquals(Multiplicity.MANY, ((UmlAttribute) element(ORDER_NUMBER)).multiplicity());
          assertEquals("", props.problemText());

          var isStatic = named(props, JCheckBox.class, "Static");
          isStatic.doClick();
          assertTrue(((UmlAttribute) element(ORDER_NUMBER)).isStatic());

          // Reference picker offers only kinds the reference may target.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    var ids = choices.stream().map(Dialogs.Choice::id).toList();
                    assertTrue(ids.contains(INTEGER) && ids.contains(CUSTOMER));
                    assertFalse(ids.contains(SALES), "packages cannot type attributes");
                    return INTEGER;
                  });
          named(props, JButton.class, "Choose type").doClick();
          assertEquals(INTEGER, ((UmlAttribute) element(ORDER_NUMBER)).typeId());
          named(props, JButton.class, "Clear type").doClick();
          assertNull(((UmlAttribute) element(ORDER_NUMBER)).typeId());

          var defaultSet = named(props, JCheckBox.class, "Default value is set");
          defaultSet.doClick();
          assertEquals(
              "", ((UmlAttribute) element(ORDER_NUMBER)).defaultValue(), "empty, not null");
          defaultSet.doClick();
          assertNull(((UmlAttribute) element(ORDER_NUMBER)).defaultValue());

          var doc = named(props, JTextArea.class, "Documentation");
          doc.setText("Line 1\nLine 2");
          doc.getActionMap().get("architect-commit").actionPerformed(null);
          assertEquals("Line 1\nLine 2", element(ORDER_NUMBER).documentation());

          // Every edit is its own undoable transaction in the shared history.
          assertEquals(9, workspace.session().history().size());
          for (int i = 0; i < 9; i++) panel.action("Undo").actionPerformed(null);
          assertEquals(SampleModels.orders().elements().get(ORDER_NUMBER), element(ORDER_NUMBER));
          assertEquals(
              "number", named(props, JTextField.class, "Name").getText(), "form refreshed");

          // Go to follows a reference.
          panel.navigate(ORDER_NUMBER);
          named(props, JButton.class, "Go to type").doClick();
          assertEquals(TreeRef.element(STRING), props.shown());
        });
  }

  @Test
  void aLateFocusLossCommitAppliesToTheElementItWasTypedFor() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER);
          var field = named(panel.properties(), JTextField.class, "Name");
          field.setText("Edited");
          panel.navigate(LINE_ITEM);
          // The old field's focus-lost commit arrives after the selection changed.
          for (var l : field.getFocusListeners())
            l.focusLost(new java.awt.event.FocusEvent(field, java.awt.event.FocusEvent.FOCUS_LOST));
          assertEquals("Edited", Labels.name(workspace.state(), ORDER));
          assertEquals("LineItem", Labels.name(workspace.state(), LINE_ITEM));
        });
  }

  @Test
  void saveCommitsAllTextDraftsWithoutRequiringEnterOrFocusLoss() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER_NUMBER);
          var props = panel.properties();
          named(props, JCheckBox.class, "Default value is set").doClick();
          var name = named(props, JTextField.class, "Name");
          name.setText("orderNumber");
          named(props, JTextField.class, "Multiplicity").setText("0..*");
          named(props, JTextField.class, "Default value").setText("draft value");
          named(props, JTextArea.class, "Documentation").setText("Unsaved documentation");
          panel.action("Save").actionPerformed(null);
          assertSame(name, named(props, JTextField.class, "Name"));
          assertFalse(workspace.session().isDirty());
          var saved =
              (UmlAttribute)
                  ModelReader.load(temp.resolve("m")).snapshot().elements().get(ORDER_NUMBER);
          assertEquals("orderNumber", saved.name());
          assertEquals(Multiplicity.MANY, saved.multiplicity());
          assertEquals("draft value", saved.defaultValue());
          assertEquals("Unsaved documentation", saved.documentation());
        });
  }

  @Test
  void invalidDraftsBlockSaveAndExitWithoutLosingOtherDrafts() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER_NUMBER);
          var props = panel.properties();
          var name = named(props, JTextField.class, "Name");
          var doc = named(props, JTextArea.class, "Documentation");
          var multiplicity = named(props, JTextField.class, "Multiplicity");
          var before = workspace.state();
          name.setText(" ");
          doc.setText("Keep this draft");
          assertFalse(panel.actions().save(), "command validation rejects the whole draft batch");
          assertSame(before, workspace.state());
          assertFalse(panel.prepareExit());
          assertTrue(workspace.isOpen());
          assertTrue(dialogs.asked.isEmpty(), "do not ask to discard a rejected editor");
          assertEquals(" ", name.getText());
          assertEquals("Keep this draft", doc.getText());

          name.getActionMap().get("architect-revert").actionPerformed(null);
          multiplicity.setText("invalid");
          assertFalse(panel.actions().save(), "parsing errors also block saving");
          assertSame(before, workspace.state());
          assertFalse(props.problemText().isEmpty());
          multiplicity.getActionMap().get("architect-revert").actionPerformed(null);
          assertTrue(panel.actions().save());
          assertEquals("Keep this draft", element(ORDER_NUMBER).documentation());
        });
  }

  @Test
  void closeAndWindowExitPromptForUncommittedFields() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER);
          named(panel.properties(), JTextField.class, "Name").setText("Pending close");
          assertFalse(workspace.session().isDirty(), "the field has not committed yet");
          dialogs.then(Dialogs.Unsaved.CANCEL);
          panel.action("Close model").actionPerformed(null);
          assertTrue(workspace.isOpen());
          assertEquals("Pending close", Labels.name(workspace.state(), ORDER));
          assertTrue(workspace.session().isDirty());
          named(panel.properties(), JTextArea.class, "Documentation").setText("Pending exit");
          dialogs.then(Dialogs.Unsaved.SAVE);
          assertTrue(panel.prepareExit());
          assertFalse(workspace.isOpen());
          var saved = ModelReader.load(temp.resolve("m")).snapshot().elements().get(ORDER);
          assertEquals("Pending close", saved.label());
          assertEquals("Pending exit", saved.documentation());
        });
  }

  @Test
  void saveCopyAndModelSwitchAlsoCommitPendingFields() throws Exception {
    var other = Fixtures.orders(temp.resolve("other"));
    Edt.run(
        () -> {
          panel.navigate(ORDER);
          named(panel.properties(), JTextField.class, "Name").setText("Copy draft");
          dialogs.then(temp.resolve("copy"));
          assertTrue(panel.actions().saveCopy());
          assertEquals(
              "Copy draft",
              ModelReader.load(temp.resolve("copy")).snapshot().elements().get(ORDER).label());
          assertTrue(workspace.session().isDirty(), "a copy does not save the original");
          named(panel.properties(), JTextField.class, "Name").setText("Switch draft");
          dialogs.then(Dialogs.Unsaved.SAVE);
          assertTrue(panel.actions().openPath(other));
          assertEquals(
              "Switch draft",
              ModelReader.load(temp.resolve("m")).snapshot().elements().get(ORDER).label());
          assertEquals("Order", Labels.name(workspace.state(), ORDER));
        });
  }

  @Test
  void propertyCommitsKeepEditorsAndOtherPendingInputInPlace() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER_NUMBER);
          var props = panel.properties();
          var name = named(props, JTextField.class, "Name");
          var multiplicity = named(props, JTextField.class, "Multiplicity");
          multiplicity.setText("invalid draft");
          name.setText("Changed");
          name.postActionEvent();
          assertSame(
              name, named(props, JTextField.class, "Name"), "keep the focused editor attached");
          assertSame(multiplicity, named(props, JTextField.class, "Multiplicity"));
          assertEquals(
              "invalid draft", multiplicity.getText(), "refresh must not overwrite drafts");
          assertEquals("Changed", Labels.name(workspace.state(), ORDER_NUMBER));
          assertFalse(panel.actions().save());
          multiplicity.getActionMap().get("architect-revert").actionPerformed(null);
          panel.action("Undo").actionPerformed(null);
          assertEquals("number", name.getText(), "committed editors still follow undo");
        });
  }

  @Test
  void saveFinishesAnActiveInlineRename() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER);
          panel.action("Rename").actionPerformed(null);
          var tree = panel.treePanel().tree();
          all(tree, JTextField.class).getFirst().setText("Saved inline");
          panel.action("Save").actionPerformed(null);
          assertFalse(tree.isEditing());
          assertEquals(
              "Saved inline",
              ModelReader.load(temp.resolve("m")).snapshot().elements().get(ORDER).label());
        });
  }

  @Test
  void filterFindsElementsAndSelectsThemInTheTree() throws Exception {
    Edt.run(
        () -> {
          var filter = panel.treePanel().filterField();
          filter.setText("LINE");
          var results = panel.treePanel().resultList().getModel();
          var labels = new ArrayList<String>();
          for (int i = 0; i < results.getSize(); i++) labels.add(results.getElementAt(i).label());
          assertTrue(labels.contains("LineItem"), labels.toString());
          assertTrue(
              labels.contains("addLine(product : String, quantity : Integer) : LineItem"),
              labels.toString());
          filter.setText("lineitem");
          filter.postActionEvent();
          assertEquals("", filter.getText());
          assertEquals(List.of(TreeRef.element(LINE_ITEM)), panel.treePanel().selection());
          assertTrue(
              panel
                  .treePanel()
                  .tree()
                  .isVisible(panel.treePanel().model().pathTo(TreeRef.element(LINE_ITEM))));
        });
  }

  @Test
  void problemsAndUsagesNavigateToElements() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(STRING);
          panel.action("Find usages").actionPerformed(null);
          var usages = panel.usages().usageList().getModel();
          assertTrue(
              panel
                  .usages()
                  .title()
                  .startsWith(usages.getSize() + " usage(s) of primitive type 'String'"));
          var labels = new ArrayList<String>();
          for (int i = 0; i < usages.getSize(); i++) labels.add(usages.getElementAt(i).label());
          assertTrue(labels.contains("Attribute number : String"), labels.toString());
          var shown = UsagesPanel.usages(workspace.state(), ORDER);
          assertTrue(
              shown.stream()
                  .anyMatch(c -> c.id().equals(OVERVIEW) && c.detail().equals("shows it")));

          // Introduce a semantic error (generalization cycle): it is listed and navigable.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  c ->
                      c.stream()
                          .filter(x -> x.id().equals(PRIORITY_ORDER))
                          .findFirst()
                          .orElseThrow()
                          .id());
          assertTrue(panel.actions().createRelationship(ORDER, ElementKind.GENERALIZATION));
          panel.action("Validate").actionPerformed(null);
          assertTrue(
              panel.problems().summary().startsWith("1 error(s)"), panel.problems().summary());
          var table = panel.problems().table();
          assertEquals("Semantic", table.getValueAt(0, 1));
          assertEquals("GENERALIZATION_CYCLE", table.getValueAt(0, 2));
          table.setRowSelectionInterval(0, 0);
          panel.navigate(MODEL);
          panel.problems().openSelected();
          var selected = panel.treePanel().selection().getFirst();
          var cycle = workspace.state().diagnostics().getFirst();
          assertEquals(cycle.ids().getFirst(), selected.id(), "the first affected element");
          panel.action("Undo").actionPerformed(null);
          assertTrue(panel.problems().summary().startsWith("No problems"), "problems follow edits");
        });
  }

  @Test
  void contextMenuAndMenusOfferKeyboardAccessibleCommands() throws Exception {
    Edt.run(
        () -> {
          panel.navigate(ORDER);
          var menu = panel.contextMenu();
          var create =
              (JMenu)
                  Arrays.stream(menu.getComponents())
                      .filter(c -> c instanceof JMenu m && m.getText().equals("New"))
                      .findFirst()
                      .orElseThrow();
          var kinds =
              Arrays.stream(create.getMenuComponents())
                  .map(c -> ((JMenuItem) c).getText())
                  .toList();
          assertEquals(
              List.of(
                  "Attribute…",
                  "Operation…",
                  "Use case…",
                  "Activity…",
                  "State machine…",
                  "Interaction…",
                  "Activity node"),
              kinds);
          // Top-level activity nodes are grouped in a submenu.
          var nodes = (JMenu) create.getMenuComponent(create.getMenuComponentCount() - 1);
          assertTrue(
              Arrays.stream(nodes.getMenuComponents())
                  .map(c -> ((JMenuItem) c).getText())
                  .toList()
                  .containsAll(List.of("Action…", "Decision node…")));
          dialogs.then("price");
          ((JMenuItem) create.getMenuComponent(0)).doClick();
          var attribute = panel.treePanel().selection().getFirst();
          assertEquals("price", Labels.name(workspace.state(), attribute.id()));
          // Ordered members move with the keyboard.
          assertTrue(panel.action("Move up").isEnabled());
          panel.action("Move up").actionPerformed(null);
          var order =
              workspace.state().children(ORDER).stream()
                  .filter(e -> e instanceof UmlAttribute)
                  .map(Element::id)
                  .toList();
          assertEquals(attribute.id(), order.get(order.size() - 2));

          panel.navigate(MODEL);
          assertFalse(panel.action("Delete…").isEnabled(), "the root cannot be deleted");
          var rootCreate = (JMenu) panel.contextMenu().getComponent(0);
          var rootKinds =
              Arrays.stream(rootCreate.getMenuComponents())
                  .map(c -> ((JMenuItem) c).getText())
                  .toList();
          assertEquals(
              List.of(
                  "Package…",
                  "Class…",
                  "Interface…",
                  "Primitive type…",
                  "Data type…",
                  "Component…",
                  "Actor…",
                  "Use case…",
                  "Profile…",
                  "Node…",
                  "Device…",
                  "Execution environment…",
                  "Artifact…",
                  "Activity…",
                  "State machine…",
                  "Interaction…",
                  "Object…",
                  "Activity node"),
              rootKinds);

          var bar = panel.menuBar();
          var accelerators = new HashMap<String, KeyStroke>();
          for (int i = 0; i < bar.getMenuCount(); i++) {
            var m = bar.getMenu(i);
            assertNotEquals(0, m.getMnemonic(), m.getText() + " has a mnemonic");
            for (var c : m.getMenuComponents())
              if (c instanceof JMenuItem item && item.getAccelerator() != null)
                accelerators.put(item.getText(), item.getAccelerator());
          }
          assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), accelerators.get("Rename"));
          assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), accelerators.get("Delete…"));
          for (var name :
              List.of(
                  "Save",
                  "Open model…",
                  "New model…",
                  "Close model",
                  "Duplicate",
                  "Move to…",
                  "Validate",
                  "Filter tree",
                  "Properties")) assertNotNull(accelerators.get(name), name);

          dialogs.then(true);
          panel.navigate(LINE_ITEM);
          panel.action("Delete…").actionPerformed(null);
          assertNull(element(LINE_ITEM));
          assertEquals(
              List.of(TreeRef.element(ORDERING)), panel.treePanel().selection(), "owner selected");
          panel.action("Save").actionPerformed(null);
          assertTrue(panel.status().startsWith("Saved:"), panel.status());
        });
    try (var reopened = dev.architect.commands.ModelSession.open(temp.resolve("m"))) {
      fail("the panel still holds the lock");
    } catch (ModelLockedException expected) {
      // One writer per model.
    }
  }

  @Test
  void externalChangesShowABannerAndReloadMergesThem() throws Exception {
    Edt.run(workspace::close);
    open(100);
    var orders = SampleModels.orders();
    var external =
        orders
            .edit()
            .put(
                new UmlClass(
                    CUSTOMER,
                    SALES,
                    "Kunde",
                    Visibility.PUBLIC,
                    true,
                    "Customer (顧客).",
                    Extensions.NONE))
            .build();
    for (var change : DirtyRecords.between(orders, external).entrySet())
      Files.write(ModelLayout.resolve(temp.resolve("m"), change.getKey()), change.getValue());
    long deadline = System.nanoTime() + 20_000_000_000L;
    while (Edt.call(panel::bannerText).isEmpty()) {
      if (System.nanoTime() > deadline) fail("no external change banner");
      Thread.sleep(50);
    }
    Edt.run(
        () -> {
          assertTrue(panel.bannerText().startsWith("1 model file(s) changed on disk"));
          panel.actions().reload();
          assertEquals("Kunde", Labels.name(workspace.state(), CUSTOMER));
          assertEquals("", panel.bannerText());
        });
  }

  @Test
  void closingTheModelClearsTheViews() throws Exception {
    Edt.run(
        () -> {
          panel.action("Close model").actionPerformed(null);
          assertNull(panel.treePanel().tree().getModel().getRoot());
          assertNull(panel.properties().shown());
          assertEquals("Architect", titles.getLast());
          assertFalse(panel.action("Save").isEnabled());
          assertFalse(panel.action("Undo").isEnabled());
        });
  }

  @Test
  void panelsAroundTheDiagramsCanBeResizedHiddenAndShown() throws Exception {
    Edt.run(
        () -> {
          panel.setSize(1200, 800);
          panel.restoreLayout();
          var primary = panel.docks().get(0);
          var secondary = panel.docks().get(1);
          var bottom = panel.docks().get(2);
          assertTrue(primary.isShown() && secondary.isShown() && bottom.isShown());
          // The views sit below the diagrams, not under the properties.
          var properties = panel.properties();
          var problems = panel.problems();
          assertNotSame(properties.getParent(), problems.getParent().getParent());
          // Both side panels can grow until only the diagrams' minimum width is left, whatever
          // the minimum size of the views in the bottom panel or the property form.
          // Without a window validate() lays nothing out, so lay the panel out by hand and
          // restore each panel's size once its split has its width, as restoreLayout() does.
          layOut(panel);
          for (var dock : panel.docks()) {
            dock.restore();
            layOut(panel);
          }
          var mainSplit = (JSplitPane) panel.treePanel().getParent();
          var editorSplit = (JSplitPane) properties.getParent();
          // No split pane draws a frame, so both dividers sit between the same kind of edges.
          var centerSplit = (JSplitPane) problems.getParent().getParent();
          for (var split : List.of(mainSplit, editorSplit, centerSplit)) {
            assertEquals(new Insets(0, 0, 0, 0), split.getInsets());
          }
          assertEquals(properties.getInsets(), panel.treePanel().getInsets());
          var slack = 10; // panel margins
          assertTrue(properties.getWidth() > 0);
          assertTrue(
              mainSplit.getMaximumDividerLocation()
                  >= mainSplit.getWidth()
                      - 2 * mainSplit.getDividerSize()
                      - properties.getWidth()
                      - 160
                      - slack,
              "primary panel limit " + mainSplit.getMaximumDividerLocation());
          assertTrue(
              editorSplit.getMinimumDividerLocation() <= 160 + slack,
              "secondary panel limit " + editorSplit.getMinimumDividerLocation());

          panel.action("Bottom panel").actionPerformed(null);
          assertFalse(bottom.isShown());
          assertFalse(problems.getParent().isVisible());
          panel.action("Problems").actionPerformed(null);
          assertTrue(bottom.isShown(), "focusing a view shows its panel");

          panel.action("Primary panel").actionPerformed(null);
          panel.action("Secondary panel").actionPerformed(null);
          assertFalse(panel.treePanel().isVisible());
          assertFalse(properties.isVisible());
          var bar = panel.menuBar();
          var view =
              java.util.stream.IntStream.range(0, bar.getMenuCount())
                  .mapToObj(bar::getMenu)
                  .filter(m -> m.getText().equals("View"))
                  .findFirst()
                  .orElseThrow();
          var toggles =
              Arrays.stream(view.getMenuComponents())
                  .filter(c -> c instanceof JCheckBoxMenuItem)
                  .map(c -> (JCheckBoxMenuItem) c)
                  .toList();
          assertEquals(
              List.of("Primary panel", "Secondary panel", "Bottom panel"),
              toggles.stream().map(JMenuItem::getText).toList());
          assertFalse(toggles.get(0).isSelected());
          assertTrue(toggles.get(2).isSelected());
          panel.action("Properties").actionPerformed(null);
          assertTrue(secondary.isShown());
        });
    // Visibility is remembered across sessions.
    var settings = UserSettings.load(temp.resolve("config2"));
    Edt.run(
        () -> {
          var other = new ArchitectPanel(new Workspace(-1), settings, dialogs);
          other.setSize(1000, 700);
          other.restoreLayout();
          other.action("Primary panel").actionPerformed(null);
          other.docks().forEach(DockedPanel::save);
          var again = new ArchitectPanel(new Workspace(-1), settings, dialogs);
          again.setSize(1000, 700);
          again.restoreLayout();
          assertFalse(again.docks().get(0).isShown());
          assertTrue(again.docks().get(2).isShown());
        });
  }
}
