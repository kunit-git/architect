package dev.architect.git;

import dev.architect.git.RepositoryState.MergeInputs;
import dev.architect.git.RepositoryState.Operation;
import dev.architect.git.RepositoryStatus.FileStatus;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * The repository of a model directory, through the installed {@code git} command (see ADR 0007 for
 * the choice over a Java Git library). Read operations use plumbing commands with NUL-separated
 * output; nothing here rewrites history. Commands run without a shell, with arguments passed as a
 * list and pathspecs taken literally, in the repository's work tree with the user's own Git
 * configuration.
 */
public final class Git {
  /** The oldest Git release supported: {@code restore --staged} and porcelain v2 status. */
  public static final List<Integer> MINIMUM_VERSION = List.of(2, 30);

  private static final long TIMEOUT_SECONDS = 120;

  private final String executable;
  private final Map<String, String> environment;
  private final Path workTree;
  private final Path modelDir;
  private final String prefix;
  private final String version;

  /**
   * The work tree's own Git directory ({@code .git}, or {@code .git/worktrees/<name>} for a linked
   * work tree), which holds {@code MERGE_HEAD} and the other files of an operation in progress.
   */
  private final Path gitDir;

  /**
   * Whether refs live in a reftable, where {@code REBASE_HEAD}, {@code CHERRY_PICK_HEAD} and {@code
   * REVERT_HEAD} are refs rather than files of {@link #gitDir}.
   */
  private final boolean reftable;

  private Git(
      String executable,
      Map<String, String> environment,
      Path workTree,
      Path modelDir,
      String prefix,
      String version,
      Path gitDir,
      Path commonDir) {
    this.executable = executable;
    this.environment = environment;
    this.workTree = workTree;
    this.modelDir = modelDir;
    this.prefix = prefix;
    this.version = version;
    this.gitDir = gitDir;
    this.reftable = Files.isDirectory(commonDir.resolve("reftable"));
  }

  /** The repository of a model directory, using the {@code git} found on the PATH. */
  public static Git open(Path modelDir) throws GitException {
    return open(modelDir, Map.of());
  }

  /**
   * The repository of a model directory.
   *
   * @param environment variables added to Git's environment (tests use it to isolate the user's
   *     configuration); {@code ARCHITECT_GIT} names another Git executable
   * @throws GitException if Git is missing or too old, or the directory is not in a work tree
   */
  public static Git open(Path modelDir, Map<String, String> environment) throws GitException {
    var env = Map.copyOf(environment);
    var executable =
        env.getOrDefault("ARCHITECT_GIT", System.getenv().getOrDefault("ARCHITECT_GIT", "git"));
    var dir = modelDir.toAbsolutePath().normalize();
    if (!Files.isDirectory(dir)) throw new GitException("Not a directory: " + dir);
    String version;
    try {
      version = run(executable, env, dir, List.of("version"), null).text().trim();
    } catch (IOException e) {
      throw new GitException(
          "Git is not installed or not on the PATH ("
              + e.getMessage()
              + "). Install Git "
              + MINIMUM_VERSION.get(0)
              + "."
              + MINIMUM_VERSION.get(1)
              + " or later.");
    }
    checkVersion(version);
    Output located;
    try {
      located =
          run(
              executable,
              env,
              dir,
              List.of(
                  "rev-parse",
                  "--show-toplevel",
                  "--show-prefix",
                  "--absolute-git-dir",
                  "--git-common-dir"),
              null);
    } catch (IOException e) {
      throw new GitException("Cannot run Git in " + dir + ": " + e.getMessage());
    }
    if (located.exitCode() != 0)
      throw new GitException(
          dir + " is not inside a Git work tree", located.exitCode(), located.error());
    var lines = located.text().split("\n", -1);
    if (lines.length < 4) throw new GitException("Unexpected rev-parse output: " + located.text());
    var top = Path.of(lines[0].trim());
    var prefix = lines[1].trim();
    var gitDir = Path.of(lines[2].trim());
    var commonDir = dir.resolve(lines[3].trim()).normalize();
    return new Git(executable, env, top, dir, prefix, version, gitDir, commonDir);
  }

  /**
   * Makes a new model directory a repository of its own, unless it already is inside a Git work
   * tree (a model kept in a larger project's repository).
   *
   * @return true if a repository was created
   * @throws GitException if Git is missing or too old, or {@code git init} fails
   */
  public static boolean init(Path modelDir, Map<String, String> environment) throws GitException {
    var env = Map.copyOf(environment);
    var executable =
        env.getOrDefault("ARCHITECT_GIT", System.getenv().getOrDefault("ARCHITECT_GIT", "git"));
    var dir = modelDir.toAbsolutePath().normalize();
    if (!Files.isDirectory(dir)) throw new GitException("Not a directory: " + dir);
    try {
      checkVersion(run(executable, env, dir, List.of("version"), null).text().trim());
      if (run(executable, env, dir, List.of("rev-parse", "--is-inside-work-tree"), null).exitCode()
          == 0) return false;
      var result = run(executable, env, dir, List.of("init", "--quiet"), null);
      if (result.exitCode() != 0)
        throw new GitException(
            "git init failed: " + result.error().trim(), result.exitCode(), result.error());
      return true;
    } catch (GitException e) {
      throw e;
    } catch (IOException e) {
      throw new GitException("Cannot run Git in " + dir + ": " + e.getMessage());
    }
  }

  static void checkVersion(String versionText) throws GitException {
    var m = java.util.regex.Pattern.compile("git version (\\d+)\\.(\\d+)").matcher(versionText);
    if (!m.find()) throw new GitException("Cannot read the Git version: " + versionText);
    int major = Integer.parseInt(m.group(1)), minor = Integer.parseInt(m.group(2));
    if (major < MINIMUM_VERSION.get(0)
        || major == MINIMUM_VERSION.get(0) && minor < MINIMUM_VERSION.get(1))
      throw new GitException(
          versionText
              + " is too old; Architect needs Git "
              + MINIMUM_VERSION.get(0)
              + "."
              + MINIMUM_VERSION.get(1)
              + " or later");
  }

  /** The output of {@code git version}. */
  public String version() {
    return version;
  }

  public Path workTree() {
    return workTree;
  }

  public Path modelDirectory() {
    return modelDir;
  }

  /** The model directory relative to the work tree, with a trailing {@code /}, or "". */
  public String modelPrefix() {
    return prefix;
  }

  /** The repository path of a model-relative path. */
  public String repositoryPath(String modelPath) {
    return prefix + modelPath;
  }

  // ---- state and status -------------------------------------------------------------------

  /**
   * Branch, HEAD, upstream distance and any operation in progress with its three revisions. One
   * {@code git status} gives the branch; an operation is read from its files in the Git directory,
   * so a repository with none in progress costs no further process.
   */
  public RepositoryState state() throws IOException {
    return state(porcelain(false).branch());
  }

  /** The {@code # branch.*} headers of {@code git status --porcelain=v2 --branch}. */
  private record Branch(String branch, String head, String upstream, int ahead, int behind) {}

  private RepositoryState state(Branch b) throws IOException {
    var branch = b.branch();
    var head = b.head();
    var upstream = b.upstream();
    int ahead = b.ahead(), behind = b.behind();
    var operation = Operation.NONE;
    MergeInputs inputs = null;
    var mergeHead = operationHead("MERGE_HEAD");
    var rebaseHead = operationHead("REBASE_HEAD");
    var pickHead = operationHead("CHERRY_PICK_HEAD");
    var revertHead = operationHead("REVERT_HEAD");
    if (mergeHead != null) {
      operation = Operation.MERGE;
      var heads = readGitFile("MERGE_HEAD").lines().filter(s -> !s.isBlank()).count();
      if (heads == 1 && head != null) {
        var base = optional("merge-base", "HEAD", "MERGE_HEAD");
        if (base != null)
          inputs =
              new MergeInputs(
                  operation,
                  base.trim(),
                  head,
                  mergeHead,
                  "common ancestor",
                  "your branch " + (branch == null ? "(detached HEAD)" : branch),
                  "incoming " + describe(mergeHead));
      }
    } else if (isRebasing()) {
      operation = Operation.REBASE;
      if (rebaseHead != null && head != null) {
        var parent = commitId(rebaseHead + "^");
        if (parent != null) {
          var rebased = rebaseFile("head-name");
          var onto = rebaseFile("onto");
          inputs =
              new MergeInputs(
                  operation,
                  parent,
                  head,
                  rebaseHead,
                  "parent of the commit being replayed",
                  "upstream "
                      + (onto == null ? "" : describe(onto.trim()) + " ")
                      + "with the commits replayed so far",
                  "your commit being replayed"
                      + (rebased == null
                          ? ""
                          : " from " + rebased.trim().replaceFirst("^refs/heads/", "")));
        }
      }
    } else if (pickHead != null) {
      operation = Operation.CHERRY_PICK;
      var parent = commitId(pickHead + "^");
      if (parent != null && head != null)
        inputs =
            new MergeInputs(
                operation,
                parent,
                head,
                pickHead,
                "parent of the picked commit",
                "your branch " + (branch == null ? "(detached HEAD)" : branch),
                "the commit being picked");
    } else if (revertHead != null) {
      operation = Operation.REVERT;
      var parent = commitId(revertHead + "^");
      if (parent != null && head != null)
        inputs =
            new MergeInputs(
                operation,
                revertHead,
                head,
                parent,
                "the commit being reverted",
                "your branch " + (branch == null ? "(detached HEAD)" : branch),
                "the state before the reverted commit");
    }
    return new RepositoryState(branch, head, operation, upstream, ahead, behind, inputs);
  }

  /**
   * The commit an operation's head ({@code MERGE_HEAD}, {@code REBASE_HEAD}, …) names, or null when
   * there is none. Only resolved when its file exists ({@code MERGE_HEAD} is a file in every ref
   * format, the others in the files format).
   */
  private String operationHead(String name) throws IOException {
    if (!Files.isRegularFile(gitDir.resolve(name)) && (name.equals("MERGE_HEAD") || !reftable))
      return null;
    return commitId(name);
  }

  private boolean isRebasing() {
    for (var dir : List.of("rebase-merge", "rebase-apply"))
      if (Files.isDirectory(gitDir.resolve(dir))) return true;
    return false;
  }

  private String rebaseFile(String name) throws IOException {
    for (var dir : List.of("rebase-merge", "rebase-apply")) {
      var file = gitDir.resolve(dir).resolve(name);
      if (Files.isRegularFile(file)) return Files.readString(file, StandardCharsets.UTF_8);
    }
    return null;
  }

  private String readGitFile(String name) throws IOException {
    var file = gitDir.resolve(name);
    return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
  }

  Path gitPath(String name) throws IOException {
    var path = Path.of(require("rev-parse", "--git-path", name).trim());
    return path.isAbsolute() ? path : workTree.resolve(path);
  }

  /** "branch feature (a1b2c3d)" for a commit that a local branch points at, else the short ID. */
  private String describe(String commit) throws IOException {
    var refs =
        require("for-each-ref", "--points-at=" + commit, "--format=%(refname:short)", "refs/heads/")
            .lines()
            .filter(s -> !s.isBlank())
            .sorted()
            .toList();
    return refs.isEmpty()
        ? "commit " + RepositoryState.shortId(commit)
        : "branch " + refs.getFirst();
  }

  /** The full commit ID a revision names, or null if it names no commit. */
  public String commitId(String revision) throws IOException {
    var out =
        optional("rev-parse", "--verify", "--quiet", "--end-of-options", revision + "^{commit}");
    return out == null ? null : out.trim();
  }

  /** Changed files of the whole work tree, model files first resolved to their records. */
  public RepositoryStatus status() throws IOException {
    var porcelain = porcelain(true);
    var state = state(porcelain.branch());
    var modelId = currentModelId();
    var model = new ArrayList<FileStatus>();
    var other = new ArrayList<FileStatus>();
    for (var f : porcelain.files()) {
      if (f.path().startsWith(prefix)) {
        var modelPath = f.path().substring(prefix.length());
        model.add(inModel(f, modelPath, modelId));
      } else {
        other.add(f);
      }
    }
    Comparator<FileStatus> byPath = Comparator.comparing(FileStatus::path);
    model.sort(byPath);
    other.sort(byPath);
    return new RepositoryStatus(state, model, other);
  }

  /** A folder of a model inside the opened directory, for {@link #projectStatus}. */
  public record ModelFolder(String path, UUID modelId, String name) {
    public ModelFolder {
      Objects.requireNonNull(path);
      if (path.isEmpty() || path.startsWith("/") || path.endsWith("/"))
        throw new IllegalArgumentException("Not a relative folder: " + path);
    }
  }

  /**
   * Changed files of the whole work tree for a project opened at this directory: grouped by the
   * model folder holding them (each file resolved to the record it stores in that model), the
   * project's own files, and files outside the project. A model folder that is a Git repository of
   * its own is reported with that repository's changes, which this repository cannot stage.
   */
  public ProjectStatus projectStatus(List<ModelFolder> models) throws IOException {
    var porcelain = porcelain(true);
    var state = state(porcelain.branch());
    var folders = new ArrayList<>(models);
    folders.sort(Comparator.comparing((ModelFolder m) -> m.path().length()).reversed());
    var grouped = new LinkedHashMap<ModelFolder, List<FileStatus>>();
    var own = new HashMap<ModelFolder, Git>();
    for (var m : models) {
      grouped.put(m, new ArrayList<>());
      var dir = modelDir.resolve(m.path());
      if (Files.exists(dir.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
        try {
          own.put(m, Git.open(dir, environment));
        } catch (GitException e) {
          // Not a usable repository after all; its files belong to this one.
        }
      }
    }
    var project = new ArrayList<FileStatus>();
    var outside = new ArrayList<FileStatus>();
    next:
    for (var f : porcelain.files()) {
      if (!f.path().startsWith(prefix)) {
        outside.add(f);
        continue;
      }
      var inProject = f.path().substring(prefix.length());
      for (var m : folders) {
        boolean folderItself = inProject.equals(m.path()) || inProject.equals(m.path() + "/");
        if (!folderItself && !inProject.startsWith(m.path() + "/")) continue;
        if (own.containsKey(m)) continue next; // Reported from its own repository.
        grouped.get(m).add(inModel(f, inProject.substring(m.path().length() + 1), m.modelId()));
        continue next;
      }
      project.add(f);
    }
    var changes = new ArrayList<ProjectStatus.ModelChanges>();
    for (var e : grouped.entrySet()) {
      var m = e.getKey();
      var git = own.get(m);
      var files = git == null ? e.getValue() : new ArrayList<>(git.status().modelFiles());
      if (git == null && files.isEmpty()) continue;
      files.sort(Comparator.comparing(FileStatus::path));
      changes.add(
          new ProjectStatus.ModelChanges(
              m.path(), m.modelId(), m.name(), git == null ? null : git.workTree(), files));
    }
    changes.sort(Comparator.comparing(ProjectStatus.ModelChanges::folder));
    Comparator<FileStatus> byPath = Comparator.comparing(FileStatus::path);
    project.sort(byPath);
    outside.sort(byPath);
    return new ProjectStatus(state, prefix, changes, project, outside);
  }

  private static FileStatus inModel(FileStatus f, String modelPath, UUID modelId) {
    return new FileStatus(
        f.path(),
        f.originalPath(),
        f.index(),
        f.workTree(),
        f.unmerged(),
        modelPath,
        RecordRef.ofPath(modelPath, modelId).orElse(null));
  }

  /**
   * One {@code git status}: the branch headers and every changed path, without model information.
   */
  private record Porcelain(Branch branch, List<FileStatus> files) {}

  /**
   * Runs {@code git status --porcelain=v2 --branch}; {@code untracked} lists untracked files, else
   * only the branch and tracked changes are wanted.
   */
  private Porcelain porcelain(boolean untracked) throws IOException {
    var out =
        run(
            List.of(
                "status",
                "--porcelain=v2",
                "--branch",
                "-z",
                untracked ? "--untracked-files=all" : "--untracked-files=no"),
            null,
            Map.of("GIT_OPTIONAL_LOCKS", "0"));
    if (out.exitCode() != 0)
      throw new GitException("git status failed", out.exitCode(), out.error());
    var files = new ArrayList<FileStatus>();
    String branch = null, head = null, upstream = null;
    int ahead = 0, behind = 0;
    boolean counted = false;
    var fields = out.text().split("\0", -1);
    for (int i = 0; i < fields.length; i++) {
      var line = fields[i];
      if (line.isEmpty()) continue;
      if (line.startsWith("# branch.")) {
        int space = line.indexOf(' ', 2);
        if (space < 0) continue;
        var key = line.substring(2, space);
        var value = line.substring(space + 1);
        switch (key) {
          case "branch.oid" -> head = value.equals("(initial)") ? null : value;
          case "branch.head" -> branch = value.equals("(detached)") ? null : value;
          case "branch.upstream" -> upstream = value;
          case "branch.ab" -> {
            var parts = value.split(" ");
            ahead = Integer.parseInt(parts[0].substring(1));
            behind = Integer.parseInt(parts[1].substring(1));
            counted = true;
          }
          default -> {}
        }
        continue;
      }
      String path, original = null;
      char x, y;
      boolean unmerged = false;
      switch (line.charAt(0)) {
        case '1' -> {
          var p = line.split(" ", 9);
          x = p[1].charAt(0);
          y = p[1].charAt(1);
          path = p[8];
        }
        case '2' -> {
          var p = line.split(" ", 10);
          x = p[1].charAt(0);
          y = p[1].charAt(1);
          path = p[9];
          original = fields[++i];
        }
        case 'u' -> {
          var p = line.split(" ", 11);
          x = p[1].charAt(0);
          y = p[1].charAt(1);
          path = p[10];
          unmerged = true;
        }
        case '?' -> {
          x = '?';
          y = '?';
          path = line.substring(2);
        }
        default -> {
          continue; // Ignored files and headers.
        }
      }
      files.add(new FileStatus(path, original, x, y, unmerged, null, null));
    }
    // Git lists an upstream that no longer exists without counts; like @{upstream}, report none.
    if (branch == null || head == null || !counted) upstream = null;
    return new Porcelain(new Branch(branch, head, upstream, ahead, behind), files);
  }

  /**
   * A conflicted path's content at an index stage: 1 the common ancestor, 2 ours, 3 theirs; null
   * when that stage has no such file (added or deleted on a side).
   */
  public byte[] indexStage(int stage, String repositoryPath) throws IOException {
    if (stage < 1 || stage > 3) throw new IllegalArgumentException("stage " + stage);
    var out = run(List.of("cat-file", "blob", ":" + stage + ":" + repositoryPath), null, Map.of());
    return out.exitCode() == 0 ? out.stdout() : null;
  }

  /** Writes a resolved file into the work tree and stages it, ending its conflict. */
  public void writeResolved(String repositoryPath, byte[] content) throws IOException {
    var file = safeResolve(workTree, repositoryPath);
    Files.write(file, content);
    stage(List.of(repositoryPath));
  }

  private UUID currentModelId() {
    try {
      var bytes = Files.readAllBytes(modelDir.resolve(ModelLayout.MANIFEST));
      var json = StrictJson.parse(bytes);
      return GenericCodec.formatVersion(json) == 2
          ? GenericCodec.decodeManifest(json).modelId()
          : null;
    } catch (IOException | FormatException | JsonSyntaxException e) {
      return null;
    }
  }

  // ---- revisions --------------------------------------------------------------------------

  /**
   * Reads the format-2 model as stored in a commit, without touching the work tree or index, under
   * the installed capabilities; its pinned profile packages come from the commit too. The files are
   * materialized in a temporary directory outside the model, read, and removed.
   *
   * @return the load result; its snapshot is null if the commit has no readable model there
   */
  public GenericLoad loadGeneric(String revision, dev.architect.profiles.Capabilities capabilities)
      throws IOException {
    return materialize(revision, root -> GenericReader.load(root, capabilities));
  }

  /** The format version of the model stored in a commit, empty when it has none. */
  public OptionalInt formatVersion(String revision) throws IOException {
    return materialize(revision, GenericReader::formatVersion);
  }

  private interface Reader<T> {
    T read(Path root) throws IOException;
  }

  private <T> T materialize(String revision, Reader<T> reader) throws IOException {
    var commit = commitId(revision);
    if (commit == null) throw new GitException("Unknown revision: " + revision);
    var args = new ArrayList<>(List.of("ls-tree", "-r", "-z", "--full-tree", commit));
    if (!prefix.isEmpty()) {
      args.add("--");
      args.add(prefix);
    }
    var listing = require(args.toArray(String[]::new));
    var paths = new ArrayList<String>();
    var objects = new ArrayList<String>();
    for (var entry : listing.split("\0")) {
      if (entry.isEmpty()) continue;
      var tab = entry.indexOf('\t');
      var meta = entry.substring(0, tab).split(" ");
      if (!meta[1].equals("blob") || meta[0].equals("120000")) continue;
      var path = entry.substring(tab + 1);
      if (!path.startsWith(prefix)) continue;
      paths.add(path.substring(prefix.length()));
      objects.add(meta[2]);
    }
    var temp = Files.createTempDirectory("architect-revision-");
    try {
      var root = temp.resolve("model");
      Files.createDirectories(root);
      if (!objects.isEmpty()) {
        var input = String.join("\n", objects) + "\n";
        var blobs =
            run(List.of("cat-file", "--batch"), input.getBytes(StandardCharsets.UTF_8), Map.of());
        if (blobs.exitCode() != 0)
          throw new GitException("git cat-file failed", blobs.exitCode(), blobs.error());
        var data = blobs.stdout();
        int pos = 0;
        for (var path : paths) {
          int eol = indexOf(data, (byte) '\n', pos);
          var header = new String(data, pos, eol - pos, StandardCharsets.UTF_8).split(" ");
          if (header.length < 3) throw new GitException("Unexpected cat-file output: " + path);
          int size = Integer.parseInt(header[2]);
          var file = safeResolve(root, path);
          Files.createDirectories(file.getParent());
          try (var stream = Files.newOutputStream(file)) {
            stream.write(data, eol + 1, size);
          }
          pos = eol + 1 + size + 1;
        }
      }
      return reader.read(root);
    } finally {
      deleteTree(temp);
    }
  }

  private static Path safeResolve(Path root, String path) throws GitException {
    for (var part : path.split("/"))
      if (part.isEmpty() || part.equals(".") || part.equals("..") || part.contains("\\"))
        throw new GitException("Unsafe path in the repository: " + path);
    return ModelLayout.resolve(root, path);
  }

  private static int indexOf(byte[] data, byte b, int from) throws GitException {
    for (int i = from; i < data.length; i++) if (data[i] == b) return i;
    throw new GitException("Truncated git cat-file output");
  }

  static void deleteTree(Path dir) throws IOException {
    if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return;
    try (var walk = Files.walk(dir)) {
      for (var p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
    }
  }

  // ---- staging and commits ----------------------------------------------------------------

  /** Stages the given repository paths, including deletions. */
  public void stage(Collection<String> paths) throws IOException {
    if (paths.isEmpty()) return;
    withPathspecs(List.of("add", "-A"), paths);
  }

  /** Removes the given paths from the index, keeping the work tree. */
  public void unstage(Collection<String> paths) throws IOException {
    if (paths.isEmpty()) return;
    withPathspecs(
        commitId("HEAD") == null
            ? List.of("rm", "--cached", "--quiet", "-r")
            : List.of("restore", "--staged"),
        paths);
  }

  /**
   * Runs a command on the given paths, passed NUL-separated on standard input rather than as
   * arguments, so that any number of paths fits (the command line is limited to about 1 MB on macOS
   * and Linux and 32 KB on Windows).
   */
  private void withPathspecs(List<String> command, Collection<String> paths) throws IOException {
    var args = new ArrayList<>(command);
    args.addAll(List.of("--pathspec-from-file=-", "--pathspec-file-nul"));
    var input = new ByteArrayOutputStream();
    for (var path : paths) {
      input.writeBytes(path.getBytes(StandardCharsets.UTF_8));
      input.write(0);
    }
    var out = run(args, input.toByteArray(), Map.of());
    if (out.exitCode() != 0)
      throw new GitException(
          "git " + args.getFirst() + " failed: " + out.error().trim(), out.exitCode(), out.error());
  }

  /**
   * Commits exactly the staged changes. The commit is refused if the staged paths differ from
   * {@code expectedPaths} (what the user was shown), if conflicts remain, or during a rebase,
   * cherry-pick or revert, which are continued in Git. Repository hooks run as usual.
   *
   * @return the new commit ID
   */
  public String commit(String message, Collection<String> expectedPaths) throws IOException {
    if (message == null || message.isBlank())
      throw new GitException("A commit message is required");
    var status = status();
    var operation = status.state().operation();
    if (operation != Operation.NONE && operation != Operation.MERGE)
      throw new GitException(
          operation.label()
              + ": continue it with your Git client (for example 'git "
              + (operation == Operation.REBASE
                  ? "rebase"
                  : operation == Operation.REVERT ? "revert" : "cherry-pick")
              + " --continue')");
    if (!status.unmerged().isEmpty())
      throw new GitException(
          status.unmerged().size() + " path(s) still have conflicts; resolve them first");
    var staged = status.stagedPaths();
    var expected = new TreeSet<>(expectedPaths);
    if (staged.isEmpty() && operation != Operation.MERGE)
      throw new GitException("Nothing is staged");
    if (!new TreeSet<>(staged).equals(expected))
      throw new GitException(
          "The staged files changed since they were shown; review them again. Staged now: "
              + staged);
    var result =
        run(
            List.of("commit", "--quiet", "--cleanup=strip", "-F", "-"),
            message.getBytes(StandardCharsets.UTF_8),
            Map.of());
    if (result.exitCode() != 0)
      throw new GitException(
          "git commit failed: " + result.error().trim(), result.exitCode(), result.error());
    return commitId("HEAD");
  }

  // ---- process plumbing -------------------------------------------------------------------

  private static final java.util.concurrent.atomic.LongAdder PROCESSES =
      new java.util.concurrent.atomic.LongAdder();

  /**
   * How many {@code git} processes this JVM has started; always counted, for tests and traces
   * (PERFORMANCE_PLAN.md).
   */
  public static long processes() {
    return PROCESSES.sum();
  }

  record Output(int exitCode, byte[] stdout, String error) {
    String text() {
      return new String(stdout, StandardCharsets.UTF_8);
    }
  }

  String require(String... args) throws IOException {
    var out = run(List.of(args), null, Map.of());
    if (out.exitCode() != 0)
      throw new GitException(
          "git " + args[0] + " failed: " + out.error().trim(), out.exitCode(), out.error());
    return out.text();
  }

  /**
   * Trimmed output of a command that may legitimately fail (for example a missing ref), else null.
   */
  String optional(String... args) throws IOException {
    var out = run(List.of(args), null, Map.of());
    return out.exitCode() == 0 ? out.text().trim() : null;
  }

  private Output run(List<String> args, byte[] input, Map<String, String> extra)
      throws IOException {
    var env = new HashMap<>(environment);
    env.putAll(extra);
    return run(executable, env, workTree, args, input);
  }

  private static Output run(
      String executable, Map<String, String> env, Path dir, List<String> args, byte[] input)
      throws IOException {
    var command = new ArrayList<String>();
    command.add(executable);
    command.add("--no-pager");
    command.add("--literal-pathspecs");
    command.addAll(List.of("-c", "core.quotepath=off", "-c", "color.ui=never"));
    command.addAll(args);
    var builder = new ProcessBuilder(command).directory(dir.toFile());
    var e = builder.environment();
    e.put("GIT_TERMINAL_PROMPT", "0");
    e.remove("GIT_DIR");
    e.remove("GIT_WORK_TREE");
    e.remove("GIT_INDEX_FILE");
    e.putAll(env);
    PROCESSES.increment();
    var process = builder.start();
    var stderr = new ByteArrayOutputStream();
    var errors =
        Thread.ofVirtual()
            .start(
                () -> {
                  try (var in = process.getErrorStream()) {
                    in.transferTo(stderr);
                  } catch (IOException ignored) {
                    // The process ended; its exit code reports the failure.
                  }
                });
    var writer =
        Thread.ofVirtual()
            .start(
                () -> {
                  try (var out = process.getOutputStream()) {
                    if (input != null) out.write(input);
                  } catch (IOException ignored) {
                    // Git stopped reading; its exit code reports the failure.
                  }
                });
    byte[] stdout;
    try (var in = process.getInputStream()) {
      stdout = in.readAllBytes();
    }
    try {
      if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        throw new GitException("git " + args.getFirst() + " timed out");
      }
      writer.join();
      errors.join();
    } catch (InterruptedException ex) {
      process.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new InterruptedIOException("Interrupted running git");
    }
    return new Output(process.exitValue(), stdout, stderr.toString(StandardCharsets.UTF_8));
  }
}
