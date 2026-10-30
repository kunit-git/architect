package dev.architect.profile.uml;

import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.SceneLayout;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.Appearance;
import dev.architect.profiles.Labels;
import dev.architect.profiles.Notation;
import java.util.*;

/**
 * Capability {@code org.architect.uml.regions/1}: the regions of UML state machine diagrams, on the
 * shared scene contract so that drawing, hit testing and export agree. Contract: a region view
 * nested in the view of its state or state machine fills that view's body, the area below its name
 * and compartments; everything else is drawn where it is stored.
 *
 * <ul>
 *   <li>The region views nested in one view share its body. Regions whose stored centres are spread
 *       wider than they are tall lie side by side, ordered from left to right; otherwise they are
 *       stacked from top to bottom, the usual drawing of orthogonal regions.
 *   <li>Each region spans the body across and takes a share of it along, in proportion to its
 *       stored width (side by side) or height (stacked), so resizing a region moves the dashed line
 *       between it and the next.
 *   <li>A moved region takes everything nested in it along, nested states and their regions
 *       included, which are arranged in turn.
 * </ul>
 *
 * Regions stay movable: dragging one past another reorders them. A state or state machine with a
 * single region draws no outline for it (a variant of the region's presentation), so only the
 * dashed lines between orthogonal regions show.
 */
final class RegionLayout implements SceneLayout {
  /** Space between a view's compartments and its first region. */
  private static final double GAP = 4;

  @Override
  public Map<UUID, Rect> arrange(Input input) {
    var out = new LinkedHashMap<>(input.stored());
    var snapshot = input.snapshot();
    var env = snapshot.environment();
    var views = new HashMap<UUID, NodeView>();
    for (var v : input.nodes()) views.put(v.id(), v);
    var children = new HashMap<UUID, List<NodeView>>();
    var regions = new LinkedHashMap<UUID, List<NodeView>>();
    for (var v : input.nodes()) {
      if (v.parentId() == null || !views.containsKey(v.parentId())) continue;
      children.computeIfAbsent(v.parentId(), k -> new ArrayList<>()).add(v);
      var item = snapshot.item(v.itemId()).orElse(null);
      var parent = snapshot.item(views.get(v.parentId()).itemId()).orElse(null);
      if (item != null
          && parent != null
          && env.isA(item.stereotype(), Uml.id("Region"))
          && parent.id().equals(item.ownerId()))
        regions.computeIfAbsent(v.parentId(), k -> new ArrayList<>()).add(v);
    }
    // Parents come before their children in paint order, so a body is filled after whatever moved
    // its view.
    for (var v : input.nodes()) {
      var group = regions.get(v.id());
      if (group == null) continue;
      var parent = out.get(v.id());
      double header = header(input, v, parent);
      if (parent.height() - header < 10) continue;
      var body =
          new Rect(parent.x(), parent.y() + header, parent.width(), parent.height() - header);
      tile(group, body, out, children);
    }
    return out;
  }

  /** How far a view's body starts below its top: its text lines and compartments. */
  private static double header(Input input, NodeView view, Rect r) {
    var snapshot = input.snapshot();
    var env = snapshot.environment();
    var item = snapshot.item(view.itemId()).orElse(null);
    if (item == null
        || !(env.notation(view.presentation()).orElse(null) instanceof Notation.Node notation))
      return 0;
    var effective = (Notation.Node) Appearance.effective(env, snapshot, notation, item);
    var rendered = Labels.render(env, snapshot, effective, item);
    double h = ProfileScene.PADDING;
    for (int i = 0; i < rendered.lines().size(); i++)
      if (!rendered.lines().get(i).isEmpty() && !effective.text().get(i).outside())
        h += ProfileScene.LINE;
    for (var section : rendered.sections()) {
      h += 4;
      if (section.label() != null && !section.label().isEmpty()) h += ProfileScene.LINE;
      h += section.lines().size() * ProfileScene.LINE;
    }
    return Math.min(r.height(), h + GAP);
  }

  private static void tile(
      List<NodeView> group, Rect body, Map<UUID, Rect> out, Map<UUID, List<NodeView>> children) {
    double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
    double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
    for (var v : group) {
      var c = out.get(v.id()).center();
      minX = Math.min(minX, c.x());
      maxX = Math.max(maxX, c.x());
      minY = Math.min(minY, c.y());
      maxY = Math.max(maxY, c.y());
    }
    boolean sideBySide = maxX - minX > maxY - minY;
    var ordered = new ArrayList<>(group);
    ordered.sort(
        Comparator.comparingDouble(
                (NodeView v) ->
                    sideBySide ? out.get(v.id()).center().x() : out.get(v.id()).center().y())
            .thenComparing(NodeView::id));
    double total = 0;
    for (var v : ordered) total += sideBySide ? out.get(v.id()).width() : out.get(v.id()).height();
    double at = sideBySide ? body.x() : body.y();
    double span = sideBySide ? body.width() : body.height();
    for (int i = 0; i < ordered.size(); i++) {
      var v = ordered.get(i);
      var r = out.get(v.id());
      double share = (sideBySide ? r.width() : r.height()) / total * span;
      // The last region ends exactly at the body's edge, whatever the rounding.
      double end = i == ordered.size() - 1 ? (sideBySide ? body.maxX() : body.maxY()) : at + share;
      var next =
          sideBySide
              ? new Rect(at, body.y(), end - at, body.height())
              : new Rect(body.x(), at, body.width(), end - at);
      ActivityLayout.shift(v.id(), next.x() - r.x(), next.y() - r.y(), out, children);
      out.put(v.id(), next);
      at = end;
    }
  }
}
