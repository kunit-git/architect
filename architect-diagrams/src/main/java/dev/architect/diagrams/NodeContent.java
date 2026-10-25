package dev.architect.diagrams;

import java.util.*;

/**
 * What a node view shows, independent of position: its shape, keywords (for example «interface»),
 * name and compartments of member lines.
 *
 * @param italicName the name is italic (an abstract classifier)
 * @param compartments member compartments below the name, each a list of lines (possibly empty)
 * @param interfaces a port's provided and required interfaces, drawn as balls and sockets
 */
public record NodeContent(
    Shape shape,
    List<String> keywords,
    String name,
    boolean italicName,
    List<List<Line>> compartments,
    List<PortInterface> interfaces) {
  public enum Shape {
    /** A rectangle with a name compartment and optional member compartments. */
    CLASSIFIER,
    /** A folder: a tab above a body showing the name. */
    PACKAGE,
    /** A small square on a component boundary, labelled outside. */
    PORT,
    /** A stick figure with the name below it, drawn without an outline (ADR 0008). */
    ACTOR,
    /** An ellipse with the name and an optional extension points compartment, centred. */
    USE_CASE,
    /**
     * A node, device or execution environment: a three-dimensional box whose front face holds the
     * keywords, the name and compartments (ADR 0008 §8).
     */
    NODE,
    /** An activity: a rounded frame with its name at the top left (ADR 0008 §9). */
    ACTIVITY,
    /** An activity partition (swimlane): a rectangle with its name in a header band. */
    PARTITION,
    /** An action: a rounded rectangle with the name centred. */
    ACTION,
    /** An initial node: a filled circle. */
    INITIAL,
    /** An activity final node: a circle around a filled circle. */
    ACTIVITY_FINAL,
    /** A flow final node: a circle with a cross. */
    FLOW_FINAL,
    /** A decision or merge node: a diamond. */
    DIAMOND,
    /** A fork or join node, or a fork or join pseudostate: a filled bar along the longer side. */
    BAR,
    /** A state machine: a frame with its name at the top left (ADR 0008 §10). */
    STATE_MACHINE,
    /** A region: a dashed rectangle with its name, if any, at the top left. */
    REGION,
    /**
     * A state: a rounded rectangle. A simple state without behaviors shows its name centred;
     * otherwise the name is at the top, followed by a compartment of behavior lines when there are
     * any, and a composite state ends with an empty compartment where its regions are drawn.
     */
    STATE,
    /** A junction pseudostate: a small filled circle. */
    JUNCTION,
    /** A shallow history pseudostate: a circle with an H. */
    SHALLOW_HISTORY,
    /** A deep history pseudostate: a circle with H*. */
    DEEP_HISTORY,
    /** A terminate pseudostate: a cross. */
    TERMINATE,
    /**
     * An interaction: a frame with {@code sd} and its name in a pentagon at the top left, drawn by
     * glyphs without a fill. Sequence diagrams use their diagram frame for the interaction.
     */
    INTERACTION,
    /**
     * A lifeline: a head rectangle with the name, over a dashed line drawn by glyphs; its height is
     * derived from the messages.
     */
    LIFELINE,
    /**
     * A combined fragment: a frame with its operator in a pentagon and dashed operand separators,
     * drawn by glyphs without a fill; its bounds are derived from its messages.
     */
    COMBINED_FRAGMENT,
    /**
     * An object: a rectangle with its underlined {@code name : Classifier}, not bold, and a
     * compartment of {@code attribute = value} slot lines when it has slots (ADR 0008 §13).
     */
    OBJECT,
    /** A view whose element no longer exists (for example after a merge). */
    MISSING;

    /**
     * Control nodes, final states and pseudostates: drawn by glyphs only, labelled below the shape.
     */
    public boolean isControl() {
      return this == INITIAL
          || this == ACTIVITY_FINAL
          || this == FLOW_FINAL
          || this == DIAMOND
          || this == BAR
          || this == JUNCTION
          || this == SHALLOW_HISTORY
          || this == DEEP_HISTORY
          || this == TERMINATE;
    }

    /** Shapes outlined by a dashed line: regions and views of missing elements. */
    public boolean isDashed() {
      return this == REGION || this == MISSING;
    }

    /** Shapes drawn without an outline of their bounds (their glyphs are the figure). */
    public boolean hasOutline() {
      return this != ACTOR && this != INTERACTION && this != COMBINED_FRAGMENT && !isControl();
    }

    /** Shapes whose texts are written outside their bounds, so they are not clipped. */
    public boolean labelledOutside() {
      return this == PORT || this == ACTOR || isControl();
    }

    /** Shapes outlined by a rounded rectangle. */
    public boolean isRounded() {
      return this == ACTIVITY || this == ACTION || this == STATE;
    }
  }

  /** One member line; static members are underlined, abstract operations italic. */
  public record Line(String text, boolean underline, boolean italic) {
    public Line {
      Objects.requireNonNull(text);
    }
  }

  /** An interface a port provides (a ball) or requires (a socket). */
  public record PortInterface(String name, boolean provided) {
    public PortInterface {
      Objects.requireNonNull(name);
    }
  }

  public NodeContent {
    Objects.requireNonNull(shape);
    keywords = List.copyOf(keywords);
    Objects.requireNonNull(name);
    compartments = compartments.stream().map(List::copyOf).toList();
    interfaces = List.copyOf(interfaces);
  }

  /** Content without port interfaces. */
  public NodeContent(
      Shape shape,
      List<String> keywords,
      String name,
      boolean italicName,
      List<List<Line>> compartments) {
    this(shape, keywords, name, italicName, compartments, List.of());
  }
}
