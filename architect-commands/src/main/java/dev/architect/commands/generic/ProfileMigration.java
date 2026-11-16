package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.model.Diagnostic;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * Moves a model to another version of its root profile (ADR 0015 §6): {@link ChangeProfile} plus a
 * {@link MigrateRecords.Mapping} adapting the records, as one transaction, so it is one undo step
 * and one save, and nothing is applied unless every record is valid under the new profile. When the
 * installed capabilities hold a {@link RecordMigration} for the pinned and target versions (ADR
 * 0018), its mapping comes first, the caller's mapping is applied on top, and its record rewrite
 * ({@link RewriteRecords}) follows in the same transaction.
 *
 * <p>{@link #plan} previews without changing anything: the {@link ProfileDiff} explains what the
 * profile changes, and {@link Plan#blocking()} lists what this model would still violate (an item
 * of a removed stereotype, a missing required value) with the IDs of the affected items. A caller
 * extends the mapping until the plan is {@linkplain Plan#ok() ok}, then {@linkplain #apply applies}
 * it against the same revision and environment.
 */
public final class ProfileMigration {
  private ProfileMigration() {}

  /** A previewed migration. */
  public record Plan(
      ProfileEnvironment target,
      MigrateRecords.Mapping mapping,
      RecordMigration migration,
      ProfileDiff diff,
      List<Diagnostic> blocking,
      Preview preview,
      long revision,
      String environment) {
    public Plan {
      blocking = List.copyOf(blocking);
    }

    /** True when applying would succeed: no record would become invalid. */
    public boolean ok() {
      return blocking.isEmpty();
    }

    /** The IDs of the items and views a blocking problem names, deduplicated, in order. */
    public List<UUID> affected() {
      var ids = new LinkedHashSet<UUID>();
      for (var d : blocking) ids.addAll(d.ids());
      return List.copyOf(ids);
    }

    /** The blocking problems grouped by code, for a compact summary. */
    public SortedMap<String, List<Diagnostic>> byCode() {
      var map = new TreeMap<String, List<Diagnostic>>();
      for (var d : blocking) map.computeIfAbsent(d.code(), k -> new ArrayList<>()).add(d);
      return map;
    }
  }

  /**
   * Previews moving the editor's model to {@code target} with {@code mapping} on top of the record
   * migration that {@code installed} holds for this upgrade, if any.
   *
   * @throws IllegalArgumentException when the installed migration's own mapping is invalid for
   *     {@code target}, which is a defect of the installation
   */
  public static Plan plan(
      Editor editor,
      ProfileEnvironment target,
      MigrateRecords.Mapping mapping,
      Capabilities installed) {
    var state = editor.state();
    var from = state.snapshot().environment();
    var migration = migration(from, target, installed).orElse(null);
    var combined =
        migration == null
            ? mapping
            : ProfileUpgrades.mapping(migration.mapping(from, target), target).and(mapping);
    var diff = ProfileDiff.between(from, target);
    try {
      var preview = editor.preview(edits(target, combined, migration));
      return new Plan(
          target,
          combined,
          migration,
          diff,
          List.of(),
          preview,
          state.revision(),
          state.environment());
    } catch (CommandException e) {
      return new Plan(
          target,
          combined,
          migration,
          diff,
          e.problems(),
          null,
          state.revision(),
          state.environment());
    }
  }

  /**
   * The installed record migration between the versions of the profile both closures share as a
   * root: the model's root profile for a version change or an adopted extension, the new root for a
   * dropped one. Empty when its version does not change or no migration is installed.
   */
  static Optional<RecordMigration> migration(
      ProfileEnvironment from, ProfileEnvironment target, Capabilities installed) {
    var carried =
        version(target, from.root().id()).isPresent() ? from.root().id() : target.root().id();
    var before = version(from, carried);
    var after = version(target, carried);
    if (before.isEmpty() || after.isEmpty() || before.get().equals(after.get()))
      return Optional.empty();
    return installed.migration(carried, before.get(), after.get());
  }

  private static Optional<dev.architect.model.generic.Version> version(
      ProfileEnvironment env, dev.architect.model.generic.ProfileId id) {
    return env.packages().stream()
        .filter(p -> p.id().equals(id))
        .map(ProfilePackage::version)
        .findFirst();
  }

  /**
   * Applies a plan that is {@linkplain Plan#ok() ok}; rejected as stale when the model changed
   * since it was planned, and like any transaction when a record would become invalid.
   */
  public static CommitResult apply(Editor editor, Plan plan) {
    return apply(editor, plan, "");
  }

  /** {@link #apply(Editor, Plan)} with {@code prefix} before the transaction label. */
  public static CommitResult apply(Editor editor, Plan plan, String prefix) {
    return editor.execute(
        prefix + label(editor.state().snapshot(), plan.target()),
        plan.revision(),
        plan.environment(),
        edits(plan.target(), plan.mapping(), plan.migration()));
  }

  /** The edits of a migration, in order; {@code migration} may be null. */
  public static List<Edit> edits(
      ProfileEnvironment target, MigrateRecords.Mapping mapping, RecordMigration migration) {
    var edits = new ArrayList<Edit>();
    edits.add(new ChangeProfile(target));
    if (!mapping.isEmpty()) edits.add(new MigrateRecords(mapping));
    if (migration != null) edits.add(new RewriteRecords(migration));
    return List.copyOf(edits);
  }

  /**
   * The newest bundled version of the model's root profile when it is newer than the pinned one,
   * compiled; empty when the root is not bundled or is already the newest.
   */
  public static Optional<Profiles.Loaded> newerBundled(
      Snapshot snapshot, Capabilities capabilities) {
    var manifest = snapshot.manifest();
    var newest = Profiles.newestBundled(manifest.profile(), capabilities);
    if (newest.isEmpty() || newest.get().digest().equals(manifest.digest()))
      return Optional.empty();
    if (newest.get().version().compareTo(manifest.version()) < 0) return Optional.empty();
    return Optional.of(Profiles.compile(newest.get(), Repository.empty(), capabilities));
  }

  private static String label(Snapshot snapshot, ProfileEnvironment target) {
    var from = snapshot.manifest();
    if (!from.profile().equals(target.root().id()))
      return "Change profile to "
          + target.root().id()
          + " "
          + target.root().packageVersion()
          + " (from "
          + from.profile()
          + " "
          + from.version()
          + ")";
    return "Migrate to "
        + target.root().id()
        + " "
        + target.root().packageVersion()
        + " (from "
        + from.version()
        + ")";
  }
}
