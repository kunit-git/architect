package dev.architect.profiles;

import dev.architect.model.Severity;
import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * A declared model constraint (docs/profile-definition.md): a stable code, its category and
 * severity, the stereotypes it applies to, and either a bounded {@link Expr rule} that must hold
 * for each such item or an installed {@code capability} that checks it. {@code message} is a
 * template over the item's properties; {@code fields} are the affected property paths.
 */
public record Constraint(
    String code,
    Category category,
    Severity severity,
    Set<StereotypeId> targets,
    Expr rule,
    String capability,
    String message,
    List<String> fields,
    String source) {
  public Constraint {
    Objects.requireNonNull(code);
    Objects.requireNonNull(category);
    Objects.requireNonNull(severity);
    targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    if ((rule == null) == (capability == null))
      throw new IllegalArgumentException(code + ": exactly one of rule and capability");
    fields = List.copyOf(fields);
  }
}
