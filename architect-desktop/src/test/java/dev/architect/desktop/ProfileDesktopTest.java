package dev.architect.desktop;

import static dev.architect.desktop.ArchitectPanelTest.named;
import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Profiles in the desktop: tree menus, applying stereotypes and editing tagged values. */
class ProfileDesktopTest {
  @TempDir Path temp;
  Workspace workspace;
  ScriptedDialogs dialogs;
  ArchitectPanel panel;

  @BeforeEach
  void setUp() throws Exception {
    var dir = Fixtures.shop(temp.resolve("shop"));
    workspace = new Workspace(-1);
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = new ArchitectPanel(workspace, UserSettings.load(temp.resolve("config")), dialogs);
          assertTrue(panel.actions().openPath(dir));
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  ModelSnapshot snapshot() {
    return workspace.state().snapshot();
  }

  int undoDepth() {
    return workspace.session().history().size();
  }

  List<String> menuTexts(JPopupMenu menu, String submenu) {
    for (var c : menu.getComponents())
      if (c instanceof JMenu m && m.getText().equals(submenu))
        return Arrays.stream(m.getMenuComponents()).map(i -> ((JMenuItem) i).getText()).toList();
    return List.of();
  }

  JMenuItem item(JPopupMenu menu, String text) {
    for (var c : menu.getComponents())
      if (c instanceof JMenuItem i && text.equals(i.getText())) return i;
    throw new AssertionError("No menu item " + text);
  }

  @Test
  void theTreeOffersProfileKindsAndAppliesOnlyApplicableStereotypes() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.treePanel().select(PROFILE));
          assertEquals(List.of("Stereotype…"), menuTexts(panel.contextMenu(), "New"));
          assertTrue(panel.treePanel().select(ENTITY));
          assertEquals(List.of("Attribute…"), menuTexts(panel.contextMenu(), "New"));
          assertTrue(panel.treePanel().select(ORDER));
          var orderMenu = panel.contextMenu();
          assertFalse(
              menuTexts(orderMenu, "New").contains("Stereotype application…"),
              "applications are made with Apply stereotype");
          assertFalse(
              item(orderMenu, "Apply stereotype…").isEnabled(), "«Entity» is applied already");
          assertEquals(
              "«Entity» {table=orders}",
              Labels.summary(workspace.state(), snapshot().elements().get(ORDER_ENTITY)));

          // IOrders is not a class: nothing to apply until «Entity» extends interfaces.
          assertTrue(panel.treePanel().select(I_ORDERS));
          assertFalse(item(panel.contextMenu(), "Apply stereotype…").isEnabled());
          assertFalse(panel.actions().applyStereotype(I_ORDERS));
          assertFalse(dialogs.errors.isEmpty());

          assertTrue(panel.treePanel().select(ENTITY));
          var props = panel.properties();
          var metaclasses = named(props, JTextField.class, "Metaclasses");
          assertEquals("Class", metaclasses.getText());
          metaclasses.setText("Class, widget");
          metaclasses.postActionEvent();
          assertTrue(props.problemText().contains("widget"), props.problemText());
          var depth = undoDepth();
          metaclasses.setText("class, Interface");
          metaclasses.postActionEvent();
          assertEquals("", props.problemText());
          assertEquals(
              Set.of(ElementKind.CLASS, ElementKind.INTERFACE),
              ((UmlStereotype) snapshot().elements().get(ENTITY)).metaclasses());
          assertEquals(depth + 1, undoDepth());

          assertTrue(panel.treePanel().select(I_ORDERS));
          assertTrue(item(panel.contextMenu(), "Apply stereotype…").isEnabled());
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertEquals(
                        List.of(ENTITY), choices.stream().map(Dialogs.Choice::id).toList());
                    return ENTITY;
                  });
          assertTrue(panel.actions().applyStereotype(I_ORDERS));
          var application =
              snapshot().elements().values().stream()
                  .filter(e -> e instanceof StereotypeApplication && e.ownerId().equals(I_ORDERS))
                  .findFirst()
                  .orElseThrow();
          assertEquals(depth + 2, undoDepth(), "applying is one step");
          assertEquals("«Entity»", Labels.summary(workspace.state(), application));
          assertEquals("«Entity»", Labels.stereotypes(workspace.state(), I_ORDERS));
        });
  }

  @Test
  void tagValuesAreEditedPerTagDefinitionAndShownOnTheDiagram() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(DOMAIN_DIAGRAM).canvas();
          var order = canvas.scene().node(Ids.of("shop:node:d/Order")).orElseThrow();
          assertEquals(List.of("«Entity»"), order.content().keywords());

          assertTrue(panel.treePanel().select(ORDER_ENTITY));
          var props = panel.properties();
          var table = named(props, JTextArea.class, "Tag table");
          assertEquals("orders", table.getText());
          var depth = undoDepth();
          table.setText("shop_orders");
          table.getActionMap().get("architect-commit").actionPerformed(null);
          assertEquals("", props.problemText());
          var audited = named(props, JCheckBox.class, "Tag audited is set");
          assertFalse(audited.isSelected(), "no value: the default applies");
          audited.doClick();
          var auditedField = named(props, JTextArea.class, "Tag audited");
          auditedField.setText("true");
          auditedField.getActionMap().get("architect-commit").actionPerformed(null);
          assertEquals(
              Map.of(TABLE_TAG, "shop_orders", AUDITED_TAG, "true"),
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY)).values());
          assertTrue(
              canvas
                  .scene()
                  .node(Ids.of("shop:node:d/Order"))
                  .orElseThrow()
                  .content()
                  .compartments()
                  .getLast()
                  .stream()
                  .anyMatch(l -> l.text().equals("{audited=true}")));
          named(props, JCheckBox.class, "Tag table is set").doClick();
          assertEquals(
              Map.of(AUDITED_TAG, "true"),
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY)).values());
          panel.actions().undo();
          panel.actions().undo();
          panel.actions().undo();
          panel.actions().undo();
          assertEquals(depth, undoDepth());
          assertEquals(
              Map.of(TABLE_TAG, "orders"),
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY)).values());

          // The stereotyped element lists its stereotypes.
          assertTrue(panel.treePanel().select(ORDER));
          assertEquals(
              "«Entity»", named(panel.properties(), JTextField.class, "Stereotypes").getText());
        });
  }

  private static void leave(JTextComponent field) {
    for (var listener : field.getFocusListeners())
      listener.focusLost(
          new java.awt.event.FocusEvent(field, java.awt.event.FocusEvent.FOCUS_LOST));
  }

  @Test
  void multilineTagsSurviveFocusEditingUndoAndReload() throws Exception {
    Edt.run(
        () -> {
          var value = "line1\nline2\n";
          assertTrue(
              panel
                  .actions()
                  .tryExecute(
                      "Set multiline tag",
                      List.of(
                          new SetProperty(
                              ORDER_ENTITY, ElementProperties.tagValueProperty(TABLE_TAG), value)))
                  .isEmpty());
          assertTrue(panel.treePanel().select(ORDER_ENTITY));
          var field = named(panel.properties(), JTextComponent.class, "Tag table");
          var depth = undoDepth();
          leave(field);
          assertEquals(
              value,
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY))
                  .values()
                  .get(TABLE_TAG));
          assertEquals(depth, undoDepth(), "focus alone must not edit the model");
          assertEquals(value, field.getText());
          field.setText("updated\nvalue");
          leave(field);
          assertEquals(
              "updated\nvalue",
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY))
                  .values()
                  .get(TABLE_TAG));
          panel.actions().undo();
          assertEquals(value, field.getText());
          panel.actions().redo();
          named(panel.properties(), JCheckBox.class, "Tag table is set").doClick();
          assertFalse(
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY))
                  .values()
                  .containsKey(TABLE_TAG));
          panel.actions().undo();
          assertEquals("updated\nvalue", field.getText());
          assertTrue(panel.properties().commitPendingEdits());
        });
    workspace.session().save();
    var loaded = dev.architect.storage.ModelReader.load(temp.resolve("shop")).snapshot();
    assertEquals(
        "updated\nvalue",
        ((StereotypeApplication) loaded.elements().get(ORDER_ENTITY)).values().get(TABLE_TAG));
  }

  @Test
  void changingStereotypesAndTagDefinitionsRefreshesTheFormWithoutLosingDrafts() throws Exception {
    Edt.run(
        () -> {
          var other = UUID.randomUUID();
          var tag = UUID.randomUUID();
          assertTrue(
              panel
                  .actions()
                  .tryExecute(
                      "Prepare stereotype",
                      List.of(
                          new CreateElement(
                              other,
                              ElementKind.STEREOTYPE,
                              PROFILE,
                              Map.of("name", "Other", "metaclasses", Set.of(ElementKind.CLASS)),
                              null),
                          new CreateElement(
                              tag, ElementKind.ATTRIBUTE, other, Map.of("name", "otherTag"), null),
                          new SetProperty(
                              ORDER_ENTITY, ElementProperties.tagValueProperty(TABLE_TAG), null)))
                  .isEmpty());
          assertTrue(panel.treePanel().select(ORDER_ENTITY));
          dialogs.then(other);
          named(panel.properties(), JButton.class, "Choose stereotype").doClick();
          var field = named(panel.properties(), JTextComponent.class, "Tag otherTag");
          assertThrows(
              AssertionError.class,
              () -> named(panel.properties(), JTextComponent.class, "Tag table"));
          panel.actions().undo();
          named(panel.properties(), JTextComponent.class, "Tag table");
          panel.actions().redo();
          field = named(panel.properties(), JTextComponent.class, "Tag otherTag");
          named(panel.properties(), JCheckBox.class, "Tag otherTag is set").doClick();
          field.setText("pending\nvalue");
          var added = UUID.randomUUID();
          workspace.execute(
              "Change tag schema",
              List.of(
                  new SetProperty(tag, "name", "renamed"),
                  new CreateElement(
                      added, ElementKind.ATTRIBUTE, other, Map.of("name", "added"), null)));
          assertSame(field, named(panel.properties(), JTextComponent.class, "Tag renamed"));
          assertEquals("pending\nvalue", field.getText());
          named(panel.properties(), JCheckBox.class, "Tag renamed is set");
          var addedField = named(panel.properties(), JTextComponent.class, "Tag added");
          assertTrue(panel.properties().commitPendingEdits());
          assertEquals(
              "pending\nvalue",
              ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY)).values().get(tag));
          named(panel.properties(), JCheckBox.class, "Tag added is set").doClick();
          addedField.setText("obsolete draft");
          assertTrue(panel.actions().tryExecute("Delete tag", List.of(Delete.of(added))).isEmpty());
          var depth = undoDepth();
          leave(addedField);
          assertEquals(depth, undoDepth());
          assertEquals("", panel.properties().problemText());
          assertThrows(
              AssertionError.class,
              () -> named(panel.properties(), JTextComponent.class, "Tag added"));
        });
  }
}
