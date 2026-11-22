package dev.architect.desktop;

import dev.architect.application.ModelSessions;
import dev.architect.commands.generic.AddNode;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.Bounds;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlGenerator;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.testkit.GitRepo;
import java.nio.file.*;
import java.util.*;

/**
 * A project of several generated UML models that reference each other, committed to Git, for the
 * project benchmark and the load-count tests (PERFORMANCE_PLAN.md phase 0).
 *
 * <p>Model {@code i} ({@code i ≥ 1}) types {@code references} attributes with classes of model
 * {@code i − 1} and of model 0, the hub, and shows {@code views} of model 0's classes on its first
 * diagram. Every model but the hub therefore depends on the hub, and {@link #hubClass} is used by
 * all of them.
 *
 * @param models the entries in project order, A1, A2, …
 * @param hubClass a class of A1 that every other model references and shows
 */
record ProjectFixture(
    GitRepo repo, Path root, Project project, List<ModelEntry> models, UUID hubClass) {

  /** The item counts of the reference project's models (elements plus connections). */
  static final int[] REFERENCE = {710, 272, 640, 1316, 2175, 907, 118, 2407};

  static ProjectFixture create(
      Path temp, int[] sizes, long seed, int references, int views, boolean commit)
      throws Exception {
    var repo = GitRepo.init(temp.resolve("repo"));
    var root = repo.dir().resolve("design");
    var project = Project.create(root, "Benchmark");
    var caps = UmlSamples.capabilities();
    var snapshots = new ArrayList<Snapshot>();
    for (int i = 0; i < sizes.length; i++) {
      var generated = UmlGenerator.generate(sizes[i], seed + i);
      var named = GitWorkflowTest.renamed(generated.modelId(), "A" + (i + 1)).apply(generated);
      snapshots.add(named);
      var source = UmlSamples.write(temp.resolve("src/a" + (i + 1)), named);
      project = project.importModel(source, caps).project();
    }
    var models = project.models();
    var hub = classes(snapshots.getFirst());
    var sessions = new ModelSessions(UmlWindows.runtime());
    for (int i = 1; i < models.size(); i++) {
      var previous = classes(snapshots.get(i - 1));
      var own = snapshots.get(i);
      var attributes =
          own.items().stream()
              .filter(it -> it.stereotype().name().equals("Property"))
              .map(it -> it.id())
              .sorted()
              .toList();
      var diagram = own.diagrams().keySet().stream().sorted().findFirst().orElseThrow();
      try (var session = sessions.open(project.folder(models.get(i)))) {
        var edits = new ArrayList<dev.architect.commands.generic.Edit>();
        for (int r = 0; r < Math.min(references, attributes.size()); r++) {
          // Half to the hub, half to the previous model.
          var target = r % 2 == 0 ? hub.get(r / 2 % hub.size()) : previous.get(r % previous.size());
          edits.add(SetValue.of(attributes.get(r), "type", new Value.Ref(target)));
        }
        for (int v = 0; v < views; v++)
          edits.add(
              new AddNode(
                  diagram, hub.get(v % hub.size()), Bounds.of(1200 + v * 200.0, 0, 180, 120)));
        session.execute("Cross-model references", edits);
        session.save();
      }
    }
    if (commit) repo.commitAll("benchmark project");
    return new ProjectFixture(repo, root, Project.open(root), models, hub.getFirst());
  }

  Path folder(int index) {
    return project.folder(models.get(index));
  }

  /** The classes of a model, by ID. */
  static List<UUID> classes(Snapshot s) {
    return s.items().stream()
        .filter(i -> i.stereotype().name().equals("Class"))
        .map(i -> i.id())
        .sorted()
        .toList();
  }

  /** A record count per model, for reports. */
  static int records(Snapshot s) {
    return s.items().size() + s.diagrams().size() + s.nodes().size() + s.edges().size();
  }
}
