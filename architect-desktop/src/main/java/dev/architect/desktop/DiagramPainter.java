package dev.architect.desktop;

import dev.architect.diagrams.*;
import dev.architect.diagrams.EdgeNotation.Decoration;
import java.awt.*;
import java.awt.font.TextAttribute;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;

/**
 * Draws a {@link DiagramScene} with Java2D in diagram coordinates; the caller sets the zoom and
 * scroll transform. The canvas and the PNG export share this painter, and it follows the same
 * {@link NodeLayout} as the SVG export.
 */
final class DiagramPainter {
  static final Color SELECTION = new Color(0x2563EB);
  static final float BASE_FONT_SIZE = 12f;

  private DiagramPainter() {}

  static Color color(String hex) {
    return new Color(Integer.parseInt(hex.substring(1), 16));
  }

  /**
   * Paints all nodes, then all edges, then selection marks. Items outside the clip (the visible
   * area, in diagram coordinates) are skipped.
   */
  static void paint(Graphics2D g, DiagramScene scene, Set<UUID> selection, Font base) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    var fonts = new Fonts(base.deriveFont(BASE_FONT_SIZE));
    var clip = g.getClip() == null ? null : g.getClip().getBounds2D();
    scene
        .frame()
        .ifPresent(
            frame -> {
              node(g, frame, scene.layout(frame), fonts);
              glyphs(
                  g,
                  scene.glyphs(frame.id()),
                  color(Colors.CANVAS),
                  color(Colors.line(frame.style())),
                  color(Colors.text(frame.style())),
                  fonts);
              if (selection.contains(frame.id())) nodeSelection(g, frame);
            });
    for (var node : scene.nodes())
      if (visible(clip, node.bounds().grow(LABEL_REACH))) {
        node(g, node, scene.layout(node), fonts);
        glyphs(
            g,
            scene.glyphs(node.id()),
            color(Colors.fill(node)),
            color(Colors.line(node.style())),
            color(Colors.text(node.style())),
            fonts);
      }
    for (var edge : scene.edges())
      if (visible(clip, extent(edge.path()))) {
        edge(g, edge, fonts);
        glyphs(
            g,
            scene.glyphs(edge.id()),
            color(Colors.CANVAS),
            color(Colors.line(edge.style())),
            color(Colors.text(edge.style())),
            fonts);
      }
    for (var node : scene.nodes()) if (selection.contains(node.id())) nodeSelection(g, node);
    for (var edge : scene.edges()) if (selection.contains(edge.id())) edgeSelection(g, edge);
  }

  /** How far labels may reach beyond a node or route (port names, end labels). */
  private static final double LABEL_REACH = 150;

  private static boolean visible(Rectangle2D clip, Rect r) {
    return clip == null || clip.intersects(r.x(), r.y(), r.width(), r.height());
  }

  private static Rect extent(List<Pt> path) {
    double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
    double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
    for (var p : path) {
      minX = Math.min(minX, p.x());
      minY = Math.min(minY, p.y());
      maxX = Math.max(maxX, p.x());
      maxY = Math.max(maxY, p.y());
    }
    return new Rect(minX, minY, maxX - minX, maxY - minY).grow(LABEL_REACH);
  }

  /** The base font and its bold, italic and underlined variants, derived once per paint. */
  private static final class Fonts {
    final Font base;
    private final Map<Integer, Font> derived = new HashMap<>();

    Fonts(Font base) {
      this.base = base;
    }

    Font of(boolean bold, boolean italic, boolean underline) {
      int key = (bold ? 1 : 0) | (italic ? 2 : 0) | (underline ? 4 : 0);
      if (key == 0) return base;
      return derived.computeIfAbsent(
          key,
          k -> {
            var attributes = new HashMap<TextAttribute, Object>();
            if (bold) attributes.put(TextAttribute.WEIGHT, TextAttribute.WEIGHT_BOLD);
            if (italic) attributes.put(TextAttribute.POSTURE, TextAttribute.POSTURE_OBLIQUE);
            if (underline) attributes.put(TextAttribute.UNDERLINE, TextAttribute.UNDERLINE_ON);
            return base.deriveFont(attributes);
          });
    }
  }

  private static void node(
      Graphics2D g, DiagramScene.NodeShape node, NodeLayout layout, Fonts fonts) {
    var fill = color(Colors.fill(node));
    var line = color(Colors.line(node.style()));
    var text = color(Colors.text(node.style()));
    var shape = node.content().shape();
    var stroke = shape.isDashed() ? dashed() : new BasicStroke(1f);
    if (layout.isPackage()) box(g, layout.tab(), fill, line, stroke);
    if (shape == NodeContent.Shape.USE_CASE) ellipse(g, layout.body(), fill, line);
    else if (shape.isRounded())
      roundBox(g, layout.body(), NodeLayout.cornerRadius(layout.body(), shape), fill, line);
    else if (shape.hasOutline()) box(g, layout.body(), fill, line, stroke);
    var b = node.bounds();
    g.setColor(line);
    g.setStroke(new BasicStroke(1f));
    for (var y : layout.separators()) {
      var span = NodeLayout.separatorSpan(b, shape, y);
      g.draw(new Line2D.Double(span[0], y, span[1], y));
    }
    var clip = g.getClip();
    // Port and actor names are written outside their shapes.
    boolean port = shape.labelledOutside();
    if (!port) g.clip(new Rectangle2D.Double(b.x(), b.y(), b.width(), b.height()));
    g.setColor(text);
    for (var t : layout.texts()) text(g, t, fonts);
    g.setClip(clip);
  }

  /** Draws derived symbols: polylines and outlined circles, boxes and polygons; texts. */
  private static void glyphs(
      Graphics2D g, List<Glyph> glyphs, Color fill, Color line, Color text, Fonts fonts) {
    g.setStroke(new BasicStroke(1f));
    for (var glyph : glyphs)
      switch (glyph) {
        case Glyph.Polyline p -> {
          g.setColor(line);
          g.draw(polyline(p.points(), false));
        }
        case Glyph.Dashed d -> {
          g.setColor(line);
          g.setStroke(dashed());
          g.draw(polyline(d.points(), false));
          g.setStroke(new BasicStroke(1f));
        }
        case Glyph.Circle c -> {
          var circle =
              new Ellipse2D.Double(
                  c.center().x() - c.radius(),
                  c.center().y() - c.radius(),
                  2 * c.radius(),
                  2 * c.radius());
          g.setColor(color(Colors.CANVAS));
          g.fill(circle);
          g.setColor(line);
          g.draw(circle);
        }
        case Glyph.Box b -> box(g, b.bounds(), fill, line, new BasicStroke(1f));
        case Glyph.Disc d -> {
          g.setColor(line);
          g.fill(
              new Ellipse2D.Double(
                  d.center().x() - d.radius(),
                  d.center().y() - d.radius(),
                  2 * d.radius(),
                  2 * d.radius()));
        }
        case Glyph.Bar b -> {
          g.setColor(line);
          g.fill(
              new Rectangle2D.Double(
                  b.bounds().x(), b.bounds().y(), b.bounds().width(), b.bounds().height()));
        }
        case Glyph.Polygon p -> {
          var polygon = polyline(p.points(), true);
          g.setColor(fill);
          g.fill(polygon);
          g.setColor(line);
          g.draw(polygon);
        }
        case Glyph.Text t -> {
          g.setColor(text);
          text(
              g,
              new NodeLayout.Text(
                  t.text(), t.baseline().x(), t.baseline().y(), t.anchor(), false, false, false),
              fonts);
        }
      }
  }

  private static void roundBox(Graphics2D g, Rect r, double radius, Color fill, Color line) {
    var shape =
        new RoundRectangle2D.Double(r.x(), r.y(), r.width(), r.height(), 2 * radius, 2 * radius);
    g.setColor(fill);
    g.fill(shape);
    g.setColor(line);
    g.setStroke(new BasicStroke(1f));
    g.draw(shape);
  }

  private static void ellipse(Graphics2D g, Rect r, Color fill, Color line) {
    var shape = new Ellipse2D.Double(r.x(), r.y(), r.width(), r.height());
    g.setColor(fill);
    g.fill(shape);
    g.setColor(line);
    g.setStroke(new BasicStroke(1f));
    g.draw(shape);
  }

  private static void box(Graphics2D g, Rect r, Color fill, Color line, Stroke stroke) {
    var shape = new Rectangle2D.Double(r.x(), r.y(), r.width(), r.height());
    g.setColor(fill);
    g.fill(shape);
    g.setColor(line);
    g.setStroke(stroke);
    g.draw(shape);
  }

  private static void text(Graphics2D g, NodeLayout.Text t, Fonts fonts) {
    g.setFont(fonts.of(t.bold(), t.italic(), t.underline()));
    double x = t.x();
    double width = g.getFontMetrics().getStringBounds(t.text(), g).getWidth();
    if (t.anchor() == NodeLayout.Anchor.MIDDLE) x -= width / 2;
    if (t.anchor() == NodeLayout.Anchor.END) x -= width;
    g.drawString(t.text(), (float) x, (float) t.baseline());
  }

  private static Stroke dashed() {
    return new BasicStroke(
        1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {6, 4}, 0);
  }

  private static void edge(Graphics2D g, DiagramScene.EdgeShape edge, Fonts fonts) {
    var path = edge.path();
    var notation = edge.notation();
    var line = color(Colors.line(edge.style()));
    g.setColor(line);
    g.setStroke(notation.dashed() ? dashed() : new BasicStroke(1f));
    g.draw(polyline(path, false));
    g.setStroke(new BasicStroke(1f));
    decoration(g, notation.source(), path.get(0), path.get(1), line);
    decoration(g, notation.target(), path.getLast(), path.get(path.size() - 2), line);
    g.setColor(color(Colors.text(edge.style())));
    g.setFont(fonts.base);
    if (!notation.label().isEmpty())
      lines(g, List.of(notation.label()), Routing.labelPoint(path, notation));
    endLabels(g, notation.sourceLabels(), path.get(0), path.get(1));
    endLabels(g, notation.targetLabels(), path.getLast(), path.get(path.size() - 2));
  }

  private static void endLabels(Graphics2D g, List<String> labels, Pt end, Pt next) {
    var metrics = g.getFontMetrics();
    for (var label : Routing.endLabels(labels, end, next)) {
      double width = metrics.getStringBounds(label.text(), g).getWidth();
      g.drawString(
          label.text(), (float) (label.baseline().x() - width / 2), (float) label.baseline().y());
    }
  }

  private static void lines(Graphics2D g, List<String> lines, Pt at) {
    double y = at.y() - (lines.size() - 1) * Notation.LINE_HEIGHT;
    var metrics = g.getFontMetrics();
    for (var text : lines) {
      double width = metrics.getStringBounds(text, g).getWidth();
      g.drawString(text, (float) (at.x() - width / 2), (float) y);
      y += Notation.LINE_HEIGHT;
    }
  }

  private static void decoration(Graphics2D g, Decoration decoration, Pt tip, Pt from, Color line) {
    var outline = Routing.decoration(decoration, tip, from);
    if (outline.isEmpty()) return;
    if (decoration == Decoration.OPEN_ARROW) {
      g.setColor(line);
      g.draw(polyline(outline, false));
      return;
    }
    var shape = polyline(outline, true);
    g.setColor(
        decoration == Decoration.FILLED_DIAMOND || decoration == Decoration.FILLED_ARROW
            ? line
            : Color.WHITE);
    g.fill(shape);
    g.setColor(line);
    g.draw(shape);
  }

  static Path2D polyline(List<Pt> points, boolean closed) {
    var path = new Path2D.Double();
    path.moveTo(points.getFirst().x(), points.getFirst().y());
    for (int i = 1; i < points.size(); i++) path.lineTo(points.get(i).x(), points.get(i).y());
    if (closed) path.closePath();
    return path;
  }

  /** Handle squares around a selected node: its corners are resize handles. */
  static List<Rect> handles(Rect r) {
    double s = HANDLE;
    return List.of(
        new Rect(r.x() - s / 2, r.y() - s / 2, s, s),
        new Rect(r.maxX() - s / 2, r.y() - s / 2, s, s),
        new Rect(r.x() - s / 2, r.maxY() - s / 2, s, s),
        new Rect(r.maxX() - s / 2, r.maxY() - s / 2, s, s));
  }

  static final double HANDLE = 7;

  private static void nodeSelection(Graphics2D g, DiagramScene.NodeShape node) {
    var b = node.bounds();
    g.setColor(SELECTION);
    g.setStroke(new BasicStroke(2f));
    g.draw(new Rectangle2D.Double(b.x() - 2, b.y() - 2, b.width() + 4, b.height() + 4));
    for (var h : handles(b)) {
      var square = new Rectangle2D.Double(h.x(), h.y(), h.width(), h.height());
      g.setColor(Color.WHITE);
      g.fill(square);
      g.setColor(SELECTION);
      g.setStroke(new BasicStroke(1f));
      g.draw(square);
    }
  }

  private static void edgeSelection(Graphics2D g, DiagramScene.EdgeShape edge) {
    g.setColor(new Color(37, 99, 235, 96));
    g.setStroke(new BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    g.draw(polyline(edge.path(), false));
    g.setStroke(new BasicStroke(1f));
    for (var p : edge.bends()) {
      var square = new Rectangle2D.Double(p.x() - HANDLE / 2, p.y() - HANDLE / 2, HANDLE, HANDLE);
      g.setColor(Color.WHITE);
      g.fill(square);
      g.setColor(SELECTION);
      g.draw(square);
    }
  }

  /**
   * Renders exactly the diagram frame at {@code scale} pixels per diagram unit, on the canvas
   * color. Derived output, like the SVG export.
   */
  static BufferedImage image(DiagramScene scene, double scale, Font base) {
    var area = scene.exportBounds();
    int width = Math.max(1, (int) Math.ceil(area.width() * scale));
    int height = Math.max(1, (int) Math.ceil(area.height() * scale));
    var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    var g = image.createGraphics();
    try {
      g.setColor(color(Colors.CANVAS));
      g.fillRect(0, 0, width, height);
      g.scale(scale, scale);
      g.translate(-area.x(), -area.y());
      paint(g, scene, Set.of(), base);
    } finally {
      g.dispose();
    }
    return image;
  }
}
