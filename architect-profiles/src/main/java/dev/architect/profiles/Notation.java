package dev.architect.profiles;

import java.math.BigDecimal;
import java.util.*;

/**
 * A presentation of a stereotype on diagrams (PLAN_PROFILE.md §5.1, §8.1): a node shape or a line,
 * with text bound to properties through templates such as {@code "{name}"}. A presentation applies
 * to its stereotype and to the stereotypes specializing it. It is a description for the shared
 * scene; it contains no code, and a symbol is a static asset of the package.
 */
public sealed interface Notation {
  /**
   * The qualified presentation ID, {@code <namespace>:<local>}, for example {@code ns:Service.box}.
   */
  String id();

  StereotypeId stereotype();

  String accessibility();

  String source();

  enum Shape {
    RECTANGLE,
    ROUNDED_RECTANGLE,
    ELLIPSE,
    DIAMOND,
    HEXAGON,
    CYLINDER,
    NOTE;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  enum LineStyle {
    SOLID,
    DASHED,
    DOTTED;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  enum Decoration {
    NONE,
    ARROW,
    OPEN_ARROW,
    TRIANGLE,
    DIAMOND,
    FILLED_DIAMOND,
    CIRCLE;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  enum TextStyle {
    NORMAL,
    BOLD,
    ITALIC;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Colours are {@code #rrggbb}; null means the theme default. */
  record Style(String fill, String stroke, LineStyle border) {}

  record Size(BigDecimal width, BigDecimal height) {}

  /** A line of text: a template over the item's properties. */
  record Text(String template, TextStyle style) {}

  /**
   * A compartment listing the members of a multi-valued property, one line per member rendered by
   * {@code template} (over the member's fields when it is a structure, or {@code {value}}).
   */
  record Compartment(String id, String label, String property, String template) {}

  record Node(
      String id,
      StereotypeId stereotype,
      Shape shape,
      String symbol,
      Size defaultSize,
      Size minimumSize,
      Style style,
      List<Text> text,
      List<Compartment> compartments,
      String accessibility,
      String source)
      implements Notation {
    public Node {
      text = List.copyOf(text);
      compartments = List.copyOf(compartments);
    }
  }

  /**
   * A line between the endpoints of the {@code sourceRole} and {@code targetRole} ends, or, when
   * the connection has one or more than two ends, a hub of shape {@code hub} with one spoke per
   * end.
   */
  record Edge(
      String id,
      StereotypeId stereotype,
      String sourceRole,
      String targetRole,
      LineStyle line,
      Decoration sourceEnd,
      Decoration targetEnd,
      Shape hub,
      String label,
      String stroke,
      String accessibility,
      String source)
      implements Notation {}
}
