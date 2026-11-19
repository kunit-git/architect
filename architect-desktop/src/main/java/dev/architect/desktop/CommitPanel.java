package dev.architect.desktop;

import java.awt.*;
import java.util.Collection;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;

/**
 * Review the staged paths and enter a Git commit message. The tree view groups the paths by the
 * model or project part they belong to.
 */
final class CommitPanel extends JPanel {
  private final JTextArea message = new JTextArea(6, 60);

  CommitPanel(Collection<String> paths, int otherCount, String initial) {
    this(paths, otherCount, initial, p -> null, false);
  }

  /**
   * @param group the group of a path (a model, the project), or null to show it ungrouped
   * @param project true when the scope is a project rather than one model
   */
  CommitPanel(
      Collection<String> paths,
      int otherCount,
      String initial,
      java.util.function.Function<String, String> group,
      boolean project) {
    super(new BorderLayout(0, 8));
    var heading = new JPanel(new BorderLayout());
    heading.add(new JLabel("This commit will contain exactly " + paths.size() + " file(s):"));
    var mode = new JComboBox<>(new String[] {"List", "Tree"});
    mode.getAccessibleContext().setAccessibleName("File view");
    heading.add(mode, BorderLayout.EAST);
    var list = new JList<>(paths.toArray(String[]::new));
    list.getAccessibleContext().setAccessibleName("Staged files");
    var root = new DefaultMutableTreeNode("Staged files");
    for (var path : paths) {
      var node = root;
      var label = group.apply(path);
      var parts = new java.util.ArrayList<String>();
      if (label != null) parts.add(label);
      parts.addAll(java.util.List.of(path.split("/")));
      for (var part : parts) {
        DefaultMutableTreeNode child = null;
        for (int i = 0; i < node.getChildCount(); i++) {
          var candidate = (DefaultMutableTreeNode) node.getChildAt(i);
          if (candidate.toString().equals(part)) {
            child = candidate;
            break;
          }
        }
        if (child == null) {
          child = new DefaultMutableTreeNode(part);
          node.add(child);
        }
        node = child;
      }
    }
    var tree = new JTree(root);
    tree.setRootVisible(false);
    tree.getAccessibleContext().setAccessibleName("Staged files");
    var scroll = new JScrollPane(list);
    scroll.setPreferredSize(new Dimension(600, 180));
    mode.addActionListener(e -> scroll.setViewportView(mode.getSelectedIndex() == 0 ? list : tree));
    var files = new JPanel(new BorderLayout(0, 4));
    files.add(heading, BorderLayout.NORTH);
    files.add(scroll, BorderLayout.CENTER);
    var note =
        (otherCount == 0
                ? ""
                : otherCount
                    + (project ? " outside the project" : " outside the model")
                    + " (staged elsewhere). ")
            + "Unstaged changes stay in the work tree.";
    files.add(new JLabel(note), BorderLayout.SOUTH);
    add(files, BorderLayout.CENTER);
    var editor = new JPanel(new BorderLayout(0, 4));
    var label = new JLabel("Commit message (title, then optional description):");
    label.setLabelFor(message);
    editor.add(label, BorderLayout.NORTH);
    message.setText(initial);
    message.setLineWrap(true);
    message.setWrapStyleWord(true);
    editor.add(new JScrollPane(message), BorderLayout.CENTER);
    add(editor, BorderLayout.SOUTH);
  }

  String message() {
    return message.getText();
  }
}
