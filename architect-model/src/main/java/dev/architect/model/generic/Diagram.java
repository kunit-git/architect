package dev.architect.model.generic;

import dev.architect.model.Extensions;
import java.util.Objects;
import java.util.UUID;

/**
 * Diagram metadata typed by a qualified diagram type (ADR 0011 §8). Views are separate records. A
 * diagram's documentation, which every profile's diagrams may have, is the extension {@value
 * #DOCUMENTATION} (a JSON string); its connector style is the extension {@value #CONNECTORS} and
 * its colour mode the extension {@value #COLORS}.
 */
public record Diagram(
    UUID id, UUID ownerId, DiagramTypeId type, String name, Extensions extensions) {
  public Diagram {
    Objects.requireNonNull(id);
    Objects.requireNonNull(ownerId);
    Objects.requireNonNull(type);
    Objects.requireNonNull(name);
    extensions = extensions == null ? Extensions.NONE : extensions;
  }

  public static final String DOCUMENTATION = "architect:documentation";

  /** The documentation text, empty when there is none. */
  public String documentation() {
    return extensions.values().get(DOCUMENTATION)
            instanceof dev.architect.model.json.JsonValue.JsonString s
        ? s.value()
        : "";
  }

  /** A copy with the documentation set, or removed when {@code text} is empty. */
  public Diagram withDocumentation(String text) {
    var values = new java.util.TreeMap<>(extensions.values());
    if (text == null || text.isEmpty()) values.remove(DOCUMENTATION);
    else values.put(DOCUMENTATION, new dev.architect.model.json.JsonValue.JsonString(text));
    return new Diagram(id, ownerId, type, name, Extensions.of(values));
  }

  /**
   * The extension that selects how the diagram's lines are drawn: {@value #ORTHOGONAL} for
   * right-angle connectors; absent for straight lines.
   */
  public static final String CONNECTORS = "architect:connectors";

  public static final String ORTHOGONAL = "orthogonal";

  /** True if lines are drawn as horizontal and vertical segments with right-angle bends. */
  public boolean orthogonal() {
    return extensions.values().get(CONNECTORS)
            instanceof dev.architect.model.json.JsonValue.JsonString s
        && ORTHOGONAL.equals(s.value());
  }

  /** A copy with right-angle connectors on, or straight lines when {@code on} is false. */
  public Diagram withOrthogonal(boolean on) {
    var values = new java.util.TreeMap<>(extensions.values());
    if (on) values.put(CONNECTORS, new dev.architect.model.json.JsonValue.JsonString(ORTHOGONAL));
    else values.remove(CONNECTORS);
    return new Diagram(id, ownerId, type, name, Extensions.of(values));
  }

  /**
   * The extension that selects how the diagram is coloured: {@value #MONOCHROME} for black and
   * white only; absent for the colours of the profile and the views.
   */
  public static final String COLORS = "architect:colors";

  public static final String MONOCHROME = "monochrome";

  /** True if the diagram is drawn in black and white only. */
  public boolean monochrome() {
    return extensions.values().get(COLORS)
            instanceof dev.architect.model.json.JsonValue.JsonString s
        && MONOCHROME.equals(s.value());
  }

  /** A copy drawn in black and white when {@code on} is true, or in colour when false. */
  public Diagram withMonochrome(boolean on) {
    var values = new java.util.TreeMap<>(extensions.values());
    if (on) values.put(COLORS, new dev.architect.model.json.JsonValue.JsonString(MONOCHROME));
    else values.remove(COLORS);
    return new Diagram(id, ownerId, type, name, Extensions.of(values));
  }

  public Diagram withName(String newName) {
    return new Diagram(id, ownerId, type, newName, extensions);
  }

  public Diagram withOwner(UUID newOwner) {
    return new Diagram(id, newOwner, type, name, extensions);
  }
}
