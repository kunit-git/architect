package dev.architect.diagrams;

import java.util.*;

/**
 * Where a node's texts and compartment separators go inside its bounds. The Java2D renderer and the
 * SVG export both use this layout, so exported diagrams match the screen. Text that does not fit is
 * clipped to the node by the renderer; it never resizes the node.
 *
 * @param shape the outline: for packages, {@code tab} is the folder tab above {@code body}
 * @param texts the texts in drawing order
 * @param separators y coordinates of horizontal compartment separators across the body
 */
public record NodeLayout(Rect body, Rect tab, List<Text> texts, List<Double> separators) {
  public enum Anchor {
    START,
    MIDDLE,
    END
  }

  /** One text line with its baseline position. */
  public record Text(
      String text,
      double x,
      double baseline,
      Anchor anchor,
      boolean bold,
      boolean italic,
      boolean underline) {}

  private static final double BASELINE = 12;

  public NodeLayout {
    texts = List.copyOf(texts);
    separators = List.copyOf(separators);
  }

  /** Height of the header and all compartments of a classifier. */
  static double contentHeight(NodeContent content) {
    double height = headerHeight(content);
    for (var compartment : content.compartments()) height += compartmentHeight(compartment.size());
    return height;
  }

  private static double headerHeight(NodeContent content) {
    return Notation.PADDING
        + content.keywords().size() * Notation.LINE_HEIGHT
        + Notation.NAME_HEIGHT
        + Notation.PADDING;
  }

  private static double compartmentHeight(int lines) {
    return lines == 0 ? 10 : 4 + lines * Notation.LINE_HEIGHT + 4;
  }

  public static NodeLayout of(Rect bounds, NodeContent content) {
    return of(bounds, content, null);
  }

  /**
   * The layout of a node; {@code portSide} is the side of its component that a port is attached to
   * (null if it is not), so that the port's name is written outside the component.
   */
  public static NodeLayout of(Rect bounds, NodeContent content, Ports.Side portSide) {
    var texts = new ArrayList<Text>();
    var separators = new ArrayList<Double>();
    double cx = bounds.x() + bounds.width() / 2;
    switch (content.shape()) {
      case PACKAGE -> {
        double tabHeight = Math.min(16, bounds.height() / 4);
        double tabWidth = Math.min(bounds.width() * 0.4, 70);
        var tab = new Rect(bounds.x(), bounds.y(), tabWidth, tabHeight);
        var body =
            new Rect(
                bounds.x(), bounds.y() + tabHeight, bounds.width(), bounds.height() - tabHeight);
        texts.add(
            new Text(
                content.name(),
                cx,
                body.y() + Math.min(body.height() / 2, 20) + 4,
                Anchor.MIDDLE,
                true,
                false,
                false));
        return new NodeLayout(body, tab, texts, separators);
      }
      case PORT -> {
        boolean left = portSide == Ports.Side.LEFT;
        double baseline = portSide == Ports.Side.TOP ? bounds.y() - 4 : bounds.maxY() + BASELINE;
        texts.add(
            new Text(
                content.name(),
                left ? bounds.x() - 4 : bounds.maxX() + 4,
                baseline,
                left ? Anchor.END : Anchor.START,
                false,
                false,
                false));
        return new NodeLayout(bounds, null, texts, separators);
      }
      case MISSING -> {
        texts.add(
            new Text(
                content.name(),
                cx,
                bounds.y() + Notation.PADDING + BASELINE,
                Anchor.MIDDLE,
                false,
                true,
                false));
        return new NodeLayout(bounds, null, texts, separators);
      }
      case CLASSIFIER -> {}
    }
    double y = bounds.y() + Notation.PADDING;
    for (var keyword : content.keywords()) {
      texts.add(new Text(keyword, cx, y + BASELINE, Anchor.MIDDLE, false, false, false));
      y += Notation.LINE_HEIGHT;
    }
    texts.add(
        new Text(
            content.name(),
            cx,
            y + BASELINE + 1,
            Anchor.MIDDLE,
            true,
            content.italicName(),
            false));
    y += Notation.NAME_HEIGHT + Notation.PADDING;
    for (var compartment : content.compartments()) {
      if (y >= bounds.maxY()) break;
      separators.add(y);
      double line = y + 4;
      for (var member : compartment) {
        texts.add(
            new Text(
                member.text(),
                bounds.x() + Notation.PADDING,
                line + BASELINE,
                Anchor.START,
                false,
                member.italic(),
                member.underline()));
        line += Notation.LINE_HEIGHT;
      }
      y += compartmentHeight(compartment.size());
    }
    return new NodeLayout(bounds, null, texts, separators);
  }

  /** True for shapes drawn as a folder. */
  public boolean isPackage() {
    return tab != null;
  }
}
