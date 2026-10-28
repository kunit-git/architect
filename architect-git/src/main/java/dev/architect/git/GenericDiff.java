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
 * Moves, renames and reorderings show as changes of {@code ownerId}, {@code properties.name} and
 * {@code order}; diagrams and views are presentation changes, kept apart from item changes.
 */
public record GenericDiff(List<Change> changes) {
  public enum Kind {
    ADDED,
    DELETED,
    MODIFIED
  }

  /** The kind of record a change is about. */
  public enum Record {
    PROFILE,
    ITEM,
    DIAGRAM,
    NODE,
    EDGE
  }

  /**
   * One changed value; null means absent.
   *
   * @param beforeText the old value for display, with known IDs by name
   */
  public record FieldChange(
      String path, JsonValue before, JsonValue after, String beforeText, String afterText) {
    public FieldChange(String path, JsonValue before, JsonValue after) {
      this(path, before, after, GenericText.value(null, before), GenericText.value(null, after));
    }
  }

  /**
   * One changed record; {@code path} is its model-relative file, {@code id} the model ID for the
   * binding (path {@code profiles/lock.json}).
   *
   * @param recordKind for example "Class", "Diagram" or "Shape"
   * @param label qualified item name, diagram name, or "item on diagram" for views
   * @param target the item or diagram to navigate to; null for the binding
   */
  public record Change(
      String path,
      UUID id,
      Kind kind,
      Record record,
      String recordKind,
      String label,
      UUID target,
      List<FieldChange> fields) {
    public Change {
      fields = List.copyOf(fields);
    }

    public boolean presentation() {
      return record == Record.DIAGRAM || record == Record.NODE || record == Record.EDGE;
    }

    public boolean moved() {
      return changed("ownerId");
    }

    public boolean renamed() {
      return changed("properties.name");
    }

    public boolean reordered() {
      return changed("order");
    }

    private boolean changed(String field) {
      return fields.stream().anyMatch(f -> f.path().equals(field));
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
              Record.PROFILE,
              "Profile",
              after.binding().toString(),
              null,
              fields(
                  GenericCodec.encode(before.manifest()),
                  GenericCodec.encode(after.manifest()),
                  before,
                  after)));
    diff(
        before,
        after,
        Snapshot::itemMap,
        i -> ModelLayout.element(i.id()),
        Record.ITEM,
        i -> GenericCodec.encode(before.environment(), i),
        i -> GenericCodec.encode(after.environment(), i),
        out);
    diff(
        before,
        after,
        Snapshot::diagrams,
        d -> ModelLayout.diagram(d.id()),
        Record.DIAGRAM,
        GenericCodec::encode,
        GenericCodec::encode,
        out);
    diff(
        before,
        after,
        Snapshot::nodes,
        n -> ModelLayout.node(n.diagramId(), n.id()),
        Record.NODE,
        GenericCodec::encode,
        GenericCodec::encode,
        out);
    diff(
        before,
        after,
        Snapshot::edges,
        e -> ModelLayout.edge(e.diagramId(), e.id()),
        Record.EDGE,
        GenericCodec::encode,
        GenericCodec::encode,
        out);
    out.sort(ORDER);
    return new GenericDiff(out);
  }

  /** Item changes before presentation changes; then by label and path. */
  private static final Comparator<Change> ORDER =
      Comparator.comparing(Change::presentation)
          .thenComparing(Change::label)
          .thenComparing(Change::path);

  public boolean isEmpty() {
    return changes.isEmpty();
  }

  public long count(Kind kind) {
    return changes.stream().filter(c -> c.kind() == kind).count();
  }

  public List<Change> semantic() {
    return changes.stream().filter(c -> !c.presentation()).toList();
  }

  public List<Change> presentation() {
    return changes.stream().filter(Change::presentation).toList();
  }

  private static <T> void diff(
      Snapshot before,
      Snapshot after,
      Function<Snapshot, Map<UUID, T>> records,
      Function<T, String> path,
      Record record,
      Function<T, JsonValue> encodeBefore,
      Function<T, JsonValue> encodeAfter,
      List<Change> out) {
    var mb = records.apply(before);
    var ma = records.apply(after);
    var ids = new TreeSet<UUID>(mb.keySet());
    ids.addAll(ma.keySet());
    for (var id : ids) {
      var b = mb.get(id);
      var a = ma.get(id);
      if (Objects.equals(a, b)) continue;
      var holder = a != null ? after : before;
      var kind = b == null ? Kind.ADDED : a == null ? Kind.DELETED : Kind.MODIFIED;
      var fields =
          kind == Kind.MODIFIED
              ? fields(encodeBefore.apply(b), encodeAfter.apply(a), before, after)
              : List.<FieldChange>of();
      if (kind == Kind.MODIFIED && fields.isEmpty()) continue;
      out.add(
          new Change(
              path.apply(a != null ? a : b),
              id,
              kind,
              record,
              recordKind(holder, record, id),
              label(holder, record, id),
              target(holder, record, id),
              fields));
    }
  }

  private static String recordKind(Snapshot s, Record record, UUID id) {
    return switch (record) {
      case PROFILE -> "Profile";
      case ITEM -> Names.kind(s, id);
      case DIAGRAM -> "Diagram";
      case NODE -> "Shape";
      case EDGE -> "Line";
    };
  }

  private static String label(Snapshot s, Record record, UUID id) {
    return switch (record) {
      case PROFILE -> s.binding().toString();
      case ITEM, DIAGRAM -> Names.qualified(s, id);
      case NODE -> {
        var n = s.nodes().get(id);
        yield Names.qualified(s, n.itemId()) + " on " + Names.name(s, n.diagramId());
      }
      case EDGE -> {
        var e = s.edges().get(id);
        yield Names.qualified(s, e.itemId()) + " on " + Names.name(s, e.diagramId());
      }
    };
  }

  private static UUID target(Snapshot s, Record record, UUID id) {
    return switch (record) {
      case PROFILE -> null;
      case ITEM, DIAGRAM -> id;
      case NODE -> s.nodes().get(id).diagramId();
      case EDGE -> s.edges().get(id).diagramId();
    };
  }

  /** One line such as "2 added, 1 deleted, 3 modified (4 model, 2 presentation)". */
  public String summary() {
    if (changes.isEmpty()) return "No changes";
    return count(Kind.ADDED)
        + " added, "
        + count(Kind.DELETED)
        + " deleted, "
        + count(Kind.MODIFIED)
        + " modified ("
        + semantic().size()
        + " model, "
        + presentation().size()
        + " presentation)";
  }

  /** The review as text: a summary line, then one line per record and one per changed value. */
  public List<String> lines() {
    var out = new ArrayList<String>();
    out.add(summary());
    for (var c : changes) {
      var sign =
          switch (c.kind()) {
            case ADDED -> "+";
            case DELETED -> "-";
            case MODIFIED -> "~";
          };
      var notes = new ArrayList<String>();
      if (c.moved()) notes.add("moved");
      if (c.renamed()) notes.add("renamed");
      if (c.reordered()) notes.add("reordered");
      out.add(
          sign
              + " "
              + c.recordKind()
              + " "
              + c.label()
              + (notes.isEmpty() ? "" : " (" + String.join(", ", notes) + ")")
              + "  ["
              + c.id()
              + "]");
      for (var f : c.fields())
        out.add("    " + f.path() + ": " + f.beforeText() + " -> " + f.afterText());
    }
    return out;
  }

  /** The review as JSON for tools and CI: a summary and the changes with raw values. */
  public JsonValue toJson() {
    var summary = new LinkedHashMap<String, JsonValue>();
    summary.put("added", number(count(Kind.ADDED)));
    summary.put("deleted", number(count(Kind.DELETED)));
    summary.put("modified", number(count(Kind.MODIFIED)));
    summary.put("model", number(semantic().size()));
    summary.put("presentation", number(presentation().size()));
    var list = new ArrayList<JsonValue>();
    for (var c : changes) {
      var o = new LinkedHashMap<String, JsonValue>();
      o.put("record", new JsonString(c.record().name().toLowerCase(Locale.ROOT)));
      o.put("id", new JsonString(c.id().toString()));
      o.put("path", new JsonString(c.path()));
      o.put("change", new JsonString(c.kind().name().toLowerCase(Locale.ROOT)));
      o.put("kind", new JsonString(c.recordKind()));
      o.put("label", new JsonString(c.label()));
      var fields = new ArrayList<JsonValue>();
      for (var f : c.fields()) {
        var field = new LinkedHashMap<String, JsonValue>();
        field.put("field", new JsonString(f.path()));
        // An absent side is omitted, so it stays distinct from a JSON null value.
        if (f.before() != null) field.put("before", f.before());
        if (f.after() != null) field.put("after", f.after());
        fields.add(new JsonObject(field));
      }
      o.put("fields", new JsonArray(fields));
      list.add(new JsonObject(o));
    }
    var root = new LinkedHashMap<String, JsonValue>();
    root.put("summary", new JsonObject(summary));
    root.put("changes", new JsonArray(list));
    return new JsonObject(root);
  }

  private static JsonValue number(long n) {
    return new JsonNumber(Long.toString(n));
  }

  /** The changed leaves of two records, objects by key and identified lists by member ID. */
  static List<FieldChange> fields(JsonValue before, JsonValue after) {
    return fields(before, after, null, null);
  }

  private static List<FieldChange> fields(
      JsonValue before, JsonValue after, Snapshot was, Snapshot is) {
    var out = new ArrayList<FieldChange>();
    compare("", before, after, was, is, out);
    return out;
  }

  private static void compare(
      String path,
      JsonValue before,
      JsonValue after,
      Snapshot was,
      Snapshot is,
      List<FieldChange> out) {
    if (Objects.equals(before, after)) return;
    if (before instanceof JsonObject b && after instanceof JsonObject a) {
      var keys = new TreeSet<String>(b.members().keySet());
      keys.addAll(a.members().keySet());
      for (var k : keys)
        compare(
            path.isEmpty() ? k : path + "." + k,
            b.members().get(k),
            a.members().get(k),
            was,
            is,
            out);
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
      for (var id : ids) compare(path + "[$id=" + id + "]", bm.get(id), am.get(id), was, is, out);
      var common = new ArrayList<>(bm.keySet());
      common.retainAll(am.keySet());
      var afterOrder = new ArrayList<>(am.keySet());
      afterOrder.retainAll(bm.keySet());
      if (!common.equals(afterOrder)) out.add(change(path + "[order]", ids(b), ids(a), was, is));
      return;
    }
    out.add(change(path, before, after, was, is));
  }

  private static FieldChange change(
      String path, JsonValue before, JsonValue after, Snapshot was, Snapshot is) {
    return new FieldChange(
        path, before, after, GenericText.value(was, before), GenericText.value(is, after));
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
