package dev.architect.git;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Optional, repository-local installation of {@link RecordMergeDriver} for model directories or a
 * whole project. Installing for another model or project of the same repository adds its patterns
 * to those already there. Only the repository's own {@code .git/config} and {@code
 * .git/info/attributes} are changed: nothing global, nothing tracked, no hooks. Collaborators
 * without the driver keep Git's ordinary line merge, which is safe (it only conflicts more often).
 */
public final class MergeDriverSetup {
  static final String DRIVER = "architect";
  static final String BEGIN = "# BEGIN architect model merge driver (architect git-setup)";
  static final String END = "# END architect model merge driver";

  private MergeDriverSetup() {}

  /** What an installation changed or would change. */
  public record Change(Path attributesFile, List<String> attributes, String driverCommand) {}

  /**
   * Configures the driver for the model's record files.
   *
   * @param command the command that starts Architect, for example {@code java -jar
   *     "/opt/architect.jar"}; the driver arguments are appended
   */
  public static Change install(Git git, String command) throws IOException {
    return install(git, command, attributes(git.modelPrefix()));
  }

  /**
   * Configures the driver for every model of the project opened as {@code git} ({@code
   * models/<folder>/}, present and future) and for the project file.
   */
  public static Change installProject(Git git, String command) throws IOException {
    return install(git, command, projectAttributes(git.modelPrefix()));
  }

  private static Change install(Git git, String command, List<String> wanted) throws IOException {
    var driver = command + " merge-driver %O %A %B %L %P";
    git.require("config", "--local", "merge." + DRIVER + ".name", "Architect model records");
    git.require("config", "--local", "merge." + DRIVER + ".driver", driver);
    var file = git.gitPath("info/attributes");
    var lines = read(file);
    var block = new ArrayList<>(block(lines));
    for (var line : wanted) if (!block.contains(line)) block.add(line);
    var out = new ArrayList<>(withoutBlock(lines));
    out.add(BEGIN);
    out.addAll(block);
    out.add(END);
    Files.createDirectories(file.getParent());
    Files.writeString(file, String.join("\n", out) + "\n", StandardCharsets.UTF_8);
    return new Change(file, block, driver);
  }

  /** Removes the driver configuration and attributes; true if anything was installed. */
  public static boolean remove(Git git) throws IOException {
    var file = git.gitPath("info/attributes");
    var lines = read(file);
    var kept = withoutBlock(lines);
    boolean changed = kept.size() != lines.size();
    if (changed) Files.writeString(file, kept.isEmpty() ? "" : String.join("\n", kept) + "\n");
    if (git.optional("config", "--local", "--get", "merge." + DRIVER + ".driver") != null) {
      git.require("config", "--local", "--remove-section", "merge." + DRIVER);
      changed = true;
    }
    return changed;
  }

  /** The installed driver command, or null. */
  public static String installed(Git git) throws IOException {
    return git.optional("config", "--local", "--get", "merge." + DRIVER + ".driver");
  }

  static List<String> attributes(String prefix) {
    var escaped = escape(prefix);
    return List.of(
        escaped + "architect-model.json merge=" + DRIVER,
        escaped + "profiles/lock.json merge=" + DRIVER,
        escaped + "elements/** merge=" + DRIVER,
        escaped + "diagrams/** merge=" + DRIVER);
  }

  /** The model patterns of every model folder of a project, and the project file. */
  static List<String> projectAttributes(String prefix) {
    var out = new ArrayList<String>();
    out.add(escape(prefix) + "architect-project.json merge=" + DRIVER);
    out.addAll(attributes(prefix + "models/*/"));
    return out;
  }

  private static String escape(String prefix) {
    return prefix.replace(" ", "[ ]");
  }

  private static List<String> block(List<String> lines) {
    var out = new ArrayList<String>();
    boolean inside = false;
    for (var line : lines) {
      if (line.equals(BEGIN)) inside = true;
      else if (line.equals(END)) inside = false;
      else if (inside && !line.isBlank()) out.add(line);
    }
    return out;
  }

  private static List<String> read(Path file) throws IOException {
    return Files.isRegularFile(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
  }

  private static List<String> withoutBlock(List<String> lines) {
    var out = new ArrayList<String>();
    boolean inside = false;
    for (var line : lines) {
      if (line.equals(BEGIN)) inside = true;
      else if (line.equals(END)) inside = false;
      else if (!inside) out.add(line);
    }
    return out;
  }
}
