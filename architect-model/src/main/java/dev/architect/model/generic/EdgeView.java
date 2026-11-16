package dev.architect.model.generic;

import dev.architect.model.Extensions;
import dev.architect.model.Point;
import dev.architect.model.Style;
import java.util.*;

/**
 * An edge view of a connection on one diagram (ADR 0011 §4, §8). Each end names the view it is
 * attached to (a node view, or another edge view for relationships between relationships) and the
 * connection role and member it projects, so a projected end keeps its identity. A view with a
 * {@code hub} position draws the connection as a hub with one spoke per end; otherwise it is a line
 * from the first end to the second through {@code points}. {@code labels} keeps the labels moved by
 * hand (UB-S13): by label key, the offset from where the label is drawn by default, so a moved
 * label follows its line. The keys are {@link #LABEL} for the line's label and {@code end0}, {@code
 * end1}, … for the label at each end, by position in {@code ends}.
 */
public record EdgeView(
    UUID id,
    UUID diagramId,
    UUID itemId,
    String presentation,
    List<End> ends,
    List<Point> points,
    Point hub,
    Style style,
    Extensions extensions,
    SortedMap<String, Point> labels) {
  /** The key of a line's or hub's own label in {@link #labels}. */
  public static final String LABEL = "label";

  /** The key of the label at end {@code index} in {@link #labels}. */
  public static String endLabel(int index) {
    return "end" + index;
  }

  /** True if {@code key} names a label of an edge view with {@code ends} ends. */
  public static boolean labelKey(String key, int ends) {
    if (LABEL.equals(key)) return true;
    if (key == null || !key.matches("end(0|[1-9][0-9]{0,3})")) return false;
    return Integer.parseInt(key.substring(3)) < ends;
  }

  /** One projected end: the attached view, the role, and the identified end member if any. */
  public record End(UUID viewId, String role, UUID memberId) {
    public End {
      Objects.requireNonNull(viewId);
      Objects.requireNonNull(role);
    }

    public End withView(UUID newView) {
      return new End(newView, role, memberId);
    }
  }

  public EdgeView {
    Objects.requireNonNull(id);
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(itemId);
    Objects.requireNonNull(presentation);
    ends = List.copyOf(ends);
    points = List.copyOf(points);
    style = style == null ? Style.DEFAULT : style;
    extensions = extensions == null ? Extensions.NONE : extensions;
    if (ends.isEmpty()) throw new IllegalArgumentException("An edge view has at least one end");
    if (hub == null && ends.size() != 2)
      throw new IllegalArgumentException("A line has two ends; a hub has one spoke per end");
    if (hub != null && !points.isEmpty())
      throw new IllegalArgumentException("A hub has no bend points");
    for (var e : ends)
      if (e.viewId().equals(id)) throw new IllegalArgumentException("An edge cannot end on itself");
    labels = Collections.unmodifiableSortedMap(new TreeMap<>(labels == null ? Map.of() : labels));
    for (var key : labels.keySet())
      if (!labelKey(key, ends.size()))
        throw new IllegalArgumentException(
            "No label " + key + " on an edge with " + ends.size() + " ends");
  }

  public EdgeView(
      UUID id,
      UUID diagramId,
      UUID itemId,
      String presentation,
      List<End> ends,
      List<Point> points,
      Point hub,
      Style style,
      Extensions extensions) {
    this(id, diagramId, itemId, presentation, ends, points, hub, style, extensions, null);
  }

  public EdgeView withEnds(List<End> newEnds) {
    // Labels of ends that no longer exist go with them.
    var kept = new TreeMap<String, Point>();
    labels.forEach(
        (k, v) -> {
          if (labelKey(k, newEnds.size())) kept.put(k, v);
        });
    return new EdgeView(
        id, diagramId, itemId, presentation, newEnds, points, hub, style, extensions, kept);
  }

  public EdgeView withPoints(List<Point> newPoints) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, newPoints, hub, style, extensions, labels);
  }

  public EdgeView withHub(Point newHub) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, points, newHub, style, extensions, labels);
  }

  public EdgeView withPresentation(String newPresentation) {
    return new EdgeView(
        id, diagramId, itemId, newPresentation, ends, points, hub, style, extensions, labels);
  }

  public EdgeView withStyle(Style newStyle) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, points, hub, newStyle, extensions, labels);
  }

  public EdgeView withLabels(SortedMap<String, Point> newLabels) {
    return new EdgeView(
        id, diagramId, itemId, presentation, ends, points, hub, style, extensions, newLabels);
  }

  /**
   * This view with the label {@code key} moved by {@code offset} from its default position, or back
   * to it when {@code offset} is null.
   */
  public EdgeView withLabel(String key, Point offset) {
    var next = new TreeMap<>(labels);
    if (offset == null) next.remove(key);
    else next.put(key, offset);
    return withLabels(next);
  }

  /** The views this edge is attached to, in end order. */
  public List<UUID> endViews() {
    return ends.stream().map(End::viewId).toList();
  }
}
