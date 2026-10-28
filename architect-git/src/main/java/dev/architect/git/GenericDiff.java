package dev.architect.git;

import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profiles.model.*;
import dev.architect.storage.*;
import java.util.*;
import java.util.function.Function;

/**
 * The differences between two format-2 states of one model by stable identity: the profile binding,
 * records added and deleted, and for changed records each changed value by path. Structured members
 * are addressed by member ID ({@code properties.endpoints[$id=…].port}), not by position, so
 * reordering a list is one change of its order and editing a member is a change of that member.
 */
public record GenericDiff(List<Change> changes) {
  public enum Kind {
    ADDED,
    DELETED,
    MODIFIED
  }

  /** One changed value; null means absent. */
  public record FieldChange(String path, JsonValue before, JsonValue after) {}

  /**
   * One changed record; {@code path} is its model-relative file, {@code id} the model ID for the
   * binding (path {@code profiles/lock.json}).
   */
  public record Change(
      String path, UUID id, Kind kind, boolean presentation, List<FieldChange> fields) {
    public Change {
      fields = List.copyOf(fields);
    }
  }

  public GenericDiff {
    changes = List.copyOf(changes);
  }

  public static GenericDiff between(Snapshot before, Snapshot after) {
    var out = new ArrayList<Change>();
    if (!before.binding().equals(after.binding()))
      out.add(
          new Change(
              GenericLayout.LOCK,
              after.modelId(),
              Kind.MODIFIED,
              false,
              fields(
                  GenericCodec.encode(before.manifest()), GenericCodec.encode(after.manifest()))));
    diff(
        before.itemMap(),
        after.itemMap(),
        i -> ModelLayout.element(i.id()),
        false,
        i -> GenericCodec.encode(before.environment(), i),
        i -> GenericCodec.encode(after.environment(), i),
        out);
    diff(
        before.diagrams(),
        after.diagrams(),
        d -> ModelLayout.diagram(d.id()),
        true,
        GenericCodec::encode,
        GenericCodec::encode,
        out);
    diff(
        before.nodes(),
        after.nodes(),
        n -> ModelLayout.node(n.diagramId(), n.id()),
        true,
        GenericCodec::encode,
        GenericCodec::encode,
        out);
    diff(
        before.edges(),
        after.edges(),
        e -> ModelLayout.edge(e.diagramId(), e.id()),
        true,
        GenericCodec::encode,
        GenericCodec::encode,
        out);
    return new GenericDiff(out);
  }

  public boolean isEmpty() {
    return changes.isEmpty();
  }

  private static <T> void diff(
      Map<UUID, T> before,
      Map<UUID, T> after,
      Function<T, String> path,
      boolean presentation,
      Function<T, JsonValue> encodeBefore,
      Function<T, JsonValue> encodeAfter,
      List<Change> out) {
    var ids = new TreeSet<UUID>(before.keySet());
    ids.addAll(after.keySet());
    for (var id : ids) {
      var b = before.get(id);
      var a = after.get(id);
      if (Objects.equals(a, b)) continue;
      if (b == null) out.add(new Change(path.apply(a), id, Kind.ADDED, presentation, List.of()));
      else if (a == null)
        out.add(new Change(path.apply(b), id, Kind.DELETED, presentation, List.of()));
      else {
        var fields = fields(encodeBefore.apply(b), encodeAfter.apply(a));
        if (!fields.isEmpty())
          out.add(new Change(path.apply(a), id, Kind.MODIFIED, presentation, fields));
      }
    }
  }

  /** The changed leaves of two records, objects by key and identified lists by member ID. */
  static List<FieldChange> fields(JsonValue before, JsonValue after) {
    var out = new ArrayList<FieldChange>();
    compare("", before, after, out);
    return out;
  }

  private static void compare(
      String path, JsonValue before, JsonValue after, List<FieldChange> out) {
    if (Objects.equals(before, after)) return;
    if (before instanceof JsonObject b && after instanceof JsonObject a) {
      var keys = new TreeSet<String>(b.members().keySet());
      keys.addAll(a.members().keySet());
      for (var k : keys)
        compare(path.isEmpty() ? k : path + "." + k, b.members().get(k), a.members().get(k), out);
      return;
    }
    if (before instanceof JsonArray b
        && after instanceof JsonArray a
        && JsonMerge.identified(b)
        && JsonMerge.identified(a)) {
      var bm = members(b);
      var am = members(a);
      var ids = new TreeSet<String>(bm.keySet());
      ids.addAll(am.keySet());
      for (var id : ids) compare(path + "[$id=" + id + "]", bm.get(id), am.get(id), out);
      var common = new ArrayList<>(bm.keySet());
      common.retainAll(am.keySet());
      var afterOrder = new ArrayList<>(am.keySet());
      afterOrder.retainAll(bm.keySet());
      if (!common.equals(afterOrder)) out.add(new FieldChange(path + "[order]", ids(b), ids(a)));
      return;
    }
    out.add(new FieldChange(path, before, after));
  }

  private static LinkedHashMap<String, JsonValue> members(JsonArray array) {
    var out = new LinkedHashMap<String, JsonValue>();
    for (var e : array.elements())
      out.put(((JsonString) ((JsonObject) e).members().get(JsonMerge.MEMBER_ID)).value(), e);
    return out;
  }

  private static JsonValue ids(JsonArray array) {
    return new JsonArray(
        members(array).keySet().stream().map(id -> (JsonValue) new JsonString(id)).toList());
  }
}
