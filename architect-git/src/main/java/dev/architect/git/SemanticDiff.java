package dev.architect.git;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;

/**
 * The differences between two states of one model, by stable ID rather than by file or line:
 * records added and deleted, and for changed records each changed field with its old and new value.
 * Ownership moves, renames and reorderings are visible as changes of {@code ownerId}, {@code name}
 * and {@code order}; diagram metadata and views are presentation changes, kept apart from semantic
 * element changes.
 */
public record SemanticDiff(List<Change> changes) {
  public enum Kind {
    ADDED,
    DELETED,
    MODIFIED
  }

  /**
   * One changed field.
   *
   * @param field the field path, for example {@code name} or {@code ends[1].multiplicity}
   * @param beforeText the old value for display (referenced elements by name), "(absent)" if none
   */
  public record FieldChange(
      String field, JsonValue before, JsonValue after, String beforeText, String afterText) {}

  /**
   * One added, deleted or modified record.
   *
   * @param recordKind for example "Class", "Class diagram" or "Node view"
   * @param label qualified element name, diagram name, or "element on diagram" for views
   * @param elementId the element to navigate to: the element itself or the element a view shows;
   *     null for diagrams and the manifest
   * @param fields changed fields of a modified record, in schema order; empty otherwise
   */
  public record Change(
      RecordRef ref,
      Kind kind,
      String recordKind,
      String label,
      UUID elementId,
      List<FieldChange> fields) {
    public Change {
      fields = List.copyOf(fields);
    }

    public boolean isPresentation() {
      return ref.type().isPresentation();
    }

    /** True when the owner changed: a move in the containment tree. */
    public boolean moved() {
      return changed("ownerId");
    }

    public boolean renamed() {
      return changed("name");
    }

    public boolean reordered() {
      return changed("order");
    }

    private boolean changed(String field) {
      return fields.stream().anyMatch(f -> f.field().equals(field));
    }

    /** The tree item to navigate to: an element, or the diagram of a diagram or view record. */
    public UUID navigationTarget() {
      return switch (ref.type()) {
        case ELEMENT -> ref.id();
        case DIAGRAM -> ref.id();
        case NODE, EDGE -> ref.diagramId();
        case MANIFEST -> null;
      };
    }
  }

  public SemanticDiff {
    changes = List.copyOf(changes);
  }

  /** The changes that turn {@code before} into {@code after}. Both must be the same model. */
  public static SemanticDiff between(ModelSnapshot before, ModelSnapshot after) {
    var refs = new TreeSet<RecordRef>(RecordRef.all(before));
    refs.addAll(RecordRef.all(after));
    var changes = new ArrayList<Change>();
    for (var ref : refs) {
      var old = ref.value(before);
      var now = ref.value(after);
      if (Objects.equals(old, now)) continue;
      var holder = now != null ? after : before;
      var value = now != null ? now : old;
      var kind = old == null ? Kind.ADDED : now == null ? Kind.DELETED : Kind.MODIFIED;
      var fields = new ArrayList<FieldChange>();
      if (kind == Kind.MODIFIED) {
        var a = RecordFields.of(old);
        var b = RecordFields.of(now);
        var paths = new LinkedHashSet<>(b.keySet());
        paths.addAll(a.keySet());
        for (var path : paths) {
          var x = a.get(path);
          var y = b.get(path);
          if (!Objects.equals(x, y))
            fields.add(
                new FieldChange(
                    path.toString(), x, y, ModelText.value(before, x), ModelText.value(after, y)));
        }
      }
      changes.add(
          new Change(
              ref,
              kind,
              ModelText.kind(value),
              ModelText.label(holder, value),
              elementOf(value),
              fields));
    }
    changes.sort(ORDER);
    return new SemanticDiff(changes);
  }

  private static UUID elementOf(Object value) {
    return switch (value) {
      case Element e -> e.id();
      case DiagramNode n -> n.elementId();
      case DiagramEdge e -> e.elementId();
      default -> null;
    };
  }

  /** Semantic changes before presentation changes; then by label, record and ID. */
  private static final Comparator<Change> ORDER =
      Comparator.comparing(Change::isPresentation)
          .thenComparing(Change::label)
          .thenComparing(Change::ref);

  public boolean isEmpty() {
    return changes.isEmpty();
  }

  public long count(Kind kind) {
    return changes.stream().filter(c -> c.kind() == kind).count();
  }

  public List<Change> semantic() {
    return changes.stream().filter(c -> !c.isPresentation()).toList();
  }

  public List<Change> presentation() {
    return changes.stream().filter(Change::isPresentation).toList();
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

  /** The review as text: a summary line, then one line per record and one per changed field. */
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
              + c.ref().id()
              + "]");
      for (var f : c.fields())
        out.add("    " + f.field() + ": " + f.beforeText() + " -> " + f.afterText());
    }
    return out;
  }

  /** The review as JSON for tools and CI: a summary and the changes with raw field values. */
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
      o.put("record", new JsonString(c.ref().type().name().toLowerCase(Locale.ROOT)));
      o.put("id", new JsonString(c.ref().id().toString()));
      o.put("path", new JsonString(c.ref().path()));
      o.put("change", new JsonString(c.kind().name().toLowerCase(Locale.ROOT)));
      o.put("kind", new JsonString(c.recordKind()));
      o.put("label", new JsonString(c.label()));
      var fields = new ArrayList<JsonValue>();
      for (var f : c.fields()) {
        var field = new LinkedHashMap<String, JsonValue>();
        field.put("field", new JsonString(f.field()));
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
}
