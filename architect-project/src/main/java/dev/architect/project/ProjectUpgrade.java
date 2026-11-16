package dev.architect.project;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ConstraintCheck;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.*;
import java.io.IOException;
import java.util.*;

/**
 * Upgrades every model of a project whose root profile is {@code profile} to another version from
 * the project library or the bundled profiles (docs/projects.md). Each model is planned on its own
 * ({@link ProfileMigration}) with the same mapping; with {@code apply}, every model that can take
 * the upgrade is upgraded and saved in its own journaled save, and the others are reported and left
 * unchanged. Models are opened one at a time, each with its own lock.
 */
public final class ProjectUpgrade {
  private ProjectUpgrade() {}

  public enum Status {
    /** Upgraded and saved. */
    UPGRADED,
    /** Can be upgraded (a dry run). */
    READY,
    /** Records would become invalid; needs a mapping. Not changed. */
    BLOCKED,
    /** Already at the target version. */
    UP_TO_DATE,
    /** Uses the profile only through another profile, which must be upgraded instead. */
    DEPENDENT,
    /** Could not be planned or saved (in use, unreadable, no target). Not changed. */
    FAILED
  }

  /** One model's outcome; {@code plan} is null unless the model was planned. */
  public record ModelResult(
      ModelEntry model,
      String name,
      String from,
      String to,
      Status status,
      String message,
      ProfileMigration.Plan plan,
      Snapshot before) {}

  /**
   * Plans, and with {@code apply} performs, the upgrade of every model of {@code profile}.
   *
   * @param version the version to move to, or null for the newest available
   * @param mappingJson a mapping as {@link ProfileUpgrades#mapping} reads it, or null
   */
  public static List<ModelResult> run(
      Project project,
      ProfileId profile,
      String version,
      Object mappingJson,
      boolean apply,
      Capabilities capabilities,
      Map<String, ConstraintCheck> checks) {
    return run(project, profile, null, version, mappingJson, apply, capabilities, checks);
  }

  /**
   * {@link #run(Project, ProfileId, String, Object, boolean, Capabilities, Map)} changing the
   * models of {@code profile} to another profile, {@code target}, that extends it or that it
   * extends (FIX_ARCH.md PX1); {@code target} null means a version of {@code profile}.
   */
  public static List<ModelResult> run(
      Project project,
      ProfileId profile,
      ProfileId target,
      String version,
      Object mappingJson,
      boolean apply,
      Capabilities capabilities,
      Map<String, ConstraintCheck> checks) {
    var results = new ArrayList<ModelResult>();
    for (var m : project.models())
      results.add(
          one(project, m, profile, target, version, mappingJson, apply, capabilities, checks));
    results.removeIf(Objects::isNull);
    return results;
  }

  /** The profile IDs the project's models select as root, with how many models use each. */
  public static SortedMap<ProfileId, Integer> rootProfiles(
      Project project, Capabilities capabilities) {
    var counts = new TreeMap<ProfileId, Integer>();
    for (var m : project.models()) {
      var load = GenericReader.load(project.folder(m), capabilities);
      var id =
          load.snapshot() != null
              ? Optional.of(load.snapshot().manifest().profile())
              : legacyProfile(project, m, capabilities);
      id.ifPresent(p -> counts.merge(p, 1, Integer::sum));
    }
    return counts;
  }

  private static Optional<ProfileId> legacyProfile(
      Project project, ModelEntry m, Capabilities capabilities) {
    var legacy = GenericReader.loadLegacy(project.folder(m), capabilities);
    return legacy.snapshot() == null
        ? Optional.empty()
        : Optional.of(legacy.snapshot().manifest().profile());
  }

  private static ModelResult one(
      Project project,
      ModelEntry m,
      ProfileId profile,
      ProfileId targetProfile,
      String version,
      Object mappingJson,
      boolean apply,
      Capabilities capabilities,
      Map<String, ConstraintCheck> checks) {
    var folder = project.folder(m);
    Session session = null;
    try {
      Editor editor;
      boolean legacy = false;
      try {
        session =
            Session.open(
                folder, capabilities, checks, UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
        editor = session.editor();
      } catch (ModelNotWritableException e) {
        if (!ProfileUpgrades.needsLegacyLoad(e.diagnostics()))
          return failed(m, folder.getFileName().toString(), firstError(e.diagnostics()));
        var load = GenericReader.loadLegacy(folder, capabilities);
        if (load.snapshot() == null)
          return failed(m, folder.getFileName().toString(), firstError(load.diagnostics()));
        editor = new Editor(load.snapshot());
        legacy = true;
      }
      var snapshot = editor.state().snapshot();
      var manifest = snapshot.manifest();
      var name = Names.name(snapshot, snapshot.modelId());
      var from = manifest.profile() + "@" + manifest.version();
      if (!manifest.profile().equals(profile)) {
        var through =
            snapshot.environment().lock().packages().stream().anyMatch(p -> p.id().equals(profile));
        return through
            ? new ModelResult(
                m,
                name,
                from,
                null,
                Status.DEPENDENT,
                "uses " + profile + " through " + manifest.profile() + "; upgrade that profile",
                null,
                snapshot)
            : null;
      }
      var target =
          ProfileUpgrades.target(
              snapshot, capabilities, project.repositories(), targetProfile, version);
      if (!target.found()) {
        var current =
            target.loaded() == null && target.problem().startsWith("The model already uses");
        return new ModelResult(
            m,
            name,
            from,
            null,
            current ? Status.UP_TO_DATE : Status.FAILED,
            target.problem(),
            null,
            snapshot);
      }
      var to = target.loaded().environment().root().key();
      MigrateRecords.Mapping mapping;
      try {
        mapping = ProfileUpgrades.mapping(mappingJson, target.loaded().environment());
      } catch (IllegalArgumentException e) {
        return new ModelResult(
            m, name, from, to, Status.FAILED, "Invalid mapping: " + e.getMessage(), null, snapshot);
      }
      var plan =
          ProfileMigration.plan(editor, target.loaded().environment(), mapping, capabilities);
      if (!plan.ok())
        return new ModelResult(
            m,
            name,
            from,
            to,
            Status.BLOCKED,
            plan.blocking().size() + " problem(s) affecting " + plan.affected().size() + " item(s)",
            plan,
            snapshot);
      if (!apply) return new ModelResult(m, name, from, to, Status.READY, "", plan, snapshot);
      ProfileMigration.apply(editor, plan);
      if (legacy) GenericStore.replace(folder, editor.state().snapshot(), capabilities);
      else session.save();
      return new ModelResult(m, name, from, to, Status.UPGRADED, "", plan, snapshot);
    } catch (ModelLockedException e) {
      return failed(m, folder.getFileName().toString(), "in use: " + e.getMessage());
    } catch (CommandException | IOException | IllegalArgumentException e) {
      return failed(m, folder.getFileName().toString(), String.valueOf(e.getMessage()));
    } finally {
      if (session != null)
        try {
          session.close();
        } catch (IOException e) {
          // The save, if any, completed; closing only releases the lock.
        }
    }
  }

  private static ModelResult failed(ModelEntry m, String name, String message) {
    return new ModelResult(m, name, null, null, Status.FAILED, message, null, null);
  }

  private static String firstError(List<Diagnostic> diagnostics) {
    return diagnostics.stream()
        .filter(Diagnostic::isError)
        .findFirst()
        .map(Diagnostic::toString)
        .orElse("cannot be read");
  }

  /** One line per model, for the CLI and dialogs. */
  public static List<String> text(List<ModelResult> results) {
    var lines = new ArrayList<String>();
    for (var r : results) {
      var line = new StringBuilder("  ").append(r.model().path()).append("  ").append(r.name());
      line.append("  ").append(r.status().name().toLowerCase(Locale.ROOT).replace('_', ' '));
      if (r.from() != null && r.to() != null)
        line.append("  ").append(r.from()).append(" → ").append(r.to());
      else if (r.from() != null) line.append("  ").append(r.from());
      if (!r.message().isEmpty()) line.append("  (").append(r.message()).append(')');
      lines.add(line.toString());
      if (r.status() == Status.BLOCKED)
        r.plan()
            .byCode()
            .forEach(
                (code, list) ->
                    lines.add(
                        "      "
                            + code
                            + " ("
                            + list.size()
                            + "): "
                            + list.getFirst().message()
                            + (list.size() > 1 ? " …" : "")));
    }
    return lines;
  }
}
