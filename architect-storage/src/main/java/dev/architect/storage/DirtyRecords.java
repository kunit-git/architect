package dev.architect.storage;

import dev.architect.model.*;
import dev.architect.model.json.StrictJson;
import java.util.*;
import java.util.function.Function;

/**
 * Computes the file changes between two snapshots: only records whose value changed are encoded and
 * written; removed records are deleted. Unchanged records are never re-encoded.
 */
public final class DirtyRecords {
  private DirtyRecords() {}

  /** Model-relative path to new canonical bytes, or to null for a deletion, sorted by path. */
  public static SortedMap<String, byte[]> between(ModelSnapshot base, ModelSnapshot next) {
    var changes = new TreeMap<String, byte[]>();
    if (base == null || !base.manifest().equals(next.manifest()))
      changes.put(ModelLayout.MANIFEST, StrictJson.write(RecordCodec.encode(next.manifest())));
    diff(
        base == null ? Map.of() : base.elements(),
        next.elements(),
        e -> ModelLayout.element(e.id()),
        RecordCodec::encode,
        changes);
    diff(
        base == null ? Map.of() : base.diagrams(),
        next.diagrams(),
        d -> ModelLayout.diagram(d.id()),
        RecordCodec::encode,
        changes);
    diff(
        base == null ? Map.of() : base.nodes(),
        next.nodes(),
        n -> ModelLayout.node(n.diagramId(), n.id()),
        RecordCodec::encode,
        changes);
    diff(
        base == null ? Map.of() : base.edges(),
        next.edges(),
        e -> ModelLayout.edge(e.diagramId(), e.id()),
        RecordCodec::encode,
        changes);
    return changes;
  }

  private static <T> void diff(
      Map<UUID, T> before,
      Map<UUID, T> after,
      Function<T, String> path,
      Function<T, dev.architect.model.json.JsonValue> encode,
      Map<String, byte[]> changes) {
    for (var entry : after.entrySet()) {
      var old = before.get(entry.getKey());
      if (entry.getValue().equals(old)) continue;
      if (old != null && !path.apply(old).equals(path.apply(entry.getValue())))
        changes.put(path.apply(old), null);
      changes.put(path.apply(entry.getValue()), StrictJson.write(encode.apply(entry.getValue())));
    }
    for (var entry : before.entrySet())
      if (!after.containsKey(entry.getKey()))
        changes.putIfAbsent(path.apply(entry.getValue()), null);
  }

  /** Canonical bytes of every record in a snapshot, by path. */
  public static SortedMap<String, byte[]> all(ModelSnapshot snapshot) {
    return between(null, snapshot);
  }
}
