package dev.architect.git;

import dev.architect.model.json.JsonValue;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.storage.*;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import java.util.function.Function;

/**
 * Pure, headless three-way merge of format-2 snapshots by stable identity (PLAN_PROFILE.md §7):
 * items, diagrams and views by ID, then field by field through {@link JsonMerge}, structured
 * members by member ID. The profile binding merges as one value: one side's upgrade is taken,
 * competing versions are a {@link Conflict.Kind#PROFILE} conflict and nothing else is merged, since
 * the records could not be interpreted under one environment. The merged records are decoded under
 * the resulting environment and validated; a combination that is not valid there (a value the other
 * side's version no longer declares, two moves forming a cycle, two insertions with the same order
 * key) is a conflict too. A clean textual merge is never taken as evidence of a valid model.
 */
public final class GenericMerge {
  /** A conflict found by the merge; {@code id} names the record (the model ID for the binding). */
  public record Conflict(
      Kind kind,
      String path,
      UUID id,
      String field,
      JsonValue base,
      JsonValue ours,
      JsonValue theirs,
      String message) {
    public enum Kind {
      /** Both sides changed the profile binding differently. */
      PROFILE,
      /** The same value changed differently. */
      PROPERTY,
      /** Competing moves of one item. */
      OWNER,
      /** Competing positions of one item or competing reorderings of one member list. */
      ORDER,
      /** Deleted on one side and changed on the other. */
      DELETE_EDIT,
      /** Added on both sides with different content. */
      ADD_ADD,
      /** The field-merged record does not decode under the resulting profile. */
      INVALID_COMBINATION,
      /** The merged model has a blocking finding neither side had. */
      VALIDATION
    }
  }

  /** The merged snapshot (null when the binding conflicts) and every conflict. */
  public record Result(Snapshot merged, List<Conflict> conflicts) {
    public Result {
      conflicts = List.copyOf(conflicts);
    }

    public boolean clean() {
      return merged != null && conflicts.isEmpty();
    }
  }

  private GenericMerge() {}

  public static Result merge(Snapshot base, Snapshot ours, Snapshot theirs) {
    return merge(base, ours, theirs, new SnapshotValidator());
  }

  public static Result merge(
      Snapshot base, Snapshot ours, Snapshot theirs, SnapshotValidator validator) {
    if (!base.modelId().equals(ours.modelId()) || !base.modelId().equals(theirs.modelId()))
      throw new IllegalArgumentException(
          "The three revisions are not the same model (model IDs differ)");
    var conflicts = new ArrayList<Conflict>();
    Binding binding;
    if (ours.binding().equals(theirs.binding()) || theirs.binding().equals(base.binding()))
      binding = ours.binding();
    else if (ours.binding().equals(base.binding())) binding = theirs.binding();
    else {
      conflicts.add(
          new Conflict(
              Conflict.Kind.PROFILE,
              GenericLayout.LOCK,
              base.modelId(),
              null,
              GenericCodec.encode(base.manifest()),
              GenericCodec.encode(ours.manifest()),
              GenericCodec.encode(theirs.manifest()),
              "Both sides changed the profile: ours "
                  + ours.binding()
                  + ", theirs "
                  + theirs.binding()
                  + "; resolve the profile version first"));
      return new Result(null, conflicts);
    }
    var env = binding.environment();
    var b = Snapshot.builder(binding);
    records(
        base,
        ours,
        theirs,
        Snapshot::itemMap,
        i -> ModelLayout.element(i.id()),
        (side, i) -> GenericCodec.encode(side.environment(), i),
        json -> GenericCodec.decodeItem(env, json),
        b::put,
        conflicts);
    records(
        base,
        ours,
        theirs,
        Snapshot::diagrams,
        d -> ModelLayout.diagram(d.id()),
        (side, d) -> GenericCodec.encode(d),
        GenericCodec::decodeDiagram,
        b::put,
        conflicts);
    var diagrams = b.build().diagrams();
    var nodes = new ArrayList<NodeView>();
    records(
        base,
        ours,
        theirs,
        Snapshot::nodes,
        n -> ModelLayout.node(n.diagramId(), n.id()),
        (side, n) -> GenericCodec.encode(n),
        json -> GenericCodec.decodeNode(json, viewDiagram(json, base, ours, theirs)),
        nodes::add,
        conflicts);
    var edges = new ArrayList<EdgeView>();
    records(
        base,
        ours,
        theirs,
        Snapshot::edges,
        e -> ModelLayout.edge(e.diagramId(), e.id()),
        (side, e) -> GenericCodec.encode(e),
        json -> GenericCodec.decodeEdge(json, viewDiagram(json, base, ours, theirs)),
        edges::add,
        conflicts);
    for (var n : nodes)
      if (diagrams.containsKey(n.diagramId())) b.put(n);
      else conflicts.add(orphan(n.id(), ModelLayout.node(n.diagramId(), n.id())));
    for (var e : edges)
      if (diagrams.containsKey(e.diagramId())) b.put(e);
      else conflicts.add(orphan(e.id(), ModelLayout.edge(e.diagramId(), e.id())));
    var merged = b.build();
    if (conflicts.isEmpty()) {
      var before = new ArrayList<>(validator.structural(ours));
      before.addAll(validator.structural(theirs));
      for (var f : Validation.introduced(before, validator.structural(merged))) {
        var d = f.diagnostic();
        var id = d.ids().isEmpty() ? merged.modelId() : d.ids().getFirst();
        conflicts.add(
            new Conflict(
                Conflict.Kind.VALIDATION,
                ModelLayout.element(id),
                id,
                d.path(),
                null,
                null,
                null,
                d.code() + ": " + d.message()));
      }
    }
    return new Result(merged, conflicts);
  }

  /** A view's diagram, from whichever side has the view (views never change diagram). */
  private static UUID viewDiagram(JsonValue json, Snapshot... sides) {
    var id =
        UUID.fromString(
            ((JsonValue.JsonString) ((JsonValue.JsonObject) json).members().get("id")).value());
    for (var s : sides) {
      var n = s.nodes().get(id);
      if (n != null) return n.diagramId();
      var e = s.edges().get(id);
      if (e != null) return e.diagramId();
    }
    throw new IllegalStateException("No side has view " + id);
  }

  private static Conflict orphan(UUID id, String path) {
    return new Conflict(
        Conflict.Kind.DELETE_EDIT,
        path,
        id,
        null,
        null,
        null,
        null,
        "The view was changed on one side while its diagram was deleted on the other");
  }

  @FunctionalInterface
  private interface Encoder<T> {
    JsonValue encode(Snapshot side, T record);
  }

  @FunctionalInterface
  private interface Decoder<T> {
    T decode(JsonValue json) throws FormatException;
  }

  /**
   * Merges one kind of record. A record taken whole from one side is re-read under the resulting
   * environment when that side's environment differs, so its values are interpreted by the
   * definitions the merged model will have.
   */
  private static <T> void records(
      Snapshot base,
      Snapshot ours,
      Snapshot theirs,
      Function<Snapshot, Map<UUID, T>> records,
      Function<T, String> path,
      Encoder<T> encode,
      Decoder<T> decode,
      java.util.function.Consumer<T> put,
      List<Conflict> conflicts) {
    var mb = records.apply(base);
    var mo = records.apply(ours);
    var mt = records.apply(theirs);
    var ids = new TreeSet<UUID>(mb.keySet());
    ids.addAll(mo.keySet());
    ids.addAll(mt.keySet());
    for (var id : ids) {
      T b = mb.get(id), o = mo.get(id), t = mt.get(id);
      Snapshot from;
      if (Objects.equals(o, t) || Objects.equals(t, b)) from = ours;
      else if (Objects.equals(o, b)) from = theirs;
      else from = null;
      if (from != null) {
        var value = from == ours ? o : t;
        if (value == null) continue;
        var where = path.apply(value);
        try {
          put.accept(decode.decode(encode.encode(from, value)));
        } catch (FormatException e) {
          conflicts.add(invalid(id, where, null, e.getMessage()));
        }
        continue;
      }
      var any = o != null ? o : t != null ? t : b;
      var where = path.apply(any);
      if (b == null || o == null || t == null) {
        var kind = b == null ? Conflict.Kind.ADD_ADD : Conflict.Kind.DELETE_EDIT;
        conflicts.add(
            new Conflict(
                kind,
                where,
                id,
                null,
                b == null ? null : encode.encode(base, b),
                o == null ? null : encode.encode(ours, o),
                t == null ? null : encode.encode(theirs, t),
                kind == Conflict.Kind.ADD_ADD
                    ? "Added on both sides with different content"
                    : "Deleted on one side and changed on the other"));
        continue;
      }
      var clashes = new ArrayList<JsonMerge.Clash>();
      var merged =
          JsonMerge.merge(
              encode.encode(base, b),
              encode.encode(ours, o),
              encode.encode(theirs, t),
              "",
              clashes);
      for (var c : clashes) {
        var first = c.path().split("[.\\[]", 2)[0];
        var kind =
            c.order() || first.equals("order")
                ? Conflict.Kind.ORDER
                : first.equals("ownerId") || first.equals("parentId")
                    ? Conflict.Kind.OWNER
                    : Conflict.Kind.PROPERTY;
        conflicts.add(
            new Conflict(
                kind,
                where + "#" + c.path(),
                id,
                c.path(),
                c.base(),
                c.ours(),
                c.theirs(),
                (c.order() ? "Both sides reordered " : "Both sides changed ") + c.path()));
      }
      if (!clashes.isEmpty()) continue;
      try {
        put.accept(decode.decode(merged));
      } catch (FormatException e) {
        conflicts.add(invalid(id, where, merged, e.getMessage()));
      }
    }
  }

  private static Conflict invalid(UUID id, String where, JsonValue merged, String reason) {
    return new Conflict(
        Conflict.Kind.INVALID_COMBINATION,
        where,
        id,
        null,
        null,
        merged,
        null,
        "The merged record is not valid under the resulting profile: " + reason);
  }
}
