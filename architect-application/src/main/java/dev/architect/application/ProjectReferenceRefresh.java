package dev.architect.application;

import dev.architect.commands.generic.RefreshReferences;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.profiles.model.Names;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import dev.architect.storage.ModelLockedException;
import java.io.IOException;
import java.util.*;

/**
 * Brings the reference table of every model of a project that references other models up to date
 * ({@link RefreshReferences}: names after renames, unused entries removed) and saves the models
 * that change, each in its own journaled save (docs/projects.md). A model open for editing is
 * reported and left as it is; it is refreshed by its next save.
 */
public final class ProjectReferenceRefresh {
  private ProjectReferenceRefresh() {}

  /** The outcome of refreshing one model's reference table. */
  public record Refreshed(ModelEntry model, String modelName, Status status, String message) {
    public enum Status {
      UPDATED,
      UNCHANGED,
      FAILED
    }

    @Override
    public String toString() {
      return model.path()
          + "  "
          + modelName
          + "  "
          + status.name().toLowerCase(Locale.ROOT)
          + (message.isEmpty() ? "" : ": " + message);
    }
  }

  public static List<Refreshed> refresh(Project project, ApplicationRuntime runtime) {
    var sessions = new ModelSessions(runtime);
    var out = new ArrayList<Refreshed>();
    for (var m : project.models()) {
      var folder = project.folder(m);
      var load = GenericReader.load(folder, runtime.capabilities());
      if (load.snapshot() == null || ForeignRefs.of(load.snapshot()).isEmpty()) continue;
      var name = Names.name(load.snapshot(), load.snapshot().modelId());
      try (var session = sessions.open(folder)) {
        var result = session.execute(new RefreshReferences());
        if (result.transaction().delta().isEmpty()) {
          out.add(new Refreshed(m, name, Refreshed.Status.UNCHANGED, ""));
          continue;
        }
        session.save();
        out.add(new Refreshed(m, name, Refreshed.Status.UPDATED, ""));
      } catch (ModelLockedException e) {
        out.add(new Refreshed(m, name, Refreshed.Status.FAILED, "in use; refreshed when saved"));
      } catch (IOException | RuntimeException e) {
        out.add(new Refreshed(m, name, Refreshed.Status.FAILED, String.valueOf(e.getMessage())));
      }
    }
    return out;
  }
}
