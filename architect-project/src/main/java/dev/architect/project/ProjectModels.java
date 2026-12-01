package dev.architect.project;

import dev.architect.model.generic.Item;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.ForeignModels;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The other models of a project as {@link ForeignModels} for one of its models, as saved: a thin
 * view of a {@link SavedModelSource} without {@code self}. It holds no copy: every lookup asks the
 * source, so views of the same source share one snapshot per model, and a model's new saved state
 * is seen by every view at once. A model that cannot be read contributes nothing (its references
 * are unresolved warnings).
 *
 * <p>A lookup asks the models already in memory first and reads the others only when none of those
 * has the item, so resolving references into open models reads no file.
 */
public final class ProjectModels implements ForeignModels {
  private final SavedModelSource source;
  private final UUID self;

  /** The view of {@code source} for model {@code self}. */
  public ProjectModels(SavedModelSource source, UUID self) {
    this.source = Objects.requireNonNull(source);
    this.self = self;
  }

  /**
   * A standalone view for one-off use (the CLI, project validation): each other model read from its
   * folder once, on first use, and kept.
   */
  public ProjectModels(Project project, UUID self, Capabilities capabilities) {
    this(new FromDisk(project, capabilities), self);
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

  /** Where this view reads the models from. */
  public SavedModelSource source() {
    return source;
  }

  public Project project() {
    return source.project();
  }

  /** This model's view of the project, including the other open sessions' edits. */
  public ProjectModels current() {
    return new ProjectModels(source.current(), self);
  }

  /** The model this view is for, which it leaves out. */
  public UUID self() {
    return self;
  }

  @Override
  public Optional<Foreign> find(UUID item) {
    var others = others();
    for (var m : others) {
      var s = source.inMemory(m);
      if (s.isPresent()) {
        var found = own(m, s.get(), item);
        if (found.isPresent()) return found;
      }
    }
    for (var m : others) {
      if (source.inMemory(m).isPresent()) continue;
      var s = source.saved(m);
      if (s.isPresent()) {
        var found = own(m, s.get(), item);
        if (found.isPresent()) return found;
      }
    }
    return Optional.empty();
  }

  /** {@code item} when it is one of the model's own items (not a profile's resident item). */
  private static Optional<Foreign> own(ModelEntry m, Snapshot s, UUID item) {
    if (!s.contains(item)) return Optional.empty();
    return s.item(item).map(i -> new Foreign(m.id(), Names.name(s, s.modelId()), i));
  }

  @Override
  public List<Item> children(UUID owner) {
    var found = find(owner);
    if (found.isEmpty()) return List.of();
    return snapshot(found.get().model()).map(s -> s.children(owner)).orElse(List.of());
  }

  @Override
  public String sourceName(Foreign target, ProfileEnvironment fallback) {
    var source = snapshot(target.model());
    return Names.storedName(
        source.isEmpty() ? fallback : source.get().environment(), target.item());
  }

  /** The other models that can be read, by model ID in project order, as saved. */
  public Map<UUID, Snapshot> snapshots() {
    var out = new LinkedHashMap<UUID, Snapshot>();
    for (var m : others()) source.saved(m).ifPresent(s -> out.put(m.id(), s));
    return Collections.unmodifiableMap(out);
  }

  /** Every item of the other models, by name order of model then item, for pickers. */
  @Override
  public List<Foreign> all() {
    var seen = new HashSet<UUID>();
    var out = new ArrayList<Foreign>();
    var environments = new HashMap<UUID, ProfileEnvironment>();
    for (var e : snapshots().entrySet()) {
      var s = e.getValue();
      environments.put(e.getKey(), s.environment());
      var name = Names.name(s, s.modelId());
      for (var item : s.items())
        if (seen.add(item.id())) out.add(new Foreign(e.getKey(), name, item));
    }
    out.sort(
        Comparator.comparing(Foreign::modelName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(
                f -> Names.storedName(environments.get(f.model()), f.item()),
                String.CASE_INSENSITIVE_ORDER));
    return out;
  }

  @Override
  public Optional<Snapshot> snapshot(UUID model) {
    return source.project().model(model).flatMap(source::saved);
  }

  private List<ModelEntry> others() {
    var out = new ArrayList<ModelEntry>();
    for (var m : source.project().models()) if (!m.id().equals(self)) out.add(m);
    return out;
  }

  /**
   * Every model of a project read from its folder on first use and kept, for one-off use: nothing
   * is open, and nothing is read again.
   */
  public static final class FromDisk implements SavedModelSource {
    private final Project project;
    private final Capabilities capabilities;
    private final Map<UUID, Optional<Snapshot>> loaded = new ConcurrentHashMap<>();

    public FromDisk(Project project, Capabilities capabilities) {
      this.project = Objects.requireNonNull(project);
      this.capabilities = Objects.requireNonNull(capabilities);
    }

    @Override
    public Project project() {
      return project;
    }

    @Override
    public Optional<Snapshot> saved(ModelEntry model) {
      var known = loaded.get(model.id());
      if (known != null) return known;
      synchronized (this) {
        return loaded.computeIfAbsent(model.id(), id -> load(model));
      }
    }

    @Override
    public Optional<Snapshot> inMemory(ModelEntry model) {
      return loaded.getOrDefault(model.id(), Optional.empty());
    }

    private Optional<Snapshot> load(ModelEntry model) {
      return Optional.ofNullable(
          GenericReader.load(project.folder(model), capabilities).snapshot());
    }
  }
}
