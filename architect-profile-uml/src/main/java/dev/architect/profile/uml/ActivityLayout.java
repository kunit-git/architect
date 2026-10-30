package dev.architect.profile.uml;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.SceneLayout;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.Appearance;
import dev.architect.profiles.Labels;
import dev.architect.profiles.Notation;
import java.util.*;

/**
 * Capability {@code org.architect.uml.activity/1}: the swimlanes of UML activity diagrams, on the
 * shared scene contract so that drawing, hit testing and export agree. Contract: a lane is a node
 * view of one of the UML profile's {@code .lane} presentations (a partition, or a class, component,
 * actor or object a partition represents). Everything else is drawn where it is stored.
 *
 * <ul>
 *   <li>Lanes with the same parent view are one swimlane group. A group whose stored centres are
 *       spread wider than they are tall is a row of vertical lanes, ordered by their centres from
 *       left to right; otherwise a column of horizontal lanes, ordered from top to bottom.
 *   <li>The first lane stays where it is stored; each next lane abuts the one before, aligned with
 *       the first. Lanes keep their stored width (vertical) or height (horizontal) and share the
 *       largest stored extent across the group, so a group is one rectangle.
 *   <li>A moved lane takes everything nested in it along, nested groups included, which are
 *       arranged in turn.
 *   <li>Each lane's header, its text lines, is separated from its body by a line across the lane.
 * </ul>
 *
 * Lanes stay movable: dragging one past another reorders the group, and resizing one changes its
 * own width (or height) and, when it grows past the others, the group's extent.
 */
final class ActivityLayout implements SceneLayout {
  private static final String LANE = ".lane";

  @Override
  public Map<UUID, Rect> arrange(Input input) {
    var out = new LinkedHashMap<>(input.stored());
    var children = new HashMap<UUID, List<NodeView>>();
    var ids = new HashSet<UUID>();
    for (var v : input.nodes()) ids.add(v.id());
    for (var v : input.nodes())
      if (v.parentId() != null && ids.contains(v.parentId()))
        children.computeIfAbsent(v.parentId(), k -> new ArrayList<>()).add(v);
    var groups = new LinkedHashMap<UUID, List<NodeView>>();
    var roots = new ArrayList<NodeView>();
    for (var v : input.nodes()) {
      if (!lane(v)) continue;
      if (v.parentId() != null && ids.contains(v.parentId()))
        groups.computeIfAbsent(v.parentId(), k -> new ArrayList<>()).add(v);
      else roots.add(v);
    }
    arrangeGroup(roots, out, children);
    // Parents come before their children in paint order, so a group is arranged after whatever
    // moved its parent.
    for (var v : input.nodes()) {
      var group = groups.get(v.id());
      if (group != null) arrangeGroup(group, out, children);
    }
    return out;
  }

  @Override
  public Map<UUID, List<Mark>> decorations(Input input, Map<UUID, Rect> arranged) {
    var snapshot = input.snapshot();
    var env = snapshot.environment();
    var ids = new HashSet<UUID>();
    for (var v : input.nodes()) ids.add(v.id());
    // Lanes side by side (one parent, one top) share the deepest header, so the lines align.
    var headers = new HashMap<UUID, Double>();
    var deepest = new HashMap<String, Double>();
    for (var v : input.nodes()) {
      if (!lane(v)) continue;
      var r = arranged.get(v.id());
      var item = snapshot.item(v.itemId()).orElse(null);
      if (r == null
          || item == null
          || !(env.notation(v.presentation()).orElse(null) instanceof Notation.Node notation))
        continue;
      var effective = (Notation.Node) Appearance.effective(env, snapshot, notation, item);
      var lines = Labels.render(env, snapshot, effective, item).lines();
      int shown = 0;
      for (int i = 0; i < lines.size(); i++)
        if (!lines.get(i).isEmpty() && !effective.text().get(i).outside()) shown++;
      double header = ProfileScene.PADDING * 2 + Math.max(1, shown) * ProfileScene.LINE;
      headers.put(v.id(), header);
      deepest.merge(row(v, r, ids), header, Math::max);
    }
    var out = new HashMap<UUID, List<Mark>>();
    for (var v : input.nodes()) {
      if (!headers.containsKey(v.id())) continue;
      var r = arranged.get(v.id());
      double y = r.y() + deepest.get(row(v, r, ids));
      if (y >= r.maxY()) continue;
      var stroke = v.style().lineColor() != null ? v.style().lineColor() : Colors.LINE;
      out.put(
          v.id(),
          List.of(new Mark.Polyline(List.of(new Pt(r.x(), y), new Pt(r.maxX(), y)), stroke, null)));
    }
    return out;
  }

  /** The lanes whose headers align: those with the same parent view and the same top. */
  private static String row(NodeView v, Rect r, Set<UUID> ids) {
    var parent = v.parentId() != null && ids.contains(v.parentId()) ? v.parentId() : null;
    return parent + "@" + Math.round(r.y() * 100);
  }

  /** True for a view drawn as a swimlane. */
  static boolean lane(NodeView v) {
    return v.presentation().startsWith(UmlProfile.ID + ":") && v.presentation().endsWith(LANE);
  }

  private static void arrangeGroup(
      List<NodeView> lanes, Map<UUID, Rect> out, Map<UUID, List<NodeView>> children) {
    if (lanes.size() < 2) return;
    double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
    double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
    for (var v : lanes) {
      var c = out.get(v.id()).center();
      minX = Math.min(minX, c.x());
      maxX = Math.max(maxX, c.x());
      minY = Math.min(minY, c.y());
      maxY = Math.max(maxY, c.y());
    }
    boolean vertical = maxX - minX >= maxY - minY;
    var ordered = new ArrayList<>(lanes);
    ordered.sort(
        Comparator.comparingDouble(
                (NodeView v) ->
                    vertical ? out.get(v.id()).center().x() : out.get(v.id()).center().y())
            .thenComparing(NodeView::id));
    double extent = 0;
    for (var v : ordered)
      extent = Math.max(extent, vertical ? out.get(v.id()).height() : out.get(v.id()).width());
    var first = out.get(ordered.getFirst().id());
    double at = vertical ? first.x() : first.y();
    for (var v : ordered) {
      var r = out.get(v.id());
      var next =
          vertical
              ? new Rect(at, first.y(), r.width(), extent)
              : new Rect(first.x(), at, extent, r.height());
      at += vertical ? r.width() : r.height();
      shift(v.id(), next.x() - r.x(), next.y() - r.y(), out, children);
      out.put(v.id(), next);
    }
  }

  /** Moves everything nested in {@code view}, at any depth, by ({@code dx}, {@code dy}). */
  static void shift(
      UUID view, double dx, double dy, Map<UUID, Rect> out, Map<UUID, List<NodeView>> children) {
    if (dx == 0 && dy == 0) return;
    var queue = new ArrayDeque<>(children.getOrDefault(view, List.of()));
    while (!queue.isEmpty()) {
      var c = queue.poll();
      var r = out.get(c.id());
      if (r != null) out.put(c.id(), r.translate(dx, dy));
      queue.addAll(children.getOrDefault(c.id(), List.of()));
    }
  }
}
