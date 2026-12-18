package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.Editor;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.model.Snapshot;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import javax.swing.JComponent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tables and matrices in the window: created from the New Element choices, edited in place, their
 * columns changed in the Columns dialog, relationships toggled from matrix cells, all undoable.
 */
class ViewEditorsTest {
  @TempDir Path temp;

  static final String UML = "org.architect.uml";
  UUID pkg;
  UUID a;
  UUID b;

  private Path model() {
    var env = UmlSamples.shop().environment();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    pkg = create(editor, "Package", root, "Domain");
    a = create(editor, "Class", pkg, "A");
    b = create(editor, "Class", pkg, "B");
    return UmlSamples.write(temp.resolve("model"), editor.state().snapshot());
  }

  private static UUID create(Editor editor, String stereotype, UUID owner, String name) {
    return editor
        .execute(
            new CreateItem(
                new StereotypeId(UML, stereotype), owner, Map.of("name", new Value.Text(name))))
        .created()
        .getFirst();
  }

  private static DiagramType type(ProfileModelPanel panel, String name) {
    return panel
        .workspace()
        .state()
        .snapshot()
        .environment()
        .diagramType(new DiagramTypeId(UML, name))
        .orElseThrow();
  }

  private static String name(ProfileModelPanel panel, UUID id) {
    return UmlWindows.name(panel.workspace().state().snapshot(), id);
  }

  private static int column(TableEditor editor, String id) {
    var columns = editor.spec().columns();
    for (int i = 0; i < columns.size(); i++) if (columns.get(i).id().equals(id)) return i;
    throw new AssertionError("no column " + id);
  }

  private static int totalWidth(javax.swing.JTable table) {
    return table.getColumnModel().getTotalColumnWidth();
  }

  private static void layOut(javax.swing.JScrollPane scroll, int width) {
    scroll.setSize(width, 300);
    layOut(scroll);
    for (var l : scroll.getViewport().getComponentListeners())
      l.componentResized(new java.awt.event.ComponentEvent(scroll.getViewport(), 0));
    layOut(scroll);
  }

  /** Lays out the scroll pane, its viewport and the table, though none is displayed. */
  private static void layOut(javax.swing.JScrollPane scroll) {
    scroll.doLayout();
    scroll.getViewport().doLayout();
    scroll.getViewport().getView().doLayout();
  }

  @Test
  void tableColumnsFillAWideViewAndScrollWhenTheyDoNotFit() throws Exception {
    var dir = model();
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(dir));
            dialogs.then("Classes");
            panel.createDiagram(pkg, type(panel, "ClassTable"));
            var table = ((TableEditor) panel.activeView().orElseThrow()).table;
            assertEquals(javax.swing.JTable.AUTO_RESIZE_OFF, table.getAutoResizeMode());
            var scroll =
                (javax.swing.JScrollPane)
                    javax.swing.SwingUtilities.getAncestorOfClass(
                        javax.swing.JScrollPane.class, table);

            layOut(scroll, 3000);
            int viewport = scroll.getViewport().getWidth();
            assertEquals(viewport, totalWidth(table), "a wide view is filled");

            layOut(scroll, 200);
            assertTrue(
                totalWidth(table) > scroll.getViewport().getWidth(), "a narrow view scrolls");
            int natural = totalWidth(table);

            // A user resize widens the table beyond the view instead of squeezing the others.
            var first = table.getColumnModel().getColumn(0);
            int second = table.getColumnModel().getColumn(1).getPreferredWidth();
            first.setPreferredWidth(first.getPreferredWidth() + 150);
            layOut(scroll);
            assertEquals(second, table.getColumnModel().getColumn(1).getPreferredWidth());
            assertEquals(natural + 150, totalWidth(table));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void aTableIsOfferedCreatedAndEditedInPlace() throws Exception {
    var dir = model();
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(dir));
            assertTrue(
                panel.diagramTypes(pkg).contains(type(panel, "ClassTable")),
                "a package may own a class table");
            dialogs.then("Classes");
            var id = panel.createDiagram(pkg, type(panel, "ClassTable"));
            var table = (TableEditor) panel.activeView().orElseThrow();
            assertEquals(id, table.diagramId());
            var model = table.table.getModel();
            assertEquals(2, model.getRowCount());
            assertEquals("A", model.getValueAt(0, column(table, "name")));

            model.setValueAt("Alpha", 0, column(table, "name"));
            assertEquals("Alpha", name(panel, a), "a property cell edits the element");
            model.setValueAt("true", 1, column(table, "isAbstract"));
            assertEquals(
                Optional.of(new Value.Bool(true)),
                panel.workspace().state().snapshot().item(b).orElseThrow().get("isAbstract"));
            model.setValueAt("check", 0, column(table, "notes"));
            assertEquals(
                "check", table.spec().cell(a, "notes"), "a custom cell stays in the table");
            assertEquals("check", table.table.getModel().getValueAt(0, column(table, "notes")));
            assertFalse(
                model.isCellEditable(0, column(table, "dependsOn")), "related cells are read-only");

            panel.workspace().undo();
            assertEquals("", table.spec().cell(a, "notes"));
            panel.workspace().undo();
            panel.workspace().undo();
            assertEquals("A", name(panel, a));

            // The Columns dialog adds a custom column and drops "Active".
            dialogs.then(
                (Function<JComponent, Integer>)
                    p -> {
                      var columns = (ColumnsEditor) p.getClientProperty("columns");
                      columns.addCustom();
                      for (int i = 0; i < columns.columns.size(); i++)
                        if (columns.columns.get(i).id().equals("isActive")) columns.table.select(i);
                      columns.remove();
                      return 0;
                    },
                "Owner");
            table.editColumns();
            var ids = table.spec().columns().stream().map(c -> c.id()).toList();
            assertEquals(
                List.of("name", "isAbstract", "dependsOn", "notes", "owner"), ids, ids.toString());
            assertEquals(5, table.table.getColumnCount());

            assertTrue(table.csv().startsWith("Name,Abstract,Depends on,Notes,Owner\r\nA,"));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void matrixCellsToggleRelationshipsThatTablesShow() throws Exception {
    var dir = model();
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(dir));
            dialogs.then("Dependencies");
            panel.createDiagram(pkg, type(panel, "DependencyMatrix"));
            var matrix = (MatrixEditor) panel.activeView().orElseThrow();
            var grid = matrix.grid();
            assertEquals(List.of(a, b), grid.rows().stream().map(i -> i.id()).toList());
            assertEquals(List.of(a, b), grid.columns().stream().map(i -> i.id()).toList());

            matrix.toggle(0, 1);
            var created = matrix.grid().at(a, b);
            assertEquals(1, created.size(), "the cell created a dependency from A to B");
            assertEquals(MatrixEditor.MARK, matrix.table.getModel().getValueAt(0, 2));

            dialogs.then("Classes");
            panel.createDiagram(pkg, type(panel, "ClassTable"));
            var table = (TableEditor) panel.activeView().orElseThrow();
            assertEquals("B", table.table.getModel().getValueAt(0, column(table, "dependsOn")));

            dialogs.then(true);
            matrix.toggle(0, 1);
            assertEquals(List.of(), matrix.grid().at(a, b), "a marked cell deletes, confirmed");
            assertEquals("", table.table.getModel().getValueAt(0, column(table, "dependsOn")));
            panel.workspace().undo();
            assertEquals(created, matrix.grid().at(a, b));
            assertEquals("B", table.table.getModel().getValueAt(0, column(table, "dependsOn")));
          } finally {
            panel.workspace().close();
          }
        });
  }

  private static List<String> texts(javax.swing.JPopupMenu menu) {
    var texts = new ArrayList<String>();
    for (var c : menu.getComponents())
      if (c instanceof javax.swing.JMenuItem item) texts.add(item.getText());
    return texts;
  }

  private static javax.swing.JMenuItem item(javax.swing.JPopupMenu menu, String text) {
    for (var c : menu.getComponents())
      if (c instanceof javax.swing.JMenuItem item && item.getText().equals(text)) return item;
    throw new AssertionError("no " + text + " in " + texts(menu));
  }

  @Test
  void rowNumbersSelectRowsCellsSelectAloneAndMenusFindElements() throws Exception {
    var dir = model();
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(dir));
            dialogs.then("Dependencies");
            panel.createDiagram(pkg, type(panel, "DependencyMatrix"));
            var matrix = (MatrixEditor) panel.activeView().orElseThrow();

            // A right click on an empty cell opens the menu; it does not create a relationship.
            var at = matrix.table.getCellRect(0, 2, false);
            matrix.table.dispatchEvent(
                new java.awt.event.MouseEvent(
                    matrix.table,
                    java.awt.event.MouseEvent.MOUSE_CLICKED,
                    0,
                    0,
                    at.x + 2,
                    at.y + 2,
                    1,
                    false,
                    java.awt.event.MouseEvent.BUTTON3));
            assertEquals(List.of(), matrix.grid().at(a, b));
            assertTrue(texts(matrix.cellMenu(0, 2)).contains("Create Dependency"));

            matrix.toggle(0, 1);
            var dependency = matrix.grid().at(a, b).getFirst();
            var menu = matrix.cellMenu(0, 2);
            assertTrue(texts(menu).contains("Delete Relationship"), texts(menu).toString());
            assertTrue(texts(menu).contains("Find \u201cA\u201d"));
            assertTrue(texts(menu).contains("Find \u201cB\u201d"));
            assertEquals(3, texts(menu).stream().filter(t -> t.startsWith("Find")).count());
            assertEquals(List.of("Find \u201cB\u201d"), texts(matrix.headerMenu(2)));
            assertTrue(
                matrix.table.getTableHeader().getDefaultRenderer()
                    instanceof ViewEditor.HeaderRenderer);

            dialogs.then("Classes");
            panel.createDiagram(pkg, type(panel, "ClassTable"));
            var view = (TableEditor) panel.activeView().orElseThrow();
            var table = view.table;

            // The # column numbers the rows; a number selects its whole row.
            assertEquals(2, view.numbers.getRowCount());
            assertEquals(1, view.numbers.getValueAt(0, 0));
            assertEquals(2, view.numbers.getValueAt(1, 0));
            view.numbers.changeSelection(1, 0, false, false);
            assertArrayEquals(new int[] {1}, table.getSelectedRows());
            assertEquals(table.getColumnCount(), table.getSelectedColumnCount());
            assertEquals(b, panel.tree().selectedRow().id(), "the row's element is selected");

            // Any other cell is selected alone.
            table.changeSelection(0, 1, false, false);
            assertArrayEquals(new int[] {0}, table.getSelectedRows());
            assertArrayEquals(new int[] {1}, table.getSelectedColumns());
            assertEquals(a, panel.tree().selectedRow().id());

            // The header is painted in the header colour.
            var header =
                table
                    .getTableHeader()
                    .getDefaultRenderer()
                    .getTableCellRendererComponent(table, "Name", false, false, -1, 0);
            assertEquals(ViewEditor.headerBackground(), header.getBackground());
            assertNotEquals(table.getBackground(), header.getBackground());

            // A related cell finds the related element; a custom one is edited or cleared.
            var related = view.cellMenu(0, column(view, "dependsOn"));
            item(related, "Find \u201cB\u201d").doClick();
            assertEquals(b, panel.tree().selectedRow().id());
            item(view.cellMenu(0, column(view, "name")), "Find \u201cA\u201d").doClick();
            assertEquals(a, panel.tree().selectedRow().id());
            var custom = texts(view.cellMenu(0, column(view, "notes")));
            assertTrue(custom.containsAll(List.of("Edit Cell", "Clear Cell")), custom.toString());
            assertTrue(
                texts(view.cellMenu(1, -1)).containsAll(List.of("Find \u201cB\u201d", "Copy Row")));
            assertNotNull(dependency);

            // The "#" heading selects the whole table, which copies with its headings.
            view.numbers
                .getTableHeader()
                .dispatchEvent(
                    new java.awt.event.MouseEvent(
                        view.numbers.getTableHeader(),
                        java.awt.event.MouseEvent.MOUSE_PRESSED,
                        0,
                        0,
                        2,
                        2,
                        1,
                        false,
                        java.awt.event.MouseEvent.BUTTON1));
            assertEquals(table.getRowCount(), table.getSelectedRowCount());
            assertEquals(table.getColumnCount(), table.getSelectedColumnCount());
            var copied = view.tableText().split("\n");
            assertEquals(3, copied.length);
            assertTrue(copied[0].startsWith("Name\t"), copied[0]);
            assertTrue(copied[1].startsWith("A\t"), copied[1]);
            assertEquals(List.of("Select All", "Copy Table"), texts(view.tableMenu()));
          } finally {
            panel.workspace().close();
          }
        });
  }
}
