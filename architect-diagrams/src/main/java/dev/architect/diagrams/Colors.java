package dev.architect.diagrams;

import dev.architect.model.Style;

/**
 * Notation default colors as {@code #rrggbb}, overridden per view by its explicit {@link Style}.
 * Diagrams are drawn on a light canvas in every desktop theme, so exports and screens match.
 */
public final class Colors {
  public static final String CANVAS = "#ffffff";
  public static final String CLASSIFIER_FILL = "#f8fafc";
  public static final String PACKAGE_FILL = "#fef9ec";
  public static final String MISSING_FILL = "#fee2e2";
  public static final String LINE = "#334155";
  public static final String TEXT = "#0f172a";

  private Colors() {}

  public static String fill(DiagramScene.NodeShape node) {
    if (node.style().fillColor() != null) return node.style().fillColor();
    return switch (node.content().shape()) {
      case PACKAGE -> PACKAGE_FILL;
      case MISSING -> MISSING_FILL;
      default -> CLASSIFIER_FILL;
    };
  }

  public static String line(Style style) {
    return style.lineColor() == null ? LINE : style.lineColor();
  }

  public static String text(Style style) {
    return style.textColor() == null ? TEXT : style.textColor();
  }
}
