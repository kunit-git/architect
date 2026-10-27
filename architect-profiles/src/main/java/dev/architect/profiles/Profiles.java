package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import java.nio.file.Path;
import java.util.*;

/**
 * Loads a profile the way headless commands, MCP and the desktop share (PLAN_PROFILE.md §11): read
 * the package, scan the offline repositories, resolve the dependency closure, compile. Each stage
 * stops at its first errors, and every stage's problems are returned.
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
    return compile(read.profilePackage(), scan.repository(), capabilities, problems);
  }

  /** Resolves and compiles {@code root} against {@code repository}. */
  public static Loaded compile(
      ProfilePackage root, Repository repository, Capabilities capabilities) {
    return compile(root, repository, capabilities, new ArrayList<>());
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
