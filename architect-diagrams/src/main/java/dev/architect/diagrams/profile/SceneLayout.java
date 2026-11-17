package dev.architect.diagrams.profile;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * The scene contract of a specialized layout (docs/profile-definition.md, ADR 0014 §4): given a
 * diagram's node views with their stored geometry made absolute, the bounds the scene draws them
 * at. A diagram type selects its layout by ID ({@code free}, or a declared layout capability). The
 * scene runs the layout once, and painting, hit testing, sizing and SVG export all use its result,
 * so a specialized layout (lanes, time axes, interaction fragments) can never look different on
 * screen and in an export. A layout computes geometry only; it never changes the model.
 */
public interface SceneLayout extends dev.architect.profiles.LayoutService {
  /** The layout that draws every view where it is stored. */
  SceneLayout FREE = input -> input.stored();

  /**
   * What a layout sees: the model, the diagram, its node views in paint order (parents before
   * children) and their stored bounds in absolute diagram coordinates, by view ID.
   */
  record Input(Snapshot snapshot, Diagram diagram, List<NodeView> nodes, Map<UUID, Rect> stored) {
    public Input {
      nodes = List.copyOf(nodes);
      stored = Collections.unmodifiableMap(new LinkedHashMap<>(stored));
    }
  }

  /**
   * The absolute bounds of every node view; a view left out is drawn at its stored bounds. Must be
   * deterministic: the same input gives the same bounds.
   */
  Map<UUID, Rect> arrange(Input input);

  /**
   * The routes of the edge views whose paths this layout owns (a sequence diagram's messages, drawn
   * at their rows), by edge view ID, given the node bounds {@link #arrange} returned; each route
   * has at least two points, from the source end to the target end. An edge left out is routed from
   * its ends and bend points as usual. Must be deterministic.
   */
  default Map<UUID, List<Pt>> routes(Input input, Map<UUID, Rect> arranged) {
    return Map.of();
  }

  /**
   * Further marks the layout derives for node views, by view ID, drawn on top of the view's own
   * marks: a lifeline's activation bars and destruction crosses. Must be deterministic.
   */
  default Map<UUID, List<Mark>> decorations(Input input, Map<UUID, Rect> arranged) {
    return Map.of();
  }

  /** An item drawn as a region by the layout, even when it has no stored node view. */
  record ContextRegion(UUID itemId, Rect bounds) {}

  /**
   * Regions that may bind a recipe's context input, in priority order (innermost first). Bounds are
   * absolute and must agree with the drawn geometry. These do not become selectable views.
   */
  default List<ContextRegion> contextRegions(Input input, Map<UUID, Rect> arranged) {
    return List.of();
  }

  /** Whether people may move and resize this view directly; a layout may own some positions. */
  default boolean movable(Input input, UUID view) {
    return true;
  }
}
