package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import java.util.*;

/** The declared type of a property, from a stereotype descriptor. */
public sealed interface ValueType {
  enum Primitive implements ValueType {
    TEXT,
    BOOLEAN,
    INTEGER,
    DECIMAL;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  record Enumeration(List<String> literals) implements ValueType {
    public Enumeration {
      literals = List.copyOf(literals);
    }
  }

  /**
   * A reference to an item whose stereotype is one of {@code targets} or specializes one; no
   * targets means any item.
   */
  record Reference(
      Set<StereotypeId> targets, ReferencePolicy onTargetDeleted, CopyPolicy onTargetCopied)
      implements ValueType {
    public Reference {
      targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
      Objects.requireNonNull(onTargetDeleted);
      Objects.requireNonNull(onTargetCopied);
    }

    public Reference(Set<StereotypeId> targets, ReferencePolicy onTargetDeleted) {
      this(targets, onTargetDeleted, CopyPolicy.KEEP);
    }
  }

  /** A structured value with its own fields; {@code identified} values carry a member ID. */
  record Structure(String name, boolean identified, List<PropertyDescriptor> fields)
      implements ValueType {
    public Structure {
      Objects.requireNonNull(name);
      fields = List.copyOf(fields);
    }

    public Optional<PropertyDescriptor> field(String key) {
      return fields.stream().filter(f -> f.key().equals(key)).findFirst();
    }
  }

  /** What happens to a reference when its target is deleted (docs/architecture.md). */
  enum ReferencePolicy {
    /** The deletion is refused while the reference exists. */
    RESTRICT,
    /** The referring item (or the structured member holding the reference) is deleted too. */
    CASCADE,
    /** The reference is removed: an optional value becomes absent, a list member is dropped. */
    CLEAR
  }

  /**
   * What happens to the referring item when its target is duplicated (docs/architecture.md). A
   * membership reference such as a UML message's enclosing fragment copies its referrer with the
   * target even when the referrer is owned elsewhere.
   */
  enum CopyPolicy {
    /** The referrer is not copied; references from copied items are remapped as usual. */
    KEEP,
    /** The referrer is copied with its target and refers to the copy. */
    COPY
  }
}
