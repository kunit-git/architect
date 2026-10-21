package dev.architect.diagrams;

import java.util.*;

/**
 * How an edge view is drawn: line pattern, end decorations and labels, oriented from the edge's
 * source view to its target view.
 *
 * @param label text near the middle of the edge (for example a relationship name); may be empty
 * @param sourceLabels lines shown near the source end (association end name, multiplicity)
 * @param targetLabels lines shown near the target end
 */
public record EdgeNotation(
    boolean dashed,
    Decoration source,
    Decoration target,
    String label,
    List<String> sourceLabels,
    List<String> targetLabels) {
  public enum Decoration {
    NONE,
    /** Two strokes: navigability or a dependency's supplier end. */
    OPEN_ARROW,
    /** Generalization and realization: the general or contract end. */
    HOLLOW_TRIANGLE,
    /** Shared aggregation at the whole. */
    HOLLOW_DIAMOND,
    /** Composite aggregation at the whole. */
    FILLED_DIAMOND
  }

  public EdgeNotation {
    Objects.requireNonNull(source);
    Objects.requireNonNull(target);
    Objects.requireNonNull(label);
    sourceLabels = List.copyOf(sourceLabels);
    targetLabels = List.copyOf(targetLabels);
  }
}
