package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import java.util.*;
import java.util.function.Supplier;

/**
 * A toolkit-independent property form generated from a stereotype's descriptors: scalar fields,
 * enumeration choices, reference pickers offering only valid targets, collections that add, remove
 * and reorder members, and nested structures. Owner-derived and derived values are shown read-only.
 * A Swing or MCP client renders the same field tree; edits go through {@link #set}, {@link #add},
 * {@link #remove} and {@link #move} and are checked by {@link Conformance}
 * (docs/profile-definition.md). The desktop adopts it in milestone 3.
 */
public final class Forms {
  public sealed interface Field {
    ValuePath path();

    String label();
  }

  public record Scalar(
      ValuePath path, String label, ValueType.Primitive type, Value value, boolean editable)
      implements Field {}

  public record Choice(ValuePath path, String label, List<String> literals, Value value)
      implements Field {}

  public record Picker(
      ValuePath path, String label, List<UUID> candidates, Value value, boolean editable)
      implements Field {}

  public record Collection(
      ValuePath path, String label, List<Field> members, boolean canAdd, boolean ordered)
      implements Field {
    public Collection {
      members = List.copyOf(members);
    }
  }

  public record Group(ValuePath path, String label, UUID memberId, List<Field> fields)
      implements Field {
    public Group {
      fields = List.copyOf(fields);
    }
  }

  /**
   * The result of an edit: the edited item and its value and structural findings; reject the edit
   * if there are any.
   */
  public record Edit(Item item, List<Finding> problems) {}

  private final ProfileEnvironment env;
  private final ItemLookup model;

  public Forms(ProfileEnvironment env, ItemLookup model) {
    this.env = env;
    this.model = model;
  }

  public List<Field> form(Item item) {
    var ownerDerived = Conformance.ownerDerivedPaths(env, item.stereotype());
    var fields = new ArrayList<Field>();
    for (var p : env.properties(item.stereotype())) {
      // A derived property shows the value its derivation computes, e.g. UML's applied stereotypes.
      var value = env.value(model, item, p.key()).orElse(null);
      fields.add(field(item, ValuePath.of(p.key()), p, value, ownerDerived));
    }
    return fields;
  }

  private Field field(
      Item item, ValuePath path, PropertyDescriptor p, Value value, Set<String> derived) {
    if (p.many()) {
      var members = new ArrayList<Field>();
      var values = value instanceof Many m ? m.values() : List.<Value>of();
      for (int i = 0; i < values.size(); i++)
        members.add(single(item, path.index(i), p, values.get(i), derived));
      boolean canAdd = !p.derived() && (p.upper() == -1 || values.size() < p.upper());
      return new Collection(path, p.label(), members, canAdd, p.ordered());
    }
    return single(item, path, p, value, derived);
  }

  private Field single(
      Item item, ValuePath path, PropertyDescriptor p, Value value, Set<String> derived) {
    boolean ownerDerived = derived.contains(path.toString());
    boolean editable = !p.derived() && !ownerDerived;
    return switch (p.type()) {
      case ValueType.Primitive t -> new Scalar(path, p.label(), t, value, editable);
      case ValueType.Enumeration e -> new Choice(path, p.label(), e.literals(), value);
      case ValueType.Reference r ->
          new Picker(
              path,
              p.label(),
              editable ? candidates(r) : List.of(),
              ownerDerived && item.ownerId() != null ? new Ref(item.ownerId()) : value,
              editable);
      case ValueType.Structure s -> {
        var struct = value instanceof Struct v ? v : null;
        var fields = new ArrayList<Field>();
        for (var f : s.fields())
          fields.add(
              field(
                  item,
                  path.field(f.key()),
                  f,
                  struct == null ? null : struct.fields().get(f.key()),
                  derived));
        yield new Group(path, p.label(), struct == null ? null : struct.memberId(), fields);
      }
    };
  }

  private List<UUID> candidates(ValueType.Reference r) {
    return model.items().stream()
        .filter(i -> env.isAnyOf(i.stereotype(), r.targets()))
        .map(Item::id)
        .toList();
  }

  public Edit set(Item item, ValuePath path, Value value) {
    return checked(Values.set(item, path, value));
  }

  /**
   * Appends a new member to the collection at {@code path}: the declared default, or a structure of
   * field defaults with a new member ID when the structure is identified.
   */
  public Edit add(Item item, ValuePath path, Supplier<UUID> memberIds) {
    var p = descriptor(item, path);
    var current = Values.get(item, path).orElse(new Many(List.of()));
    if (!(current instanceof Many m)) throw new IllegalArgumentException(path + " is not a list");
    var members = new ArrayList<>(m.values());
    members.add(defaultValue(p, memberIds));
    return checked(Values.set(item, path, new Many(members)));
  }

  public Edit remove(Item item, ValuePath memberPath) {
    return checked(Values.set(item, memberPath, null));
  }

  public Edit move(Item item, ValuePath memberPath, int newIndex) {
    var list = memberPath.parent();
    var members = new ArrayList<>(((Many) Values.get(item, list).orElseThrow()).values());
    var moved = members.remove((int) (Integer) memberPath.last());
    members.add(newIndex, moved);
    return checked(Values.set(item, list, new Many(members)));
  }

  private Edit checked(Item edited) {
    var problems =
        new Conformance(env, model.with(List.of(edited)))
            .check(edited).stream().filter(Finding::blocking).toList();
    return new Edit(edited, problems);
  }

  private Value defaultValue(PropertyDescriptor p, Supplier<UUID> memberIds) {
    if (p.defaultValue() != null) return p.defaultValue();
    if (p.type() instanceof ValueType.Structure s) {
      var fields = new TreeMap<String, Value>();
      for (var f : s.fields()) if (f.defaultValue() != null) fields.put(f.key(), f.defaultValue());
      return new Struct(s.identified() ? memberIds.get() : null, fields);
    }
    return switch (p.type()) {
      case ValueType.Primitive t ->
          switch (t) {
            case TEXT -> new Text("");
            case BOOLEAN -> new Bool(false);
            case INTEGER -> Int.of(0);
            case DECIMAL -> new Decimal(java.math.BigDecimal.ZERO);
          };
      case ValueType.Enumeration e -> new Literal(e.literals().getFirst());
      default -> throw new IllegalArgumentException("No default for " + p.key());
    };
  }

  private PropertyDescriptor descriptor(Item item, ValuePath path) {
    var p = env.property(item.stereotype(), path.key()).orElseThrow();
    for (var segment : path.segments().subList(1, path.segments().size()))
      if (segment instanceof String f) p = ((ValueType.Structure) p.type()).field(f).orElseThrow();
    return p;
  }
}
