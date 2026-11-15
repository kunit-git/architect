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
  static final double SCROLL_BAR = 6;
  private static final Color SCROLL_TRACK = new Color(0, 0, 0, 0x18);
  private static final Color SCROLL_THUMB = new Color(0, 0, 0, 0x60);
  private static final Composite DIMMED =
      AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.25f);

  /** How the focus mode draws the views outside the selection's neighbourhood: gray and faint. */
  private static final Composite FADED = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.3f);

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
    paint(g, scene, selection, Set.of(), base);
  }

  /**
   * Paints the scene with the views in {@code dimmed} faded, as the canvas shows the shapes an
   * armed palette tool cannot use; the diagram frame is never faded.
   */
  static void paint(
      Graphics2D g, ProfileScene scene, Set<UUID> selection, Set<UUID> dimmed, Font base) {
    paint(g, scene, selection, dimmed, Map.of(), base);
  }

  /**
   * Paints the scene with the text of the nodes in {@code scrolled} moved up by their offsets and,
   * on each selected node whose text overflows it, a scroll bar.
   */
  static void paint(
      Graphics2D g,
      ProfileScene scene,
      Set<UUID> selection,
      Set<UUID> dimmed,
      Map<UUID, Double> scrolled,
      Font base) {
    paint(g, scene, selection, dimmed, Set.of(), scrolled, base);
  }

  /**
   * Paints the scene with the views in {@code faded} drawn in gray at low opacity, as the canvas's
   * focus mode shows the views away from the selection; {@code dimmed} takes precedence.
   */
  static void paint(
      Graphics2D g,
      ProfileScene scene,
      Set<UUID> selection,
      Set<UUID> dimmed,
      Set<UUID> faded,
      Map<UUID, Double> scrolled,
      Font base) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    var font = base.deriveFont(BASE_FONT_SIZE);
    var composite = g.getComposite();
    scene.diagramFrame().ifPresent(frame -> frame.marks().forEach(m -> mark(g, m, font, false)));
    for (var node : scene.nodes()) {
      boolean gray = !dimmed.contains(node.id()) && faded.contains(node.id());
      g.setComposite(dimmed.contains(node.id()) ? DIMMED : gray ? FADED : composite);
      var clip = g.getClip();
      double offset = scrolled.getOrDefault(node.id(), 0.0);
      for (var m : node.marks()) {
        if (m instanceof Mark.Label l) {
          var saved = g.getClip();
          g.clip(rect(node.bounds()));
          label(g, offset == 0 ? l : scrolled(l, offset), node.bounds(), font, gray);
          g.setClip(saved);
        } else mark(g, m, font, gray);
      }
      g.setClip(clip);
      for (var m : node.outside()) mark(g, m, font, gray);
    }
    for (var edge : scene.edges()) {
      boolean gray = !dimmed.contains(edge.id()) && faded.contains(edge.id());
      g.setComposite(dimmed.contains(edge.id()) ? DIMMED : gray ? FADED : composite);
      for (var m : edge.marks()) mark(g, m, font, gray);
    }
    g.setComposite(composite);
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
        leader(g, b, scene.outsideLabelBounds(node.id()).orElse(null));
        var track = scrollTrack(node);
        if (track != null) {
          g.setColor(SCROLL_TRACK);
          g.fill(round(track));
          g.setColor(SCROLL_THUMB);
          g.fill(round(scrollThumb(node, scrolled.getOrDefault(node.id(), 0.0))));
          g.setColor(SELECTION);
        }
      }
    for (var label : scene.edgeLabels()) if (selection.contains(label.view())) edgeLeader(g, label);
    for (var edge : scene.edges())
      if (selection.contains(edge.id())) {
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        if (edge.hub() != null) {
          g.draw(rect(edge.hubBounds().grow(3)));
          for (var spoke : edge.spokes()) g.draw(polyline(spoke));
        } else g.draw(polyline(edge.path()));
        g.setStroke(stroke);
        for (var b : edge.bends())
          g.fill(new Rectangle2D.Double(b.x() - HANDLE / 2, b.y() - HANDLE / 2, HANDLE, HANDLE));
      }
  }

  private static void mark(Graphics2D g, Mark mark, Font font, boolean gray) {
    switch (mark) {
      case Mark.Outline o -> {
        var path = path(o.path());
        if (o.fill() != null) {
          g.setColor(color(o.fill(), gray));
          g.fill(path);
        }
        if (o.stroke() != null) {
          g.setColor(color(o.stroke(), gray));
          g.setStroke(stroke(o.line(), (float) o.width()));
          g.draw(path);
        }
      }
      case Mark.Polyline p -> {
        g.setColor(color(p.stroke(), gray));
        g.setStroke(stroke(p.line(), 1f));
        g.draw(polyline(p.points()));
      }
      case Mark.Label l -> label(g, l, null, font, gray);
      case Mark.Image i -> {
        var image = gray ? grayImage(i.png()) : image(i.png());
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

  /**
   * The track of the scroll bar a selected node shows along its right side, clear of its resize
   * handle, or null when its text fits.
   */
  static Rect scrollTrack(ProfileScene.NodeShape node) {
    if (node.overflow() <= 0) return null;
    var b = node.bounds();
    double top = b.y() + Math.min(12, Math.min(b.width(), b.height()) / 4) + 2;
    double bottom = b.maxY() - HANDLE;
    if (bottom - top < 2 * SCROLL_BAR) return null;
    return new Rect(b.maxX() - SCROLL_BAR - 2, top, SCROLL_BAR, bottom - top);
  }

  /** The thumb in {@code node}'s scroll track with its text scrolled by {@code offset}. */
  static Rect scrollThumb(ProfileScene.NodeShape node, double offset) {
    var track = scrollTrack(node);
    double visible = node.bounds().height();
    double height = Math.max(SCROLL_BAR, track.height() * visible / (visible + node.overflow()));
    double y = track.y() + (track.height() - height) * Math.clamp(offset / node.overflow(), 0, 1);
    return new Rect(track.x(), y, track.width(), height);
  }

  /**
   * A dashed line from the middle of a selected node's outside text to the nearest point of the
   * node, so text moved away from it can be told apart from its neighbours'; none when the text
   * touches the node.
   */
  private static void leader(Graphics2D g, Rect node, Rect text) {
    if (text == null || text.intersects(node.grow(2))) return;
    var from = text.center();
    double x = Math.clamp(from.x(), node.x(), node.maxX());
    double y = Math.clamp(from.y(), node.y(), node.maxY());
    var stroke = g.getStroke();
    g.setStroke(
        new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, LEADER_DASH, 0f));
    g.draw(new Line2D.Double(from.x(), from.y(), x, y));
    g.setStroke(stroke);
  }

  private static final float[] LEADER_DASH = {3f, 3f};

  /**
   * A dashed line from the middle of a selected line's label moved by hand to the middle of where
   * it is drawn by default, its place on the line; none while it still overlaps that place.
   */
  private static void edgeLeader(Graphics2D g, ProfileScene.ViewLabel label) {
    var offset = label.offset();
    if (offset.x() == 0 && offset.y() == 0) return;
    var at = ProfileScene.extent(label.mark());
    var home = at.translate(-offset.x(), -offset.y());
    if (at.intersects(home)) return;
    var stroke = g.getStroke();
    g.setStroke(
        new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, LEADER_DASH, 0f));
    g.draw(
        new Line2D.Double(at.center().x(), at.center().y(), home.center().x(), home.center().y()));
    g.setStroke(stroke);
  }

  private static Shape round(Rect r) {
    return new RoundRectangle2D.Double(r.x(), r.y(), r.width(), r.height(), SCROLL_BAR, SCROLL_BAR);
  }

  private static Mark.Label scrolled(Mark.Label l, double offset) {
    return new Mark.Label(
        l.text(),
        new dev.architect.diagrams.Pt(l.baseline().x(), l.baseline().y() - offset),
        l.anchor(),
        l.style(),
        l.color());
  }

  /** Draws {@code l}, fitted to {@code bounds} when it is a node's clipped text. */
  private static void label(Graphics2D g, Mark.Label l, Rect bounds, Font font, boolean gray) {
    var f =
        switch (l.style()) {
          case BOLD -> font.deriveFont(Font.BOLD);
          case ITALIC -> font.deriveFont(Font.ITALIC);
          case BOLD_ITALIC -> font.deriveFont(Font.BOLD | Font.ITALIC);
          case NORMAL, UNDERLINE -> font;
        };
    g.setFont(f);
    g.setColor(color(l.color() == null ? Colors.TEXT : l.color(), gray));
    double width = g.getFontMetrics().getStringBounds(l.text(), g).getWidth();
    if (bounds != null) l = l.fitted(bounds, width, ProfileScene.PADDING);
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

  /** {@code hex}, or its gray of the same luminance when {@code gray}. */
  static Color color(String hex, boolean gray) {
    var c = color(hex);
    if (!gray) return c;
    int y = (int) Math.round(0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue());
    return new Color(y, y, y);
  }

  private static final Map<Integer, BufferedImage> GRAY_IMAGES =
      Collections.synchronizedMap(
          new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, BufferedImage> eldest) {
              return size() > 64;
            }
          });

  /** The image decoded from {@code png} in shades of gray, keeping its transparency. */
  private static BufferedImage grayImage(byte[] png) {
    var key = Arrays.hashCode(png);
    var cached = GRAY_IMAGES.get(key);
    if (cached != null) return cached;
    var source = image(png);
    if (source == null) return null;
    var out = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
    for (int y = 0; y < out.getHeight(); y++)
      for (int x = 0; x < out.getWidth(); x++) {
        int argb = source.getRGB(x, y);
        int r = (argb >> 16) & 0xFF, gr = (argb >> 8) & 0xFF, b = argb & 0xFF;
        int v = (int) Math.round(0.299 * r + 0.587 * gr + 0.114 * b);
        out.setRGB(x, y, (argb & 0xFF000000) | (v << 16) | (v << 8) | v);
      }
    GRAY_IMAGES.put(key, out);
    return out;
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
