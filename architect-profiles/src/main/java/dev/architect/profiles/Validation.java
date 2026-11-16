package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import java.util.*;

/**
 * Validates items against a compiled environment: {@link Conformance} plus every applicable profile
 * {@link Constraint}, evaluated in the bounded rule language or by an installed {@link
 * ConstraintCheck}. A constraint whose capability has no installed implementation, or whose rule
 * exceeds its budget, is reported, never skipped (docs/profile-definition.md). Findings are sorted
 * deterministically.
 */
public final class Validation {
  private final ProfileEnvironment env;
  private final Map<String, ConstraintCheck> checks;

  /** Validates with the constraint checks the environment was compiled with. */
  public Validation(ProfileEnvironment env) {
    this(env, Map.of());
  }

  /**
   * {@code checks} are constraint capabilities by capability ID, in addition to those the
   * environment was compiled with; a check given here replaces one with the same ID.
   */
  public Validation(ProfileEnvironment env, Map<String, ConstraintCheck> checks) {
    this.env = env;
    var all = new HashMap<>(env.capabilities().checks());
    all.putAll(checks);
    this.checks = Map.copyOf(all);
  }

  /**
   * Every item of the model, ownership cycles, order keys repeated within a group and identifiers
   * repeated within a sequence ({@link Sequences}).
   */
  public List<Finding> check(ItemLookup model) {
    return check(model, true);
  }

  /**
   * The findings a transaction may not add to: value/type and structural ones. Semantic constraints
   * are not evaluated, so this is what the command engine runs on every edit.
   */
  public List<Finding> structural(ItemLookup model) {
    return check(model, false).stream().filter(f -> f.category().blocksEdits()).toList();
  }

  private List<Finding> check(ItemLookup model, boolean semantic) {
    var out = new ArrayList<Finding>();
    // One set of whole-model query maps for the run, shared by every rule of every item.
    var queries = dev.architect.profiles.model.ModelQueries.scan(env, model);
    for (var item : model.items()) out.addAll(check(model, item, semantic, queries));
    var groups = new HashMap<Ordering.Scope, Map<dev.architect.model.OrderKey, UUID>>();
    for (var item : model.items()) {
      if (item.order() == null) continue;
      var scope = Ordering.scope(env, model, item);
      if (scope.isEmpty()) continue;
      var first =
          groups
              .computeIfAbsent(scope.get(), k -> new HashMap<>())
              .putIfAbsent(item.order(), item.id());
      if (first != null)
        out.add(
            new Finding(
                Category.STRUCTURAL,
                Diagnostic.error(
                    "DUPLICATE_ORDER_KEY",
                    "",
                    "order key " + item.order() + " is also used by " + first,
                    item.id())));
    }
    out.addAll(Sequences.duplicates(env, model));
    for (var item : model.items()) {
      var seen = new HashSet<UUID>(List.of(item.id()));
      var current = item;
      while (current.ownerId() != null) {
        if (!seen.add(current.ownerId())) {
          out.add(
              new Finding(
                  Category.STRUCTURAL,
                  Diagnostic.error("OWNERSHIP_CYCLE", "", "the item owns itself", item.id())));
          break;
        }
        var owner = model.item(current.ownerId());
        if (owner.isEmpty()) break;
        current = owner.get();
      }
    }
    out.sort(Finding.ORDER);
    return out;
  }

  /** One item: its conformance and the constraints targeting its stereotype. */
  public List<Finding> check(ItemLookup model, Item item) {
    return check(model, item, true, dev.architect.profiles.model.ModelQueries.scan(env, model));
  }

  private List<Finding> check(
      ItemLookup model,
      Item item,
      boolean semantic,
      dev.architect.profiles.model.ModelQueries queries) {
    var out = new ArrayList<>(new Conformance(env, model).check(item));
    if (env.stereotype(item.stereotype()).isEmpty()) return out;
    var evaluator = new Evaluator(env, model, queries);
    for (var c : env.constraints(item.stereotype())) {
      if (!semantic && !c.category().blocksEdits()) continue;
      var path = c.fields().isEmpty() ? "" : c.fields().getFirst();
      if (c.capability() != null) {
        var check = checks.get(c.capability());
        if (check == null)
          out.add(
              new Finding(
                  c.category(),
                  Diagnostic.error(
                      "CAPABILITY_UNAVAILABLE",
                      path,
                      c.code()
                          + " needs capability "
                          + c.capability()
                          + ", which has no implementation here",
                      item.id())));
        else out.addAll(check.check(env, model, item, c));
        continue;
      }
      try {
        if (!evaluator.holds(c.rule(), item))
          out.add(
              new Finding(
                  c.category(),
                  new Diagnostic(
                      c.severity(),
                      c.code(),
                      Labels.message(env, model, c.message(), item),
                      path,
                      List.of(item.id()))));
      } catch (Evaluator.LimitExceeded e) {
        out.add(
            new Finding(
                c.category(),
                Diagnostic.error(
                    "RULE_LIMIT_EXCEEDED", path, c.code() + ": " + e.getMessage(), item.id())));
      }
    }
    out.sort(Finding.ORDER);
    return out;
  }

  /**
   * The blocking findings of {@code after} that {@code before} did not have: the edit introducing
   * them must be rejected, while pre-existing problems may be repaired step by step.
   */
  public static List<Finding> introduced(List<Finding> before, List<Finding> after) {
    var old = new HashSet<String>();
    for (var f : before) if (f.blocking()) old.add(f.identity());
    return after.stream().filter(f -> f.blocking() && !old.contains(f.identity())).toList();
  }
}
