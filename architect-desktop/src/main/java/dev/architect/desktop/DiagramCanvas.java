package dev.architect.desktop;

import dev.architect.commands.PrototypeSession;
import java.awt.*;
import javax.swing.*;

/** Small Java2D rendering spike; geometry is disposable and is not persisted. */
public final class DiagramCanvas extends JPanel {
  private final PrototypeSession session;
  private double zoom = 1.0;

  public DiagramCanvas(PrototypeSession session) {
    this.session = session;
    setBackground(Color.WHITE);
    getAccessibleContext().setAccessibleName("Sample class diagram");
    getAccessibleContext()
        .setAccessibleDescription(
            "Two sample classes; use the containment tree to inspect and rename elements.");
  }

  public void setZoom(double value) {
    if (!Double.isFinite(value) || value < 0.25 || value > 2.0)
      throw new IllegalArgumentException("Zoom must be between 25% and 200%");
    zoom = value;
    revalidate();
    repaint();
  }

  public double zoom() {
    return zoom;
  }

  @Override
  public Dimension getPreferredSize() {
    return new Dimension((int) (700 * zoom), (int) (450 * zoom));
  }

  @Override
  protected void paintComponent(Graphics graphics) {
    super.paintComponent(graphics);
    var g = (Graphics2D) graphics.create();
    try {
      g.scale(zoom, zoom);
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setColor(new Color(226, 232, 240));
      for (int x = 0; x < 700; x += 20) for (int y = 0; y < 450; y += 20) g.fillOval(x, y, 2, 2);
      var elements = session.snapshot().elements();
      drawClass(g, 70, 100, elements.get(1).name(), "+ number: String");
      drawClass(g, 380, 100, elements.get(2).name(), "+ quantity: Integer");
      g.setColor(new Color(51, 65, 85));
      g.drawLine(270, 155, 380, 155);
      g.drawString("1", 280, 145);
      g.drawString("*", 360, 145);
    } finally {
      g.dispose();
    }
  }

  private void drawClass(Graphics2D g, int x, int y, String name, String member) {
    g.setColor(new Color(248, 250, 252));
    g.fillRect(x, y, 200, 110);
    g.setColor(new Color(51, 65, 85));
    g.drawRect(x, y, 200, 110);
    g.drawLine(x, y + 38, x + 200, y + 38);
    var clip = g.getClip();
    g.clipRect(x + 8, y + 2, 184, 105);
    g.setFont(getFont().deriveFont(Font.BOLD, 14f));
    g.drawString(name, x + 12, y + 25);
    g.setFont(getFont().deriveFont(12f));
    g.drawString(member, x + 12, y + 63);
    g.setClip(clip);
  }
}
