package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.RenameDiagram;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIf;
import org.junit.jupiter.api.io.TempDir;

class DiagramTabsTest {
  @TempDir Path temp;

  static JTabbedPane tabs(ProfileModelCanvas canvas) {
    return (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, canvas);
  }

  static JButton closeButton(JTabbedPane tabs, int index) {
    return Arrays.stream(((JPanel) tabs.getTabComponentAt(index)).getComponents())
        .filter(JButton.class::isInstance)
        .map(JButton.class::cast)
        .findFirst()
        .orElseThrow();
  }

  /**
   * Sends a click to the window at the tab's title, so Swing routes it to whichever component would
   * receive a real click.
   */
  static void click(JTabbedPane tabs, int index, int button) {
    var window = SwingUtilities.getWindowAncestor(tabs);
    var label = ((JPanel) tabs.getTabComponentAt(index)).getComponent(0);
    var at =
        SwingUtilities.convertPoint(label, label.getWidth() / 2, label.getHeight() / 2, window);
    int mask = InputEvent.getMaskForButton(button);
    for (int id :
        new int[] {MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED})
      window.dispatchEvent(
          new MouseEvent(
              window,
              id,
              System.currentTimeMillis(),
              id == MouseEvent.MOUSE_PRESSED ? mask : 0,
              at.x,
              at.y,
              1,
              false,
              button));
  }

  static void middleClick(JTabbedPane tabs, int index) {
    click(tabs, index, MouseEvent.BUTTON2);
  }

  static JFrame frame(ProfileModelPanel panel) {
    var frame = new JFrame();
    frame.setContentPane(panel);
    frame.setSize(1000, 700);
    frame.addNotify();
    frame.validate();
    return frame;
  }

  @Test
  @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless", disabledReason = "needs a window")
  void clickingATabShowsItsDiagram() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs());
          var frame = frame(panel);
          try {
            assertTrue(panel.open(dir));
            var first = panel.activeCanvas().orElseThrow();
            var other =
                panel.workspace().state().snapshot().diagrams().keySet().stream()
                    .filter(id -> !id.equals(first.diagramId()))
                    .findFirst()
                    .orElseThrow();
            var second = panel.openDiagram(other);
            var tabs = tabs(first);
            frame.validate();
            assertSame(second, panel.activeCanvas().orElseThrow());
            click(tabs, 0, MouseEvent.BUTTON1);
            assertSame(first, panel.activeCanvas().orElseThrow());
            click(tabs, 1, MouseEvent.BUTTON1);
            assertSame(second, panel.activeCanvas().orElseThrow());
            middleClick(tabs, 0);
            assertEquals(1, tabs.getTabCount());
            assertSame(second, panel.activeCanvas().orElseThrow());
          } finally {
            panel.workspace().close();
            frame.dispose();
          }
        });
  }

  @Test
  void closeActionKeepsUnsavedEditsAndAllowsReopeningTheLastDiagram() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          var dialogs = new ScriptedDialogs();
          var panel = UmlWindows.panel(dialogs);
          try {
            var action = panel.action("closeDiagram");
            assertFalse(action.isEnabled());
            var key = (KeyStroke) action.getValue(Action.ACCELERATOR_KEY);
            assertEquals(KeyEvent.VK_W, key.getKeyCode());
            assertEquals(
                ProfileModelPanel.MENU_SHORTCUT,
                key.getModifiers()
                    & (java.awt.event.InputEvent.META_DOWN_MASK
                        | java.awt.event.InputEvent.CTRL_DOWN_MASK));
            var file = panel.menuBar().getMenu(0);
            assertTrue(
                Arrays.stream(file.getMenuComponents())
                    .anyMatch(c -> c instanceof JMenuItem item && item.getAction() == action));
            assertTrue(panel.open(dir));
            assertTrue(action.isEnabled());
            var original = panel.activeCanvas().orElseThrow();
            var id = original.diagramId();
            var tabs = tabs(original);
            panel.workspace().execute("Rename", List.of(new RenameDiagram(id, "Renamed diagram")));
            var snapshot = panel.workspace().state().snapshot();
            var revision = panel.workspace().state().revision();
            action.actionPerformed(null);
            assertTrue(panel.activeCanvas().isEmpty());
            assertEquals(0, tabs.getTabCount());
            assertFalse(action.isEnabled());
            for (var name : List.of("export", "exportPng", "copyImage", "zoomIn", "selectAll"))
              assertFalse(panel.action(name).isEnabled(), name);
            assertTrue(panel.action("save").isEnabled());
            assertTrue(panel.workspace().isOpen());
            assertTrue(panel.workspace().session().isDirty());
            assertEquals(revision, panel.workspace().state().revision());
            assertEquals(snapshot, panel.workspace().state().snapshot());
            assertTrue(dialogs.asked.isEmpty(), dialogs.asked.toString());

            var reopened = panel.openDiagram(id);
            assertNotSame(original, reopened);
            assertSame(reopened, panel.activeCanvas().orElseThrow());
            assertEquals("Renamed diagram", reopened.scene().diagram().name());
            assertEquals(1, tabs.getTabCount());
            assertSame(reopened, panel.openDiagram(id));
            assertEquals(1, tabs.getTabCount());
            assertTrue(action.isEnabled());
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  @DisabledIf(value = "java.awt.GraphicsEnvironment#isHeadless", disabledReason = "needs a window")
  void tabButtonsCloseTheirOwnDiagramAndFollowRenames() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs());
          var frame = frame(panel);
          try {
            assertTrue(panel.open(dir));
            var first = panel.activeCanvas().orElseThrow();
            var others =
                panel.workspace().state().snapshot().diagrams().keySet().stream()
                    .filter(id -> !id.equals(first.diagramId()))
                    .limit(2)
                    .toList();
            var second = panel.openDiagram(others.get(0));
            var third = panel.openDiagram(others.get(1));
            var tabs = tabs(first);
            assertEquals(3, tabs.getTabCount());
            assertInstanceOf(DocumentTabs.class, tabs);
            assertEquals(JTabbedPane.SCROLL_TAB_LAYOUT, tabs.getTabLayoutPolicy());
            panel.openDiagram(second.diagramId());
            closeButton(tabs, 0).doClick();
            assertEquals(2, tabs.getTabCount());
            assertSame(second, panel.activeCanvas().orElseThrow());

            panel
                .workspace()
                .execute("Rename", List.of(new RenameDiagram(second.diagramId(), "New tab title")));
            var header = (JPanel) tabs.getTabComponentAt(0);
            assertEquals("New tab title", ((JLabel) header.getComponent(0)).getText());
            frame.validate();
            middleClick(tabs, 0);
            assertSame(third, panel.activeCanvas().orElseThrow());
            assertEquals(1, tabs.getTabCount());
            closeButton(tabs, 0).doClick();
            assertTrue(panel.activeCanvas().isEmpty());
            assertFalse(panel.action("closeDiagram").isEnabled());
            assertNotSame(first, panel.openDiagram(first.diagramId()));
            assertNotSame(second, panel.openDiagram(second.diagramId()));
          } finally {
            panel.workspace().close();
            frame.dispose();
          }
        });
  }

  static void choose(DocumentTabs tabs, int index, String name) {
    var item =
        Arrays.stream(tabs.menu(index).getComponents())
            .filter(c -> c instanceof JMenuItem i && i.getText().equals(name))
            .map(JMenuItem.class::cast)
            .findFirst()
            .orElseThrow();
    assertTrue(item.isEnabled(), name);
    item.doClick();
  }

  static boolean enabled(DocumentTabs tabs, int index, String name) {
    return Arrays.stream(tabs.menu(index).getComponents())
        .anyMatch(c -> c instanceof JMenuItem i && i.getText().equals(name) && i.isEnabled());
  }

  @Test
  void tabMenuClosesThisOthersEitherSideOrAll() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs());
          try {
            assertTrue(panel.open(dir));
            var ids = panel.workspace().state().snapshot().diagrams().keySet().stream().toList();
            assertTrue(ids.size() >= 4, "the sample needs four diagrams");
            var tabs = (DocumentTabs) tabs(panel.activeCanvas().orElseThrow());
            java.util.function.Supplier<List<Object>> open =
                () -> {
                  ids.subList(0, 4).forEach(panel::openDiagram);
                  return pages(tabs);
                };

            choose(tabs, 0, "Close All");
            var all = open.get();
            assertEquals(4, all.size());
            assertFalse(enabled(tabs, 0, "Close Tabs to the Left"));
            assertFalse(enabled(tabs, 3, "Close Tabs to the Right"));
            choose(tabs, 1, "Close");
            assertEquals(List.of(all.get(0), all.get(2), all.get(3)), pages(tabs));

            choose(tabs, 1, "Close Others");
            assertEquals(List.of(all.get(2)), pages(tabs));
            assertFalse(enabled(tabs, 0, "Close Others"));

            choose(tabs, 0, "Close All");
            assertEquals(0, tabs.getTabCount());
            assertTrue(panel.activeCanvas().isEmpty());
            assertNull(tabs.menu(0));

            open.get();
            var order = pages(tabs);
            choose(tabs, 2, "Close Tabs to the Right");
            assertEquals(order.subList(0, 3), pages(tabs));
            choose(tabs, 2, "Close Tabs to the Left");
            assertEquals(order.subList(2, 3), pages(tabs));
            assertTrue(panel.workspace().isOpen());
          } finally {
            panel.workspace().close();
          }
        });
  }

  static List<Object> pages(JTabbedPane tabs) {
    return java.util.stream.IntStream.range(0, tabs.getTabCount())
        .mapToObj(tabs::getComponentAt)
        .map(Object.class::cast)
        .toList();
  }
}
