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

  /**
   * Validates with the constraint checks the environment was compiled with: a test needing another
   * check compiles its environment with it.
   */
  public Validation(ProfileEnvironment env) {
    this.env = env;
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
    for (var c : env.constraints())
      if (c.modelScoped() && (semantic || c.category().blocksEdits()))
        out.addAll(unique(model, c, queries));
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

  /**
   * One item: its conformance and the constraints targeting its stereotype. A model-scoped
   * constraint is checked over the whole model and only this item's findings are kept.
   */
  public List<Finding> check(ItemLookup model, Item item) {
    var queries = dev.architect.profiles.model.ModelQueries.scan(env, model);
    var out = new ArrayList<>(check(model, item, true, queries));
    for (var c : env.constraints(item.stereotype()))
      if (c.modelScoped())
        for (var f : unique(model, c, queries))
          if (f.diagnostic().ids().contains(item.id())) out.add(f);
    out.sort(Finding.ORDER);
    return out;
  }

  /**
   * A model-scoped uniqueness constraint (ADR 0019 §3): the targets grouped by ({@code within},
   * {@code uniqueBy}), one bounded evaluation of each per target, and one finding per member of a
   * group of two or more, on that member, so each finding has per-item identity. An empty key is
   * not grouped; a key of more than one value is {@code INVALID_VALUE} on the item.
   */
  private List<Finding> unique(
      ItemLookup model, Constraint c, dev.architect.profiles.model.ModelQueries queries) {
    var out = new ArrayList<Finding>();
    var path = c.fields().isEmpty() ? "" : c.fields().getFirst();
    var targets = new TreeMap<UUID, Item>();
    for (var t : c.targets())
      for (var item : queries.extent(t)) targets.putIfAbsent(item.id(), item);
    var evaluator = new Evaluator(env, model, queries);
    var groups = new LinkedHashMap<List<Object>, List<Item>>();
    for (var item : targets.values()) {
      try {
        var by = evaluator.evaluate(c.unique().by(), item);
        if (by.isEmpty()) continue;
        if (by.size() > 1) {
          out.add(
              new Finding(
                  c.category(),
                  Diagnostic.error(
                      "INVALID_VALUE",
                      path,
                      c.code() + ": uniqueBy gives " + by.size() + " values, expected one",
                      item.id())));
          continue;
        }
        var within =
            c.unique().within() == null
                ? List.of()
                : Evaluator.keys(evaluator.evaluate(c.unique().within(), item));
        groups
            .computeIfAbsent(List.of(within, Evaluator.keys(by)), k -> new ArrayList<>())
            .add(item);
      } catch (Evaluator.LimitExceeded e) {
        out.add(
            new Finding(
                c.category(),
                Diagnostic.error(
                    "RULE_LIMIT_EXCEEDED", path, c.code() + ": " + e.getMessage(), item.id())));
      }
    }
    for (var members : groups.values()) {
      if (members.size() < 2) continue;
      for (var item : members)
        out.add(
            new Finding(
                c.category(),
                new Diagnostic(
                    c.severity(),
                    c.code(),
                    Labels.message(env, model, c.message(), item),
                    path,
                    List.of(item.id()))));
    }
    return out;
  }

  private List<Finding> check(
      ItemLookup model,
      Item item,
      boolean semantic,
      dev.architect.profiles.model.ModelQueries queries) {
    var out = new ArrayList<>(new Conformance(env, model).check(item));
    if (env.stereotype(item.stereotype()).isEmpty()) return out;
    var evaluator = new Evaluator(env, model, queries);
    if (semantic) derivations(item, evaluator, out);
    for (var c : env.constraints(item.stereotype())) {
      if (c.modelScoped() || (!semantic && !c.category().blocksEdits())) continue;
      var path = c.fields().isEmpty() ? "" : c.fields().getFirst();
      if (c.capability() != null) {
        var check = env.service(c.capability(), ConstraintCheck.class).orElse(null);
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
   * Expression derivations of {@code item} whose result does not fit the property ({@code
   * TYPE_MISMATCH}) or exceeds the budget ({@code RULE_LIMIT_EXCEEDED}): the value is absent, and
   * the warning is semantic so it never blocks the edit that caused it (ADR 0019 §5).
   */
  private void derivations(Item item, Evaluator evaluator, List<Finding> out) {
    for (var p : env.properties(item.stereotype())) {
      if (!(p.derivation() instanceof PropertyDescriptor.DerivedBy.ByExpression)
          || item.values().containsKey(p.key())) continue;
      try {
        var derived = evaluator.derive(item, p);
        if (derived.problem() != null)
          out.add(
              new Finding(
                  Category.SEMANTIC,
                  Diagnostic.warning(derived.problem(), p.key(), derived.message(), item.id())));
      } catch (Evaluator.LimitExceeded e) {
        out.add(
            new Finding(
                Category.SEMANTIC,
                Diagnostic.warning(
                    "RULE_LIMIT_EXCEEDED", p.key(), p.key() + ": " + e.getMessage(), item.id())));
      }
    }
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
