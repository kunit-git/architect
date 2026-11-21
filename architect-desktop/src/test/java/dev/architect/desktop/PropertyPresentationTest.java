package dev.architect.desktop;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PropertyPresentationTest {
  @TempDir Path temp;

  @Test
  void advancedStartsCollapsedAndRemembersExpansionAcrossEditsSelectionsAndRestarts()
      throws Exception {
    var dir = UmlWindows.orders(temp.resolve("model"));
    var config = temp.resolve("settings");
    Edt.run(
        () -> {
          var settings = UserSettings.load(config);
          var panel = UmlWindows.panel(new ScriptedDialogs(), settings);
          try {
            assertTrue(panel.open(dir));
            var form = panel.form();
            form.show(ORDER);
            assertTrue(visibleIn(form, editor(form, "name")));
            assertTrue(visibleIn(form, editor(form, "isAbstract")));
            assertFalse(visibleIn(form, editor(form, "isLeaf")));
            assertFalse(visibleIn(form, editor(form, "qualifiedName")));
            assertFalse(toggle(form).isSelected());
            var revision = panel.workspace().state().revision();
            toggle(form).doClick();
            assertEquals(
                revision,
                panel.workspace().state().revision(),
                "display choice is not a model edit");
            assertTrue(visibleIn(form, editor(form, "isLeaf")));
            ((JCheckBox) editor(form, "isLeaf")).doClick();
            assertTrue(toggle(form).isSelected());
            assertTrue(((JCheckBox) editor(form, "isLeaf")).isSelected());
            panel.workspace().undo();
            assertTrue(toggle(form).isSelected());
            assertFalse(((JCheckBox) editor(form, "isLeaf")).isSelected());
            form.show(ORDER_NUMBER);
            assertTrue(visibleIn(form, editor(form, "isLeaf")));
            assertTrue(visibleIn(form, editor(form, "type")));
            assertTrue(visibleIn(form, editor(form, "multiplicity")));
            assertTrue(panel.prepareExit());
          } finally {
            panel.workspace().close();
          }
          var reopened = UmlWindows.panel(new ScriptedDialogs(), UserSettings.load(config));
          try {
            assertTrue(reopened.open(dir));
            reopened.form().show(ORDER);
            assertTrue(toggle(reopened.form()).isSelected());
            assertTrue(visibleIn(reopened.form(), editor(reopened.form(), "isLeaf")));
            toggle(reopened.form()).doClick();
            reopened.form().rebuild();
            assertFalse(visibleIn(reopened.form(), editor(reopened.form(), "isLeaf")));
            assertTrue(reopened.prepareExit());
            assertEquals(
                0, UserSettings.load(config).integer("properties.advanced.expanded").orElse(-1));
          } finally {
            reopened.workspace().close();
          }
        });
  }

  @Test
  void calculatedValuesHaveTheirOwnCollapsedSection() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("calculated"));
    var config = temp.resolve("calculated-settings");
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs(), UserSettings.load(config));
          try {
            assertTrue(panel.open(dir));
            var form = panel.form();
            form.show(ORDER);
            var advanced = toggle(form, "Advanced properties");
            var calculated = toggle(form, "Calculated properties");
            assertFalse(calculated.isSelected(), "collapsed at first");
            advanced.doClick();
            assertTrue(visibleIn(form, editor(form, "isLeaf")), "stored values stay in Advanced");
            assertFalse(
                visibleIn(form, editor(form, "qualifiedName")), "calculated ones are not there");
            calculated.doClick();
            assertTrue(visibleIn(form, editor(form, "qualifiedName")));
            assertTrue(isInside(editor(form, "qualifiedName"), calculated.getParent()));
            assertTrue(panel.prepareExit());
            assertEquals(
                1, UserSettings.load(config).integer("properties.calculated.expanded").orElse(-1));
          } finally {
            panel.workspace().close();
          }
        });
  }

  private static boolean isInside(Component component, Container container) {
    for (var c = component; c != null; c = c.getParent()) if (c == container) return true;
    return false;
  }

  @Test
  void labelsAndControlsExplainUmlMeaningAndCalculatedValues() throws Exception {
    var dir = UmlWindows.orders(temp.resolve("hints"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs());
          try {
            assertTrue(panel.open(dir));
            var form = panel.form();
            form.show(ORDER);
            var leaf = editor(form, "isLeaf");
            assertTrue(leaf.getToolTipText().contains("redefined"));
            assertTrue(leaf.getToolTipText().contains("does not mean the element has no children"));
            var label = findLabel(form, leaf);
            assertNotNull(label);
            assertEquals(leaf.getToolTipText(), label.getToolTipText());
            assertTrue(
                editor(form, "isFinalSpecialization").getToolTipText().contains("subclasses"));
            assertTrue(
                editor(form, "qualifiedName")
                    .getToolTipText()
                    .contains("Calculated from the model"));
            assertFalse(((JTextField) editor(form, "qualifiedName")).isEditable());
            assertNotNull(editor(form, "name").getToolTipText());
          } finally {
            panel.workspace().close();
          }
        });
  }

  private static JComponent editor(ProfileModelForm form, String key) {
    return form.editor(key).orElseThrow();
  }

  private static boolean visibleIn(Container form, Component component) {
    for (var c = component; c != form; c = c.getParent()) {
      if (c == null || !c.isVisible()) return false;
    }
    return true;
  }

  private static JToggleButton toggle(Container root) {
    return toggle(root, "Advanced properties");
  }

  private static JToggleButton toggle(Container root, String name) {
    for (var c : root.getComponents()) {
      if (c instanceof JToggleButton b && name.equals(b.getAccessibleContext().getAccessibleName()))
        return b;
      if (c instanceof Container child) {
        var found = toggle(child, name);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static JLabel findLabel(Container root, Component target) {
    for (var c : root.getComponents()) {
      if (c instanceof JLabel label && label.getLabelFor() == target) return label;
      if (c instanceof Container child) {
        var found = findLabel(child, target);
        if (found != null) return found;
      }
    }
    return null;
  }
}
