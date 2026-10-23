package dev.architect.diagrams;

import java.util.*;

/**
 * How an edge view is drawn: line pattern, end decorations and labels, oriented from the edge's
 * source view to its target view.
 *
 * @param label text near the middle of the edge (for example a relationship name); may be empty
 * @param sourceLabels lines shown near the source end (association end name, multiplicity)
 * @param targetLabels lines shown near the target end
 * @param middle a symbol at the middle of the edge (an assembly connector's ball and socket)
 */
public record EdgeNotation(
    boolean dashed,
    Decoration source,
    Decoration target,
    String label,
    List<String> sourceLabels,
    List<String> targetLabels,
    Middle middle) {
  public enum Decoration {
    NONE,
    /** Two strokes: navigability or a dependency's supplier end. */
    OPEN_ARROW,
    /** A filled triangle: the receiving end of a synchronous call message. */
    FILLED_ARROW,
    /** Generalization and realization: the general or contract end. */
    HOLLOW_TRIANGLE,
    /** Shared aggregation at the whole. */
    HOLLOW_DIAMOND,
    /** Composite aggregation at the whole. */
    FILLED_DIAMOND
  }

  /**
   * A ball-and-socket at the middle of an assembly connector. The socket belongs to the end that
   * requires the interface and the ball to the end that provides it.
   */
  public enum Middle {
    NONE,
    /** The source end requires: the socket opens towards the target. */
    SOCKET_AT_SOURCE,
    /** The target end requires: the socket opens towards the source. */
    SOCKET_AT_TARGET;

    Middle reversed() {
      return switch (this) {
        case NONE -> NONE;
        case SOCKET_AT_SOURCE -> SOCKET_AT_TARGET;
        case SOCKET_AT_TARGET -> SOCKET_AT_SOURCE;
      };
    }
  }

  public EdgeNotation(
      boolean dashed,
      Decoration source,
      Decoration target,
      String label,
      List<String> sourceLabels,
      List<String> targetLabels) {
    this(dashed, source, target, label, sourceLabels, targetLabels, Middle.NONE);
  }

  public EdgeNotation {
    Objects.requireNonNull(middle);
    Objects.requireNonNull(source);
    Objects.requireNonNull(target);
    Objects.requireNonNull(label);
    sourceLabels = List.copyOf(sourceLabels);
    targetLabels = List.copyOf(targetLabels);
  }

  /** The same notation for an edge drawn from the relationship's target to its source. */
  public EdgeNotation reversed() {
    return new EdgeNotation(
        dashed, target, source, label, targetLabels, sourceLabels, middle.reversed());
  }
}
