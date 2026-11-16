package dev.architect.profile.sysml2;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.semantics.Expressions;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.semantics.Typing;
import dev.architect.profile.kerml.syntax.Ast.Name;
import dev.architect.profile.kerml.syntax.Ast.Op;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profiles.Constraint;
import dev.architect.profiles.ConstraintCheck;
import dev.architect.profiles.Finding;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * Capability {@code org.architect.sysml2.semantics/1}: the SysML 2.0 constraints that need the
 * KerML resolver ({@link Kerml}), each the implementation of a rule of the SysML package by code:
 *
 * <ul>
 *   <li>{@code REFERENCED_FEATURE_KIND}: what a perform, exhibit, include, satisfy, event or assert
 *       usage references is, at the end of its chain, an action, state, use case, requirement,
 *       occurrence or constraint usage
 *       (sysml:PerformActionUsage::[validatePerformActionUsageReference] and its five siblings).
 *   <li>{@code VARIATION_SPECIALIZATION}: a variation specializes no variation
 *       (sysml:Definition::[validateDefinitionVariationSpecialization],
 *       sysml:Usage::[validateUsageVariationSpecialization]).
 *   <li>{@code PARALLEL_STATE_TRANSITIONS}: no transition enters or leaves a nested action of a
 *       parallel state (sysml:StateUsage::[validateStateUsageParallelSubactions] and the state
 *       definition's).
 *   <li>{@code TRIGGER_ARGUMENT}: an {@code accept when e} has a Boolean {@code e}; an {@code
 *       accept after d [u]} has a duration unit {@code u}
 *       (sysml:TriggerInvocationExpression::[validateTriggerInvocationExpressionWhenArgument] and
 *       {@code AfterArgument}).
 *   <li>{@code GUARD_BOOLEAN}: a transition's guard is Boolean
 *       (sysml:TransitionFeatureMembership::[validateTransitionFeatureMembershipGuardExpression]).
 * </ul>
 *
 * Expression types come from {@link Typing}; an expression whose type cannot be told is not
 * reported.
 */
final class Sysml2Checks implements ConstraintCheck {
  /** The property of each referencing kind and the kind its target must be. */
  static final Map<String, Map.Entry<String, String>> REFERENCES =
      Map.of(
          "PerformActionUsage", Map.entry("performedAction", "ActionUsage"),
          "ExhibitStateUsage", Map.entry("exhibitedState", "StateUsage"),
          "IncludeUseCaseUsage", Map.entry("includedUseCase", "UseCaseUsage"),
          "SatisfyRequirementUsage", Map.entry("satisfiedRequirement", "RequirementUsage"),
          "EventOccurrenceUsage", Map.entry("eventOccurrence", "OccurrenceUsage"),
          "AssertConstraintUsage", Map.entry("references", "ConstraintUsage"));

  /** Most specific first: an exhibit is a perform, a satisfy an assert, a perform an event. */
  static final List<String> REFERENCING =
      List.of(
          "ExhibitStateUsage",
          "IncludeUseCaseUsage",
          "PerformActionUsage",
          "SatisfyRequirementUsage",
          "AssertConstraintUsage",
          "EventOccurrenceUsage");

  @Override
  public List<Finding> check(ProfileEnvironment env, ItemLookup model, Item item, Constraint c) {
    var out = new ArrayList<Finding>();
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      switch (c.code()) {
        case "REFERENCED_FEATURE_KIND" -> referenced(kerml, item, c, out);
        case "VARIATION_SPECIALIZATION" -> variation(kerml, item, c, out);
        case "PARALLEL_STATE_TRANSITIONS" -> parallel(kerml, model, item, c, out);
        case "TRIGGER_ARGUMENT" -> trigger(kerml, item, c, out);
        case "GUARD_BOOLEAN" -> guard(env, kerml, model, item, c, out);
        default -> {}
      }
    }
    return out;
  }

  private static StereotypeId sysml(String name) {
    return new StereotypeId(Sysml2Profile.NS, name);
  }

  private static void add(
      List<Finding> out, Constraint c, Item item, String path, String message, UUID... related) {
    var ids = new ArrayList<UUID>();
    ids.add(item.id());
    for (var id : related) if (id != null && !ids.contains(id)) ids.add(id);
    var f = new Finding(c.category(), new Diagnostic(c.severity(), c.code(), message, path, ids));
    if (!out.contains(f)) out.add(f);
  }

  // ---- referenced features ---------------------------------------------------------------------

  private static void referenced(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    for (var kind : REFERENCING) {
      if (!kerml.isA(item, sysml(kind))) continue;
      var rule = REFERENCES.get(kind);
      if (item.values().get(rule.getKey()) instanceof Value.Ref r) {
        var target = featureTarget(kerml, r.target());
        var t = target == null ? null : kerml.item(target).orElse(null);
        if (t != null && !kerml.isA(t, sysml(rule.getValue())))
          add(
              out,
              c,
              item,
              rule.getKey(),
              "References "
                  + Objects.requireNonNullElse(kerml.qualifiedName(target), "an unnamed feature")
                  + ", which is not "
                  + article(words(rule.getValue())),
              target);
      }
      return;
    }
  }

  /** The feature a chain ends with, through nested chains; the feature itself otherwise. */
  static UUID featureTarget(Kerml kerml, UUID feature) {
    var seen = new HashSet<UUID>();
    var at = feature;
    while (at != null && seen.add(at)) {
      var item = kerml.item(at).orElse(null);
      if (item == null) return null;
      if (!(item.values().get("chains") instanceof Value.Many m) || m.values().isEmpty()) return at;
      at = m.values().getLast() instanceof Value.Ref r ? r.target() : null;
    }
    return at;
  }

  /** {@code ActionUsage} as "action usage". */
  static String words(String kind) {
    return kind.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
  }

  static String article(String words) {
    return ("aeiou".indexOf(Character.toLowerCase(words.charAt(0))) >= 0 ? "an " : "a ") + words;
  }

  // ---- variations ------------------------------------------------------------------------------

  private static boolean variation(Item item) {
    return item.values().get("isVariation") instanceof Value.Bool b && b.value();
  }

  private static void variation(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!variation(item)) return;
    for (var g : kerml.generals(item.id())) {
      var general = kerml.item(g).orElse(null);
      if (general != null && variation(general))
        add(
            out,
            c,
            item,
            "isVariation",
            "A variation specializes the variation " + kerml.qualifiedName(g),
            g);
    }
  }

  // ---- parallel states -------------------------------------------------------------------------

  private static void parallel(
      Kerml kerml, ItemLookup model, Item item, Constraint c, List<Finding> out) {
    if (!(item.values().get("isParallel") instanceof Value.Bool b && b.value())) return;
    var nested = new HashSet<UUID>();
    for (var child : model.children(item.id()))
      if (kerml.isA(child, sysml("ActionUsage")) && !kerml.isA(child, sysml("TransitionUsage")))
        nested.add(child.id());
    if (nested.isEmpty()) return;
    for (var t : model.items()) {
      if (!kerml.isA(t, sysml("TransitionUsage"))) continue;
      for (var key : List.of("source", "target"))
        if (t.values().get(key) instanceof Value.Ref r && nested.contains(r.target())) {
          add(
              out,
              c,
              item,
              "isParallel",
              "The transition "
                  + Objects.requireNonNullElse(kerml.qualifiedName(t.id()), "")
                  + " connects "
                  + kerml.qualifiedName(r.target())
                  + ", a subaction of a parallel state",
              t.id(),
              r.target());
          break;
        }
    }
  }

  // ---- triggers and guards ---------------------------------------------------------------------

  private static void trigger(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!(item.values().get("payload") instanceof Value.Text t)) return;
    var text = t.value();
    if (text.startsWith("when ")) {
      var parsed = Expressions.parse("payload", text, Dialect.SYSML);
      if (parsed.expr() == null) return;
      var type = Typing.of(kerml, parsed.expr(), item.id());
      if (type != null && !type.equals("Boolean"))
        add(
            out,
            c,
            item,
            "payload",
            "'" + text + "': the condition of a change trigger is Boolean, not " + type);
    } else if (text.startsWith("after ")) {
      var parsed = Expressions.parse("payload", text, Dialect.SYSML);
      if (!(parsed.expr() instanceof Op o
          && o.op().equals("[")
          && o.operands().size() == 2
          && o.operands().get(1) instanceof Name unitName)) return;
      var duration = kerml.resolve(List.of("ISQBase", "DurationUnit"), item.id(), null);
      var unit = kerml.resolve(unitName.segments(), item.id(), null);
      if (duration == null || !duration.ok() || unit == null || !unit.ok()) return;
      var types = kerml.effectiveTypes(unit.element());
      if (!types.isEmpty()
          && types.stream().noneMatch(u -> kerml.specializes(u, duration.element())))
        add(
            out,
            c,
            item,
            "payload",
            "'" + text + "': the delay of a time trigger is a duration, not " + unitName,
            unit.element());
    }
  }

  private static void guard(
      ProfileEnvironment env,
      Kerml kerml,
      ItemLookup model,
      Item item,
      Constraint c,
      List<Finding> out) {
    for (var child : model.children(item.id())) {
      if (!"guard".equals(kerml.role(child))) continue;
      if (!(child.values().get("result") instanceof Value.Text t)) continue;
      var parsed = Expressions.parse("result", t.value(), Dialect.SYSML);
      if (parsed.expr() == null) continue;
      var type = Typing.of(kerml, parsed.expr(), child.id());
      if (type != null && !type.equals("Boolean"))
        add(
            out,
            c,
            item,
            "guard",
            "The guard '" + t.value() + "' is " + article(type) + ", not a Boolean",
            child.id());
    }
  }
}
