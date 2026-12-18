import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.table.TableModel;
import javax.swing.tree.TreePath;

/**
 * Drives the Architect desktop editor in-process: starts {@code dev.architect.cli.Architect open
 * <dir>} in this JVM, then reads commands (one per line) from stdin or from the files given after
 * the model directory. Screenshots paint the Swing windows into PNGs, so they need neither a
 * screen-capture nor an Accessibility permission.
 *
 * <pre>
 * java -cp architect-cli/target/architect.jar .claude/skills/run-architect/Drive.java MODEL [SCRIPT]
 * </pre>
 *
 * Commands (text matches are case-insensitive "contains" unless noted):
 *
 * <pre>
 * ss FILE.png            paint the main window (1400x800)
 * ssall PREFIX           paint every showing window to PREFIX-N.png
 * windows                list showing windows (frames and dialogs)
 * tree                   print the model tree's visible rows
 * expand                 expand every tree row
 * select TEXT            select the tree row named TEXT (else the first containing it)
 * open TEXT              double-click the tree row (opens diagrams, tables, matrices)
 * tabs                   list the editor tabs, the selected one marked *
 * tab TEXT               select an editor tab
 * table                  print the visible JTable (header and cells)
 * cell ROW COL           select a table cell (0-based) and press Space (toggles matrix cells)
 * click ROW COL          select a table cell (0-based) as a plain click does, and print the selection
 * editcell ROW COL       start editing a table cell (0-based), as a double-click does
 * rownum ROW             click a table's row number in its "#" column, and print the selection
 * popup ROW COL          right-click a table cell (COL "#" for the row number) and print the menu
 * pick TEXT              choose an item of the open context menu (asynchronously)
 * button TEXT            press a button by text or tooltip (asynchronously; dialogs may open)
 * menu A/B               press a menu item by its path, e.g. "File/Save"
 * buttons                list the labelled buttons of the front-most dialog (else the main window)
 * dialog BUTTON          press a button in the front-most dialog, e.g. "OK", "Cancel"
 * type TEXT              type into the focused text field of the front-most dialog
 * text                   print the text of the visible text view
 * edit OLD => NEW        replace the first OLD in the visible text view's text by NEW (\n for a line break)
 * status                 print the status bar texts (labels at the bottom of the frame)
 * wait MS                sleep
 * quit                   exit without saving (System.exit)
 * </pre>
 */
public class Drive {
  static Frame main;

  public static void main(String[] args) throws Exception {
    if (args.length < 1) {
      System.err.println("usage: Drive MODEL_DIR [SCRIPT...]");
      System.exit(2);
    }
    System.setProperty("apple.awt.UIElement", "false");
    var app = Class.forName("dev.architect.cli.Architect");
    var dir = Path.of(args[0]).toAbsolutePath().toString();
    new Thread(
            () -> {
              try {
                app.getMethod("main", String[].class)
                    .invoke(null, (Object) new String[] {"open", dir});
              } catch (Exception e) {
                e.printStackTrace();
              }
            },
            "architect-main")
        .start();
    main = waitForFrame(30_000);
    edt(() -> main.setSize(1400, 800));
    Thread.sleep(500);
    System.out.println("ready: " + main.getTitle());

    BufferedReader in;
    if (args.length > 1) {
      var lines = new StringBuilder();
      for (int i = 1; i < args.length; i++)
        lines.append(Files.readString(Path.of(args[i]))).append('\n');
      in = new BufferedReader(new StringReader(lines.toString()));
    } else in = new BufferedReader(new InputStreamReader(System.in));
    for (String line; (line = in.readLine()) != null; ) {
      line = line.strip();
      if (line.isEmpty() || line.startsWith("#")) continue;
      System.out.println("> " + line);
      try {
        run(line);
      } catch (Throwable t) {
        System.out.println("error: " + t);
      }
      System.out.flush();
    }
    System.exit(0);
  }

  static void run(String line) throws Exception {
    var sp = line.indexOf(' ');
    var cmd = sp < 0 ? line : line.substring(0, sp);
    var arg = sp < 0 ? "" : line.substring(sp + 1).strip();
    switch (cmd) {
      case "ss" -> shot(main, arg);
      case "ssall" -> {
        int n = 0;
        for (var w : showing()) shot(w, arg + "-" + n++ + ".png");
      }
      case "windows" -> {
        for (var w : showing())
          System.out.println(
              (w instanceof Dialog d ? "dialog " + d.getTitle() : "frame " + ((Frame) w).getTitle())
                  + (w.isFocused() ? " (focused)" : ""));
      }
      case "tree" -> edt(() -> treeRows(tree()).forEach(r -> System.out.println("  " + r)));
      case "expand" ->
          edt(
              () -> {
                var t = tree();
                for (int i = 0; i < t.getRowCount(); i++) t.expandRow(i);
              });
      case "select" -> edt(() -> selectRow(arg));
      case "open" -> {
        edt(
            () -> {
              var t = tree();
              var r = t.getRowBounds(selectRow(arg));
              for (int id : new int[] {MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED})
                t.dispatchEvent(
                    new MouseEvent(t, id, System.currentTimeMillis(), 0, r.x + 5, r.y + r.height / 2, 2, false, MouseEvent.BUTTON1));
            });
        Thread.sleep(400);
      }
      case "tabs" ->
          edt(
              () -> {
                var t = tabs();
                for (int i = 0; i < t.getTabCount(); i++)
                  System.out.println(
                      (i == t.getSelectedIndex() ? "* " : "  ") + t.getTitleAt(i));
              });
      case "tab" ->
          edt(
              () -> {
                var t = tabs();
                for (int i = 0; i < t.getTabCount(); i++)
                  if (has(t.getTitleAt(i), arg)) {
                    t.setSelectedIndex(i);
                    return;
                  }
                throw new IllegalArgumentException("no tab " + arg);
              });
      case "table" -> edt(Drive::printTable);
      case "cell" -> {
        var p = arg.split("\\s+");
        int r = Integer.parseInt(p[0]), c = Integer.parseInt(p[1]);
        var t = callEdt(() -> visibleTable());
        edt(
            () -> {
              t.changeSelection(r, c, false, false);
              t.requestFocusInWindow();
            });
        key(t, java.awt.event.KeyEvent.VK_SPACE);
      }
      case "click" -> {
        var p = arg.split("\\s+");
        int r = Integer.parseInt(p[0]), c = Integer.parseInt(p[1]);
        edt(
            () -> {
              var t = visibleTable();
              t.changeSelection(r, c, false, false);
              printSelection(t);
            });
      }
      case "editcell" -> {
        var p = arg.split("\\s+");
        int r = Integer.parseInt(p[0]), c = Integer.parseInt(p[1]);
        edt(
            () -> {
              var t = visibleTable();
              t.changeSelection(r, c, false, false);
              System.out.println(t.editCellAt(r, c) ? "editing" : "not editable");
              if (t.getEditorComponent() != null) t.getEditorComponent().requestFocusInWindow();
            });
      }
      case "rownum" ->
          edt(
              () -> {
                var t = visibleTable();
                rowHeader(t).changeSelection(Integer.parseInt(arg.trim()), 0, false, false);
                printSelection(t);
              });
      case "popup" -> {
        var p = arg.split("\\s+");
        edt(
            () -> {
              var t = visibleTable();
              int r = Integer.parseInt(p[0]);
              var on = p[1].equals("#") ? rowHeader(t) : t;
              var at = on.getCellRect(r, p[1].equals("#") ? 0 : Integer.parseInt(p[1]), false);
              int x = at.x + at.width / 2, y = at.y + at.height / 2;
              for (int id : new int[] {MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED})
                on.dispatchEvent(
                    new MouseEvent(
                        on, id, System.currentTimeMillis(), 0, x, y, 1,
                        id == MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON3));
              var menu = openPopup();
              if (menu == null) throw new IllegalStateException("no context menu");
              for (var c : menu.getComponents())
                System.out.println(
                    c instanceof JMenuItem i
                        ? "  " + i.getText() + (i.isEnabled() ? "" : "  (disabled)")
                        : "  ---");
            });
      }
      case "pick" -> {
        var item =
            callEdt(
                () -> {
                  var menu = openPopup();
                  if (menu == null) throw new IllegalStateException("no context menu");
                  for (var c : menu.getComponents())
                    if (c instanceof JMenuItem i && i.getText().toLowerCase().contains(arg.toLowerCase()))
                      return i;
                  throw new IllegalArgumentException("no menu item " + arg);
                });
        SwingUtilities.invokeLater(
            () -> {
              MenuSelectionManager.defaultManager().clearSelectedPath();
              item.doClick(0);
            });
        Thread.sleep(300);
      }
      case "button" -> {
        var b = callEdt(() -> find(focusedWindow(), AbstractButton.class, x -> matches(x, arg)));
        if (b == null) throw new IllegalArgumentException("no button " + arg);
        SwingUtilities.invokeLater(b::doClick);
        Thread.sleep(600);
      }
      case "menu" -> {
        var item = callEdt(() -> menuItem(arg));
        SwingUtilities.invokeLater(item::doClick);
        Thread.sleep(600);
      }
      case "dialog" -> {
        var b =
            callEdt(
                () -> {
                  var d = frontDialog();
                  if (d == null) throw new IllegalStateException("no dialog showing");
                  return find(d, AbstractButton.class, x -> matches(x, arg));
                });
        if (b == null) throw new IllegalArgumentException("no dialog button " + arg);
        SwingUtilities.invokeLater(b::doClick);
        Thread.sleep(600);
      }
      case "type" ->
          edt(
              () -> {
                Window w = frontDialog();
                if (w == null) w = main;
                var f =
                    find(
                        w,
                        javax.swing.text.JTextComponent.class,
                        x -> x.isShowing() && x.isEditable());
                if (f == null) throw new IllegalStateException("no text field");
                f.setText(arg);
              });
      case "text" -> edt(() -> System.out.println(visibleTextArea().getText()));
      case "edit" ->
          edt(
              () -> {
                var parts = arg.split(" => ", 2);
                var area = visibleTextArea();
                int at = area.getText().indexOf(parts[0]);
                if (at < 0) throw new IllegalArgumentException("no text " + parts[0]);
                area.select(at, at + parts[0].length());
                area.replaceSelection(parts.length > 1 ? parts[1].replace("\\n", "\n") : "");
                area.requestFocusInWindow();
              });
      case "status" ->
          edt(
              () -> {
                for (var l : all(main, JLabel.class))
                  if (l.isShowing()
                      && l.getText() != null
                      && !l.getText().isBlank()
                      && SwingUtilities.convertPoint(l, 0, 0, main).y > main.getHeight() - 80)
                    System.out.println("  " + l.getText());
              });
      case "buttons" ->
          edt(
              () -> {
                for (var b : all(focusedWindow(), AbstractButton.class))
                  if (b.isShowing() && b.getText() != null && !b.getText().isBlank())
                    System.out.println("  " + b.getText() + (b.isEnabled() ? "" : " (disabled)"));
              });
      case "wait" -> Thread.sleep(Long.parseLong(arg));
      case "quit" -> System.exit(0);
      default -> System.out.println("unknown command " + cmd);
    }
  }

  // ------------------------------------------------------------------ windows

  static Frame waitForFrame(long ms) throws Exception {
    var end = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < end) {
      var f = callEdt(() -> Arrays.stream(Frame.getFrames()).filter(Frame::isShowing).findFirst());
      if (f.isPresent() && find(f.get(), JTree.class, t -> true) != null) return f.get();
      Thread.sleep(250);
    }
    throw new IllegalStateException("no window within " + ms + " ms");
  }

  static List<Window> showing() throws Exception {
    return callEdt(() -> Arrays.stream(Window.getWindows()).filter(Window::isShowing).toList());
  }

  static Dialog frontDialog() {
    Dialog last = null;
    for (var w : Window.getWindows()) if (w instanceof Dialog d && d.isShowing()) last = d;
    return last;
  }

  static Window focusedWindow() {
    var d = frontDialog();
    return d != null ? d : main;
  }

  static void shot(Window w, String file) throws Exception {
    var path = Path.of(file).toAbsolutePath();
    edt(
        () -> {
          w.validate();
          var img = new BufferedImage(w.getWidth(), w.getHeight(), BufferedImage.TYPE_INT_RGB);
          var g = img.createGraphics();
          w.paint(g);
          g.dispose();
          try {
            Files.createDirectories(path.getParent());
            ImageIO.write(img, "png", path.toFile());
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        });
    System.out.println("wrote " + path);
  }

  // ------------------------------------------------------------------ components

  static JTree tree() {
    var t = find(main, JTree.class, Component::isShowing);
    if (t == null) throw new IllegalStateException("no tree");
    return t;
  }

  static List<String> treeRows(JTree t) {
    var rows = new ArrayList<String>();
    for (int i = 0; i < t.getRowCount(); i++) {
      var p = t.getPathForRow(i);
      rows.add("  ".repeat(p.getPathCount() - 1) + label(t, p));
    }
    return rows;
  }

  static String label(JTree t, TreePath p) {
    var c =
        t.getCellRenderer()
            .getTreeCellRendererComponent(
                t, p.getLastPathComponent(), false, false, false, 0, false);
    return c instanceof JLabel l ? l.getText() : String.valueOf(p.getLastPathComponent());
  }

  static int selectRow(String text) {
    var t = tree();
    int found = -1;
    for (int i = 0; i < t.getRowCount() && found < 0; i++)
      if (label(t, t.getPathForRow(i)).split("  —  ")[0].strip().equalsIgnoreCase(text)) found = i;
    for (int i = 0; i < t.getRowCount() && found < 0; i++)
      if (has(label(t, t.getPathForRow(i)), text)) found = i;
    if (found >= 0) {
      t.setSelectionRow(found);
      t.scrollRowToVisible(found);
      t.requestFocusInWindow();
      return found;
    }
    throw new IllegalArgumentException("no tree row " + text + " (try expand)");
  }

  static JTabbedPane tabs() {
    JTabbedPane best = null;
    for (var t : all(main, JTabbedPane.class))
      if (t.isShowing() && (best == null || area(t) > area(best))) best = t;
    if (best == null) throw new IllegalStateException("no tabs");
    return best;
  }

  static javax.swing.JTextArea visibleTextArea() {
    javax.swing.JTextArea best = null;
    for (var t : all(main, javax.swing.JTextArea.class))
      if (t.isShowing() && (best == null || area(t) > area(best))) best = t;
    if (best == null) throw new IllegalStateException("no text view showing");
    return best;
  }

  static JTable visibleTable() {
    JTable best = null;
    for (var t : all(main, JTable.class))
      if (t.isShowing() && (best == null || area(t) > area(best))) best = t;
    if (best == null) throw new IllegalStateException("no table showing");
    return best;
  }

  static JTable rowHeader(JTable t) {
    var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, t);
    if (scroll == null || scroll.getRowHeader() == null
        || !(scroll.getRowHeader().getView() instanceof JTable h))
      throw new IllegalStateException("the table has no row numbers");
    return h;
  }

  static JPopupMenu openPopup() {
    for (var e : MenuSelectionManager.defaultManager().getSelectedPath())
      if (e instanceof JPopupMenu p && p.isVisible()) return p;
    return null;
  }

  static void printSelection(JTable t) {
    System.out.println(
        "  rows " + Arrays.toString(t.getSelectedRows())
            + " columns " + Arrays.toString(t.getSelectedColumns()));
  }

  static void printTable() {
    var t = visibleTable();
    TableModel m = t.getModel();
    var head = new ArrayList<String>();
    for (int c = 0; c < m.getColumnCount(); c++) head.add(m.getColumnName(c));
    System.out.println("  | " + String.join(" | ", head));
    for (int r = 0; r < m.getRowCount(); r++) {
      var row = new ArrayList<String>();
      for (int c = 0; c < m.getColumnCount(); c++) row.add(String.valueOf(m.getValueAt(r, c)));
      System.out.println("  | " + String.join(" | ", row));
    }
  }

  static JMenuItem menuItem(String path) {
    var parts = path.split("/");
    var bar = ((JFrame) main).getJMenuBar();
    MenuElement at = bar;
    for (var part : parts) {
      MenuElement next = null;
      for (var e : at.getSubElements()) {
        if (e instanceof JPopupMenu p) {
          // An exact name wins ("Save" over "Save a Copy…"); else the first containing it.
          for (var x : p.getSubElements())
            if (x instanceof JMenuItem i && part.equalsIgnoreCase(i.getText())) {
              next = x;
              break;
            }
          if (next == null)
            for (var x : p.getSubElements())
              if (x instanceof JMenuItem i && has(i.getText(), part)) {
                next = x;
                break;
              }
        } else if (e instanceof JMenuItem i && has(i.getText(), part)) next = e;
        if (next != null) break;
      }
      if (next == null) throw new IllegalArgumentException("no menu item " + part);
      // Menus filled when they open (the Model menu) are filled now.
      if (next instanceof JMenu m)
        for (var l : m.getMenuListeners()) l.menuSelected(new javax.swing.event.MenuEvent(m));
      at = next;
    }
    var item = (JMenuItem) at;
    if (!item.isEnabled()) throw new IllegalStateException(path + " is disabled");
    return item;
  }

  static boolean matches(AbstractButton b, String text) {
    return b.isShowing()
        && b.isEnabled()
        && (has(b.getText(), text) || has(b.getToolTipText(), text));
  }

  static boolean has(String s, String part) {
    return s != null && s.toLowerCase(Locale.ROOT).contains(part.toLowerCase(Locale.ROOT));
  }

  static int area(Component c) {
    return c.getWidth() * c.getHeight();
  }

  static <T> T find(Container root, Class<T> type, java.util.function.Predicate<T> test) {
    for (var c : all(root, type)) if (test.test(c)) return c;
    return null;
  }

  static <T> List<T> all(Container root, Class<T> type) {
    var out = new ArrayList<T>();
    var stack = new ArrayDeque<Component>(List.of(root));
    while (!stack.isEmpty()) {
      var c = stack.pop();
      if (type.isInstance(c)) out.add(type.cast(c));
      if (c instanceof JMenu m) continue;
      if (c instanceof Container k) for (var child : k.getComponents()) stack.add(child);
    }
    return out;
  }

  /** Asynchronous, so a modal dialog the key opens does not block the driver. */
  static void key(Component target, int code) throws Exception {
    SwingUtilities.invokeLater(
        () -> {
          for (int id :
              new int[] {java.awt.event.KeyEvent.KEY_PRESSED, java.awt.event.KeyEvent.KEY_RELEASED})
            target.dispatchEvent(
                new java.awt.event.KeyEvent(
                    target,
                    id,
                    System.currentTimeMillis(),
                    0,
                    code,
                    code == java.awt.event.KeyEvent.VK_SPACE ? ' ' : '\n'));
        });
    Thread.sleep(600);
  }

  // ------------------------------------------------------------------ EDT

  static void edt(Runnable r) throws Exception {
    callEdt(
        () -> {
          r.run();
          return null;
        });
  }

  static <T> T callEdt(java.util.concurrent.Callable<T> c) throws Exception {
    var result = new AtomicReference<T>();
    var error = new AtomicReference<Throwable>();
    SwingUtilities.invokeAndWait(
        () -> {
          try {
            result.set(c.call());
          } catch (Throwable t) {
            error.set(t);
          }
        });
    if (error.get() instanceof Exception e) throw e;
    if (error.get() != null) throw new RuntimeException(error.get());
    return result.get();
  }
}
