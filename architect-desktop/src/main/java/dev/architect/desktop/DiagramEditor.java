package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.diagrams.*;
import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.model.*;
import java.awt.*;
import java.awt.geom.*;
import java.util.*;
import javax.swing.*;

/**
 * One open diagram: a palette of creation tools for the diagram's kind, zoom controls and the
 * scrollable {@link DiagramCanvas}. The palette's tool returns to Select after each creation.
 */
public final class DiagramEditor extends JPanel {
  private final UUID diagramId;
  private final DiagramCanvas canvas;
  private final Map<DiagramTool, JToggleButton> toolButtons = new EnumMap<>(DiagramTool.class);
  private final JLabel zoomLabel = new JLabel("100%");
  private final JScrollPane scroll;

  DiagramEditor(UUID diagramId, DiagramKind kind, DiagramActions actions) {
    super(new BorderLayout());
    this.diagramId = diagramId;
    canvas = new DiagramCanvas(diagramId, actions);
    var palette = new JToolBar("Palette");
    palette.setFloatable(false);
    palette.getAccessibleContext().setAccessibleName("Diagram palette");
    var group = new ButtonGroup();
    for (var tool : DiagramTool.palette(kind)) {
      var button = new JToggleButton(tool == DiagramTool.SELECT ? "Select" : null, icon(tool));
      button.setToolTipText(
          tool == DiagramTool.SELECT
              ? "Select and move (Escape)"
              : kind == DiagramKind.ACTIVITY_DIAGRAM
                      && tool.kind != null
                      && UmlRules.LANE_KINDS.contains(tool.kind)
                  ? "New "
                      + tool.label.toLowerCase(Locale.ROOT)
                      + " as a swimlane: click on the diagram (or drag an existing one from the"
                      + " tree)"
                  : tool.createsNode()
                      ? "New " + tool.label.toLowerCase(Locale.ROOT) + ": click on the diagram"
                      : "New "
                          + tool.label.toLowerCase(Locale.ROOT)
                          + ": drag from source to target");
      button.getAccessibleContext().setAccessibleName(tool.label + " tool");
      button.addActionListener(
          e -> {
            canvas.setTool(tool);
            canvas.requestFocusInWindow();
          });
      group.add(button);
      palette.add(button);
      toolButtons.put(tool, button);
      if (tool == DiagramTool.SELECT || tool == DiagramTool.DATA_TYPE) palette.addSeparator();
    }
    toolButtons.get(DiagramTool.SELECT).setSelected(true);
    palette.addSeparator();
    var zoomOut = new JButton("−");
    zoomOut.setToolTipText("Zoom out (Ctrl+Minus)");
    zoomOut.getAccessibleContext().setAccessibleName("Zoom out");
    zoomOut.addActionListener(e -> zoomBy(1 / 1.25));
    var zoomIn = new JButton("+");
    zoomIn.setToolTipText("Zoom in (Ctrl+Plus)");
    zoomIn.getAccessibleContext().setAccessibleName("Zoom in");
    zoomIn.addActionListener(e -> zoomBy(1.25));
    zoomLabel.getAccessibleContext().setAccessibleName("Zoom level");
    palette.add(zoomOut);
    palette.add(zoomLabel);
    palette.add(zoomIn);
    add(palette, BorderLayout.NORTH);
    scroll = new JScrollPane(canvas);
    scroll.getVerticalScrollBar().setUnitIncrement(16);
    scroll.getHorizontalScrollBar().setUnitIncrement(16);
    add(scroll, BorderLayout.CENTER);
    canvas.addListener(
        new DiagramCanvas.Listener() {
          @Override
          public void toolChanged(DiagramCanvas c) {
            var button = toolButtons.get(c.tool());
            if (button != null) button.setSelected(true);
          }
        });
  }

  public UUID diagramId() {
    return diagramId;
  }

  public DiagramCanvas canvas() {
    return canvas;
  }

  /** The palette button of a tool, or null if the diagram kind does not offer it. */
  JToggleButton toolButton(DiagramTool tool) {
    return toolButtons.get(tool);
  }

  void update(ModelState state) {
    canvas.update(state);
  }

  void zoomBy(double factor) {
    setZoom(canvas.zoom() * factor);
  }

  void setZoom(double zoom) {
    canvas.setZoom(zoom);
    zoomLabel.setText(Math.round(canvas.zoom() * 100) + "%");
  }

  /** Palette icons: the element kind's icon, or a small drawing of the connector notation. */
  private static Icon icon(DiagramTool tool) {
    if (tool == DiagramTool.SELECT) return null;
    if (tool.createsNode()) return Labels.icon(tool.kind);
    return new ConnectorIcon(tool);
  }

  private record ConnectorIcon(DiagramTool tool) implements Icon {
    @Override
    public void paintIcon(Component c, Graphics graphics, int x, int y) {
      var g = (Graphics2D) graphics.create();
      try {
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(c == null ? Color.DARK_GRAY : c.getForeground());
        boolean dashed = tool == DiagramTool.REALIZATION || tool == DiagramTool.DEPENDENCY;
        g.setStroke(
            dashed
                ? new BasicStroke(
                    1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {3, 2}, 0)
                : new BasicStroke(1f));
        var from = new Pt(2, 14);
        var tip = new Pt(14, 2);
        g.draw(new Line2D.Double(from.x(), from.y(), tip.x(), tip.y()));
        g.setStroke(new BasicStroke(1f));
        var decoration =
            switch (tool) {
              case GENERALIZATION, REALIZATION -> Decoration.HOLLOW_TRIANGLE;
              case DEPENDENCY -> Decoration.OPEN_ARROW;
              case AGGREGATION -> Decoration.HOLLOW_DIAMOND;
              case COMPOSITION -> Decoration.FILLED_DIAMOND;
              default -> Decoration.NONE;
            };
        // Diamonds mark the whole, at the source end; arrowheads point at the target.
        boolean diamond =
            decoration == Decoration.HOLLOW_DIAMOND || decoration == Decoration.FILLED_DIAMOND;
        var end = diamond ? from : tip;
        var scaled =
            Routing.decoration(decoration, end, diamond ? tip : from).stream()
                .map(p -> scale(p, end))
                .toList();
        if (!scaled.isEmpty()) {
          var shape = DiagramPainter.polyline(scaled, decoration != Decoration.OPEN_ARROW);
          if (decoration == Decoration.FILLED_DIAMOND) g.fill(shape);
          else if (decoration != Decoration.OPEN_ARROW) {
            var paint = g.getColor();
            g.setColor(c == null ? Color.WHITE : c.getBackground());
            g.fill(shape);
            g.setColor(paint);
          }
          g.draw(shape);
        }
      } finally {
        g.dispose();
      }
    }

    /** Shrinks a decoration around its tip so it fits the 16-pixel icon. */
    private static Pt scale(Pt p, Pt anchor) {
      return new Pt(
          anchor.x() + (p.x() - anchor.x()) * 0.6, anchor.y() + (p.y() - anchor.y()) * 0.6);
    }

    @Override
    public int getIconWidth() {
      return 16;
    }

    @Override
    public int getIconHeight() {
      return 16;
    }
  }
}
