package dev.architect.desktop;

import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.*;

/** Modal Swing implementations of {@link Dialogs}. */
public final class SwingDialogs implements Dialogs {
  static final int MAX_SHOWN = 1000;
  private final Component parent;
  private Path lastDirectory;

  public SwingDialogs(Component parent) {
    this.parent = parent;
  }

  @Override
  public Path chooseDirectory(String title, String approveLabel) {
    var chooser = new JFileChooser(lastDirectory == null ? null : lastDirectory.toFile());
    chooser.setDialogTitle(title);
    chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
    chooser.setAcceptAllFileFilterUsed(false);
    if (chooser.showDialog(parent, approveLabel) != JFileChooser.APPROVE_OPTION) return null;
    var file = chooser.getSelectedFile();
    if (file == null) return null;
    var path = file.toPath().toAbsolutePath();
    lastDirectory = path.getParent();
    return path;
  }

  @Override
  public Path chooseSaveFile(String title, String suggestedName, String extension) {
    var chooser = new JFileChooser(lastDirectory == null ? null : lastDirectory.toFile());
    chooser.setDialogTitle(title);
    chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
    chooser.setSelectedFile(
        new File(lastDirectory == null ? null : lastDirectory.toFile(), suggestedName + extension));
    if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return null;
    var file = chooser.getSelectedFile();
    if (file == null) return null;
    var path = file.toPath().toAbsolutePath();
    var name = path.getFileName().toString();
    if (!name.toLowerCase(Locale.ROOT).endsWith(extension))
      path = path.resolveSibling(name + extension);
    if (Files.exists(path) && !confirm("Replace file", "Replace the existing file?\n" + path))
      return null;
    lastDirectory = path.getParent();
    return path;
  }

  @Override
  public Path chooseOpenFile(String title, String extension) {
    var chooser = new JFileChooser(lastDirectory == null ? null : lastDirectory.toFile());
    chooser.setDialogTitle(title);
    chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
    chooser.setFileFilter(
        new javax.swing.filechooser.FileNameExtensionFilter(
            extension.substring(1).toUpperCase(Locale.ROOT) + " files", extension.substring(1)));
    if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null;
    var file = chooser.getSelectedFile();
    if (file == null) return null;
    var path = file.toPath().toAbsolutePath();
    lastDirectory = path.getParent();
    return path;
  }

  @Override
  public String askText(String title, String prompt, String initial) {
    var value =
        JOptionPane.showInputDialog(
            parent, prompt, title, JOptionPane.QUESTION_MESSAGE, null, null, initial);
    return value == null ? null : value.toString();
  }

  @Override
  public NewModel askNewModel(String title, String initialName, List<String> profiles) {
    var owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
    var dialog = new NewModelDialog(owner, title, initialName, profiles);
    dialog.setVisible(true);
    return dialog.result;
  }

  /** A name field and a profile drop-down; OK needs a name, Enter accepts and Escape cancels. */
  static final class NewModelDialog extends JDialog {
    final JTextField name = new JTextField(28);
    final JComboBox<String> profile;
    final JButton ok = new JButton("OK");
    NewModel result;

    NewModelDialog(Window owner, String title, String initialName, List<String> profiles) {
      super(owner, title, ModalityType.APPLICATION_MODAL);
      profile = new JComboBox<>(profiles.toArray(String[]::new));
      profile.setMaximumRowCount(Math.min(20, Math.max(8, profiles.size())));
      name.setText(initialName == null ? "" : initialName);
      name.selectAll();
      var nameLabel = new JLabel("Name:");
      nameLabel.setDisplayedMnemonic('N');
      nameLabel.setLabelFor(name);
      var profileLabel = new JLabel("Profile:");
      profileLabel.setDisplayedMnemonic('P');
      profileLabel.setLabelFor(profile);
      var form = new JPanel(new GridBagLayout());
      var c = new GridBagConstraints();
      c.insets = new Insets(4, 4, 4, 4);
      c.anchor = GridBagConstraints.LINE_START;
      c.gridx = 0;
      c.gridy = 0;
      form.add(nameLabel, c);
      c.gridy = 1;
      form.add(profileLabel, c);
      c.gridx = 1;
      c.weightx = 1;
      c.fill = GridBagConstraints.HORIZONTAL;
      c.gridy = 0;
      form.add(name, c);
      c.gridy = 1;
      form.add(profile, c);
      var cancel = new JButton("Cancel");
      ok.addActionListener(e -> accept());
      cancel.addActionListener(e -> dispose());
      var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
      buttons.add(ok);
      buttons.add(cancel);
      var content = new JPanel(new BorderLayout(4, 8));
      content.setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));
      content.add(form, BorderLayout.CENTER);
      content.add(buttons, BorderLayout.SOUTH);
      setContentPane(content);
      getRootPane().setDefaultButton(ok);
      getRootPane()
          .registerKeyboardAction(
              e -> dispose(),
              KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
              JComponent.WHEN_IN_FOCUSED_WINDOW);
      name.getDocument()
          .addDocumentListener(
              new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                  update();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                  update();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                  update();
                }
              });
      update();
      pack();
      setResizable(false);
      setLocationRelativeTo(owner);
    }

    private void update() {
      ok.setEnabled(!name.getText().isBlank());
    }

    private void accept() {
      if (name.getText().isBlank() || profile.getSelectedIndex() < 0) return;
      result = new NewModel(name.getText().strip(), profile.getSelectedIndex());
      dispose();
    }
  }

  @Override
  public boolean confirm(String title, String message) {
    return JOptionPane.showConfirmDialog(
            parent, text(message), title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE)
        == JOptionPane.OK_OPTION;
  }

  @Override
  public int choose(String title, String message, List<String> options) {
    var array = options.toArray();
    int choice =
        JOptionPane.showOptionDialog(
            parent,
            text(message),
            title,
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            array,
            array[array.length - 1]);
    return choice == JOptionPane.CLOSED_OPTION ? -1 : choice;
  }

  @Override
  public int chooseRow(
      String title, String message, List<String> headings, List<List<String>> rows) {
    if (rows.isEmpty()) return -1;
    var cols = new ArrayList<RowTable.Col<List<String>>>();
    for (int i = 0; i < headings.size(); i++) {
      int column = i;
      cols.add(new RowTable.Col<>(headings.get(i), row -> row.get(column)));
    }
    var table = new RowTable<>(cols);
    table.getAccessibleContext().setAccessibleName(message);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setRows(rows);
    table.fit(Math.min(16, rows.size())).focusWhenShown();
    table.select(0);
    var label = new JLabel(message);
    label.setLabelFor(table);
    var panel = new JPanel(new BorderLayout(0, 6));
    panel.add(label, BorderLayout.NORTH);
    panel.add(new JScrollPane(table), BorderLayout.CENTER);
    // A double click chooses, like OK.
    table.onDoubleClick(
        () -> {
          var pane = (JOptionPane) SwingUtilities.getAncestorOfClass(JOptionPane.class, table);
          if (pane != null) pane.setValue("OK");
        });
    if (showPanel(title, panel, List.of("OK", "Cancel")) != 0) return -1;
    return table.selectedIndex();
  }

  @Override
  public List<Integer> chooseMany(String title, String message, List<String> options) {
    if (options.isEmpty()) return List.of();
    var boxes = new ArrayList<JCheckBox>();
    var list = new JPanel();
    list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
    list.setBackground(UIManager.getColor("List.background"));
    for (var option : options) {
      var box = new JCheckBox(option);
      box.setOpaque(false);
      boxes.add(box);
      list.add(box);
    }
    var scroll = new JScrollPane(list);
    var rowHeight = boxes.getFirst().getPreferredSize().height;
    scroll.getVerticalScrollBar().setUnitIncrement(rowHeight);
    var width = Math.min(640, list.getPreferredSize().width + 24);
    scroll.setPreferredSize(new Dimension(width, rowHeight * Math.min(14, options.size()) + 8));
    var all = new JButton("Select All");
    var none = new JButton("Select None");
    all.addActionListener(e -> boxes.forEach(b -> b.setSelected(true)));
    none.addActionListener(e -> boxes.forEach(b -> b.setSelected(false)));
    var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
    buttons.add(all);
    buttons.add(Box.createHorizontalStrut(6));
    buttons.add(none);
    var label = new JLabel(message);
    label.setLabelFor(boxes.getFirst());
    var panel = new JPanel(new BorderLayout(0, 6));
    panel.add(label, BorderLayout.NORTH);
    panel.add(scroll, BorderLayout.CENTER);
    panel.add(buttons, BorderLayout.SOUTH);
    panel.addAncestorListener(
        new AncestorListener() {
          @Override
          public void ancestorAdded(AncestorEvent e) {
            boxes.getFirst().requestFocusInWindow();
          }

          @Override
          public void ancestorRemoved(AncestorEvent e) {}

          @Override
          public void ancestorMoved(AncestorEvent e) {}
        });
    if (showPanel(title, panel, List.of("OK", "Cancel")) != 0) return List.of();
    var out = new ArrayList<Integer>();
    for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isSelected()) out.add(i);
    return out;
  }

  @Override
  public int showPanel(String title, JComponent panel, List<String> buttons) {
    var array = buttons.toArray();
    var pane =
        new JOptionPane(
            panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, array, array[0]);
    var dialog = pane.createDialog(parent, title);
    dialog.setResizable(true);
    dialog.pack();
    dialog.setVisible(true);
    dialog.dispose();
    var value = pane.getValue();
    for (int i = 0; i < array.length; i++) if (array[i].equals(value)) return i;
    return -1;
  }

  @Override
  public void error(String title, String message) {
    JOptionPane.showMessageDialog(parent, text(message), title, JOptionPane.ERROR_MESSAGE);
  }

  @Override
  public void showText(String title, String message, String text) {
    var area = new JTextArea(text, Math.min(16, (int) text.lines().count() + 1), 72);
    area.setEditable(false);
    area.setLineWrap(false);
    area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
    area.getAccessibleContext().setAccessibleName(title);
    area.selectAll();
    var options = new Object[] {"Copy to clipboard", "Close"};
    var choice =
        JOptionPane.showOptionDialog(
            parent,
            new Object[] {text(message), new JScrollPane(area)},
            title,
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.INFORMATION_MESSAGE,
            null,
            options,
            options[1]);
    if (choice == 0)
      Toolkit.getDefaultToolkit()
          .getSystemClipboard()
          .setContents(new java.awt.datatransfer.StringSelection(text), null);
  }

  @Override
  public Unsaved unsaved(String modelName) {
    Object[] options = {"Save", "Don't save", "Cancel"};
    int choice =
        JOptionPane.showOptionDialog(
            parent,
            "Save changes to '" + modelName + "' before closing?",
            "Unsaved changes",
            JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            options,
            options[0]);
    return switch (choice) {
      case 0 -> Unsaved.SAVE;
      case 1 -> Unsaved.DISCARD;
      default -> Unsaved.CANCEL;
    };
  }

  @Override
  public UUID pick(String title, List<Choice> choices) {
    var owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
    var dialog = new PickerDialog(owner, title, choices, false);
    dialog.setVisible(true);
    return dialog.result;
  }

  @Override
  public UUID pickGrouped(String title, List<Choice> choices) {
    var owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
    var dialog = new PickerDialog(owner, title, choices, true);
    dialog.setVisible(true);
    return dialog.result;
  }

  /** Long messages scroll instead of growing past the screen; text stays selectable. */
  private static Object text(String message) {
    if (message.length() < 300 && message.lines().count() < 12) return message;
    var area = new JTextArea(message, 14, 60);
    area.setEditable(false);
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    return new JScrollPane(area);
  }

  /**
   * A filterable list of elements. Typing filters by label or location; Up/Down move in the list
   * while the filter keeps focus; Enter chooses and Escape cancels. A grouped list heads each group
   * of choices with its detail, a row that cannot be chosen.
   */
  static final class PickerDialog extends JDialog {
    private final List<Choice> all;
    private final DefaultListModel<Choice> shown = new DefaultListModel<>();
    private final JList<Choice> list = new JList<>(shown);
    private final JTextField filter = new JTextField(30);
    private final JLabel info = new JLabel(" ");
    private final boolean grouped;
    private int lastSelected = -1;
    UUID result;

    PickerDialog(Window owner, String title, List<Choice> choices, boolean grouped) {
      super(owner, title, ModalityType.APPLICATION_MODAL);
      all = List.copyOf(choices);
      this.grouped = grouped;
      var content = new JPanel(new BorderLayout(4, 4));
      content.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
      var label = new JLabel("Filter:");
      label.setLabelFor(filter);
      label.setDisplayedMnemonic('F');
      var top = new JPanel(new BorderLayout(4, 0));
      top.add(label, BorderLayout.WEST);
      top.add(filter, BorderLayout.CENTER);
      content.add(top, BorderLayout.NORTH);
      list.getAccessibleContext().setAccessibleName("Choices");
      list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
      list.setCellRenderer(
          new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                JList<?> l, Object value, int index, boolean selected, boolean focus) {
              var c = (Choice) value;
              if (c.id() == null) {
                super.getListCellRendererComponent(l, c.label(), index, false, false);
                setFont(getFont().deriveFont(Font.BOLD));
                setIcon(null);
                return this;
              }
              var text = grouped ? "    " + c.label() : c.label() + "   —   " + c.detail();
              super.getListCellRendererComponent(l, text, index, selected, focus);
              setIcon(c.icon());
              return this;
            }
          });
      list.addMouseListener(
          new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
              if (e.getClickCount() == 2) accept();
            }
          });
      // Selection skips a group's heading in the direction it moved.
      list.addListSelectionListener(
          e -> {
            int index = list.getSelectedIndex();
            if (index >= 0 && shown.get(index).id() == null)
              select(index, index < lastSelected ? -1 : 1);
            else lastSelected = index;
          });
      var scroll = new JScrollPane(list);
      scroll.setPreferredSize(new Dimension(560, 360));
      content.add(scroll, BorderLayout.CENTER);
      var ok = new JButton("OK");
      var cancel = new JButton("Cancel");
      ok.addActionListener(e -> accept());
      cancel.addActionListener(e -> dispose());
      var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
      buttons.add(ok);
      buttons.add(cancel);
      var bottom = new JPanel(new BorderLayout());
      bottom.add(info, BorderLayout.WEST);
      bottom.add(buttons, BorderLayout.EAST);
      content.add(bottom, BorderLayout.SOUTH);
      setContentPane(content);
      getRootPane().setDefaultButton(ok);
      getRootPane()
          .registerKeyboardAction(
              e -> dispose(),
              KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
              JComponent.WHEN_IN_FOCUSED_WINDOW);
      Keys.bind(filter, KeyEvent.VK_DOWN, 0, "architect-next", () -> step(1));
      Keys.bind(filter, KeyEvent.VK_UP, 0, "architect-previous", () -> step(-1));
      filter
          .getDocument()
          .addDocumentListener(
              new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                  refilter();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                  refilter();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                  refilter();
                }
              });
      refilter();
      pack();
      setLocationRelativeTo(owner);
    }

    private void step(int delta) {
      if (shown.isEmpty()) return;
      select(list.getSelectedIndex() + delta, delta);
    }

    /**
     * Selects the choice at {@code index}, or the nearest one in direction {@code delta}, or else
     * the other way.
     */
    private void select(int index, int delta) {
      index = Math.max(0, Math.min(shown.size() - 1, index));
      for (int d : new int[] {delta, -delta})
        for (int i = index; i >= 0 && i < shown.size(); i += d)
          if (shown.get(i).id() != null) {
            list.setSelectedIndex(i);
            // Keep the group's heading in view above its first choice.
            list.ensureIndexIsVisible(i > 0 && shown.get(i - 1).id() == null ? i - 1 : i);
            list.ensureIndexIsVisible(i);
            return;
          }
    }

    private void refilter() {
      var needle = filter.getText().strip().toLowerCase(Locale.ROOT);
      shown.clear();
      lastSelected = -1;
      int matches = 0;
      String group = null;
      for (var c : all)
        if (needle.isEmpty()
            || c.label().toLowerCase(Locale.ROOT).contains(needle)
            || c.detail().toLowerCase(Locale.ROOT).contains(needle)) {
          if (matches++ >= MAX_SHOWN) continue;
          if (grouped && !c.detail().equals(group)) {
            group = c.detail();
            shown.addElement(new Choice(null, group, "", null));
          }
          shown.addElement(c);
        }
      info.setText(
          matches > MAX_SHOWN
              ? "Showing " + MAX_SHOWN + " of " + matches + "; type to filter"
              : matches + " choice(s)");
      if (!shown.isEmpty()) select(0, 1);
    }

    private void accept() {
      var choice = list.getSelectedValue();
      if (choice == null || choice.id() == null) return;
      result = choice.id();
      dispose();
    }
  }

  @Override
  public List<UUID> pickReferences(
      String title,
      List<ReferenceKind> kinds,
      boolean many,
      boolean allowNone,
      int max,
      List<UUID> selected) {
    var owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
    var dialog = new ReferenceDialog(owner, title, kinds, many, allowNone, max, selected);
    dialog.setVisible(true);
    return dialog.result;
  }

  /**
   * Chooses a reference's targets: a drop-down of kinds ("None" first when the reference may be
   * empty) above a filterable table of the chosen kind's elements. A single reference selects one
   * row (double-click or Enter confirms); a list checks rows with check boxes (Space toggles the
   * selected row), keeping checks while switching kinds.
   */
  static final class ReferenceDialog extends JDialog {
    private final List<ReferenceKind> kinds;
    private final boolean many;
    private final boolean allowNone;
    private final int max;
    private final JComboBox<String> kind = new JComboBox<>();
    private final JTextField filter = new JTextField(24);
    private final Rows rows = new Rows();
    private final JTable table = new JTable(rows);
    private final javax.swing.table.TableRowSorter<Rows> sorter =
        new javax.swing.table.TableRowSorter<>(rows);
    private final JLabel info = new JLabel(" ");
    private final JButton ok = new JButton("OK");
    private final Set<UUID> checked = new LinkedHashSet<>();
    private UUID single;
    List<UUID> result;

    ReferenceDialog(
        Window owner,
        String title,
        List<ReferenceKind> kinds,
        boolean many,
        boolean allowNone,
        int max,
        List<UUID> selected) {
      super(owner, title, ModalityType.APPLICATION_MODAL);
      this.kinds = List.copyOf(kinds);
      this.many = many;
      this.allowNone = allowNone;
      this.max = max;
      // The table was built before the mode was known: rebuild its columns for it.
      rows.fireTableStructureChanged();
      if (many) checked.addAll(selected);
      else if (!selected.isEmpty()) single = selected.getFirst();

      var content = new JPanel(new BorderLayout(4, 6));
      content.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
      var top = new JPanel(new GridBagLayout());
      var kindLabel = new JLabel("Kind:");
      kindLabel.setDisplayedMnemonic('K');
      kindLabel.setLabelFor(kind);
      var filterLabel = new JLabel("Filter:");
      filterLabel.setDisplayedMnemonic('F');
      filterLabel.setLabelFor(filter);
      kind.getAccessibleContext().setAccessibleName("Kind");
      filter.getAccessibleContext().setAccessibleName("Filter");
      if (allowNone) kind.addItem("None");
      for (var k : this.kinds) kind.addItem(k.label() + " (" + k.choices().size() + ")");
      var gc = new GridBagConstraints();
      gc.insets = new Insets(0, 0, 0, 6);
      gc.anchor = GridBagConstraints.WEST;
      top.add(kindLabel, gc);
      top.add(kind, gc);
      gc.insets = new Insets(0, 12, 0, 6);
      top.add(filterLabel, gc);
      gc.insets = new Insets(0, 0, 0, 0);
      gc.weightx = 1;
      gc.fill = GridBagConstraints.HORIZONTAL;
      top.add(filter, gc);
      content.add(top, BorderLayout.NORTH);

      table.setRowSorter(sorter);
      table.setFillsViewportHeight(true);
      table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
      table.getAccessibleContext().setAccessibleName("Elements");
      table.setDefaultRenderer(
          Object.class,
          new javax.swing.table.DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                JTable t, Object value, boolean sel, boolean focus, int row, int column) {
              super.getTableCellRendererComponent(t, value, sel, focus, row, column);
              setIcon(
                  t.convertColumnIndexToModel(column) == rows.nameColumn()
                      ? rows.at(t.convertRowIndexToModel(row)).icon()
                      : null);
              return this;
            }
          });
      if (many) {
        var box = table.getColumnModel().getColumn(0);
        box.setMaxWidth(32);
        box.setMinWidth(32);
      }
      table
          .getSelectionModel()
          .addListSelectionListener(
              e -> {
                if (e.getValueIsAdjusting() || many) return;
                var row = table.getSelectedRow();
                if (row >= 0) single = rows.at(table.convertRowIndexToModel(row)).id();
                update();
              });
      table.addMouseListener(
          new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
              if (e.getClickCount() == 2 && !many && table.getSelectedRow() >= 0) accept();
            }
          });
      var enter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0);
      table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(enter, "architect-ok");
      table.getActionMap().put("architect-ok", action(this::accept));
      if (many) {
        var space = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0);
        table.getInputMap(JComponent.WHEN_FOCUSED).put(space, "architect-toggle");
        table.getActionMap().put("architect-toggle", action(this::toggleSelected));
      }
      var scroll = new JScrollPane(table);
      scroll.setPreferredSize(new Dimension(640, 340));
      content.add(scroll, BorderLayout.CENTER);

      var cancel = new JButton("Cancel");
      ok.addActionListener(e -> accept());
      cancel.addActionListener(e -> dispose());
      var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
      buttons.add(ok);
      buttons.add(cancel);
      var bottom = new JPanel(new BorderLayout());
      bottom.add(info, BorderLayout.WEST);
      bottom.add(buttons, BorderLayout.EAST);
      content.add(bottom, BorderLayout.SOUTH);
      setContentPane(content);
      getRootPane().setDefaultButton(ok);
      getRootPane()
          .registerKeyboardAction(
              e -> dispose(),
              KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
              JComponent.WHEN_IN_FOCUSED_WINDOW);
      Keys.bind(filter, KeyEvent.VK_DOWN, 0, "architect-next", () -> step(1));
      Keys.bind(filter, KeyEvent.VK_UP, 0, "architect-previous", () -> step(-1));
      filter
          .getDocument()
          .addDocumentListener(
              new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                  refilter();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                  refilter();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                  refilter();
                }
              });
      kind.setSelectedIndex(initialKind(selected));
      showKind();
      kind.addActionListener(e -> showKind());
      pack();
      setLocationRelativeTo(owner);
    }

    private static Action action(Runnable run) {
      return new AbstractAction() {
        @Override
        public void actionPerformed(ActionEvent e) {
          run.run();
        }
      };
    }

    /** The kind of the first selected element, else the first kind with elements. */
    private int initialKind(List<UUID> selected) {
      int offset = allowNone ? 1 : 0;
      for (var id : selected)
        for (int i = 0; i < kinds.size(); i++)
          if (kinds.get(i).choices().stream().anyMatch(c -> c.id().equals(id))) return i + offset;
      if (!many && allowNone && selected.isEmpty() && kinds.stream().allMatch(this::empty))
        return 0;
      for (int i = 0; i < kinds.size(); i++) if (!empty(kinds.get(i))) return i + offset;
      return kinds.isEmpty() ? 0 : offset;
    }

    private boolean empty(ReferenceKind k) {
      return k.choices().isEmpty();
    }

    /** The kind the drop-down shows, or null for "None". */
    private ReferenceKind shownKind() {
      int index = kind.getSelectedIndex() - (allowNone ? 1 : 0);
      return index < 0 || index >= kinds.size() ? null : kinds.get(index);
    }

    private void showKind() {
      var k = shownKind();
      rows.show(k == null ? List.of() : k.choices());
      table.setEnabled(k != null);
      filter.setEnabled(k != null);
      refilter();
    }

    private void refilter() {
      var text = filter.getText().strip();
      sorter.setRowFilter(
          text.isEmpty()
              ? null
              : RowFilter.regexFilter(
                  "(?iu)" + java.util.regex.Pattern.quote(text),
                  rows.nameColumn(),
                  rows.nameColumn() + 2));
      if (!many) {
        int at = -1;
        for (int r = 0; r < table.getRowCount(); r++)
          if (rows.at(table.convertRowIndexToModel(r)).id().equals(single)) at = r;
        if (at >= 0) {
          table.setRowSelectionInterval(at, at);
          table.scrollRectToVisible(table.getCellRect(at, 0, true));
        } else table.clearSelection();
      } else if (table.getRowCount() > 0 && table.getSelectedRow() < 0)
        table.setRowSelectionInterval(0, 0);
      update();
    }

    private void step(int delta) {
      int n = table.getRowCount();
      if (n == 0) return;
      int row = Math.max(0, Math.min(n - 1, table.getSelectedRow() + delta));
      table.setRowSelectionInterval(row, row);
      table.scrollRectToVisible(table.getCellRect(row, 0, true));
    }

    private void toggleSelected() {
      int row = table.getSelectedRow();
      if (row < 0) return;
      int model = table.convertRowIndexToModel(row);
      rows.setValueAt(!checked.contains(rows.at(model).id()), model, 0);
    }

    private void update() {
      var k = shownKind();
      String text;
      if (k == null) text = "No element: the reference is cleared.";
      else if (k.choices().isEmpty())
        text = "The model has no " + k.label() + " this reference accepts.";
      else if (many)
        text =
            checked.size()
                + " checked"
                + (max > 0 ? " (at most " + max + ")" : "")
                + (table.getRowCount() < k.choices().size()
                    ? " · showing " + table.getRowCount() + " of " + k.choices().size()
                    : "");
      else
        text =
            table.getRowCount() < k.choices().size()
                ? "Showing " + table.getRowCount() + " of " + k.choices().size()
                : k.choices().size() + " element(s)";
      info.setText(text);
      ok.setEnabled(many || k == null || table.getSelectedRow() >= 0);
    }

    private void accept() {
      if (!ok.isEnabled()) return;
      if (many) result = List.copyOf(checked);
      else if (shownKind() == null) result = List.of();
      else {
        int row = table.getSelectedRow();
        if (row < 0) return;
        result = List.of(rows.at(table.convertRowIndexToModel(row)).id());
      }
      dispose();
    }

    /** The shown kind's elements: [checked,] name, kind, location. */
    private final class Rows extends javax.swing.table.AbstractTableModel {
      private List<ReferenceChoice> shown = List.of();

      void show(List<ReferenceChoice> choices) {
        shown = List.copyOf(choices);
        fireTableDataChanged();
      }

      ReferenceChoice at(int row) {
        return shown.get(row);
      }

      int nameColumn() {
        return many ? 1 : 0;
      }

      @Override
      public int getRowCount() {
        return shown.size();
      }

      @Override
      public int getColumnCount() {
        return nameColumn() + 3;
      }

      @Override
      public String getColumnName(int column) {
        return switch (column - nameColumn()) {
          case 0 -> "Name";
          case 1 -> "Kind";
          case 2 -> "Location";
          default -> "";
        };
      }

      @Override
      public Class<?> getColumnClass(int column) {
        return many && column == 0 ? Boolean.class : String.class;
      }

      @Override
      public boolean isCellEditable(int row, int column) {
        return many && column == 0;
      }

      @Override
      public Object getValueAt(int row, int column) {
        var c = shown.get(row);
        return switch (column - nameColumn()) {
          case -1 -> checked.contains(c.id());
          case 0 -> c.name();
          case 1 -> c.kind();
          default -> c.location();
        };
      }

      @Override
      public void setValueAt(Object value, int row, int column) {
        if (!many || column != 0) return;
        var id = shown.get(row).id();
        if (Boolean.TRUE.equals(value)) {
          if (max > 0 && !checked.contains(id) && checked.size() >= max) {
            Toolkit.getDefaultToolkit().beep();
            info.setText("At most " + max + " may be checked.");
            return;
          }
          checked.add(id);
        } else checked.remove(id);
        fireTableRowsUpdated(row, row);
        update();
      }
    }
  }
}
