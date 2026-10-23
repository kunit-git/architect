package dev.architect.model;

/**
 * The kind of a {@link Pseudostate}, as UML's {@code PseudostateKind} (ADR 0008 §10). Entry and
 * exit points, which are connection points of state machines and states rather than region members,
 * are not supported.
 */
public enum PseudostateKind {
  INITIAL("initial"),
  DEEP_HISTORY("deepHistory"),
  SHALLOW_HISTORY("shallowHistory"),
  JOIN("join"),
  FORK("fork"),
  JUNCTION("junction"),
  CHOICE("choice"),
  TERMINATE("terminate");

  private final String jsonName;

  PseudostateKind(String jsonName) {
    this.jsonName = jsonName;
  }

  public String jsonName() {
    return jsonName;
  }

  public static PseudostateKind fromJson(String name) {
    for (var value : values()) if (value.jsonName.equals(name)) return value;
    throw new IllegalArgumentException("Unknown pseudostate kind: " + name);
  }

  /** "Initial pseudostate", "Choice", …: the label of an unnamed pseudostate of this kind. */
  public String label() {
    return switch (this) {
      case INITIAL -> "Initial pseudostate";
      case DEEP_HISTORY -> "Deep history";
      case SHALLOW_HISTORY -> "Shallow history";
      case JOIN -> "Join";
      case FORK -> "Fork";
      case JUNCTION -> "Junction";
      case CHOICE -> "Choice";
      case TERMINATE -> "Terminate";
    };
  }
}
