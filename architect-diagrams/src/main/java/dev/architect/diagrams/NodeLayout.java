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

  /** Height of a use case's keywords, name and compartments, without the ellipse's margins. */
  static double useCaseHeight(NodeContent content) {
    double height = content.keywords().size() * Notation.LINE_HEIGHT + Notation.NAME_HEIGHT;
    for (var compartment : content.compartments()) height += compartmentHeight(compartment.size());
    return height;
  }

  /**
   * The horizontal extent of a compartment separator at {@code y}: the full width of a rectangle,
   * or the chord of a use case's ellipse; {x1, x2}.
   */
  public static double[] separatorSpan(Rect bounds, NodeContent.Shape shape, double y) {
    if (shape == NodeContent.Shape.NODE)
      return new double[] {bounds.x(), bounds.maxX() - nodeDepth(bounds)};
    if (shape != NodeContent.Shape.USE_CASE) return new double[] {bounds.x(), bounds.maxX()};
    double a = bounds.width() / 2, b = bounds.height() / 2;
    double cx = bounds.x() + a, dy = (y - (bounds.y() + b)) / b;
    double half = dy * dy >= 1 ? 0 : a * Math.sqrt(1 - dy * dy);
    return new double[] {cx - half, cx + half};
  }

  /** The corner radius of a rounded shape (an action, a state, an activity); 0 for others. */
  public static double cornerRadius(Rect bounds, NodeContent.Shape shape) {
    double radius =
        switch (shape) {
          case ACTION, STATE -> 10;
          case ACTIVITY -> 14;
          default -> 0;
        };
    return Math.min(radius, Math.min(bounds.width(), bounds.height()) / 2);
  }

  /** The depth of a node's three-dimensional box: its top and right faces are this wide. */
  public static double nodeDepth(Rect bounds) {
    return Math.min(Notation.NODE_DEPTH, Math.min(bounds.width(), bounds.height()) / 6);
  }

  /** The front face of a node's box: its bounds without the top and right faces. */
  public static Rect nodeFront(Rect bounds) {
    double d = nodeDepth(bounds);
    return new Rect(bounds.x(), bounds.y() + d, bounds.width() - d, bounds.height() - d);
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
        double baseline = body.y() + Math.min(body.height() / 2, 20) + 4;
        for (var keyword : content.keywords()) {
          texts.add(new Text(keyword, cx, baseline, Anchor.MIDDLE, false, false, false));
          baseline += Notation.LINE_HEIGHT;
        }
        texts.add(new Text(content.name(), cx, baseline, Anchor.MIDDLE, true, false, false));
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
      case ACTOR -> {
        // Keywords sit between the stick figure and the name.
        double baseline = bounds.maxY() - 4 - content.keywords().size() * Notation.LINE_HEIGHT;
        for (var keyword : content.keywords()) {
          texts.add(new Text(keyword, cx, baseline, Anchor.MIDDLE, false, false, false));
          baseline += Notation.LINE_HEIGHT;
        }
        texts.add(
            new Text(
                content.name(),
                cx,
                bounds.maxY() - 4,
                Anchor.MIDDLE,
                false,
                content.italicName(),
                false));
        return new NodeLayout(bounds, null, texts, separators);
      }
      case USE_CASE -> {
        // The name and the extension points are centred as one block inside the ellipse.
        double y = bounds.y() + (bounds.height() - useCaseHeight(content)) / 2;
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
                false,
                content.italicName(),
                false));
        y += Notation.NAME_HEIGHT;
        for (var compartment : content.compartments()) {
          separators.add(y);
          double line = y + 4;
          for (var member : compartment) {
            texts.add(
                new Text(
                    member.text(),
                    cx,
                    line + BASELINE,
                    Anchor.MIDDLE,
                    false,
                    member.italic(),
                    member.underline()));
            line += Notation.LINE_HEIGHT;
          }
          y += compartmentHeight(compartment.size());
        }
        return new NodeLayout(bounds, null, texts, separators);
      }
      case NODE -> {
        // The front face is laid out like a classifier; the top and side faces are glyphs.
        var front = classifier(nodeFront(bounds), content);
        return new NodeLayout(front.body(), null, front.texts(), front.separators());
      }
      case ACTIVITY, STATE_MACHINE -> {
        double baseline = bounds.y() + Notation.PADDING + BASELINE;
        for (var keyword : content.keywords()) {
          texts.add(
              new Text(keyword, bounds.x() + 10, baseline, Anchor.START, false, false, false));
          baseline += Notation.LINE_HEIGHT;
        }
        texts.add(
            new Text(
                content.name(),
                bounds.x() + 10,
                baseline + 1,
                Anchor.START,
                true,
                content.italicName(),
                false));
        return new NodeLayout(bounds, null, texts, separators);
      }
      case PARTITION -> {
        var header = classifier(bounds, content);
        separators.addAll(header.separators());
        separators.add(Math.min(bounds.maxY(), bounds.y() + headerHeight(content)));
        return new NodeLayout(bounds, null, header.texts(), separators);
      }
      case LIFELINE -> {
        // The head holds the keywords and the name, centred; the line below is a glyph.
        var head =
            new Rect(
                bounds.x(),
                bounds.y(),
                bounds.width(),
                Math.min(bounds.height(), SequenceLayout.HEAD));
        double y =
            head.y()
                + (head.height()
                        - content.keywords().size() * Notation.LINE_HEIGHT
                        - Notation.NAME_HEIGHT)
                    / 2;
        for (var keyword : content.keywords()) {
          texts.add(new Text(keyword, cx, y + BASELINE, Anchor.MIDDLE, false, false, false));
          y += Notation.LINE_HEIGHT;
        }
        texts.add(
            new Text(content.name(), cx, y + BASELINE + 1, Anchor.MIDDLE, false, false, false));
        return new NodeLayout(head, null, texts, separators);
      }
      case INTERACTION, COMBINED_FRAGMENT -> {
        // The label sits in the pentagon tab, which with the outline is drawn by glyphs.
        texts.add(
            new Text(
                frameLabel(content),
                bounds.x() + 8,
                bounds.y() + 14,
                Anchor.START,
                content.shape() == NodeContent.Shape.COMBINED_FRAGMENT,
                false,
                false));
        return new NodeLayout(bounds, null, texts, separators);
      }
      case REGION -> {
        double baseline = bounds.y() + Notation.PADDING + BASELINE;
        var lines = new ArrayList<>(content.keywords());
        if (!content.name().isEmpty()) lines.add(content.name());
        for (var line : lines) {
          texts.add(new Text(line, bounds.x() + 8, baseline, Anchor.START, false, false, false));
          baseline += Notation.LINE_HEIGHT;
        }
        return new NodeLayout(bounds, null, texts, separators);
      }
      case ACTION, STATE -> {
        // With compartments the name heads the state, like a classifier's but not bold.
        boolean state = content.shape() == NodeContent.Shape.STATE;
        if (state && !content.compartments().isEmpty()) return classifier(bounds, content, false);
        // Keywords and the name are centred as one block, like a use case's; an action's
        // compartment lines (a called operation) follow the name without separators.
        var below = content.compartments().stream().flatMap(List::stream).toList();
        double height =
            content.keywords().size() * Notation.LINE_HEIGHT
                + Notation.NAME_HEIGHT
                + below.size() * Notation.LINE_HEIGHT;
        double y = bounds.y() + (bounds.height() - height) / 2;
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
                false,
                content.italicName(),
                false));
        y += Notation.NAME_HEIGHT;
        for (var line : below) {
          texts.add(new Text(line.text(), cx, y + BASELINE, Anchor.MIDDLE, false, false, false));
          y += Notation.LINE_HEIGHT;
        }
        return new NodeLayout(bounds, null, texts, separators);
      }
      case INITIAL,
          ACTIVITY_FINAL,
          FLOW_FINAL,
          DIAMOND,
          BAR,
          JUNCTION,
          SHALLOW_HISTORY,
          DEEP_HISTORY,
          TERMINATE -> {
        // Control nodes and pseudostates are glyphs; keywords and the name (if any) are written
        // below them.
        double baseline = bounds.maxY() + BASELINE + 2;
        for (var keyword : content.keywords()) {
          texts.add(new Text(keyword, cx, baseline, Anchor.MIDDLE, false, false, false));
          baseline += Notation.LINE_HEIGHT;
        }
        if (!content.name().isEmpty())
          texts.add(
              new Text(
                  content.name(), cx, baseline, Anchor.MIDDLE, false, content.italicName(), false));
        return new NodeLayout(bounds, null, texts, separators);
      }
      case OBJECT -> {
        return classifier(bounds, content, false, true);
      }
      case CLASSIFIER -> {}
    }
    return classifier(bounds, content);
  }

  /**
   * The text of a frame's pentagon tab: {@code sd} and the interaction's name, or a combined
   * fragment's operator; applied stereotypes follow in guillemets.
   */
  static String frameLabel(NodeContent content) {
    var label =
        content.shape() == NodeContent.Shape.INTERACTION ? "sd " + content.name() : content.name();
    return content.keywords().isEmpty()
        ? label
        : String.join(" ", content.keywords()) + " " + label;
  }

  private static NodeLayout classifier(Rect bounds, NodeContent content) {
    return classifier(bounds, content, true);
  }

  private static NodeLayout classifier(Rect bounds, NodeContent content, boolean boldName) {
    return classifier(bounds, content, boldName, false);
  }

  private static NodeLayout classifier(
      Rect bounds, NodeContent content, boolean boldName, boolean underlineName) {
    var texts = new ArrayList<Text>();
    var separators = new ArrayList<Double>();
    double cx = bounds.x() + bounds.width() / 2;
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
            boldName,
            content.italicName(),
            underlineName));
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
