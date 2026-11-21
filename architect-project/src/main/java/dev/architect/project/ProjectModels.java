package dev.architect.project;

import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.ForeignModels;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import java.util.*;

/**
 * The other models of a project as {@link ForeignModels} for one of its models: each read from its
 * folder once, on first use, as saved on disk. A model that cannot be read contributes nothing (its
 * references are unresolved warnings).
 */
public final class ProjectModels implements ForeignModels {
  private final Project project;
  private final UUID self;
  private final Capabilities capabilities;
  private volatile Map<UUID, Foreign> items;
  private volatile Map<UUID, Snapshot> snapshots;

  public ProjectModels(Project project, UUID self, Capabilities capabilities) {
    this.project = project;
    this.self = self;
    this.capabilities = capabilities;
  }

  /** The project models of the model in {@code folder}, or {@link ForeignModels#NONE}. */
  public static ForeignModels forModel(
      java.nio.file.Path folder, UUID self, Capabilities capabilities) {
    var root = Project.rootOf(folder);
    if (root.isEmpty()) return ForeignModels.NONE;
    try {
      return new ProjectModels(Project.open(root.get()), self, capabilities);
    } catch (java.io.IOException | ProjectException e) {
      return ForeignModels.NONE;
    }
  }

  @Override
  public Optional<Foreign> find(UUID item) {
    return Optional.ofNullable(index().get(item));
  }

  @Override
  public List<dev.architect.model.generic.Item> children(UUID owner) {
    var found = find(owner);
    if (found.isEmpty()) return List.of();
    var model = snapshots().get(found.get().model());
    return model == null ? List.of() : model.children(owner);
  }

  @Override
  public String sourceName(Foreign target, dev.architect.profiles.ProfileEnvironment fallback) {
    var source = snapshots().get(target.model());
    return Names.storedName(source == null ? fallback : source.environment(), target.item());
  }

  /** The other models, by model ID, as saved. */
  public Map<UUID, Snapshot> snapshots() {
    index();
    return snapshots;
  }

  public Project project() {
    return project;
  }

  /** Every item of the other models, by name order of model then item, for pickers. */
  @Override
  public List<Foreign> all() {
    var out = new ArrayList<>(index().values());
    var models = snapshots;
    out.sort(
        Comparator.comparing(Foreign::modelName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(
                f -> Names.storedName(models.get(f.model()).environment(), f.item()),
                String.CASE_INSENSITIVE_ORDER));
    return out;
  }

  private Map<UUID, Foreign> index() {
    var result = items;
    if (result != null) return result;
    synchronized (this) {
      if (items != null) return items;
      var map = new HashMap<UUID, Foreign>();
      var models = new LinkedHashMap<UUID, Snapshot>();
      for (ModelEntry m : project.models()) {
        if (m.id().equals(self)) continue;
        var load = GenericReader.load(project.folder(m), capabilities);
        if (load.snapshot() == null) continue;
        var s = load.snapshot();
        models.put(m.id(), s);
        var name = Names.name(s, s.modelId());
        for (var item : s.items()) map.putIfAbsent(item.id(), new Foreign(m.id(), name, item));
      }
      snapshots = Collections.unmodifiableMap(models);
      items = result = Collections.unmodifiableMap(map);
      return result;
    }
  }
}
