package dev.architect.git;

import dev.architect.git.RecordFields.Path;
import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.storage.FormatException;
import dev.architect.validation.ModelValidator;
import java.util.*;

/**
 * The outcome of a {@link SemanticMerge}: everything that merged, the {@link Conflict}s that need a
 * decision, and {@link #resolve} to produce and validate the merged model once each conflict has a
 * {@link Resolution}. The input snapshots are never modified.
 */
public final class MergeResult {
  /** A part of the merge that needs decisions. */
  sealed interface Item permits FieldItem, RecordItem, DiagramItem {
    List<Conflict> conflicts();
  }

  /** A record merged field by field; null field values are the conflicting fields. */
  record FieldItem(RecordRef ref, LinkedHashMap<Path, JsonValue> fields, List<Conflict> conflicts)
      implements Item {}

  /** A record whose sides are chosen as a whole. */
  record RecordItem(Conflict conflict, Object base, Object ours, Object theirs) implements Item {
    @Override
    public List<Conflict> conflicts() {
      return List.of(conflict);
    }
  }

  /** A diagram deleted on one side and changed on the other: metadata and views per side. */
  record DiagramItem(
      Conflict conflict,
      Map<RecordRef, Object> base,
      Map<RecordRef, Object> ours,
      Map<RecordRef, Object> theirs)
      implements Item {
    @Override
    public List<Conflict> conflicts() {
      return List.of(conflict);
    }
  }

  /**
   * A merged model with its validation.
   *
   * @param diagnostics all findings of the merged model, sorted
   * @param introduced findings of the merged model that neither input has: the merge itself caused
   *     them, even if every record merged cleanly (for example an ownership cycle)
   */
  public record Resolved(
      ModelSnapshot snapshot, List<Diagnostic> diagnostics, List<Diagnostic> introduced) {
    public Resolved {
      diagnostics = List.copyOf(diagnostics);
      introduced = List.copyOf(introduced);
    }

    /** True when the merged model has no validation errors. */
    public boolean valid() {
      return diagnostics.stream().noneMatch(Diagnostic::isError);
    }
  }

  /** A resolution that cannot be applied: missing, unknown or invalid decisions. */
  public static final class ResolutionException extends Exception {
    private final List<String> conflictIds;

    ResolutionException(String message, List<String> conflictIds) {
      super(message);
      this.conflictIds = List.copyOf(conflictIds);
    }

    /** The conflicts the problem concerns. */
    public List<String> conflictIds() {
      return conflictIds;
    }
  }

  private final ModelSnapshot base;
  private final ModelSnapshot ours;
  private final ModelSnapshot theirs;
  private final SortedMap<RecordRef, Object> settled;
  private final List<Item> items;
  private final List<Conflict> conflicts;
  private List<Diagnostic> inputDiagnostics;

  MergeResult(
      ModelSnapshot base,
      ModelSnapshot ours,
      ModelSnapshot theirs,
      SortedMap<RecordRef, Object> settled,
      List<Item> items) {
    this.base = base;
    this.ours = ours;
    this.theirs = theirs;
    this.settled = Collections.unmodifiableSortedMap(new TreeMap<>(settled));
    this.items = List.copyOf(items);
    var all = new ArrayList<Conflict>();
    for (var item : items) all.addAll(item.conflicts());
    all.sort(Comparator.comparing(Conflict::ref).thenComparing(Conflict::id));
    this.conflicts = List.copyOf(all);
  }

  public ModelSnapshot base() {
    return base;
  }

  public ModelSnapshot ours() {
    return ours;
  }

  public ModelSnapshot theirs() {
    return theirs;
  }

  /**
   * A name for an element or diagram ID from any of the three revisions (ours first), for showing a
   * conflict's affected items; the ID itself if none has it.
   */
  public String name(UUID id) {
    for (var s : List.of(ours, theirs, base)) {
      if (s.elements().containsKey(id))
        return s.elements().get(id).kind().jsonName() + " " + ModelText.qualifiedName(s, id);
      if (s.diagrams().containsKey(id)) return "Diagram " + s.diagrams().get(id).name();
    }
    return id.toString();
  }

  /** Conflicts in record order. */
  public List<Conflict> conflicts() {
    return conflicts;
  }

  public boolean hasConflicts() {
    return !conflicts.isEmpty();
  }

  public Optional<Conflict> conflict(String id) {
    return conflicts.stream().filter(c -> c.id().equals(id)).findFirst();
  }

  /** The merged model of a merge without conflicts. */
  public Resolved merged() {
    try {
      return resolve(Map.of());
    } catch (ResolutionException e) {
      throw new IllegalStateException("The merge has conflicts: " + e.getMessage(), e);
    }
  }

  /**
   * Applies one resolution per conflict and validates the result.
   *
   * @throws ResolutionException if a conflict has no resolution, a resolution names an unknown
   *     conflict, gives a value for a record-level conflict, or produces an invalid record
   */
  public Resolved resolve(Map<String, Resolution> resolutions) throws ResolutionException {
    var unknown = new ArrayList<String>();
    for (var id : resolutions.keySet()) if (conflict(id).isEmpty()) unknown.add(id);
    if (!unknown.isEmpty())
      throw new ResolutionException("Unknown conflicts: " + String.join(", ", unknown), unknown);
    var missing = conflicts.stream().map(Conflict::id).filter(id -> !resolutions.containsKey(id));
    var missingIds = missing.toList();
    if (!missingIds.isEmpty())
      throw new ResolutionException(
          missingIds.size() + " conflict(s) are not resolved: " + String.join(", ", missingIds),
          missingIds);

    var result = new TreeMap<RecordRef, Object>(settled);
    for (var item : items) {
      switch (item) {
        case FieldItem f -> {
          var fields = new LinkedHashMap<Path, JsonValue>();
          var byPath = new HashMap<String, Conflict>();
          for (var c : f.conflicts()) byPath.put(c.field(), c);
          for (var entry : f.fields().entrySet()) {
            var value = entry.getValue();
            if (value == null) {
              var c = byPath.get(entry.getKey().toString());
              var r = resolutions.get(c.id());
              value = r.value() != null ? r.value() : c.value(r.side());
            }
            if (value != null) fields.put(entry.getKey(), value);
          }
          try {
            result.put(f.ref(), RecordFields.decode(f.ref(), fields));
          } catch (FormatException | IllegalArgumentException e) {
            var ids = f.conflicts().stream().map(Conflict::id).toList();
            throw new ResolutionException(
                "The chosen values for "
                    + f.conflicts().getFirst().label()
                    + " do not form a valid record: "
                    + e.getMessage(),
                ids);
          }
        }
        case RecordItem r -> {
          var choice = resolutions.get(r.conflict().id());
          if (choice.side() == null)
            throw new ResolutionException(
                "Choose a side for "
                    + r.conflict().label()
                    + "; a new value applies to fields only",
                List.of(r.conflict().id()));
          var value =
              switch (choice.side()) {
                case BASE -> r.base();
                case OURS -> r.ours();
                case THEIRS -> r.theirs();
              };
          if (value == null) result.remove(r.conflict().ref());
          else result.put(r.conflict().ref(), value);
        }
        case DiagramItem d -> {
          var choice = resolutions.get(d.conflict().id());
          if (choice.side() == null)
            throw new ResolutionException(
                "Choose a side for " + d.conflict().label(), List.of(d.conflict().id()));
          var chosen =
              switch (choice.side()) {
                case BASE -> d.base();
                case OURS -> d.ours();
                case THEIRS -> d.theirs();
              };
          result.putAll(chosen);
        }
      }
    }
    var manifest = (ModelManifest) result.remove(RecordRef.manifest(base.modelId()));
    var builder = ModelSnapshot.builder(manifest == null ? ours.manifest() : manifest);
    for (var value : result.values())
      switch (value) {
        case Element e -> builder.put(e);
        case Diagram d -> builder.put(d);
        case DiagramNode n -> builder.put(n);
        case DiagramEdge e -> builder.put(e);
        default -> throw new IllegalStateException("Unexpected record " + value);
      }
    var snapshot = builder.build();
    var diagnostics = new ArrayList<Diagnostic>(ModelValidator.validate(snapshot));
    var known = new HashSet<String>();
    for (var d : inputDiagnostics()) known.add(key(d));
    var introduced = diagnostics.stream().filter(d -> !known.contains(key(d))).toList();
    return new Resolved(snapshot, diagnostics, introduced);
  }

  private synchronized List<Diagnostic> inputDiagnostics() {
    if (inputDiagnostics == null) {
      var list = new ArrayList<Diagnostic>(ModelValidator.validate(ours));
      list.addAll(ModelValidator.validate(theirs));
      inputDiagnostics = List.copyOf(list);
    }
    return inputDiagnostics;
  }

  private static String key(Diagnostic d) {
    return d.code() + " " + new TreeSet<>(d.ids());
  }

  /** One line per conflict, for reports. */
  public List<String> lines() {
    var out = new ArrayList<String>();
    out.add(
        conflicts.isEmpty() ? "No conflicts" : conflicts.size() + " conflict(s) need a decision");
    for (var c : conflicts) {
      out.add(
          "! "
              + c.kind()
              + " "
              + c.label()
              + (c.field() == null ? "" : " — " + c.field())
              + "  ["
              + c.id()
              + "]");
      out.add("    base:   " + c.baseText());
      out.add("    ours:   " + c.oursText());
      out.add("    theirs: " + c.theirsText());
    }
    return out;
  }
}
