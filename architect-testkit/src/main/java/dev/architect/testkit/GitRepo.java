package dev.architect.testkit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Runs the installed {@code git} in a temporary repository, isolated from the user's global and
 * system configuration so results are reproducible.
 */
public final class GitRepo {
  private final Path dir;
  private final Path home;

  public record Result(int exitCode, String output) {
    public boolean ok() {
      return exitCode == 0;
    }
  }

  private GitRepo(Path dir, Path home) {
    this.dir = dir;
    this.home = home;
  }

  /** Initializes a repository on branch {@code main} with a fixed identity. */
  public static GitRepo init(Path dir) throws IOException {
    Files.createDirectories(dir);
    var home = Files.createTempDirectory("architect-git-home");
    var repo = new GitRepo(dir, home);
    repo.require("init", "-q", "-b", "main");
    repo.require("config", "user.name", "Architect Test");
    repo.require("config", "user.email", "test@architect.invalid");
    repo.require("config", "commit.gpgsign", "false");
    repo.require("config", "core.autocrlf", "false");
    repo.require("config", "merge.conflictstyle", "merge");
    // A detached automatic gc can still be writing objects/pack when the test deletes the repo.
    repo.require("config", "gc.auto", "0");
    repo.require("config", "maintenance.auto", "false");
    return repo;
  }

  /**
   * The variables that isolate Git from the user's configuration, for other code that runs Git in
   * this repository (for example the application's own Git adapter).
   */
  public Map<String, String> environment() {
    var env = new HashMap<String, String>();
    env.put("HOME", home.toString());
    env.put("XDG_CONFIG_HOME", home.toString());
    env.put("GIT_CONFIG_NOSYSTEM", "1");
    env.put("GIT_AUTHOR_DATE", "2026-01-01T00:00:00Z");
    env.put("GIT_COMMITTER_DATE", "2026-01-01T00:00:00Z");
    env.put("GIT_EDITOR", "true");
    // Linux's C locale makes the Java launcher's native paths ASCII, even on Java 25. Git can
    // launch Java merge drivers, so keep their Unicode paths readable as well as Git's messages
    // deterministic. macOS and Windows use UTF-8 and native wide paths respectively.
    env.put("LC_ALL", System.getProperty("os.name").equals("Linux") ? "C.UTF-8" : "C");
    return env;
  }

  public Path dir() {
    return dir;
  }

  public Result run(String... args) throws IOException {
    var command = new ArrayList<String>();
    command.add("git");
    command.addAll(List.of(args));
    var builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true);
    builder.environment().putAll(environment());
    var process = builder.start();
    var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    try {
      return new Result(process.waitFor(), output);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted running git", e);
    }
  }

  public String require(String... args) throws IOException {
    var result = run(args);
    if (!result.ok())
      throw new IOException(
          "git "
              + String.join(" ", args)
              + " failed ("
              + result.exitCode()
              + "):\n"
              + result.output());
    return result.output();
  }

  public void commitAll(String message) throws IOException {
    require("add", "-A");
    require("commit", "-q", "--allow-empty", "-m", message);
  }

  /** Paths changed by the last commit, relative to the repository. */
  public List<String> lastCommitPaths() throws IOException {
    return require("show", "--name-only", "--format=", "HEAD")
        .lines()
        .filter(s -> !s.isBlank())
        .toList();
  }

  /** Paths Git reports as unmerged in the working tree. */
  public List<String> unmergedPaths() throws IOException {
    return require("diff", "--name-only", "--diff-filter=U")
        .lines()
        .filter(s -> !s.isBlank())
        .sorted()
        .toList();
  }
}
