package dev.architect.commands.generic;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Sets the value at {@code path} of an item ({@code name}, {@code endpoints[1].port}), or removes
 * it when {@code value} is null: an optional property becomes absent, a list member is dropped.
 * Only declared properties can be set; identified structures get member IDs; the result is checked
 * by the transaction's validation. When the change moves an ordered item to another order group (a
 * new membership reference such as a message's enclosing fragment), it is appended to that group,
 * and when it changes a connection end, edge views are re-attached or removed in the same
 * transaction.
 */
public record SetValue(UUID item, ValuePath path, Value value) implements Edit {
  public SetValue {
    Objects.requireNonNull(item);
    Objects.requireNonNull(path);
  }

  public static SetValue of(UUID item, String path, Value value) {
    return new SetValue(item, ValuePath.parse(path), value);
  }

  @Override
  public void execute(EditScope scope) {
    var before = scope.require(item);
    var p = scope.property(before.stereotype(), path.key());
    if (p.derived()) throw Reject.of(Reject.INVALID_VALUE, path.key() + " is derived", item);
    var v = value;
    if (v != null && path.segments().size() == 1) v = scope.withMemberIds(p, v);
    else if (v instanceof Value.Struct || v instanceof Value.Many) {
      var field = field(p, path);
      if (field != null) v = scope.withMemberIds(field, v);
    }
    Item after;
    try {
      after = Values.set(before, path, v);
    } catch (IllegalArgumentException e) {
      throw Reject.of(Reject.INVALID_VALUE, e.getMessage(), item);
    }
    if (after.equals(before)) return;
    var was = scope.snapshot();
    scope.put(after);
    var keyed = Support.rekey(scope, was, before, after);
    if (!keyed.equals(after)) scope.put(keyed);
    if (scope.env().isConnection(before.stereotype())) Support.repairEdges(scope, item);
  }

  /** The descriptor of the structure field a nested path ends at, if it names one. */
  private static PropertyDescriptor field(PropertyDescriptor p, ValuePath path) {
    var current = p;
    for (var segment : path.segments().subList(1, path.segments().size())) {
      if (segment instanceof Integer) continue;
      if (!(current.type() instanceof ValueType.Structure s)) return null;
      var f = s.field((String) segment);
      if (f.isEmpty()) return null;
      current = f.get();
    }
    return path.last() instanceof Integer
        ? new PropertyDescriptor(
            current.key(), current.label(), current.type(), 1, 1, false, null, false, null)
        : current;
  }

  @Override
  public String label() {
    return "Set " + path;
  }
}
