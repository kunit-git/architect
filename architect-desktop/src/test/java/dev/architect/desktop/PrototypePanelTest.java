package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.PrototypeSession;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import org.junit.jupiter.api.Test;

class PrototypePanelTest {
  static <T extends Component> T find(Container root, Class<T> type) {
    for (var child : root.getComponents()) {
      if (type.isInstance(child)) return type.cast(child);
      if (child instanceof Container nested) {
        var match = find(nested, type);
        if (match != null) return match;
      }
    }
    return null;
  }

  @Test
  void treeAndPropertiesRenameTheSharedSession() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          var session = new PrototypeSession();
          var panel = new PrototypePanel(session);
          var tree = find(panel, JTree.class);
          var field = find(panel, JTextField.class);
          tree.setSelectionRow(1);
          field.setText("Updated Order");
          field.postActionEvent();
          assertEquals("Updated Order", session.snapshot().elements().get(1).name());
          assertEquals("Updated Order", tree.getLastSelectedPathComponent().toString());
          field.setText(" ");
          field.postActionEvent();
          assertEquals(1, session.snapshot().revision());
          assertEquals("Model containment", tree.getAccessibleContext().getAccessibleName());
        });
  }

  @Test
  void zoomIsBoundedAndCanvasPaints() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          var canvas = new DiagramCanvas(new PrototypeSession());
          canvas.setZoom(2);
          assertEquals(1400, canvas.getPreferredSize().width);
          assertThrows(IllegalArgumentException.class, () -> canvas.setZoom(Double.NaN));
          assertThrows(IllegalArgumentException.class, () -> canvas.setZoom(0.24));
          assertThrows(IllegalArgumentException.class, () -> canvas.setZoom(2.01));
          canvas.setZoom(.25);
          assertEquals(.25, canvas.zoom());
          canvas.setZoom(1);
          canvas.setSize(700, 450);
          var image = new BufferedImage(700, 450, BufferedImage.TYPE_INT_RGB);
          var g = image.createGraphics();
          try {
            canvas.paint(g);
          } finally {
            g.dispose();
          }
          assertNotEquals(image.getRGB(10, 10), image.getRGB(70, 100));
        });
  }
}
