package dev.architect.diagrams.profile;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.profiles.Notation;
import dev.architect.profiles.VectorSymbol.Segment;
import java.util.*;

/**
 * The shared vector vocabulary of profile-driven diagrams (docs/profile-definition.md): every node
 * outline, compartment line, symbol, line, decoration, hub and text of a {@link ProfileScene} is a
 * mark in diagram coordinates. The Java2D painter and {@link ProfileSvg} draw the same marks in the
 * same order, so the screen and every export agree. Colours are {@code #rrggbb}; a null fill or
 * stroke is not painted.
 */
public sealed interface Mark {
  /** A closed or open outline: a shape, a symbol figure, a decoration or a hub. */
  record Outline(
      List<Segment> path, String fill, String stroke, Notation.LineStyle line, double width)
      implements Mark {
    public Outline {
      path = List.copyOf(path);
      line = line == null ? Notation.LineStyle.SOLID : line;
    }
  }

  /** An open polyline: an edge, a spoke or a compartment separator. */
  record Polyline(List<Pt> points, String stroke, Notation.LineStyle line) implements Mark {
    public Polyline {
      points = List.copyOf(points);
      if (points.size() < 2) throw new IllegalArgumentException("A polyline needs two points");
      line = line == null ? Notation.LineStyle.SOLID : line;
    }
  }

  enum Anchor {
    START,
    MIDDLE,
    END;

    public String svg() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** One line of text at a baseline. */
  record Label(String text, Pt baseline, Anchor anchor, Notation.TextStyle style, String color)
      implements Mark {
    public Label {
      Objects.requireNonNull(text);
      style = style == null ? Notation.TextStyle.NORMAL : style;
    }

    /**
     * This label, {@code width} wide, as drawn clipped to {@code bounds}: centred text that would
     * start left of the padding starts at it instead, so a name too long for its node shows its
     * beginning rather than its middle.
     */
    public Label fitted(Rect bounds, double width, double padding) {
      if (anchor != Anchor.MIDDLE || baseline.x() - width / 2 >= bounds.x() + padding) return this;
      return new Label(
          text, new Pt(bounds.x() + padding, baseline.y()), Anchor.START, style, color);
    }
  }

  /** A packaged PNG symbol drawn into {@code bounds}. */
  record Image(Rect bounds, byte[] png) implements Mark {
    public Image {
      png = png.clone();
    }

    @Override
    public byte[] png() {
      return png.clone();
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Image i && bounds.equals(i.bounds) && Arrays.equals(png, i.png);
    }

    @Override
    public int hashCode() {
      return 31 * bounds.hashCode() + Arrays.hashCode(png);
    }
  }
}
