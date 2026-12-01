package dev.architect.project;

import dev.architect.model.generic.Value;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.ShownIn;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import java.util.*;

/**
 * Impact analysis across a project (docs/projects.md): which items of other models reference items
 * of a model, as saved. Used before deleting or renaming and by Find Usages.
 *
 * <p>Each lookup reads the models from a {@link SavedModelSource}: a window's or MCP host's shared
 * saved models (open models from memory; their {@linkplain SavedModelSource#current current view}
 * for Find Usages), or, given a {@link Project}, each model read once. Only models whose
 * {@linkplain SavedModelSource#references reference table} lists a target or one of its referrers,
 * and the target's own model, are searched; the others cost at most their root record.
 */
public final class ProjectReferences {
  private ProjectReferences() {}

  /** An item of another model that references {@code target}, with the property holding it. */
  public record Incoming(
      ModelEntry model,
      String modelName,
      UUID item,
      String itemName,
      String property,
      UUID target) {
    @Override
    public String toString() {
      return modelName + " › " + itemName + " (" + property + ")";
    }
  }

  /**
   * The references to any of {@code targets} (items of model {@code owner}) from the project's
   * other models, as saved.
   */
  public static List<Incoming> incoming(
      Project project, UUID owner, Set<UUID> targets, Capabilities capabilities) {
    return incoming(new ProjectModels.FromDisk(project, capabilities), owner, targets);
  }

  /** {@link #incoming(Project, UUID, Set, Capabilities)} read from {@code source}. */
  public static List<Incoming> incoming(SavedModelSource source, UUID owner, Set<UUID> targets) {
    var out = new ArrayList<Incoming>();
    for (var e : candidates(source, owner, targets).entrySet())
      incoming(e.getKey(), e.getValue(), targets, out);
    return sortIncoming(out);
  }

  /** A diagram of another model that shows {@code target}, with how many views. */
  public record Shown(
      ModelEntry model,
      String modelName,
      UUID diagram,
      String diagramName,
      UUID target,
      List<ShownIn.Way> ways) {
    public Shown {
      ways = List.copyOf(ways);
    }

    /** How many views show the target itself. */
    public int views() {
      return (int) ways.stream().filter(w -> w.how() == ShownIn.How.ITSELF).count();
    }

    /** What the diagram shows: "shows it", "shows it as the type of property 'x'", … */
    public String detail() {
      return ShownIn.describe(ways);
    }

    @Override
    public String toString() {
      return modelName + " › " + diagramName;
    }
  }

  /**
   * The diagrams of the project's other models that show any of {@code targets} (items of model
   * {@code owner}), as saved.
   */
  public static List<Shown> shown(
      Project project, UUID owner, Set<UUID> targets, Capabilities capabilities) {
    return shown(new ProjectModels.FromDisk(project, capabilities), owner, targets);
  }

  /** {@link #shown(Project, UUID, Set, Capabilities)} read from {@code source}. */
  public static List<Shown> shown(SavedModelSource source, UUID owner, Set<UUID> targets) {
    return usages(source, owner, targets).shown();
  }

  /** What Find Usages lists from other models: their references to the targets and diagrams. */
  public record Usages(List<Incoming> incoming, List<Shown> shown) {
    public Usages {
      incoming = List.copyOf(incoming);
      shown = List.copyOf(shown);
    }
  }

  /**
   * Both {@link #incoming} and {@link #shown} for {@code targets} (items of model {@code owner}),
   * from one read of each other model, as saved.
   */
  public static Usages usages(
      Project project, UUID owner, Set<UUID> targets, Capabilities capabilities) {
    return usages(new ProjectModels.FromDisk(project, capabilities), owner, targets);
  }

  /** {@link #usages(Project, UUID, Set, Capabilities)} read from {@code source}. */
  public static Usages usages(SavedModelSource source, UUID owner, Set<UUID> targets) {
    return usagesOfForeign(source, owner, owner, targets);
  }

  /**
   * What Find Usages lists, from model {@code from}, for {@code targets} that are items of another
   * model, {@code home}, which {@code from} shows or references: the references and diagrams of the
   * project's models other than {@code from}, as saved, including {@code home}'s own references,
   * connection ends and diagrams, which its reference table does not list.
   */
  public static Usages usagesOfForeign(
      SavedModelSource source, UUID from, UUID home, Set<UUID> targets) {
    return usages(source, from, home, targets, null);
  }

  /** Uses the caller's snapshot for the active model, including edits in a standalone session. */
  public static Usages usages(
      SavedModelSource source, Snapshot current, UUID home, Set<UUID> targets) {
    return usages(source, current.modelId(), home, targets, current);
  }

  private record IndexedModel(Snapshot snapshot, Index index) {
    IndexedModel(Snapshot snapshot) {
      this(snapshot, Index.of(snapshot));
    }
  }

  private static Usages usages(
      SavedModelSource source, UUID from, UUID home, Set<UUID> targets, Snapshot current) {
    if (targets.isEmpty()) return new Usages(List.of(), List.of());
    source.refresh();
    var tables = new LinkedHashMap<ModelEntry, Set<UUID>>();
    var homes = new HashMap<UUID, IndexedModel>();
    var viewSubjects = new HashSet<>(targets);
    var incoming = new ArrayList<Incoming>();
    // First find the elements that reference a target, including ones in its owning model.
    for (var m : source.project().models()) {
      var active = current != null && m.id().equals(from);
      var references = active ? current.foreignRefs().keySet() : source.references(m).keySet();
      tables.put(m, references);
      if (!m.id().equals(home) && Collections.disjoint(references, targets)) continue;
      var s = active ? current : source.saved(m).orElse(null);
      if (s == null) continue;
      var model = new IndexedModel(s);
      homes.put(m.id(), model);
      var index = model.index();
      for (var target : targets)
        for (var usage : index.incoming(target)) viewSubjects.add(usage.source());
      if (!m.id().equals(from)) {
        if (m.id().equals(home)) ownReferences(m, s, index, targets, incoming);
        else incoming(m, s, targets, incoming);
      }
    }
    // A diagram can name the referrer without naming its type anywhere in its model.
    var shown = new ArrayList<Shown>();
    var orderedTargets = new TreeSet<>(targets);
    for (var entry : tables.entrySet()) {
      var m = entry.getKey();
      if (m.id().equals(from)
          || (!homes.containsKey(m.id()) && Collections.disjoint(entry.getValue(), viewSubjects)))
        continue;
      var model = homes.get(m.id());
      if (model == null) model = source.saved(m).map(IndexedModel::new).orElse(null);
      if (model == null) continue;
      var s = model.snapshot();
      var modelName = Names.name(s, s.modelId());
      for (var target : orderedTargets) {
        var diagrams =
            ShownIn.of(
                s,
                model.index(),
                target,
                id -> Optional.ofNullable(homes.get(id)).map(IndexedModel::snapshot));
        for (var diagram : diagrams.entrySet()) {
          var d = s.diagrams().get(diagram.getKey());
          shown.add(new Shown(m, modelName, d.id(), d.name(), target, diagram.getValue()));
        }
      }
    }
    return new Usages(sortIncoming(incoming), sortShown(shown));
  }

  /** References and connection ends in the model that owns the target. */
  private static void ownReferences(
      ModelEntry m, Snapshot s, Index index, Set<UUID> targets, List<Incoming> incoming) {
    var modelName = Names.name(s, s.modelId());
    for (var target : targets) {
      if (!s.contains(target)) continue;
      var listed = new HashSet<UUID>();
      for (var u : index.incoming(target)) {
        if (!s.contains(u.source())) continue;
        listed.add(u.source());
        incoming.add(
            new Incoming(
                m, modelName, u.source(), Names.name(s, u.source()), u.path().key(), target));
      }
      for (var e : index.ends(target))
        if (s.contains(e.connection()) && listed.add(e.connection()))
          incoming.add(
              new Incoming(
                  m,
                  modelName,
                  e.connection(),
                  Names.name(s, e.connection()),
                  e.end().role(),
                  target));
    }
  }

  /**
   * The other models whose reference table lists one of {@code targets}, as saved, in project
   * order; the source first checks the models that are not open against their files.
   */
  private static Map<ModelEntry, Snapshot> candidates(
      SavedModelSource source, UUID owner, Set<UUID> targets) {
    var out = new LinkedHashMap<ModelEntry, Snapshot>();
    if (targets.isEmpty()) return out;
    source.refresh();
    for (var m : source.project().models()) {
      if (m.id().equals(owner)) continue;
      if (source.references(m).keySet().stream().noneMatch(targets::contains)) continue;
      source.saved(m).ifPresent(s -> out.put(m, s));
    }
    return out;
  }

  /** Adds the references to {@code targets} from model {@code m}, saved as {@code s}. */
  private static void incoming(ModelEntry m, Snapshot s, Set<UUID> targets, List<Incoming> out) {
    var table = ForeignRefs.of(s);
    if (table.keySet().stream().noneMatch(targets::contains)) return;
    var modelName = Names.name(s, s.modelId());
    for (var item : s.items())
      for (var e : item.values().entrySet())
        for (var target : refs(e.getValue()))
          if (targets.contains(target) && table.containsKey(target))
            out.add(
                new Incoming(
                    m, modelName, item.id(), Names.name(s, item.id()), e.getKey(), target));
  }

  private static List<Incoming> sortIncoming(List<Incoming> out) {
    out.sort(Comparator.comparing(Incoming::modelName).thenComparing(Incoming::itemName));
    return out;
  }

  private static List<Shown> sortShown(List<Shown> out) {
    out.sort(Comparator.comparing(Shown::modelName).thenComparing(Shown::diagramName));
    return out;
  }

  /** A model of the project that references or shows items of another model. */
  public record Dependent(ModelEntry model, String modelName, int targets) {
    @Override
    public String toString() {
      return modelName + " (" + targets + " element(s))";
    }
  }

  /**
   * The project's other models that reference or show items of model {@code owner}, as saved: what
   * removing it would leave unresolved.
   */
  public static List<Dependent> dependents(Project project, UUID owner, Capabilities capabilities) {
    return dependents(new ProjectModels.FromDisk(project, capabilities), owner);
  }

  /**
   * {@link #dependents(Project, UUID, Capabilities)} read from {@code source}: only the reference
   * tables, so a model that is not in memory costs its root record.
   */
  public static List<Dependent> dependents(SavedModelSource source, UUID owner) {
    source.refresh();
    var out = new ArrayList<Dependent>();
    var project = source.project();
    for (var m : project.models()) {
      if (m.id().equals(owner)) continue;
      var count =
          (int) source.references(m).values().stream().filter(e -> owner.equals(e.model())).count();
      if (count == 0) continue;
      var name =
          source.inMemory(m).map(s -> Names.name(s, s.modelId())).orElseGet(() -> project.name(m));
      out.add(new Dependent(m, name, count));
    }
    out.sort(Comparator.comparing(Dependent::modelName));
    return out;
  }

  private static Set<UUID> refs(Value value) {
    var out = new LinkedHashSet<UUID>();
    collect(value, out);
    return out;
  }

  private static void collect(Value value, Set<UUID> out) {
    if (value instanceof Value.Ref r) out.add(r.target());
    else if (value instanceof Value.Many m) m.values().forEach(v -> collect(v, out));
    else if (value instanceof Value.Struct s) s.fields().values().forEach(v -> collect(v, out));
  }
}
