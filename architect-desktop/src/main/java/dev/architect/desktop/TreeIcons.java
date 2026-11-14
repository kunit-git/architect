package dev.architect.desktop;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.Notation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.Icon;

/**
 * The model and diagram tree's type icons. The shape says what a row is: an element is a filled
 * tile with a one or two letter mark, a connection a line, a diagram a small UML frame with its
 * kind in the name tab, a table a grid with a shaded header row and a matrix a grid with a shaded
 * header row and column. An element tile takes the fill its type has on diagrams (the first
 * presentation's fill, else the package's default fill), with the mark and border in a dark shade
 * of the same hue, so a row is recognised before its label is read. All icons share one size so
 * labels line up.
 */
final class TreeIcons {
  static final int WIDTH = 22;
  static final int HEIGHT = 16;

  private static final Color NEUTRAL_FILL = new Color(0xeef2f6);
  private static final Color SLATE = new Color(0x3a4654);
  private static final Color FRAME_TAB = new Color(0xe2e8f0);

  /** Icons per environment, by stereotype or diagram type; an environment is immutable. */
  private static final Map<ProfileEnvironment, Map<Object, Icon>> CACHE = new WeakHashMap<>();

  private TreeIcons() {}

  /** The icon of {@code item}'s type, or null when the type is unknown. */
  static Icon forItem(Snapshot s, Item item) {
    return forStereotype(s.environment(), item.stereotype());
  }

  /** The icon of {@code diagram}'s type, or null when the type is unknown. */
  static Icon forDiagram(Snapshot s, Diagram diagram) {
    return forDiagramType(s.environment(), diagram.type());
  }

  static Icon forStereotype(ProfileEnvironment env, StereotypeId id) {
    return cache(env).computeIfAbsent(id, k -> stereotypeIcon(env, id));
  }

  static Icon forDiagramType(ProfileEnvironment env, DiagramTypeId id) {
    return cache(env).computeIfAbsent(id, k -> diagramIcon(env, id));
  }

  private static Map<Object, Icon> cache(ProfileEnvironment env) {
    synchronized (CACHE) {
      return CACHE.computeIfAbsent(env, e -> new ConcurrentHashMap<>());
    }
  }

  private static Icon stereotypeIcon(ProfileEnvironment env, StereotypeId id) {
    var type = env.stereotype(id).orElse(null);
    if (type == null) return null;
    if (env.isConnection(id)) return new ConnectionIcon(dashed(env, id));
    var mark = type.treeIcon();
    if (mark == null || mark.isBlank()) return null;
    var fill = fill(env, id);
    return new ElementIcon(mark, fill, ink(fill));
  }

  private static Icon diagramIcon(ProfileEnvironment env, DiagramTypeId id) {
    var type = env.diagramType(id).orElse(null);
    if (type == null) return null;
    if (type.isMatrix()) return new MatrixIcon();
    if (type.isTable()) {
      var rows = type.table() == null ? null : type.table().rowTypes();
      var tint = rows == null || rows.isEmpty() ? NEUTRAL_FILL : fill(env, rows.iterator().next());
      return new TableIcon(tint, ink(tint));
    }
    return new DiagramIcon(tab(type));
  }

  /** The frame tab text: the type's mark, else its frame kind, else the start of its label. */
  static String tab(DiagramType type) {
    if (type.treeIcon() != null && !type.treeIcon().isBlank()) return type.treeIcon();
    var kind = type.frameOf().map(DiagramType.Frame::kind).orElse("");
    var text = kind.isBlank() ? type.label() : kind;
    text = text.strip().toLowerCase(Locale.ROOT);
    return text.length() > 3 ? text.substring(0, 3) : text;
  }

  /**
   * The fill items of {@code id} have on diagrams: the first presentation's own fill, else its
   * package's default fill, else a neutral one. A white or missing fill falls through, so a frame
   * or an unfilled shape does not make a white tile.
   */
  static Color fill(ProfileEnvironment env, StereotypeId id) {
    for (var n : env.presentations(id)) {
      if (!(n instanceof Notation.Node node)) continue;
      var own = color(node.style() == null ? null : node.style().fill());
      if (own != null && !own.equals(Color.WHITE)) return own;
      var fallback = env.defaultFill(node).map(TreeIcons::color).orElse(null);
      if (fallback != null) return fallback;
    }
    return NEUTRAL_FILL;
  }

  private static boolean dashed(ProfileEnvironment env, StereotypeId id) {
    for (var n : env.presentations(id))
      if (n instanceof Notation.Edge edge)
        return edge.line() == Notation.LineStyle.DASHED || edge.line() == Notation.LineStyle.DOTTED;
    return false;
  }

  /** A dark shade of {@code fill}'s hue, readable on it; white on a dark fill. */
  static Color ink(Color fill) {
    var hsb = Color.RGBtoHSB(fill.getRed(), fill.getGreen(), fill.getBlue(), null);
    if (hsb[2] < 0.45f) return Color.WHITE;
    if (hsb[1] < 0.08f) return SLATE;
    return Color.getHSBColor(hsb[0], 0.7f, 0.42f);
  }

  private static Color color(String hex) {
    if (hex == null || !hex.matches("#[0-9a-fA-F]{6}")) return null;
    return new Color(Integer.parseInt(hex.substring(1), 16));
  }

  private static Graphics2D smooth(Graphics graphics) {
    var g = (Graphics2D) graphics.create();
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    return g;
  }

  /** Base of the icons: fixed size, painted antialiased into a disposable context. */
  private abstract static class Base implements Icon {
    @Override
    public final int getIconWidth() {
      return WIDTH;
    }

    @Override
    public final int getIconHeight() {
      return HEIGHT;
    }

    @Override
    public final void paintIcon(Component c, Graphics graphics, int x, int y) {
      var g = smooth(graphics);
      try {
        g.translate(x, y);
        paint(c, g);
      } finally {
        g.dispose();
      }
    }

    abstract void paint(Component c, Graphics2D g);
  }

  /** An element: a tile in its diagram fill with a one or two letter mark. */
  static final class ElementIcon extends Base {
    final String mark;
    final Color fill;
    final Color ink;

    ElementIcon(String mark, Color fill, Color ink) {
      this.mark = mark;
      this.fill = fill;
      this.ink = ink;
    }

    @Override
    void paint(Component c, Graphics2D g) {
      int letters = mark.codePointCount(0, mark.length());
      // A two-letter tile is wider, so its letters keep clear of the border.
      int w = letters <= 1 ? 14 : 17, h = 14, x = 4 - (w - 14) / 2, y = 1;
      g.setColor(fill);
      g.fillRoundRect(x, y, w, h, 5, 5);
      g.setColor(ink);
      g.setStroke(new BasicStroke(1f));
      g.drawRoundRect(x, y, w - 1, h - 1, 5, 5);
      float points = letters <= 1 ? 11f : letters == 2 ? 8.5f : 7f;
      g.setFont(c.getFont().deriveFont(Font.BOLD, points));
      var fm = g.getFontMetrics();
      var bounds = fm.getStringBounds(mark, g);
      float tx = x + (w - (float) bounds.getWidth()) / 2f;
      float ty = y + (h - fm.getAscent() - fm.getDescent()) / 2f + fm.getAscent() - 0.5f;
      g.drawString(mark, tx, ty);
    }
  }

  /** A connection: a diagonal line, dashed when the connection is dashed on diagrams. */
  static final class ConnectionIcon extends Base {
    final boolean dashed;

    ConnectionIcon(boolean dashed) {
      this.dashed = dashed;
    }

    @Override
    void paint(Component c, Graphics2D g) {
      g.setColor(c.getForeground());
      g.setStroke(
          dashed
              ? new BasicStroke(
                  1.4f,
                  BasicStroke.CAP_BUTT,
                  BasicStroke.JOIN_MITER,
                  10f,
                  new float[] {2.5f, 2f},
                  0f)
              : new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
      g.drawLine(6, 13, 18, 3);
      g.fillOval(4, 11, 4, 4);
      g.fillOval(16, 1, 4, 4);
    }
  }

  /** A diagram: a UML frame with {@code tab} in its pentagon name tab. */
  static final class DiagramIcon extends Base {
    final String tab;

    DiagramIcon(String tab) {
      this.tab = tab;
    }

    @Override
    void paint(Component c, Graphics2D g) {
      int x = 1, y = 1, w = WIDTH - 2, h = 14;
      g.setColor(Color.WHITE);
      g.fillRect(x, y, w, h);
      g.setFont(c.getFont().deriveFont(Font.BOLD, 6.5f));
      var fm = g.getFontMetrics();
      float text = (float) fm.getStringBounds(tab, g).getWidth();
      float tabW = Math.min(w - 3, text + 6.5f);
      float tabH = 7.5f;
      var pentagon = new Path2D.Float();
      pentagon.moveTo(x, y);
      pentagon.lineTo(x + tabW, y);
      pentagon.lineTo(x + tabW, y + tabH - 3);
      pentagon.lineTo(x + tabW - 3, y + tabH);
      pentagon.lineTo(x, y + tabH);
      pentagon.closePath();
      g.setColor(FRAME_TAB);
      g.fill(pentagon);
      g.setColor(SLATE);
      g.setStroke(new BasicStroke(1f));
      g.draw(pentagon);
      g.drawRect(x, y, w - 1, h - 1);
      g.drawString(tab, x + 2f, y + tabH - 1.6f);
    }
  }

  /** A table: a grid whose header row is shaded in its row type's fill. */
  static final class TableIcon extends Base {
    final Color tint;
    final Color ink;

    TableIcon(Color tint, Color ink) {
      this.tint = tint;
      this.ink = ink;
    }

    @Override
    void paint(Component c, Graphics2D g) {
      Grid.paint(g, tint, ink, false);
    }
  }

  /** A matrix: a grid with a shaded header row and column and one marked cell. */
  static final class MatrixIcon extends Base {
    @Override
    void paint(Component c, Graphics2D g) {
      Grid.paint(g, FRAME_TAB, SLATE, true);
    }
  }

  private static final class Grid {
    static void paint(Graphics2D g, Color tint, Color ink, boolean matrix) {
      int x = 4, y = 1, w = 15, h = 14, cell = 5;
      g.setColor(Color.WHITE);
      g.fillRect(x, y, w, h);
      g.setColor(tint);
      g.fillRect(x, y, w, 4);
      if (matrix) g.fillRect(x, y, cell, h);
      g.setColor(ink);
      g.setStroke(new BasicStroke(1f));
      g.drawRect(x, y, w - 1, h - 1);
      g.drawLine(x, y + 4, x + w - 1, y + 4);
      g.drawLine(x, y + 9, x + w - 1, y + 9);
      g.drawLine(x + cell, y, x + cell, y + h - 1);
      g.drawLine(x + 2 * cell, y, x + 2 * cell, y + h - 1);
      if (matrix) g.fillRect(x + 2 * cell + 1, y + 5, 3, 3);
    }
  }
}
