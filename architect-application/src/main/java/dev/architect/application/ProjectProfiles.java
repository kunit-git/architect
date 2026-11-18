package dev.architect.application;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfilePackage;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.Repository;
import dev.architect.project.Project;
import java.util.Optional;

/** Profiles a new model of a project can select, by ID (docs/projects.md). */
public final class ProjectProfiles {
  private ProjectProfiles() {}

  /**
   * The newest version of {@code id} in the project's library, else the newest bundled one,
   * compiled; empty when neither has it. The result may carry problems ({@link
   * Profiles.Loaded#ok()}).
   */
  public static Optional<Profiles.Loaded> byId(
      Project project, ProfileId id, Capabilities capabilities) {
    var library = project.profiles().repository();
    var versions = library.versions(id);
    if (!versions.isEmpty())
      return Optional.of(Profiles.compile(versions.getLast(), library, capabilities));
    return Profiles.newestBundled(id, capabilities)
        .map(
            p ->
                Profiles.compile(
                    p, Repository.scan(project.repositories()).repository(), capabilities));
  }

  /**
   * The package of {@code id} at {@code version} (null: the newest) from the project's library,
   * else from the bundled profiles; empty when neither has it.
   */
  public static Optional<ProfilePackage> find(
      Project project, ProfileId id, Version version, Capabilities capabilities) {
    for (var repository :
        java.util.List.of(project.profiles().repository(), capabilities.bundledRepository())) {
      var versions = repository.versions(id);
      if (versions.isEmpty()) continue;
      return version == null
          ? Optional.of(versions.getLast())
          : versions.stream().filter(p -> p.version().equals(version)).findFirst();
    }
    return Optional.empty();
  }
}
