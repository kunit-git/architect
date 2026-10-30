package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.JsonValue;
import java.util.*;
import java.util.function.Supplier;

/**
 * Runs creation recipes (PLAN_PROFILE.md §5.1, §8.2). A run is a plan: the items to create and the
 * views to place, checked as one unit against the model. It never changes the model; the command
 * engine applies an accepted outcome as one transaction (milestone 2). Defaults come from the
 * descriptors, then the recipe's {@code set} values; identified structures get new member IDs and
 * ordered items are appended to their order group.
 */
public final class Recipes {
  private Recipes() {}

  /** A view a recipe asks for: a node, or an edge when the presentation is a line. */
  public record Placement(UUID item, String presentation, boolean edge) {}

  /**
   * The planned items and placements and the findings of the model with them added. {@code
   * introduced} are the blocking findings the run would add; the outcome is accepted only when
   * there are none.
   */
  public record Outcome(
      List<Item> created,
      List<Placement> placements,
      List<Finding> findings,
      List<Finding> introduced) {
    public Outcome {
      created = List.copyOf(created);
      placements = List.copyOf(placements);
      findings = List.copyOf(findings);
      introduced = List.copyOf(introduced);
    }

    public boolean accepted() {
      return introduced.isEmpty();
    }
  }

  /**
   * Runs recipe {@code recipeId} of {@code diagram} with element inputs by input ID. Missing,
   * unknown or ineligible inputs reject the run with {@code RECIPE_INPUT}.
   */
  public static Outcome run(
      ProfileEnvironment env,
      Validation validation,
      DiagramType diagram,
      String recipeId,
      Map<String, UUID> inputs,
      ItemLookup model,
      Supplier<UUID> ids) {
    var recipe =
        diagram
            .recipe(recipeId)
            .orElseThrow(
                () -> new IllegalArgumentException(diagram.id() + " has no recipe " + recipeId));
    var problems = new ArrayList<Finding>();
    for (var input : recipe.inputs()) {
      var given = inputs.get(input.id());
      var stereotype = given == null ? Optional.<StereotypeId>empty() : model.stereotypeOf(given);
      if (given == null) problems.add(input(input.id(), "is required"));
      else if (stereotype.isEmpty()) problems.add(input(input.id(), "no item " + given));
      else if (!env.isAnyOf(stereotype.get(), input.targets()))
        problems.add(input(input.id(), stereotype.get() + " is not one of " + input.targets()));
    }
    for (var key : inputs.keySet())
      if (recipe.inputs().stream().noneMatch(i -> i.id().equals(key)))
        problems.add(input(key, "is not an input of " + recipeId));
    if (!problems.isEmpty()) return new Outcome(List.of(), List.of(), problems, problems);

    var created = new LinkedHashMap<String, Item>();
    var placements = new ArrayList<Placement>();
    for (var step : recipe.steps())
      switch (step) {
        case Recipe.Step.Create c -> {
          var values = new TreeMap<String, Value>();
          for (var p : env.properties(c.stereotype()))
            if (p.defaultValue() != null)
              values.put(p.key(), withMemberIds(p, p.defaultValue(), ids));
          for (var e : c.set().entrySet()) {
            var p = env.property(c.stereotype(), e.getKey()).orElseThrow();
            values.put(e.getKey(), value(p, e.getValue(), inputs, created, ids));
          }
          var owner = c.owner() == null ? null : target(c.owner(), inputs, created);
          var item =
              new Item(
                  ids.get(),
                  owner,
                  storedRole(
                      env, model.with(created.values()), owner, c.stereotype(), c.ownerRole()),
                  c.stereotype(),
                  values);
          var key = Ordering.append(env, model.with(created.values()).with(List.of(item)), item);
          created.put(c.as(), key == null ? item : item.withOrder(key));
        }
        case Recipe.Step.Place p ->
            placements.add(
                new Placement(
                    created.get(p.item()).id(),
                    p.presentation(),
                    env.notation(p.presentation()).orElseThrow() instanceof Notation.Edge));
      }
    var items = List.copyOf(created.values());
    var before = validation.check(model);
    var after = validation.check(model.with(items));
    var createdIds = new HashSet<UUID>();
    for (var i : items) createdIds.add(i.id());
    var findings =
        after.stream()
            .filter(f -> f.diagnostic().ids().stream().anyMatch(createdIds::contains))
            .toList();
    return new Outcome(items, placements, findings, Validation.introduced(before, after));
  }

  private static Finding input(String id, String message) {
    return new Finding(
        Category.VALUE, Diagnostic.error("RECIPE_INPUT", id, "input " + id + " " + message));
  }

  private static UUID target(
      Recipe.Placeholder p, Map<String, UUID> inputs, Map<String, Item> created) {
    return p.input() ? inputs.get(p.name()) : created.get(p.name()).id();
  }

  private static Value value(
      PropertyDescriptor p,
      JsonValue json,
      Map<String, UUID> inputs,
      Map<String, Item> created,
      Supplier<UUID> ids) {
    var substituted = Recipe.Placeholder.substitute(json, ph -> target(ph, inputs, created));
    if (p.many() && !(substituted instanceof JsonValue.JsonArray))
      substituted = new JsonValue.JsonArray(List.of(substituted));
    return withMemberIds(p, ValueCodec.decode(p, substituted, p.key()), ids);
  }

  /** Gives identified structures new member IDs and fills absent fields with their defaults. */
  private static Value withMemberIds(PropertyDescriptor p, Value value, Supplier<UUID> ids) {
    if (!(p.type() instanceof ValueType.Structure s)) return value;
    if (value instanceof Many m)
      return new Many(m.values().stream().map(v -> member(s, v, ids)).toList());
    return member(s, value, ids);
  }

  private static Value member(ValueType.Structure s, Value value, Supplier<UUID> ids) {
    if (!(value instanceof Struct struct)) return value;
    var fields = new TreeMap<>(struct.fields());
    for (var f : s.fields()) {
      if (!fields.containsKey(f.key()) && f.defaultValue() != null)
        fields.put(f.key(), f.defaultValue());
      if (fields.containsKey(f.key()))
        fields.put(f.key(), withMemberIds(f, fields.get(f.key()), ids));
    }
    return new Struct(s.identified() ? ids.get() : null, fields);
  }

  /**
   * The owner role to store: {@code role} unless it is the owner's only default role for the
   * stereotype, so a recipe may name a role that only some of its owners need; when the owner does
   * not offer {@code role} for the stereotype but holds it in one role only, that one.
   */
  private static String storedRole(
      ProfileEnvironment env, ItemLookup model, UUID owner, StereotypeId stereotype, String role) {
    if (role == null || owner == null) return role;
    var ownerStereotype = model.stereotypeOf(owner);
    if (ownerStereotype.isEmpty()) return role;
    var fallback = env.defaultRole(ownerStereotype.get(), stereotype);
    // A recipe whose owner input accepts several kinds names the role of one of them; an owner
    // without that role holds the item in its own role for it (a class nests a class drawn in it
    // where a package or component packages it).
    if (!env.ownerRoles(ownerStereotype.get(), stereotype).contains(role) && fallback != null)
      return null;
    return role.equals(fallback) ? null : role;
  }
}
