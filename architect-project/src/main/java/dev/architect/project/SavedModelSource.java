package dev.architect.project;

import dev.architect.profiles.model.ForeignRefs;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import java.util.*;

/**
 * The models of a project as saved (docs/projects.md: another model is seen as saved), shared by
 * everything that reads other models: {@link ProjectModels} views, {@link ProjectReferences} and
 * Find Usages. An implementation serves an open model from memory and reads a model that is not
 * open from its folder, at most once until its files change.
 *
 * <p>Snapshots are immutable, so a caller may keep one; whether it is still the saved state is told
 * by asking again. Safe to call from any thread.
 */
public interface SavedModelSource {
  /** The project, as currently listed. */
  Project project();

  /** {@code model} as saved, read from its folder when needed; empty when it cannot be read. */
  Optional<Snapshot> saved(ModelEntry model);

  /** {@code model} as saved if that is known without reading any file, else empty. */
  Optional<Snapshot> inMemory(ModelEntry model);

  /**
   * The table of other models' items that {@code model} references or shows ({@link ForeignRefs}),
   * as saved. Reads at most the root record when the model is not in memory. Since edits add
   * entries at once and only a save removes them, it may list too much but never too little: a safe
   * filter for which models can use an item.
   */
  default SortedMap<UUID, ForeignRefs.Entry> references(ModelEntry model) {
    var known = inMemory(model);
    if (known.isPresent()) return ForeignRefs.of(known.get());
    return ForeignRefs.parse(
        dev.architect.storage.GenericReader.rootExtension(project().folder(model), ForeignRefs.KEY)
            .orElse(null));
  }

  /**
   * Checks the models that are not open against their files, so a change made outside (a checkout,
   * another tool) is read again. Called before each explicit lookup (Find Usages, the delete
   * warning); nothing to do for a source that reads each model once.
   */
  default void refresh() {}

  /**
   * This source with each open model in its current state, unsaved edits included: for lookups that
   * show the user what is there now (Find Usages). Validation keeps reading the saved state. A
   * source with no open models is its own current view.
   */
  default SavedModelSource current() {
    return this;
  }
}
