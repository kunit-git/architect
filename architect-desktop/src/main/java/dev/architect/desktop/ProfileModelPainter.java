package dev.architect.desktop;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.profiles.Notation;
import dev.architect.profiles.VectorSymbol.Segment;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Draws a {@link ProfileScene} with Java2D in diagram coordinates: the same marks, in the same
 * order and with the same clipping of node text, as {@link ProfileSvg}, so the canvas, PNG
 * snapshots and SVG exports agree. The caller sets the zoom and scroll transform.
 */
final class ProfileModelPainter {
  static final Color SELECTION = new Color(0x2563EB);
  static final float BASE_FONT_SIZE = 12f;
  static final double HANDLE = 7;

  private static final Map<Integer, BufferedImage> IMAGES =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, BufferedImage> eldest) {
              return size() > 64;
            }
          });

  private ProfileModelPainter() {}

  /**
   * The diagram as the PNG export writes it: painted as on screen at 100%, without a selection,
   * over the SVG export's area so both exports show the same frame and margins.
   */
  static BufferedImage png(ProfileScene scene, Font base) {
    var e = scene.exportBounds();
    int width = (int) Math.ceil(e.width());
    int height = (int) Math.ceil(e.height());
    var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    var g = image.createGraphics();
    try {
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, width, height);
      g.translate(-e.x(), -e.y());
      paint(g, scene, Set.of(), base);
    } finally {
      g.dispose();
    }
    return image;
  }

  static void paint(Graphics2D g, ProfileScene scene, Set<UUID> selection, Font base) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    var font = base.deriveFont(BASE_FONT_SIZE);
    scene.diagramFrame().ifPresent(frame -> frame.marks().forEach(m -> mark(g, m, font)));
    for (var node : scene.nodes()) {
      var clip = g.getClip();
      for (var m : node.marks()) {
        if (m instanceof Mark.Label l) {
          var saved = g.getClip();
          g.clip(rect(node.bounds()));
          label(g, l, font);
          g.setClip(saved);
        } else mark(g, m, font);
      }
      g.setClip(clip);
      for (var m : node.outside()) mark(g, m, font);
    }
    for (var edge : scene.edges()) for (var m : edge.marks()) mark(g, m, font);
    var stroke = g.getStroke();
    g.setColor(SELECTION);
    for (var node : scene.nodes())
      if (selection.contains(node.id())) {
        g.setStroke(new BasicStroke(2f));
        g.draw(rect(node.bounds().grow(2)));
        g.setStroke(stroke);
        var b = node.bounds();
        g.fill(
            new Rectangle2D.Double(b.maxX() - HANDLE / 2, b.maxY() - HANDLE / 2, HANDLE, HANDLE));
      }
    for (var edge : scene.edges())
      if (selection.contains(edge.id())) {
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        if (edge.hub() != null) {
          g.draw(rect(edge.hubBounds().grow(3)));
          for (var spoke : edge.spokes()) g.draw(polyline(spoke));
        } else g.draw(polyline(edge.path()));
        g.setStroke(stroke);
      }
  }

  private static void mark(Graphics2D g, Mark mark, Font font) {
    switch (mark) {
      case Mark.Outline o -> {
        var path = path(o.path());
        if (o.fill() != null) {
          g.setColor(color(o.fill()));
          g.fill(path);
        }
        if (o.stroke() != null) {
          g.setColor(color(o.stroke()));
          g.setStroke(stroke(o.line(), (float) o.width()));
          g.draw(path);
        }
      }
      case Mark.Polyline p -> {
        g.setColor(color(p.stroke()));
        g.setStroke(stroke(p.line(), 1f));
        g.draw(polyline(p.points()));
      }
      case Mark.Label l -> label(g, l, font);
      case Mark.Image i -> {
        var image = image(i.png());
        if (image != null) {
          var b = i.bounds();
          g.drawImage(
              image,
              (int) Math.round(b.x()),
              (int) Math.round(b.y()),
              (int) Math.round(b.width()),
              (int) Math.round(b.height()),
              null);
        }
      }
    }
  }

  private static void label(Graphics2D g, Mark.Label l, Font font) {
    var f =
        switch (l.style()) {
          case BOLD -> font.deriveFont(Font.BOLD);
          case ITALIC -> font.deriveFont(Font.ITALIC);
          case BOLD_ITALIC -> font.deriveFont(Font.BOLD | Font.ITALIC);
          case NORMAL, UNDERLINE -> font;
        };
    g.setFont(f);
    g.setColor(color(l.color() == null ? Colors.TEXT : l.color()));
    double width = g.getFontMetrics().getStringBounds(l.text(), g).getWidth();
    double x =
        switch (l.anchor()) {
          case START -> l.baseline().x();
          case MIDDLE -> l.baseline().x() - width / 2;
          case END -> l.baseline().x() - width;
        };
    g.drawString(l.text(), (float) x, (float) l.baseline().y());
    if (l.style() == Notation.TextStyle.UNDERLINE) {
      float y = (float) l.baseline().y() + 2;
      g.draw(new java.awt.geom.Line2D.Float((float) x, y, (float) (x + width), y));
    }
  }

  static Path2D path(List<Segment> segments) {
    var path = new Path2D.Double();
    for (var s : segments)
      switch (s) {
        case Segment.MoveTo m -> path.moveTo(m.x(), m.y());
        case Segment.LineTo l -> path.lineTo(l.x(), l.y());
        case Segment.CubicTo c -> path.curveTo(c.x1(), c.y1(), c.x2(), c.y2(), c.x(), c.y());
        case Segment.QuadTo q -> path.quadTo(q.x1(), q.y1(), q.x(), q.y());
        case Segment.Close c -> path.closePath();
      }
    return path;
  }

  private static Path2D polyline(List<dev.architect.diagrams.Pt> points) {
    var path = new Path2D.Double();
    path.moveTo(points.getFirst().x(), points.getFirst().y());
    for (var p : points.subList(1, points.size())) path.lineTo(p.x(), p.y());
    return path;
  }

  private static Rectangle2D rect(Rect r) {
    return new Rectangle2D.Double(r.x(), r.y(), r.width(), r.height());
  }

  private static Stroke stroke(Notation.LineStyle line, float width) {
    var dashes = ProfileSvg.dashes(line);
    return dashes.length == 0
        ? new BasicStroke(width)
        : new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, dashes, 0f);
  }

  static Color color(String hex) {
    return new Color(Integer.parseInt(hex.substring(1), 16));
  }

  private static BufferedImage image(byte[] png) {
    var key = Arrays.hashCode(png);
    var cached = IMAGES.get(key);
    if (cached != null) return cached;
    try {
      var read = ImageIO.read(new ByteArrayInputStream(png));
      if (read != null) IMAGES.put(key, read);
      return read;
    } catch (IOException e) {
      return null;
    }
  }
}
