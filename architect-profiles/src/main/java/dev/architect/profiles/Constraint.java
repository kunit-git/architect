package dev.architect.profiles;

import dev.architect.model.Severity;
import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * A declared model constraint (docs/profile-definition.md): a stable code, its category and
 * severity, the stereotypes it applies to, and exactly one of: a bounded {@link Expr rule} that
 * must hold for each such item, an installed {@code capability} that checks it, or a model-scoped
 * {@link Unique uniqueness} rule over all such items (schema 2). {@code message} is a template over
 * the item's properties; {@code fields} are the affected property paths.
 */
public record Constraint(
    String code,
    Category category,
    Severity severity,
    Set<StereotypeId> targets,
    Expr rule,
    String capability,
    Unique unique,
    String message,
    List<String> fields,
    String source) {
  /**
   * A model-scoped uniqueness rule (ADR 0019 §3): the targets are grouped by the pair ({@code
   * within}, {@code by}), each evaluated once per item with {@code self} bound, and every member of
   * a group of two or more is reported. An item whose {@code by} is empty is not grouped. {@code
   * within} is null for one group per model. Neither may use {@code items}, {@code referrers} or
   * {@code closure}, which keeps the pass linear in the targets.
   */
  public record Unique(Expr by, Expr within) {
    public Unique {
      Objects.requireNonNull(by);
    }
  }

  public Constraint {
    Objects.requireNonNull(code);
    Objects.requireNonNull(category);
    Objects.requireNonNull(severity);
    targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    var kinds = (rule == null ? 0 : 1) + (capability == null ? 0 : 1) + (unique == null ? 0 : 1);
    if (kinds != 1)
      throw new IllegalArgumentException(code + ": exactly one of rule, capability and unique");
    fields = List.copyOf(fields);
  }

  /** An item-scoped rule or capability constraint, as in schema 1. */
  public Constraint(
      String code,
      Category category,
      Severity severity,
      Set<StereotypeId> targets,
      Expr rule,
      String capability,
      String message,
      List<String> fields,
      String source) {
    this(code, category, severity, targets, rule, capability, null, message, fields, source);
  }

  /** True when the constraint is checked over the whole model rather than item by item. */
  public boolean modelScoped() {
    return unique != null;
  }

  /** True when the constraint is written in the rule language rather than as a capability. */
  public boolean declarative() {
    return capability == null;
  }
}
