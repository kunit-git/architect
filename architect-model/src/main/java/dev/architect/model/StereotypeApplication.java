package dev.architect.model;

import dev.architect.model.json.JsonValue;
import java.util.*;

/**
 * The application of {@code stereotypeId} to the owning element, with its tagged values: {@code
 * values} maps tag definitions (attributes of the stereotype) to their values as text. A tag
 * without an entry has no value. Owning the application by the stereotyped element keeps
 * stereotyping out of the element's own record (ADR 0008).
 */
public record StereotypeApplication(
    UUID id,
    UUID ownerId,
    UUID stereotypeId,
    Map<UUID, String> values,
    String documentation,
    Extensions extensions)
    implements Element {
  public StereotypeApplication {
    Element.requireValues(id, ownerId, stereotypeId, values, documentation, extensions);
    // Canonical key order: lowercase UUID text by code point (not UUID.compareTo).
    var sorted =
        new TreeMap<UUID, String>(Comparator.comparing(UUID::toString, JsonValue.CODE_POINT_ORDER));
    values.forEach((tag, value) -> sorted.put(tag, UmlRules.checkText(value)));
    values = Collections.unmodifiableMap(sorted);
  }

  @Override
  public ElementKind kind() {
    return ElementKind.STEREOTYPE_APPLICATION;
  }

  @Override
  public String label() {
    return "Stereotype application";
  }

  /** The stereotype, then each tag definition with a value as {@code values[<tagId>]}. */
  @Override
  public List<Reference> references() {
    var refs = new ArrayList<Reference>();
    refs.add(new Reference("stereotypeId", stereotypeId));
    for (var tag : values.keySet())
      refs.add(new Reference(ElementProperties.tagValueProperty(tag), tag));
    return List.copyOf(refs);
  }
}
