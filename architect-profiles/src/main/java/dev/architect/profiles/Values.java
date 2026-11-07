package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.ValueType.ReferencePolicy;
import java.util.*;
import java.util.function.Supplier;

/**
 * Descriptor-driven traversal of values: references, path access, duplication remapping and the
 * deletion policies. The same traversal serves indexing, usages, delete previews and copy
 * (docs/profile-definition.md), so they cannot disagree about where references are.
 */
public final class Values {
  /** A reference found in an item, with the path and the policies its declaration gives it. */
  public record Reference(
      ValuePath path, UUID target, ReferencePolicy policy, ValueType.CopyPolicy copy) {
    public Reference(ValuePath path, UUID target, ReferencePolicy policy) {
      this(path, target, policy, ValueType.CopyPolicy.KEEP);
    }
  }

  /** The result of removing references to a deleted item from one referrer. */
  public sealed interface Removal {
    record Unchanged() implements Removal {}

    record Updated(Item item) implements Removal {}

    /** The referrer itself must be deleted (a cascading reference). */
    record Cascade(ValuePath path) implements Removal {}

    /** The deletion must be refused (a restricting reference). */
    record Refused(ValuePath path) implements Removal {}
  }

  private Values() {}

  /** Fills structure field defaults recursively and supplies missing IDs on identified members. */
  public static Value withMemberIds(PropertyDescriptor p, Value value, Supplier<UUID> ids) {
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
    var id = struct.memberId();
    if (s.identified() && id == null) id = ids.get();
    return new Struct(id, fields);
  }

  public static List<Reference> references(ProfileEnvironment env, Item item) {
    return references(env, item, () -> {});
  }

  /**
   * Calls {@code visit} before inspecting each property or value, allowing bounded rule traversal.
   */
  static List<Reference> references(ProfileEnvironment env, Item item, Runnable visit) {
    var found = new ArrayList<Reference>();
    for (var p : env.properties(item.stereotype())) {
      visit.run();
      item.get(p.key()).ifPresent(v -> collect(ValuePath.of(p.key()), p, v, found, visit));
    }
    return found;
  }

  private static void collect(
      ValuePath path, PropertyDescriptor p, Value value, List<Reference> out, Runnable visit) {
    if (p.many() && value instanceof Many m) {
      for (int i = 0; i < m.values().size(); i++)
        collectOne(path.index(i), p.type(), m.values().get(i), out, visit);
    } else collectOne(path, p.type(), value, out, visit);
  }

  private static void collectOne(
      ValuePath path, ValueType type, Value value, List<Reference> out, Runnable visit) {
    visit.run();
    if (type instanceof ValueType.Reference r && value instanceof Ref ref)
      out.add(new Reference(path, ref.target(), r.onTargetDeleted(), r.onTargetCopied()));
    else if (type instanceof ValueType.Structure s && value instanceof Struct struct)
      for (var f : s.fields()) {
        visit.run();
        if (struct.fields().containsKey(f.key()))
          collect(path.field(f.key()), f, struct.fields().get(f.key()), out, visit);
      }
  }

  public static Optional<Value> get(Item item, ValuePath path) {
    Value value = item.values().get(path.key());
    for (var segment : path.segments().subList(1, path.segments().size())) {
      if (segment instanceof Integer i && value instanceof Many m && i < m.values().size())
        value = m.values().get(i);
      else if (segment instanceof String f && value instanceof Struct s) value = s.fields().get(f);
      else return Optional.empty();
    }
    return Optional.ofNullable(value);
  }

  /** A copy with the value at {@code path} replaced, or removed when {@code value} is null. */
  public static Item set(Item item, ValuePath path, Value value) {
    var segments = path.segments();
    return item.with(path.key(), replace(item.values().get(path.key()), segments, 1, value));
  }

  private static Value replace(Value current, List<Object> segments, int at, Value value) {
    if (at == segments.size()) return value;
    return switch (segments.get(at)) {
      case Integer i -> {
        if (!(current instanceof Many m) || i >= m.values().size())
          throw new IllegalArgumentException("No list member at " + segments);
        var copy = new ArrayList<>(m.values());
        var replaced = replace(copy.get(i), segments, at + 1, value);
        if (replaced == null) copy.remove((int) i);
        else copy.set(i, replaced);
        // Absent has one spelling: a list that loses its last member becomes absent.
        yield copy.isEmpty() ? null : new Many(copy);
      }
      case String f -> {
        if (!(current instanceof Struct s))
          throw new IllegalArgumentException("No structure at " + segments);
        yield s.with(f, replace(s.fields().get(f), segments, at + 1, value));
      }
      default -> throw new IllegalArgumentException("Invalid segment");
    };
  }

  /**
   * Remaps references to copied items and gives identified members new IDs, as duplication does:
   * references to items outside the copied set are kept (docs/architecture.md).
   */
  public static Item remap(
      ProfileEnvironment env, Item item, Map<UUID, UUID> copies, Supplier<UUID> memberIds) {
    var result = new TreeMap<String, Value>();
    for (var p : env.properties(item.stereotype()))
      item.get(p.key()).ifPresent(v -> result.put(p.key(), remap(p, v, copies, memberIds)));
    return new Item(
        copies.getOrDefault(item.id(), item.id()),
        item.ownerId() == null ? null : copies.getOrDefault(item.ownerId(), item.ownerId()),
        item.ownerRole(),
        item.order(),
        item.stereotype(),
        result,
        item.extensions());
  }

  private static Value remap(
      PropertyDescriptor p, Value value, Map<UUID, UUID> copies, Supplier<UUID> memberIds) {
    if (p.many() && value instanceof Many m)
      return new Many(
          m.values().stream().map(v -> remapOne(p.type(), v, copies, memberIds)).toList());
    return remapOne(p.type(), value, copies, memberIds);
  }

  private static Value remapOne(
      ValueType type, Value value, Map<UUID, UUID> copies, Supplier<UUID> memberIds) {
    if (type instanceof ValueType.Reference && value instanceof Ref r)
      return new Ref(copies.getOrDefault(r.target(), r.target()));
    if (type instanceof ValueType.Structure s && value instanceof Struct struct) {
      var fields = new TreeMap<String, Value>();
      for (var f : s.fields())
        if (struct.fields().containsKey(f.key()))
          fields.put(f.key(), remap(f, struct.fields().get(f.key()), copies, memberIds));
      return new Struct(s.identified() ? memberIds.get() : null, fields);
    }
    return value;
  }

  /**
   * Applies the declared policies to the references of {@code item} to a deleted {@code target}. A
   * cascading reference inside a list of structures removes that member; at the top level it
   * deletes the referrer.
   */
  public static Removal removeReferencesTo(ProfileEnvironment env, Item item, UUID target) {
    return removeReferencesTo(env, item, target, false);
  }

  /**
   * When {@code deferRestrictions} is true, leaves restricting references in place. A deletion
   * planner can then compute the complete cascade before checking references of surviving items.
   */
  public static Removal removeReferencesTo(
      ProfileEnvironment env, Item item, UUID target, boolean deferRestrictions) {
    var refs = references(env, item).stream().filter(r -> r.target().equals(target)).toList();
    if (refs.isEmpty()) return new Removal.Unchanged();
    for (var r : refs)
      if (!deferRestrictions && r.policy() == ReferencePolicy.RESTRICT)
        return new Removal.Refused(r.path());
    var updated = item;
    // Remove from the end so earlier list positions stay valid.
    for (var r : refs.reversed()) {
      if (r.policy() == ReferencePolicy.RESTRICT) continue;
      var path = r.path();
      if (r.policy() == ReferencePolicy.CASCADE) {
        var member = memberOf(path);
        if (member.isEmpty()) return new Removal.Cascade(path);
        updated = set(updated, member.get(), null);
      } else updated = set(updated, path, null);
    }
    return new Removal.Updated(updated);
  }

  /** The innermost list member containing {@code path}, if the reference is inside one. */
  private static Optional<ValuePath> memberOf(ValuePath path) {
    var segments = path.segments();
    for (int i = segments.size() - 1; i > 0; i--)
      if (segments.get(i) instanceof Integer && i < segments.size() - 1)
        return Optional.of(new ValuePath(segments.subList(0, i + 1)));
    return Optional.empty();
  }
}
