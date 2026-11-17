package dev.architect.profiles;

import java.util.Locale;
import java.util.Optional;

/**
 * What a property is for, so generic code need not assume its key (ADR 0019 §4, FIX_ARCH.md A4):
 * the {@code name} people rename and qualify by, the {@code label} shown wherever an item is
 * displayed, and the {@code documentation} text. A property keyed {@code name} or {@code
 * documentation} has that role unless another property of the stereotype declares it.
 */
public enum PropertyRole {
  /** A single-valued stored text: rename, numbered copies, the root's name, qualified names. */
  NAME,
  /** A single-valued text, stored or derived, shown for the item; else the name is shown. */
  LABEL,
  /** A single-valued text, stored or derived; read-only in the editor when derived. */
  DOCUMENTATION;

  public String jsonName() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static Optional<PropertyRole> parse(String json) {
    for (var r : values()) if (r.jsonName().equals(json)) return Optional.of(r);
    return Optional.empty();
  }

  /** The key that has this role by default, when no property declares it; null for a label. */
  public String defaultKey() {
    return switch (this) {
      case NAME -> "name";
      case DOCUMENTATION -> "documentation";
      case LABEL -> null;
    };
  }
}
