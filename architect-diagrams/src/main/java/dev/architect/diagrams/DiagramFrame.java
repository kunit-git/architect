package dev.architect.diagrams;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue.*;
import java.math.BigDecimal;
import java.util.*;

/** The diagram boundary, persisted independently of the element views. */
public final class DiagramFrame {
  public static final String KEY = "architect:frame";
  public static final Rect DEFAULT = new Rect(0, 0, 960, 640);

  private DiagramFrame() {}

  public static Rect bounds(Diagram diagram) {
    if (diagram.extensions().values().get(KEY) instanceof JsonObject value) {
      try {
        var m = value.members();
        return Rect.of(
            new Bounds(
                number(m.get("x")),
                number(m.get("y")),
                number(m.get("width")),
                number(m.get("height"))));
      } catch (IllegalArgumentException | ClassCastException | NullPointerException ignored) {
        // Unknown or damaged extension data must not prevent opening the diagram.
      }
    }
    return DEFAULT;
  }

  private static BigDecimal number(dev.architect.model.json.JsonValue value) {
    return new BigDecimal(((JsonNumber) value).lexeme());
  }

  public static Diagram withBounds(Diagram diagram, Rect bounds) {
    var values = new TreeMap<>(diagram.extensions().values());
    values.put(
        KEY,
        new JsonObject(
            Map.of(
                "x", new JsonNumber(Double.toString(bounds.x())),
                "y", new JsonNumber(Double.toString(bounds.y())),
                "width", new JsonNumber(Double.toString(bounds.width())),
                "height", new JsonNumber(Double.toString(bounds.height())))));
    return new Diagram(
        diagram.id(),
        diagram.ownerId(),
        diagram.kind(),
        diagram.name(),
        diagram.documentation(),
        Extensions.of(values));
  }

  /** Keep every shape, route and label inside the frame, with room for its title. */
  public static Rect enclosing(Rect requested, Rect content) {
    if (content == null) return requested;
    return requested.union(
        new Rect(content.x() - 20, content.y() - 30, content.width() + 40, content.height() + 50));
  }

  static DiagramScene.NodeShape shape(Diagram diagram, Rect bounds) {
    var prefix =
        switch (diagram.kind()) {
          case SEQUENCE_DIAGRAM -> "sd";
          case CLASS_DIAGRAM -> "class";
          case COMPONENT_DIAGRAM -> "cmp";
          case USE_CASE_DIAGRAM -> "uc";
          case PACKAGE_DIAGRAM -> "pkg";
          case DEPLOYMENT_DIAGRAM -> "deployment";
          case ACTIVITY_DIAGRAM -> "act";
          case STATE_MACHINE_DIAGRAM -> "stm";
          case OBJECT_DIAGRAM -> "object";
        };
    return new DiagramScene.NodeShape(
        diagram.id(),
        diagram.ownerId(),
        null,
        bounds,
        Style.DEFAULT,
        new NodeContent(
            NodeContent.Shape.COMBINED_FRAGMENT,
            List.of(),
            prefix + " " + diagram.name(),
            false,
            List.of()),
        null);
  }

  static List<Glyph> glyphs(DiagramScene.NodeShape frame) {
    // Inset the stroke so the complete border survives an export at the exact frame size.
    var r = frame.bounds();
    var b = new Rect(r.x() + .5, r.y() + .5, r.width() - 1, r.height() - 1);
    return List.of(
        new Glyph.Polyline(
            List.of(
                new Pt(b.x(), b.y()),
                new Pt(b.maxX(), b.y()),
                new Pt(b.maxX(), b.maxY()),
                new Pt(b.x(), b.maxY()),
                new Pt(b.x(), b.y()))),
        new Glyph.Polyline(SequenceLayout.tab(b, frame.content().name())));
  }
}
