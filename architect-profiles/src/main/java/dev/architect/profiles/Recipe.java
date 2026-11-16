package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;
import java.util.function.Function;

/**
 * A creation recipe (docs/profile-definition.md): declared element inputs and an atomic sequence of
 * {@link Step.Create} and {@link Step.Place} steps. Palette tools, keyboard creation and drag and
 * drop all run recipes, so compound creation is one transaction with profile-defined defaults.
 *
 * <p>A value to set is JSON decoded against the property's type, in which {@code {"$input": id}}
 * and {@code {"$step": as}} stand, at any depth, for a reference to an input element or to an item
 * an earlier step created. An array element {@code {"$each": id, "value": template}} stands for one
 * copy of the template per element bound to the repeating input {@code id}, in which {@code
 * {"$input": id}} is that element: one association end per class an N-ary association joins.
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
   * a new class is drawn in, the operand a message is drawn in). An input binds from {@code min} to
   * {@code max} elements, {@code max} null for no limit; one that may bind more than one is
   * repeating and is used through {@code $each}.
   */
  public record Input(
      String id, String label, Set<StereotypeId> targets, boolean context, int min, Integer max) {
    public Input {
      targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    }

    public Input(String id, String label, Set<StereotypeId> targets, boolean context) {
      this(id, label, targets, context, 1, 1);
    }

    public Input(String id, String label, Set<StereotypeId> targets) {
      this(id, label, targets, false);
    }

    /** Whether the input may bind more than one element. */
    public boolean repeating() {
      return max == null || max > 1;
    }

    /** Whether {@code count} elements are more than the input takes. */
    public boolean full(int count) {
      return max != null && count >= max;
    }

    /** The bounds as UML writes a multiplicity: {@code 1}, {@code 2..*}, {@code 2..4}. */
    public String multiplicity() {
      if (max != null && max == min) return String.valueOf(min);
      return min + ".." + (max == null ? "*" : max);
    }
  }

  /**
   * The stereotype of the first item a step places, else of the first one created: the shape a host
   * view would hold. A recipe may create an item only to refer to it, as a UML provided interface
   * tool creates the interface its placed realization names.
   */
  public Optional<StereotypeId> shown() {
    var created = new HashMap<String, StereotypeId>();
    for (var step : steps)
      switch (step) {
        case Step.Create c -> created.put(c.as(), c.stereotype());
        case Step.Place p -> {
          if (p.item() != null && created.containsKey(p.item()))
            return Optional.of(created.get(p.item()));
        }
      }
    return steps.stream()
        .filter(Step.Create.class::isInstance)
        .map(s -> ((Step.Create) s).stereotype())
        .findFirst();
  }

  public sealed interface Step {
    /**
     * Creates an item named {@code as} for later steps, owned by the element or item {@code owner}
     * stands for, with {@code set} values by property key. A {@code reuse} step may be given an
     * existing item of its stereotype instead, which later steps then refer to: a UML provided
     * interface tool realizes an interface the model already has, or a new one. A {@code match}
     * step creates nothing when its owner already holds an item of its stereotype with the {@code
     * set} values; later steps refer to that item: a provided interface tool shows the realization
     * a class already has instead of repeating it.
     */
    record Create(
        String as,
        StereotypeId stereotype,
        Placeholder owner,
        String ownerRole,
        SortedMap<String, JsonValue> set,
        boolean reuse,
        boolean match)
        implements Step {
      public Create {
        set = Collections.unmodifiableSortedMap(new TreeMap<>(set));
      }

      public Create(
          String as,
          StereotypeId stereotype,
          Placeholder owner,
          String ownerRole,
          SortedMap<String, JsonValue> set,
          boolean reuse) {
        this(as, stereotype, owner, ownerRole, set, reuse, false);
      }

      public Create(
          String as,
          StereotypeId stereotype,
          Placeholder owner,
          String ownerRole,
          SortedMap<String, JsonValue> set) {
        this(as, stereotype, owner, ownerRole, set, false);
      }
    }

    /**
     * Shows the created item {@code item} on the diagram with a presentation, or with {@code
     * existing} an existing library item ({@code {"place": {"$item": id}}}): SysML's {@code start}
     * and {@code done} actions every action inherits.
     */
    record Place(String item, UUID existing, String presentation) implements Step {
      public Place(String item, String presentation) {
        this(item, null, presentation);
      }
    }
  }

  /** {@code {"$each": input, "value": template}}, an element of a JSON array. */
  public record Each(String input, JsonValue value) {
    public static final String EACH = "$each";
    public static final String VALUE = "value";

    /** The repetition {@code json} is, if it is one. */
    public static Optional<Each> of(JsonValue json) {
      if (json instanceof JsonObject o
          && o.members().size() == 2
          && o.members().get(EACH) instanceof JsonString input
          && o.members().containsKey(VALUE))
        return Optional.of(new Each(input.value(), o.members().get(VALUE)));
      return Optional.empty();
    }

    /** Every repetition in {@code json}, outermost first. */
    public static List<Each> in(JsonValue json) {
      var found = new ArrayList<Each>();
      collect(json, found);
      return found;
    }

    private static void collect(JsonValue json, List<Each> found) {
      switch (json) {
        case JsonObject o -> o.members().values().forEach(v -> collect(v, found));
        case JsonArray a -> {
          for (var v : a.elements()) {
            var each = of(v);
            if (each.isPresent()) {
              found.add(each.get());
              collect(each.get().value(), found);
            } else collect(v, found);
          }
        }
        default -> {}
      }
    }

    /**
     * {@code json} with each repetition replaced by one copy of its template per element {@code
     * elements} gives for its input, the input's placeholder in a copy replaced by that element's
     * UUID text.
     */
    public static JsonValue expand(JsonValue json, Function<String, List<UUID>> elements) {
      return switch (json) {
        case JsonObject o -> {
          var members = new LinkedHashMap<String, JsonValue>();
          o.members().forEach((k, v) -> members.put(k, expand(v, elements)));
          yield new JsonObject(members);
        }
        case JsonArray a -> {
          var out = new ArrayList<JsonValue>();
          for (var v : a.elements()) {
            var each = of(v);
            if (each.isEmpty()) out.add(expand(v, elements));
            else
              for (var element : elements.apply(each.get().input()))
                out.add(
                    expand(
                        Placeholder.substitute(
                            each.get().value(),
                            p -> p.input() && p.name().equals(each.get().input()) ? element : null),
                        elements));
          }
          yield new JsonArray(out);
        }
        default -> json;
      };
    }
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

    /**
     * {@code json} with every placeholder replaced by the UUID text {@code resolve} gives; one it
     * gives null for is kept.
     */
    public static JsonValue substitute(JsonValue json, Function<Placeholder, UUID> resolve) {
      var p = of(json);
      if (p.isPresent()) {
        var id = resolve.apply(p.get());
        return id == null ? json : new JsonString(id.toString());
      }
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
