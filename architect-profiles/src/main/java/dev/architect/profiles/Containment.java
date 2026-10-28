package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * A containment role a stereotype offers to the items it owns: items whose stereotype is one of
 * {@code targets} (or specializes one) may be owned in this role (ADR 0011 §1, §5). {@code lower}
 * and {@code upper} bound how many items an owner holds in the role; {@code upper} of -1 means
 * unbounded (the default {@code 0..*}).
 */
public record Containment(String role, Set<StereotypeId> targets, int lower, int upper) {
  public Containment {
    Objects.requireNonNull(role);
    targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    if (lower < 0 || (upper != -1 && upper < Math.max(lower, 1)))
      throw new IllegalArgumentException("Invalid multiplicity of " + role);
  }

  public Containment(String role, Set<StereotypeId> targets) {
    this(role, targets, 0, -1);
  }

  /** True unless the role is {@code 0..*}. */
  public boolean bounded() {
    return lower > 0 || upper != -1;
  }

  /** The multiplicity as written in definitions: {@code 0..1}, {@code 1}, {@code 0..*}. */
  public String multiplicity() {
    var high = upper == -1 ? "*" : Integer.toString(upper);
    return lower == upper ? high : lower + ".." + high;
  }
}
