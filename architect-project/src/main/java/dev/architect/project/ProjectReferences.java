package dev.architect.project;

import dev.architect.model.generic.Value;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.profiles.model.Names;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import java.util.*;

/**
 * Impact analysis across a project (docs/projects.md): which items of other models reference items
 * of a model, read from their saved folders. Used before deleting or renaming and by Find Usages.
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
    var out = new ArrayList<Incoming>();
    if (targets.isEmpty()) return out;
    for (var m : project.models()) {
      if (m.id().equals(owner)) continue;
      var load = GenericReader.load(project.folder(m), capabilities);
      if (load.snapshot() == null) continue;
      var s = load.snapshot();
      var table = ForeignRefs.of(s);
      if (table.keySet().stream().noneMatch(targets::contains)) continue;
      var modelName = Names.name(s, s.modelId());
      for (var item : s.items())
        for (var e : item.values().entrySet())
          for (var target : refs(e.getValue()))
            if (targets.contains(target) && table.containsKey(target))
              out.add(
                  new Incoming(
                      m, modelName, item.id(), Names.name(s, item.id()), e.getKey(), target));
    }
    out.sort(Comparator.comparing(Incoming::modelName).thenComparing(Incoming::itemName));
    return out;
  }

  /** A diagram of another model that shows {@code target}, with how many views. */
  public record Shown(
      ModelEntry model,
      String modelName,
      UUID diagram,
      String diagramName,
      UUID target,
      int views) {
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
    var out = new ArrayList<Shown>();
    if (targets.isEmpty()) return out;
    for (var m : project.models()) {
      if (m.id().equals(owner)) continue;
      var load = GenericReader.load(project.folder(m), capabilities);
      if (load.snapshot() == null) continue;
      var s = load.snapshot();
      var table = ForeignRefs.of(s);
      if (table.keySet().stream().noneMatch(targets::contains)) continue;
      var counts = new TreeMap<UUID, Map<UUID, Integer>>();
      for (var n : s.nodes().values())
        if (targets.contains(n.itemId()) && table.containsKey(n.itemId()))
          counts
              .computeIfAbsent(n.diagramId(), d -> new TreeMap<>())
              .merge(n.itemId(), 1, Integer::sum);
      var modelName = Names.name(s, s.modelId());
      counts.forEach(
          (diagram, byTarget) ->
              byTarget.forEach(
                  (target, views) ->
                      out.add(
                          new Shown(
                              m,
                              modelName,
                              diagram,
                              s.diagrams().containsKey(diagram)
                                  ? s.diagrams().get(diagram).name()
                                  : diagram.toString(),
                              target,
                              views))));
    }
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
    var out = new ArrayList<Dependent>();
    for (var m : project.models()) {
      if (m.id().equals(owner)) continue;
      var load = GenericReader.load(project.folder(m), capabilities);
      if (load.snapshot() == null) continue;
      var s = load.snapshot();
      var count =
          (int) ForeignRefs.of(s).values().stream().filter(e -> owner.equals(e.model())).count();
      if (count > 0) out.add(new Dependent(m, Names.name(s, s.modelId()), count));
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
