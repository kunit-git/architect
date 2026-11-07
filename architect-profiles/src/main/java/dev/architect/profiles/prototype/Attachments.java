package dev.architect.profiles.prototype;

import dev.architect.model.Bounds;
import java.math.BigDecimal;
import java.util.*;

/**
 * Attached notation: node views placed on another node's boundary (ports, pins, boundary events)
 * and lines that end on other lines (an association class's dashed line, a hub's spokes). Placement
 * is relative to the host, so moving the host moves what is attached without rewriting it, and the
 * attachment graph is checked for missing hosts and cycles (docs/profile-definition.md).
 *
 * <p>Attachment is presentation only: attaching a view never re-owns its element.
 */
public final class Attachments {
  public enum Side {
    TOP,
    RIGHT,
    BOTTOM,
    LEFT
  }

  public sealed interface View {
    UUID id();
  }

  /** A free node view with stored bounds. */
  public record Box(UUID id, Bounds bounds) implements View {}

  /**
   * A node view centred on a side of its host, at {@code offset} (0 to 1) along that side, with a
   * fixed size.
   */
  public record Attached(
      UUID id, UUID hostId, Side side, BigDecimal offset, BigDecimal width, BigDecimal height)
      implements View {}

  /** A line between two views, each a node view or another line. */
  public record Line(UUID id, UUID sourceId, UUID targetId) implements View {}

  public sealed interface Shape {
    double[] anchor();
  }

  public record Rect(double x, double y, double width, double height) implements Shape {
    @Override
    public double[] anchor() {
      return new double[] {x + width / 2, y + height / 2};
    }
  }

  public record Segment(double x1, double y1, double x2, double y2) implements Shape {
    /** A line attaches to another line at its midpoint. */
    @Override
    public double[] anchor() {
      return new double[] {(x1 + x2) / 2, (y1 + y2) / 2};
    }
  }

  public record Layout(Map<UUID, Shape> shapes, List<Problem> problems) {
    public Layout {
      shapes = Collections.unmodifiableMap(new LinkedHashMap<>(shapes));
      problems = problems.stream().sorted().toList();
    }
  }

  private Attachments() {}

  public static Layout resolve(Collection<? extends View> views) {
    var byId = new LinkedHashMap<UUID, View>();
    for (var v : views) byId.put(v.id(), v);
    var shapes = new LinkedHashMap<UUID, Shape>();
    var problems = new ArrayList<Problem>();
    var visiting = new HashSet<UUID>();
    for (var id : byId.keySet()) resolve(id, byId, shapes, visiting, problems);
    return new Layout(shapes, problems);
  }

  private static Shape resolve(
      UUID id,
      Map<UUID, View> views,
      Map<UUID, Shape> shapes,
      Set<UUID> visiting,
      List<Problem> problems) {
    if (shapes.containsKey(id)) return shapes.get(id);
    var view = views.get(id);
    if (view == null) return null;
    if (!visiting.add(id)) {
      problems.add(new Problem("ATTACHMENT_CYCLE", id.toString(), "attached to itself"));
      return null;
    }
    Shape shape =
        switch (view) {
          case Box b ->
              new Rect(
                  b.bounds().x().doubleValue(),
                  b.bounds().y().doubleValue(),
                  b.bounds().width().doubleValue(),
                  b.bounds().height().doubleValue());
          case Attached a -> attached(a, views, shapes, visiting, problems);
          case Line l -> line(l, views, shapes, visiting, problems);
        };
    visiting.remove(id);
    if (shape != null) shapes.put(id, shape);
    return shape;
  }

  private static Shape attached(
      Attached a,
      Map<UUID, View> views,
      Map<UUID, Shape> shapes,
      Set<UUID> visiting,
      List<Problem> problems) {
    if (!views.containsKey(a.hostId())) {
      problems.add(new Problem("ATTACHMENT_HOST_MISSING", a.id().toString(), "no host view"));
      return null;
    }
    if (views.get(a.hostId()) instanceof Line) {
      problems.add(new Problem("ATTACHMENT_HOST_NOT_A_NODE", a.id().toString(), "host is a line"));
      return null;
    }
    var host = (Rect) resolve(a.hostId(), views, shapes, visiting, problems);
    if (host == null) return null;
    double f = a.offset().doubleValue(), w = a.width().doubleValue(), h = a.height().doubleValue();
    double cx =
        switch (a.side()) {
          case LEFT -> host.x();
          case RIGHT -> host.x() + host.width();
          case TOP, BOTTOM -> host.x() + f * host.width();
        };
    double cy =
        switch (a.side()) {
          case TOP -> host.y();
          case BOTTOM -> host.y() + host.height();
          case LEFT, RIGHT -> host.y() + f * host.height();
        };
    return new Rect(cx - w / 2, cy - h / 2, w, h);
  }

  private static Shape line(
      Line l,
      Map<UUID, View> views,
      Map<UUID, Shape> shapes,
      Set<UUID> visiting,
      List<Problem> problems) {
    if (l.sourceId().equals(l.id()) || l.targetId().equals(l.id())) {
      problems.add(new Problem("ATTACHMENT_CYCLE", l.id().toString(), "line ends on itself"));
      return null;
    }
    for (var end : List.of(l.sourceId(), l.targetId()))
      if (!views.containsKey(end)) {
        problems.add(new Problem("LINE_END_MISSING", l.id().toString(), "no view " + end));
        return null;
      }
    var source = resolve(l.sourceId(), views, shapes, visiting, problems);
    var target = resolve(l.targetId(), views, shapes, visiting, problems);
    if (source == null || target == null) return null;
    var s = source.anchor();
    var t = target.anchor();
    return new Segment(s[0], s[1], t[0], t[1]);
  }
}
