package dev.architect.model;

import java.util.UUID;

/**
 * Value-level edits for fixtures and tests. They do not check validity; editing commands use {@link
 * ElementProperties#with}, which does.
 */
public final class ElementEdits {
  private ElementEdits() {}

  public static Element renamed(Element e, String name) {
    if (!UmlRules.hasName(e.kind()))
      throw new IllegalArgumentException(e.kind().jsonName() + "s are unnamed");
    return ElementProperties.unchecked(e, "name", name);
  }

  public static Element documented(Element e, String doc) {
    return ElementProperties.unchecked(e, "documentation", doc);
  }

  /** Changes the owner; ordered members keep their key, which is local to the new owner. */
  public static Element moved(Element e, UUID owner) {
    return ElementProperties.withOwner(e, owner);
  }
}
