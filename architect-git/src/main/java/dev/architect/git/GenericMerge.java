package dev.architect.git;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.NodeView;
import dev.architect.model.json.JsonValue;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.storage.*;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import java.util.function.Function;

/**
 * Pure, headless three-way merge of format-2 snapshots by stable identity (docs/architecture.md):
 * items, diagrams and views by ID, then field by field through {@link JsonMerge}, structured
 * members by member ID. The profile binding merges as one value: one side's upgrade is taken,
 * competing versions are a {@link Conflict.Kind#PROFILE} conflict and nothing else is merged, since
 * the records could not be interpreted under one environment. The merged records are decoded under
 * the resulting environment and validated; a combination that is not valid there (a value the other
 * side's version no longer declares, two moves forming a cycle, two insertions with the same order
 * key) is a conflict too. A clean textual merge is never taken as evidence of a valid model.
 *
 * <p>Every conflict except {@link Conflict.Kind#VALIDATION} takes a {@link Resolution}: a side, or
 * for a value a new value. {@link Result#resolve} applies them and validates the outcome.
 */
public final class GenericMerge {
  /**
   * A conflict found by the merge.
   *
   * @param path the record's model-relative file, plus {@code #field} for a value; the key of its
   *     resolution
   * @param id the record (the model ID for the binding)
   * @param field the conflicting value's path inside the record, or null for the whole record
   * @param base the value in the common ancestor (the whole record's JSON for a record conflict);
   *     null when absent
   * @param label the record for people, for example {@code Class Sales::Order}
   * @param target the item or diagram to navigate to
   */
  public record Conflict(
      Kind kind,
      String path,
      UUID id,
      String field,
      JsonValue base,
      JsonValue ours,
      JsonValue theirs,
      String message,
      String label,
      UUID target) {
    public enum Kind {
      /** Both sides changed the profile binding differently. */
      PROFILE("Both sides changed the profile version differently."),
      /** The same value changed differently. */
      PROPERTY("Both sides changed this value differently."),
      /** Competing moves of one item. */
      OWNER("Both sides moved the item to different owners."),
      /** Competing positions of one item or competing reorderings of one member list. */
      ORDER("Both sides gave the members different positions."),
      /** Deleted on one side and changed on the other. */
      DELETE_EDIT("One side deleted this record and the other side changed it."),
      /** A diagram deleted on one side while the other changed it or its views. */
      DIAGRAM_DELETE_EDIT(
          "One side deleted this diagram and the other side changed it or its views."),
      /** Added on both sides with different content. */
      ADD_ADD("Both sides added this record with different content."),
      /** The field-merged record does not decode under the resulting profile. */
      INVALID_COMBINATION("The changes of both sides do not combine into a valid record."),
      /** The merged model has a blocking finding neither side had. */
      VALIDATION("The merged model has a problem that neither side had.");

      private final String explanation;

      Kind(String explanation) {
        this.explanation = explanation;
      }

      public String explanation() {
        return explanation;
      }
    }

    /** The key of this conflict's resolution. */
    public String key() {
      return path;
    }

    /** False for findings of the merged model, which no choice of side resolves. */
    public boolean resolvable() {
      return kind != Kind.VALIDATION;
    }

    /** True when a new value may be given instead of a side. */
    public boolean acceptsValue() {
      return field != null && kind != Kind.ORDER;
    }

    public JsonValue value(Resolution.Side side) {
      return switch (side) {
        case BASE -> base;
        case OURS -> ours;
        case THEIRS -> theirs;
      };
    }

    @Override
    public String toString() {
      return kind + " " + label + (field == null ? "" : " " + field) + ": " + message;
    }
  }

  /**
   * A merged model with its validation.
   *
   * @param findings every finding of the merged model
   * @param introduced blocking findings neither input had: the merge caused them
   */
  public record Resolved(Snapshot snapshot, List<Finding> findings, List<Finding> introduced) {
    public Resolved {
      findings = List.copyOf(findings);
      introduced = List.copyOf(introduced);
    }

    /** True when the merged model has no blocking (value or structural) error. */
    public boolean valid() {
      return findings.stream().noneMatch(Finding::blocking);
    }
  }

  /** Resolutions that cannot be applied: missing, unknown or invalid decisions. */
  public static final class ResolutionException extends Exception {
    private final List<String> keys;

    ResolutionException(String message, List<String> keys) {
      super(message);
      this.keys = List.copyOf(keys);
    }

    /** The conflicts the problem concerns. */
    public List<String> keys() {
      return keys;
    }
  }

  /** The merge: the merged snapshot (null when the binding conflicts) and every conflict. */
  public static final class Result {
    private final Snapshot base, ours, theirs;
    private final SnapshotValidator validator;
    private final Snapshot merged;
    private final List<Conflict> conflicts;
    private final List<Pending> pending;

    private Result(
        Snapshot base,
        Snapshot ours,
        Snapshot theirs,
        SnapshotValidator validator,
        Snapshot merged,
        List<Conflict> conflicts,
        List<Pending> pending) {
      this.base = base;
      this.ours = ours;
      this.theirs = theirs;
      this.validator = validator;
      this.merged = merged;
      var sorted = new ArrayList<>(conflicts);
      sorted.sort(Comparator.comparing(Conflict::path).thenComparing(Conflict::message));
      this.conflicts = List.copyOf(sorted);
      this.pending = List.copyOf(pending);
    }

    /**
     * The merged snapshot: every record that merged cleanly; records in conflict are left out. Null
     * when the binding conflicts.
     */
    public Snapshot merged() {
      return merged;
    }

    public List<Conflict> conflicts() {
      return conflicts;
    }

    /** The conflicts that need a resolution (all but validation findings). */
    public List<Conflict> decisions() {
      return conflicts.stream().filter(Conflict::resolvable).toList();
    }

    public Optional<Conflict> conflict(String key) {
      return conflicts.stream().filter(c -> c.resolvable() && c.key().equals(key)).findFirst();
    }

    public boolean clean() {
      return merged != null && conflicts.isEmpty();
    }

    public Snapshot base() {
      return base;
    }

    public Snapshot ours() {
      return ours;
    }

    public Snapshot theirs() {
      return theirs;
    }

    /**
     * The merge again with one side's profile binding, when the binding conflicts: the records are
     * merged under that environment and may have conflicts of their own.
     */
    public Result withProfile(Resolution.Side side) {
      var chosen =
          switch (side) {
            case BASE -> base;
            case OURS -> ours;
            case THEIRS -> theirs;
          };
      return run(base, ours, theirs, validator, chosen.binding());
    }

    /** True when the binding conflicts and nothing else could be merged yet. */
    public boolean profileConflict() {
      return merged == null;
    }

    /**
     * Applies one resolution per conflict and validates the result. A profile conflict's choice is
     * applied first ({@link #withProfile}); the other resolutions are then matched against the
     * conflicts of that merge.
     *
     * @throws ResolutionException if a conflict has no resolution, a resolution names an unknown
     *     conflict, gives a value where only a side is accepted, or produces an invalid record
     */
    public Resolved resolve(Map<String, Resolution> resolutions) throws ResolutionException {
      if (merged == null) {
        var choice = resolutions.get(GenericLayout.LOCK);
        if (choice == null || choice.side() == null)
          throw new ResolutionException(
              "Choose a side for the profile version first", List.of(GenericLayout.LOCK));
        var rest = new HashMap<>(resolutions);
        rest.remove(GenericLayout.LOCK);
        return withProfile(choice.side()).resolve(rest);
      }
      var unknown = new ArrayList<String>();
      for (var key : new TreeSet<>(resolutions.keySet()))
        if (conflict(key).isEmpty()) unknown.add(key);
      if (!unknown.isEmpty())
        throw new ResolutionException("Unknown conflicts: " + String.join(", ", unknown), unknown);
      var missing =
          decisions().stream().map(Conflict::key).filter(k -> !resolutions.containsKey(k)).toList();
      if (!missing.isEmpty())
        throw new ResolutionException(
            missing.size() + " conflict(s) are not resolved: " + String.join(", ", missing),
            missing);
      for (var c : decisions()) {
        var r = resolutions.get(c.key());
        if (r.value() != null && !c.acceptsValue())
          throw new ResolutionException(
              "Choose a side for " + c.label() + "; a new value applies to single values only",
              List.of(c.key()));
      }
      var env = merged.environment();
      var b = merged.edit();
      for (var p : pending) p.apply(env, resolutions, b);
      var snapshot = b.build();
      var findings = validator.all(snapshot);
      var before = new ArrayList<>(validator.structural(ours));
      before.addAll(validator.structural(theirs));
      return new Resolved(snapshot, findings, Validation.introduced(before, findings));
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
    Binding binding;
    if (ours.binding().equals(theirs.binding()) || theirs.binding().equals(base.binding()))
      binding = ours.binding();
    else if (ours.binding().equals(base.binding())) binding = theirs.binding();
    else {
      var conflict =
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
                  + "; choose the profile version first",
              "Profile",
              base.modelId());
      return new Result(base, ours, theirs, validator, null, List.of(conflict), List.of());
    }
    return run(base, ours, theirs, validator, binding);
  }

  private static Result run(
      Snapshot base, Snapshot ours, Snapshot theirs, SnapshotValidator validator, Binding binding) {
    var env = binding.environment();
    var b = Snapshot.builder(binding);
    var m = new Merger(base, ours, theirs);
    m.records(ITEMS, env, b::put);
    m.records(DIAGRAMS, env, b::put);
    var nodes = new ArrayList<NodeView>();
    var edges = new ArrayList<EdgeView>();
    m.records(NODES, env, nodes::add);
    m.records(EDGES, env, edges::add);
    // Diagrams the merge keeps: merged ones and those whose conflict is not a deletion.
    var diagrams = new HashSet<>(b.build().diagrams().keySet());
    var deleted = new TreeSet<UUID>();
    for (var c : m.conflicts)
      if (m.types.get(c) == DIAGRAMS) {
        if (c.kind() == Conflict.Kind.DELETE_EDIT) deleted.add(c.id());
        else diagrams.add(c.id());
      }
    // A diagram deleted on one side while the other changed it or its views is one decision.
    for (var c : m.conflicts)
      if (m.types.get(c) == NODES || m.types.get(c) == EDGES) {
        var d = diagramOf(c.id(), base, ours, theirs);
        if (!diagrams.contains(d)) deleted.add(d);
      }
    for (var n : nodes) if (!diagrams.contains(n.diagramId())) deleted.add(n.diagramId());
    for (var e : edges) if (!diagrams.contains(e.diagramId())) deleted.add(e.diagramId());
    for (var n : nodes) if (!deleted.contains(n.diagramId())) b.put(n);
    for (var e : edges) if (!deleted.contains(e.diagramId())) b.put(e);
    var conflicts = new ArrayList<Conflict>();
    var pending = new ArrayList<Pending>();
    for (int i = 0; i < m.conflicts.size(); i++) {
      var c = m.conflicts.get(i);
      var type = m.types.get(c);
      UUID diagram =
          type == DIAGRAMS
              ? c.id()
              : type == NODES || type == EDGES ? diagramOf(c.id(), base, ours, theirs) : null;
      if (diagram != null && deleted.contains(diagram)) continue;
      conflicts.add(c);
    }
    for (var p : m.pending) if (!p.inDeletedDiagram(deleted, base, ours, theirs)) pending.add(p);
    for (var d : deleted) {
      var any = side(d, ours, theirs, base);
      var label = "Diagram " + Names.qualified(any, d);
      var path = ModelLayout.diagram(d);
      var c =
          new Conflict(
              Conflict.Kind.DIAGRAM_DELETE_EDIT,
              path,
              d,
              null,
              diagramJson(base, d),
              diagramJson(ours, d),
              diagramJson(theirs, d),
              "One side deleted the diagram and the other changed it or its views",
              label,
              d);
      conflicts.add(c);
      pending.add(new DiagramPending(c, base, ours, theirs));
    }
    var merged = b.build();
    if (conflicts.isEmpty())
      for (var f :
          Validation.introduced(merged(validator, ours, theirs), validator.structural(merged))) {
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
                d.code() + ": " + d.message(),
                merged.contains(id) ? Names.describe(merged, id) : id.toString(),
                id));
      }
    return new Result(base, ours, theirs, validator, merged, conflicts, pending);
  }

  private static List<Finding> merged(SnapshotValidator validator, Snapshot ours, Snapshot theirs) {
    var before = new ArrayList<>(validator.structural(ours));
    before.addAll(validator.structural(theirs));
    return before;
  }

  /** The first snapshot that has the item or diagram. */
  private static Snapshot side(UUID id, Snapshot... sides) {
    for (var s : sides) if (s.contains(id) || s.diagrams().containsKey(id)) return s;
    return sides[0];
  }

  private static JsonValue diagramJson(Snapshot s, UUID id) {
    var d = s.diagrams().get(id);
    return d == null ? null : GenericCodec.encode(d);
  }

  /** A view's diagram, from whichever side has the view (views never change diagram). */
  private static UUID diagramOf(UUID view, Snapshot... sides) {
    for (var s : sides) {
      var n = s.nodes().get(view);
      if (n != null) return n.diagramId();
      var e = s.edges().get(view);
      if (e != null) return e.diagramId();
    }
    throw new IllegalStateException("No side has view " + view);
  }

  // ---- record types -----------------------------------------------------------------------

  /** How one kind of record is found, named, encoded and decoded. */
  private record Type<T>(
      Function<Snapshot, Map<UUID, T>> records,
      Function<T, String> path,
      Encoder<T> encode,
      Decoder<T> decode,
      Labeler label) {}

  @FunctionalInterface
  private interface Encoder<T> {
    JsonValue encode(Snapshot side, T record);
  }

  @FunctionalInterface
  private interface Decoder<T> {
    T decode(ProfileEnvironment env, UUID diagram, JsonValue json) throws FormatException;
  }

  @FunctionalInterface
  private interface Labeler {
    /** The record's label and navigation target, from a side that has it. */
    Map.Entry<String, UUID> label(Snapshot side, UUID id);
  }

  private static final Type<dev.architect.model.generic.Item> ITEMS =
      new Type<>(
          Snapshot::itemMap,
          i -> ModelLayout.element(i.id()),
          (side, i) -> GenericCodec.encode(side.environment(), i),
          (env, diagram, json) -> GenericCodec.decodeItem(env, json),
          (s, id) -> Map.entry(Names.describe(s, id), id));
  private static final Type<Diagram> DIAGRAMS =
      new Type<>(
          Snapshot::diagrams,
          d -> ModelLayout.diagram(d.id()),
          (side, d) -> GenericCodec.encode(d),
          (env, diagram, json) -> GenericCodec.decodeDiagram(json),
          (s, id) -> Map.entry("Diagram " + Names.qualified(s, id), id));
  private static final Type<NodeView> NODES =
      new Type<>(
          Snapshot::nodes,
          n -> ModelLayout.node(n.diagramId(), n.id()),
          (side, n) -> GenericCodec.encode(n),
          (env, diagram, json) -> GenericCodec.decodeNode(json, diagram),
          (s, id) -> {
            var n = s.nodes().get(id);
            return Map.entry(
                "Shape of " + Names.name(s, n.itemId()) + " on " + Names.name(s, n.diagramId()),
                n.diagramId());
          });
  private static final Type<EdgeView> EDGES =
      new Type<>(
          Snapshot::edges,
          e -> ModelLayout.edge(e.diagramId(), e.id()),
          (side, e) -> GenericCodec.encode(e),
          (env, diagram, json) -> GenericCodec.decodeEdge(json, diagram),
          (s, id) -> {
            var e = s.edges().get(id);
            return Map.entry(
                "Line of " + Names.name(s, e.itemId()) + " on " + Names.name(s, e.diagramId()),
                e.diagramId());
          });

  // ---- merging ----------------------------------------------------------------------------

  /** A record in conflict, completed by its resolutions. */
  private sealed interface Pending permits FieldPending, WholePending, DiagramPending {
    void apply(ProfileEnvironment env, Map<String, Resolution> resolutions, Snapshot.Builder b)
        throws ResolutionException;

    boolean inDeletedDiagram(Set<UUID> deleted, Snapshot... sides);
  }

  /** A record merged value by value, with clashes left for decision. */
  private record FieldPending<T>(
      Type<T> type,
      UUID id,
      UUID diagram,
      JsonValue merged,
      List<JsonMerge.Clash> clashes,
      List<Conflict> conflicts)
      implements Pending {
    @Override
    public void apply(
        ProfileEnvironment env, Map<String, Resolution> resolutions, Snapshot.Builder b)
        throws ResolutionException {
      var json = merged;
      for (int i = 0; i < clashes.size(); i++) {
        var clash = clashes.get(i);
        var r = resolutions.get(conflicts.get(i).key());
        if (clash.order()) {
          var side = (JsonValue.JsonArray) chosen(r.side(), clash);
          json =
              JsonMerge.replace(
                  json, clash.at(), v -> JsonMerge.reorder((JsonValue.JsonArray) v, side));
        } else {
          var value = r.value() != null ? r.value() : chosen(r.side(), clash);
          json = JsonMerge.replace(json, clash.at(), v -> value);
        }
      }
      put(type, env, diagram, json, conflicts, b);
    }

    private static JsonValue chosen(Resolution.Side side, JsonMerge.Clash c) {
      return switch (side) {
        case BASE -> c.base();
        case OURS -> c.ours();
        case THEIRS -> c.theirs();
      };
    }

    @Override
    public boolean inDeletedDiagram(Set<UUID> deleted, Snapshot... sides) {
      return diagram != null && deleted.contains(diagram)
          || type == DIAGRAMS && deleted.contains(id);
    }
  }

  /** A record whose sides are chosen as a whole. */
  private record WholePending<T>(Type<T> type, UUID id, UUID diagram, Conflict conflict)
      implements Pending {
    @Override
    public void apply(
        ProfileEnvironment env, Map<String, Resolution> resolutions, Snapshot.Builder b)
        throws ResolutionException {
      var json = conflict.value(resolutions.get(conflict.key()).side());
      if (json != null) put(type, env, diagram, json, List.of(conflict), b);
    }

    @Override
    public boolean inDeletedDiagram(Set<UUID> deleted, Snapshot... sides) {
      return diagram != null && deleted.contains(diagram)
          || type == DIAGRAMS && deleted.contains(id);
    }
  }

  /** A diagram deleted on one side and changed on the other: the diagram and its views per side. */
  private record DiagramPending(Conflict conflict, Snapshot base, Snapshot ours, Snapshot theirs)
      implements Pending {
    @Override
    public void apply(
        ProfileEnvironment env, Map<String, Resolution> resolutions, Snapshot.Builder b) {
      var side =
          switch (resolutions.get(conflict.key()).side()) {
            case BASE -> base;
            case OURS -> ours;
            case THEIRS -> theirs;
          };
      var d = side.diagrams().get(conflict.id());
      if (d == null) return;
      b.put(d);
      for (var n : side.nodes().values()) if (n.diagramId().equals(d.id())) b.put(n);
      for (var e : side.edges().values()) if (e.diagramId().equals(d.id())) b.put(e);
    }

    @Override
    public boolean inDeletedDiagram(Set<UUID> deleted, Snapshot... sides) {
      return false;
    }
  }

  private static <T> void put(
      Type<T> type,
      ProfileEnvironment env,
      UUID diagram,
      JsonValue json,
      List<Conflict> conflicts,
      Snapshot.Builder b)
      throws ResolutionException {
    try {
      var record = type.decode().decode(env, diagram, json);
      switch (record) {
        case dev.architect.model.generic.Item i -> b.put(i);
        case Diagram d -> b.put(d);
        case NodeView n -> b.put(n);
        case EdgeView e -> b.put(e);
        default -> throw new IllegalStateException("Unexpected record " + record);
      }
    } catch (FormatException | IllegalArgumentException e) {
      throw new ResolutionException(
          "The chosen values for "
              + conflicts.getFirst().label()
              + " do not form a valid record: "
              + e.getMessage(),
          conflicts.stream().map(Conflict::key).toList());
    }
  }

  /** Merges each kind of record of three sides, collecting conflicts and pending records. */
  private static final class Merger {
    final Snapshot base, ours, theirs;
    final List<Conflict> conflicts = new ArrayList<>();
    final Map<Conflict, Type<?>> types = new IdentityHashMap<>();
    final List<Pending> pending = new ArrayList<>();

    Merger(Snapshot base, Snapshot ours, Snapshot theirs) {
      this.base = base;
      this.ours = ours;
      this.theirs = theirs;
    }

    private void add(Conflict c, Type<?> type) {
      conflicts.add(c);
      types.put(c, type);
    }

    /**
     * Merges one kind of record. A record taken whole from one side is re-read under the resulting
     * environment when that side's environment differs, so its values are interpreted by the
     * definitions the merged model will have.
     */
    <T> void records(Type<T> type, ProfileEnvironment env, java.util.function.Consumer<T> put) {
      var mb = type.records().apply(base);
      var mo = type.records().apply(ours);
      var mt = type.records().apply(theirs);
      var ids = new TreeSet<UUID>(mb.keySet());
      ids.addAll(mo.keySet());
      ids.addAll(mt.keySet());
      for (var id : ids) {
        T b = mb.get(id), o = mo.get(id), t = mt.get(id);
        var diagram = type == NODES || type == EDGES ? diagramOf(id, base, ours, theirs) : null;
        var holder = o != null ? ours : t != null ? theirs : base;
        var named = type.label().label(holder, id);
        Snapshot from;
        if (Objects.equals(o, t) || Objects.equals(t, b)) from = ours;
        else if (Objects.equals(o, b)) from = theirs;
        else from = null;
        var any = o != null ? o : t != null ? t : b;
        var where = type.path().apply(any);
        JsonValue jb = b == null ? null : type.encode().encode(base, b);
        JsonValue jo = o == null ? null : type.encode().encode(ours, o);
        JsonValue jt = t == null ? null : type.encode().encode(theirs, t);
        if (from != null) {
          var value = from == ours ? o : t;
          if (value == null) continue;
          try {
            put.accept(type.decode().decode(env, diagram, from == ours ? jo : jt));
          } catch (FormatException e) {
            whole(
                type,
                id,
                diagram,
                Conflict.Kind.INVALID_COMBINATION,
                where,
                jb,
                jo,
                jt,
                "The record is not valid under the resulting profile: " + e.getMessage(),
                named);
          }
          continue;
        }
        if (b == null || o == null || t == null) {
          var kind = b == null ? Conflict.Kind.ADD_ADD : Conflict.Kind.DELETE_EDIT;
          whole(
              type,
              id,
              diagram,
              kind,
              where,
              jb,
              jo,
              jt,
              kind == Conflict.Kind.ADD_ADD
                  ? "Added on both sides with different content"
                  : "Deleted on one side and changed on the other",
              named);
          continue;
        }
        var clashes = new ArrayList<JsonMerge.Clash>();
        var merged = JsonMerge.merge(jb, jo, jt, "", clashes);
        if (!clashes.isEmpty()) {
          var own = new ArrayList<Conflict>();
          for (var c : clashes) {
            var first = c.path().split("[.\\[]", 2)[0];
            var kind =
                c.order() || first.equals("order")
                    ? Conflict.Kind.ORDER
                    : first.equals("ownerId")
                            || first.equals("ownerRole")
                            || first.equals("parentId")
                        ? Conflict.Kind.OWNER
                        : Conflict.Kind.PROPERTY;
            var conflict =
                new Conflict(
                    kind,
                    where + "#" + c.path(),
                    id,
                    c.path(),
                    c.base(),
                    c.ours(),
                    c.theirs(),
                    (c.order() ? "Both sides reordered " : "Both sides changed ") + c.path(),
                    named.getKey(),
                    named.getValue());
            add(conflict, type);
            own.add(conflict);
          }
          pending.add(new FieldPending<>(type, id, diagram, merged, clashes, own));
          continue;
        }
        try {
          put.accept(type.decode().decode(env, diagram, merged));
        } catch (FormatException e) {
          whole(
              type,
              id,
              diagram,
              Conflict.Kind.INVALID_COMBINATION,
              where,
              jb,
              jo,
              jt,
              "The merged record is not valid under the resulting profile: " + e.getMessage(),
              named);
        }
      }
    }

    private <T> void whole(
        Type<T> type,
        UUID id,
        UUID diagram,
        Conflict.Kind kind,
        String where,
        JsonValue jb,
        JsonValue jo,
        JsonValue jt,
        String message,
        Map.Entry<String, UUID> named) {
      var c =
          new Conflict(
              kind, where, id, null, jb, jo, jt, message, named.getKey(), named.getValue());
      add(c, type);
      pending.add(new WholePending<>(type, id, diagram, c));
    }
  }
}
