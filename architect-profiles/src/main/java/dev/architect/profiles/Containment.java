package dev.architect.profiles;

import java.util.*;

/**
 * A containment role a stereotype offers to the items it owns: items whose stereotype is one of
 * {@code targets} (or specializes one) may be owned in this role (ADR 0011 §1, §5).
 */
public record Containment(String role, Set<StereotypeId> targets) {
  public Containment {
    Objects.requireNonNull(role);
    targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
  }
}
