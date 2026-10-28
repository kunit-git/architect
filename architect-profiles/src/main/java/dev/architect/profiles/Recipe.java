package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;
import java.util.function.Function;

/**
 * A creation recipe (PLAN_PROFILE.md §5.1): declared element inputs and an atomic sequence of
 * {@link Step.Create} and {@link Step.Place} steps. Palette tools, keyboard creation and drag and
 * drop all run recipes, so compound creation is one transaction with profile-defined defaults.
 *
 * <p>A value to set is JSON decoded against the property's type, in which {@code {"$input": id}}
 * and {@code {"$step": as}} stand, at any depth, for a reference to an input element or to an item
 * an earlier step created.
 */
public record Recipe(String id, String label, List<Input> inputs, List<Step> steps) {
  public Recipe {
    inputs = List.copyOf(inputs);
    steps = List.copyOf(steps);
  }

  /**
   * An existing element the client supplies, for example the owner or a connection's target. A
   * {@code context} input is not pointed at separately: a palette tool binds it to the innermost
   * shape under its first click that the input accepts, or else to the diagram's owner (the package
   * a new class is drawn in, the operand a message is drawn in).
   */
  public record Input(String id, String label, Set<StereotypeId> targets, boolean context) {
    public Input {
      targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    }

    public Input(String id, String label, Set<StereotypeId> targets) {
      this(id, label, targets, false);
    }
  }

  public sealed interface Step {
    /**
     * Creates an item named {@code as} for later steps, owned by the element or item {@code owner}
     * stands for, with {@code set} values by property key.
     */
    record Create(
        String as,
        StereotypeId stereotype,
        Placeholder owner,
        String ownerRole,
        SortedMap<String, JsonValue> set)
        implements Step {
      public Create {
        set = Collections.unmodifiableSortedMap(new TreeMap<>(set));
      }
    }

    /** Shows the created item {@code item} on the diagram with a presentation. */
    record Place(String item, String presentation) implements Step {}
  }

  /** {@code {"$input": name}} or {@code {"$step": name}}. */
  public record Placeholder(boolean input, String name) {
    public static final String INPUT = "$input";
    public static final String STEP = "$step";

    /** The placeholder {@code json} is, if it is one. */
    public static Optional<Placeholder> of(JsonValue json) {
      if (json instanceof JsonObject o
          && o.members().size() == 1
          && o.members().values().iterator().next() instanceof JsonString name) {
        var key = o.members().keySet().iterator().next();
        if (key.equals(INPUT)) return Optional.of(new Placeholder(true, name.value()));
        if (key.equals(STEP)) return Optional.of(new Placeholder(false, name.value()));
      }
      return Optional.empty();
    }

    /** Every placeholder in {@code json}, in document order. */
    public static List<Placeholder> in(JsonValue json) {
      var found = new ArrayList<Placeholder>();
      collect(json, found);
      return found;
    }

    private static void collect(JsonValue json, List<Placeholder> found) {
      var p = of(json);
      if (p.isPresent()) found.add(p.get());
      else if (json instanceof JsonObject o) o.members().values().forEach(v -> collect(v, found));
      else if (json instanceof JsonArray a) a.elements().forEach(v -> collect(v, found));
    }

    /** {@code json} with every placeholder replaced by the UUID text {@code resolve} gives. */
    public static JsonValue substitute(JsonValue json, Function<Placeholder, UUID> resolve) {
      var p = of(json);
      if (p.isPresent()) return new JsonString(resolve.apply(p.get()).toString());
      return switch (json) {
        case JsonObject o -> {
          var members = new LinkedHashMap<String, JsonValue>();
          o.members().forEach((k, v) -> members.put(k, substitute(v, resolve)));
          yield new JsonObject(members);
        }
        case JsonArray a ->
            new JsonArray(a.elements().stream().map(v -> substitute(v, resolve)).toList());
        default -> json;
      };
    }

    @Override
    public String toString() {
      return "{\"" + (input ? INPUT : STEP) + "\": \"" + name + "\"}";
    }
  }
}
