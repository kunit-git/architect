package dev.architect.project;

import dev.architect.model.Diagnostic;
import dev.architect.profiles.*;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import dev.architect.validation.SnapshotValidator;
import java.util.*;

/**
 * Checks a whole project: the project file against its folders, every version in the profile
 * library (each must compile against the library and the bundled profiles), and every model
 * (storage diagnostics and structural and semantic findings, as {@code validate} reports them).
 */
public final class ProjectValidation {
  private ProjectValidation() {}

  /** The diagnostics of the project itself, of its library, and of each model by entry. */
  public record Result(
      List<Diagnostic> project,
      List<Diagnostic> profiles,
      SortedMap<String, List<Diagnostic>> models) {
    public boolean hasErrors() {
      return all().anyMatch(Diagnostic::isError);
    }

    public long errors() {
      return all().filter(Diagnostic::isError).count();
    }

    public long warnings() {
      return all().filter(d -> !d.isError()).count();
    }

    private java.util.stream.Stream<Diagnostic> all() {
      return java.util.stream.Stream.concat(
          java.util.stream.Stream.concat(project.stream(), profiles.stream()),
          models.values().stream().flatMap(List::stream));
    }
  }

  public static Result validate(
      Project project, Capabilities capabilities, Map<String, ConstraintCheck> checks) {
    var scan = project.profiles();
    var profiles = new ArrayList<Diagnostic>(scan.problems());
    for (var p : scan.repository().all()) {
      var loaded = Profiles.compile(p, scan.repository(), capabilities);
      for (var d : loaded.problems())
        if (d.isError())
          profiles.add(
              new Diagnostic(
                  d.severity(),
                  d.code(),
                  d.message(),
                  Project.PROFILES + "/" + p.key() + ": " + d.path(),
                  d.ids()));
    }
    var models = new TreeMap<String, List<Diagnostic>>();
    for (ModelEntry m : project.models()) {
      var load = GenericReader.load(project.folder(m), capabilities);
      var out = new ArrayList<>(load.diagnostics());
      // References to other models of the project are resolved and checked against them.
      var validator =
          new SnapshotValidator(checks, new ProjectModels(project, m.id(), capabilities));
      if (load.snapshot() != null)
        for (var f : validator.all(load.snapshot())) out.add(f.diagnostic());
      out.sort(Diagnostic.ORDER);
      models.put(m.path(), List.copyOf(out));
    }
    return new Result(project.diagnostics(), List.copyOf(profiles), models);
  }
}
