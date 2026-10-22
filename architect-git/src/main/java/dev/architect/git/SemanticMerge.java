package dev.architect.git;

import dev.architect.git.RecordFields.Path;
import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.storage.FormatException;
import java.util.*;

/**
 * Pure, headless three-way merge of model snapshots by stable ID, field by field.
 *
 * <ul>
 *   <li>A record changed on one side only takes that side; identical changes are kept once.
 *   <li>A record changed on both sides merges field by field: disjoint field changes combine (a
 *       rename and a visibility change of one class merge, where line-based Git conflicts).
 *   <li>The same field changed differently is a conflict ({@link Conflict.Kind#OWNER} for competing
 *       moves, {@link Conflict.Kind#ORDER} for competing positions in an ordered list).
 *   <li>Delete on one side and change on the other is a conflict; for a diagram, a change to any of
 *       its views counts as a change of the diagram.
 *   <li>Independent additions of elements and views are preserved.
 * </ul>
 *
 * Nothing is chosen silently: a conflict is decided only by an explicit {@link Resolution}. The
 * merged state is validated afterwards (see {@link MergeResult.Resolved}), which also catches
 * conflicts that are not visible per record, such as two moves forming an ownership cycle.
 */
public final class SemanticMerge {
  private SemanticMerge() {}

  /**
   * Merges {@code ours} and {@code theirs}, which both descend from {@code base}.
   *
   * @throws IllegalArgumentException if the snapshots are not of the same model
   */
  public static MergeResult merge(ModelSnapshot base, ModelSnapshot ours, ModelSnapshot theirs) {
    if (!base.modelId().equals(ours.modelId()) || !base.modelId().equals(theirs.modelId()))
      throw new IllegalArgumentException(
          "The three revisions are not the same model (model IDs differ)");
    var settled = new TreeMap<RecordRef, Object>();
    var items = new ArrayList<MergeResult.Item>();
    var handled = new HashSet<RecordRef>();

    var diagramIds = new TreeSet<UUID>(base.diagrams().keySet());
    diagramIds.addAll(ours.diagrams().keySet());
    diagramIds.addAll(theirs.diagrams().keySet());
    for (var id : diagramIds) {
      var b = records(base, id);
      var o = records(ours, id);
      var t = records(theirs, id);
      boolean inBase = base.diagrams().containsKey(id);
      boolean oursDeleted = inBase && !ours.diagrams().containsKey(id);
      boolean theirsDeleted = inBase && !theirs.diagrams().containsKey(id);
      if (oursDeleted == theirsDeleted) continue; // Both kept or both deleted: merge per record.
      var editor = oursDeleted ? t : o;
      if (editor.equals(b)) continue; // The other side left it unchanged: the deletion applies.
      handled.addAll(b.keySet());
      handled.addAll(o.keySet());
      handled.addAll(t.keySet());
      var ref = RecordRef.diagram(id);
      var affected = new ArrayList<UUID>(List.of(id));
      for (var side : List.of(b, o, t))
        for (var value : side.values()) {
          if (value instanceof DiagramNode n) affected.add(n.elementId());
          if (value instanceof DiagramEdge e) affected.add(e.elementId());
        }
      var label = label(ref, base, ours, theirs);
      var conflict =
          new Conflict(
              ref.path(),
              Conflict.Kind.DIAGRAM_DELETE_EDIT,
              ref,
              null,
              label,
              diagramJson(base, id),
              diagramJson(ours, id),
              diagramJson(theirs, id),
              diagramText(b, b),
              diagramText(b, o),
              diagramText(b, t),
              affected);
      items.add(new MergeResult.DiagramItem(conflict, b, o, t));
    }

    var refs = new TreeSet<RecordRef>(RecordRef.all(base));
    refs.addAll(RecordRef.all(ours));
    refs.addAll(RecordRef.all(theirs));
    refs.removeAll(handled);
    for (var ref : refs) {
      var b = ref.value(base);
      var o = ref.value(ours);
      var t = ref.value(theirs);
      Object result;
      if (Objects.equals(o, t) || Objects.equals(t, b)) result = o;
      else if (Objects.equals(o, b)) result = t;
      else if (o == null || t == null || b == null) {
        var kind = b == null ? Conflict.Kind.ADD_ADD : Conflict.Kind.DELETE_EDIT;
        items.add(recordConflict(kind, ref, base, ours, theirs, null));
        continue;
      } else {
        var merged = mergeFields(ref, base, ours, theirs);
        if (merged.conflicts().isEmpty()) {
          try {
            result = RecordFields.decode(ref, merged.fields());
          } catch (FormatException e) {
            items.add(
                recordConflict(
                    Conflict.Kind.INVALID_COMBINATION, ref, base, ours, theirs, e.getMessage()));
            continue;
          }
        } else {
          items.add(merged);
          continue;
        }
      }
      if (result != null) settled.put(ref, result);
    }
    return new MergeResult(base, ours, theirs, settled, items);
  }

  private static MergeResult.FieldItem mergeFields(
      RecordRef ref, ModelSnapshot base, ModelSnapshot ours, ModelSnapshot theirs) {
    var fb = RecordFields.of(ref.value(base));
    var fo = RecordFields.of(ref.value(ours));
    var ft = RecordFields.of(ref.value(theirs));
    var paths = new LinkedHashSet<Path>(fo.keySet());
    paths.addAll(ft.keySet());
    paths.addAll(fb.keySet());
    var fields = new LinkedHashMap<Path, JsonValue>();
    var conflicts = new ArrayList<Conflict>();
    var label = label(ref, base, ours, theirs);
    for (var path : paths) {
      var b = fb.get(path);
      var o = fo.get(path);
      var t = ft.get(path);
      JsonValue result;
      if (Objects.equals(o, t) || Objects.equals(t, b)) result = o;
      else if (Objects.equals(o, b)) result = t;
      else {
        var kind =
            switch (path.first()) {
              case "ownerId" -> Conflict.Kind.OWNER;
              case "order" -> Conflict.Kind.ORDER;
              default -> Conflict.Kind.PROPERTY;
            };
        var affected = new ArrayList<UUID>(subjects(ref, base, ours, theirs));
        for (var v : new JsonValue[] {b, o, t}) idOf(v).ifPresent(affected::add);
        conflicts.add(
            new Conflict(
                ref.path() + "#" + path,
                kind,
                ref,
                path.toString(),
                label,
                b,
                o,
                t,
                ModelText.value(base, b),
                ModelText.value(ours, o),
                ModelText.value(theirs, t),
                affected));
        fields.put(path, null); // Placeholder keeps the schema position.
        continue;
      }
      if (result != null) fields.put(path, result);
    }
    return new MergeResult.FieldItem(ref, fields, conflicts);
  }

  private static MergeResult.RecordItem recordConflict(
      Conflict.Kind kind,
      RecordRef ref,
      ModelSnapshot base,
      ModelSnapshot ours,
      ModelSnapshot theirs,
      String reason) {
    var b = ref.value(base);
    var o = ref.value(ours);
    var t = ref.value(theirs);
    var conflict =
        new Conflict(
            ref.path(),
            kind,
            ref,
            null,
            label(ref, base, ours, theirs) + (reason == null ? "" : " (" + reason + ")"),
            b == null ? null : RecordFields.encode(b),
            o == null ? null : RecordFields.encode(o),
            t == null ? null : RecordFields.encode(t),
            recordText(base, b, base, b),
            recordText(base, b, ours, o),
            recordText(base, b, theirs, t),
            subjects(ref, base, ours, theirs));
    return new MergeResult.RecordItem(conflict, b, o, t);
  }

  /** The record's element or diagram, and for views also the element they show. */
  private static List<UUID> subjects(
      RecordRef ref, ModelSnapshot base, ModelSnapshot ours, ModelSnapshot theirs) {
    var ids = new ArrayList<UUID>();
    switch (ref.type()) {
      case ELEMENT, DIAGRAM -> ids.add(ref.id());
      case NODE, EDGE -> {
        ids.add(ref.diagramId());
        for (var s : List.of(base, ours, theirs)) {
          var v = ref.value(s);
          if (v instanceof DiagramNode n) ids.add(n.elementId());
          if (v instanceof DiagramEdge e) ids.add(e.elementId());
        }
      }
      case MANIFEST -> {}
    }
    return ids;
  }

  private static Optional<UUID> idOf(JsonValue value) {
    if (value instanceof JsonValue.JsonString s && s.value().length() == 36)
      try {
        return Optional.of(UUID.fromString(s.value()));
      } catch (IllegalArgumentException e) {
        return Optional.empty();
      }
    return Optional.empty();
  }

  /** The record's kind and label from the common ancestor, else from the side that has it. */
  static String label(RecordRef ref, ModelSnapshot base, ModelSnapshot ours, ModelSnapshot theirs) {
    for (var s : List.of(base, ours, theirs)) {
      var v = ref.value(s);
      if (v != null) return ModelText.kind(v) + " " + ModelText.label(s, v);
    }
    return ref.path();
  }

  /** "(deleted)" or "(absent)", the whole record if new, else the fields changed from base. */
  private static String recordText(
      ModelSnapshot baseSnapshot, Object base, ModelSnapshot side, Object value) {
    if (value == null) return base == null ? "(absent)" : "(deleted)";
    var fields = RecordFields.of(value);
    var before = RecordFields.of(base);
    var parts = new ArrayList<String>();
    for (var e : fields.entrySet())
      if (base == null || !Objects.equals(before.get(e.getKey()), e.getValue()))
        parts.add(e.getKey() + " " + ModelText.value(side, e.getValue()));
    for (var path : before.keySet())
      if (base != null && !fields.containsKey(path)) parts.add(path + " (removed)");
    if (base != null && parts.isEmpty()) return "(unchanged)";
    return (base == null ? "" : "changed ") + String.join(", ", parts);
  }

  /** A diagram's metadata and view records in one snapshot. */
  static Map<RecordRef, Object> records(ModelSnapshot snapshot, UUID diagramId) {
    var out = new TreeMap<RecordRef, Object>();
    var diagram = snapshot.diagrams().get(diagramId);
    if (diagram != null) out.put(RecordRef.diagram(diagramId), diagram);
    for (var n : snapshot.nodes().values())
      if (n.diagramId().equals(diagramId)) out.put(RecordRef.of(n), n);
    for (var e : snapshot.edges().values())
      if (e.diagramId().equals(diagramId)) out.put(RecordRef.of(e), e);
    return out;
  }

  private static JsonValue diagramJson(ModelSnapshot snapshot, UUID id) {
    var d = snapshot.diagrams().get(id);
    return d == null ? null : RecordFields.encode(d);
  }

  private static String diagramText(Map<RecordRef, Object> base, Map<RecordRef, Object> side) {
    if (side.isEmpty()) return "(deleted)";
    if (side.equals(base)) return "(unchanged)";
    int added = 0, changed = 0, removed = 0;
    for (var e : side.entrySet())
      if (!base.containsKey(e.getKey())) added++;
      else if (!base.get(e.getKey()).equals(e.getValue())) changed++;
    for (var key : base.keySet()) if (!side.containsKey(key)) removed++;
    return added + " record(s) added, " + changed + " changed, " + removed + " removed";
  }
}
