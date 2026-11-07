package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import java.nio.file.Path;
import java.util.*;

/**
 * Loads a profile the way headless commands, MCP and the desktop share
 * (docs/profile-definition.md): read the package, scan the offline repositories, resolve the
 * dependency closure, compile. Each stage stops at its first errors, and every stage's problems are
 * returned.
 */
public final class Profiles {
  private Profiles() {}

  /** The compiled environment (null on errors), the package read, and every problem found. */
  public record Loaded(
      ProfilePackage profilePackage, ProfileEnvironment environment, List<Diagnostic> problems) {
    public Loaded {
      problems = problems.stream().distinct().sorted(Diagnostic.ORDER).toList();
    }

    public boolean ok() {
      return environment != null;
    }
  }

  /** Loads the package in {@code dir}, resolving dependencies from {@code repositories}. */
  public static Loaded load(Path dir, List<Path> repositories, Capabilities capabilities) {
    var problems = new ArrayList<Diagnostic>();
    var read = ProfilePackage.read(dir);
    problems.addAll(read.problems());
    if (read.profilePackage() == null) return new Loaded(null, null, problems);
    var scan = Repository.scan(repositories);
    problems.addAll(scan.problems());
    return compile(
        read.profilePackage(),
        withBundled(scan.repository(), capabilities),
        capabilities,
        problems);
  }

  /**
   * Resolves and compiles {@code root} against {@code repository} and the bundled packages of
   * {@code capabilities}.
   */
  public static Loaded compile(
      ProfilePackage root, Repository repository, Capabilities capabilities) {
    return compile(root, withBundled(repository, capabilities), capabilities, new ArrayList<>());
  }

  /** A bundled package by ID and version, compiled: what a new model selecting it uses. */
  public static Loaded bundled(
      dev.architect.model.generic.ProfileId id,
      dev.architect.model.generic.Version version,
      Capabilities capabilities) {
    var p = capabilities.bundledRepository().find(id, version);
    if (p.isEmpty())
      return new Loaded(
          null,
          null,
          List.of(
              Diagnostic.error(
                  "MISSING_PACKAGE",
                  id + "@" + version,
                  "no bundled profile " + id + "@" + version)));
    return compile(p.get(), Repository.empty(), capabilities);
  }

  /** The newest bundled package of {@code id}, if Architect ships one. */
  public static Optional<ProfilePackage> newestBundled(
      dev.architect.model.generic.ProfileId id, Capabilities capabilities) {
    var versions = capabilities.bundledRepository().versions(id);
    return versions.isEmpty() ? Optional.empty() : Optional.of(versions.getLast());
  }

  /** {@code repository} with the bundled packages; a folder never replaces a bundled package. */
  private static Repository withBundled(Repository repository, Capabilities capabilities) {
    if (capabilities.bundled().isEmpty()) return repository;
    var all = new ArrayList<>(capabilities.bundled());
    all.addAll(repository.all());
    return Repository.of(all);
  }

  private static Loaded compile(
      ProfilePackage root,
      Repository repository,
      Capabilities capabilities,
      List<Diagnostic> problems) {
    var resolution = Resolver.resolve(root, repository);
    var compiled = Compiler.compile(resolution, capabilities);
    problems.addAll(compiled.problems());
    return new Loaded(root, compiled.environment(), problems);
  }
}
