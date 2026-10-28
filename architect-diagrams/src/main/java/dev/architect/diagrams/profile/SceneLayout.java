package dev.architect.diagrams.profile;

import dev.architect.diagrams.Rect;
import dev.architect.profiles.model.Diagram;
import dev.architect.profiles.model.NodeView;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * The scene contract of a specialized layout (PLAN_PROFILE.md §8.1, ADR 0014 §4): given a diagram's
 * node views with their stored geometry made absolute, the bounds the scene draws them at. A
 * diagram type selects its layout by ID ({@code free}, or a declared layout capability). The scene
 * runs the layout once, and painting, hit testing, sizing and SVG export all use its result, so a
 * specialized layout (lanes, time axes, interaction fragments) can never look different on screen
 * and in an export. A layout computes geometry only; it never changes the model.
 */
public interface SceneLayout {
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

  /** Whether people may move and resize this view directly; a layout may own some positions. */
  default boolean movable(Input input, UUID view) {
    return true;
  }
}
