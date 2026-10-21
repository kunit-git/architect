package dev.architect.desktop;

import dev.architect.commands.PrototypeSession;
import dev.architect.model.SampleElement;
import java.awt.*;
import java.util.*;
import javax.swing.*;
import javax.swing.tree.*;

/** Toolkit spike. Edits are intentionally discarded when the window closes. */
public final class PrototypePanel extends JPanel {
  private final PrototypeSession session;
  private final JTree tree;
  private final JTextField name = new JTextField(20);
  private final JLabel status = new JLabel("Sample only — changes are not saved");
  private final DiagramCanvas canvas;

  public PrototypePanel(PrototypeSession session) {
    super(new BorderLayout(8, 8));
    this.session = session;
    canvas = new DiagramCanvas(session);
    Map<UUID, DefaultMutableTreeNode> nodes = new LinkedHashMap<>();
    var elements = session.snapshot().elements();
    for (var element : elements) nodes.put(element.id(), new DefaultMutableTreeNode(element));
    for (var element : elements)
      if (element.ownerId() != null) nodes.get(element.ownerId()).add(nodes.get(element.id()));
    tree = new JTree(nodes.get(elements.getFirst().id()));
    tree.getAccessibleContext().setAccessibleName("Model containment");
    tree.addTreeSelectionListener(
        event -> {
          var node = (DefaultMutableTreeNode) tree.getLastSelectedPathComponent();
          if (node != null) name.setText(((SampleElement) node.getUserObject()).name());
        });
    var properties = new JPanel(new BorderLayout(6, 6));
    var label = new JLabel("Name");
    label.setLabelFor(name);
    label.setDisplayedMnemonic('N');
    properties.add(label, BorderLayout.NORTH);
    properties.add(name, BorderLayout.CENTER);
    var apply = new JButton("Rename sample");
    apply.setMnemonic('R');
    apply.addActionListener(event -> rename());
    name.addActionListener(event -> rename());
    properties.add(apply, BorderLayout.SOUTH);
    var inspector = new JPanel(new BorderLayout());
    inspector.setBorder(BorderFactory.createTitledBorder("Properties"));
    inspector.add(properties, BorderLayout.NORTH);
    var zoom = new JSlider(25, 200, 100);
    zoom.getAccessibleContext().setAccessibleName("Diagram zoom percent");
    zoom.addChangeListener(event -> canvas.setZoom(zoom.getValue() / 100.0));
    var diagram = new JPanel(new BorderLayout());
    diagram.add(new JScrollPane(canvas), BorderLayout.CENTER);
    diagram.add(zoom, BorderLayout.SOUTH);
    var center = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, diagram, inspector);
    center.setResizeWeight(0.8);
    var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(tree), center);
    split.setDividerLocation(200);
    add(split, BorderLayout.CENTER);
    add(status, BorderLayout.SOUTH);
    tree.setSelectionRow(0);
    for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
  }

  private void rename() {
    var node = (DefaultMutableTreeNode) tree.getLastSelectedPathComponent();
    if (node == null) return;
    var element = (SampleElement) node.getUserObject();
    try {
      session.rename(element.id(), name.getText());
      node.setUserObject(element.renamed(name.getText()));
      ((DefaultTreeModel) tree.getModel()).nodeChanged(node);
      canvas.repaint();
      status.setText("Sample changed — not saved · revision " + session.snapshot().revision());
    } catch (IllegalArgumentException ex) {
      status.setText(ex.getMessage());
    }
  }
}
