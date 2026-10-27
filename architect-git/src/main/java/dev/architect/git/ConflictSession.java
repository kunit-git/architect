package dev.architect.git;

import dev.architect.git.RepositoryState.MergeInputs;
import dev.architect.model.*;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Semantic conflict resolution for a Git merge, rebase, cherry-pick or revert that stopped on the
 * model. The three revisions are read from Git's commits (never from the conflicted work tree), so
 * every input stays available whatever happens here. Decisions can be saved as a draft in the
 * model's local state ({@code .architect-local/merge/}, ignored by Git) and resumed. Applying
 * writes the resolved model through one journaled storage transaction, after backing up the work
 * tree's model files, and stages the model's files; finishing the operation (commit or {@code
 * --continue}) is left to the user. Cancelling changes nothing.
 */
public final class ConflictSession {
  static final String DIRECTORY = ModelLayout.LOCAL + "/merge";
  static final String DRAFT = "draft.json";
  static final String BACKUP = "backup";

  private final Git git;
  private final MergeInputs inputs;
  private final MergeResult result;

  private ConflictSession(Git git, MergeInputs inputs, MergeResult result) {
    this.git = git;
    this.inputs = inputs;
    this.result = result;
  }

  /**
   * Reads the three revisions of the operation in progress and merges them semantically.
   *
   * @throws GitException if no operation waits for resolution, or a revision has no readable model
   */
  public static ConflictSession start(Git git) throws IOException {
    var state = git.state();
    if (state.inputs() == null)
      throw new GitException(
          state.operation() == RepositoryState.Operation.NONE
              ? "No merge, rebase, cherry-pick or revert is in progress"
              : state.operation().label()
                  + ", but its revisions cannot be determined (for example an octopus merge);"
                  + " resolve it with your Git client");
    var inputs = state.inputs();
    var base = read(git, inputs.base(), "base");
    var ours = read(git, inputs.ours(), "ours");
    var theirs = read(git, inputs.theirs(), "theirs");
    return new ConflictSession(git, inputs, SemanticMerge.merge(base, ours, theirs));
  }

  private static ModelSnapshot read(Git git, String commit, String role) throws IOException {
    var load = git.load(commit);
    var errors = load.diagnostics().stream().filter(Diagnostic::isError).toList();
    if (load.snapshot() == null || !errors.isEmpty())
      throw new GitException(
          "The "
              + role
              + " revision "
              + RepositoryState.shortId(commit)
              + " has no readable model at "
              + (git.modelPrefix().isEmpty() ? "the repository root" : git.modelPrefix())
              + (errors.isEmpty() ? "" : ": " + errors.getFirst()));
    return load.snapshot();
  }

  public MergeInputs inputs() {
    return inputs;
  }

  public MergeResult result() {
    return result;
  }

  public Git git() {
    return git;
  }

  // ---- drafts -----------------------------------------------------------------------------

  private Path draftFile() {
    return git.modelDirectory().resolve(ModelLayout.LOCAL).resolve("merge").resolve(DRAFT);
  }

  /** Saves decisions so that resolution can be resumed for the same three revisions. */
  public void saveDraft(Map<String, Resolution> resolutions) throws IOException {
    var revisions = new LinkedHashMap<String, JsonValue>();
    revisions.put("base", new JsonString(inputs.base()));
    revisions.put("ours", new JsonString(inputs.ours()));
    revisions.put("theirs", new JsonString(inputs.theirs()));
    var decisions = new LinkedHashMap<String, JsonValue>();
    for (var e : new TreeMap<>(resolutions).entrySet()) {
      var r = e.getValue();
      decisions.put(
          e.getKey(),
          new JsonObject(
              r.side() != null
                  ? Map.of("side", new JsonString(r.side().name().toLowerCase(Locale.ROOT)))
                  : Map.of("value", r.value())));
    }
    var root = new LinkedHashMap<String, JsonValue>();
    root.put("revisions", new JsonObject(revisions));
    root.put("resolutions", new JsonObject(decisions));
    var file = draftFile();
    Files.createDirectories(file.getParent());
    var temp = file.resolveSibling(DRAFT + ".tmp");
    Files.write(temp, StrictJson.write(new JsonObject(root)));
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  /**
   * Saved decisions for these three revisions that still name current conflicts; empty if there is
   * no draft, it is unreadable, or it belongs to other revisions.
   */
  public Map<String, Resolution> loadDraft() {
    try {
      var file = draftFile();
      if (!Files.isRegularFile(file)) return Map.of();
      var json = (JsonObject) StrictJson.parse(Files.readAllBytes(file));
      var revisions = (JsonObject) json.members().get("revisions");
      if (!new JsonString(inputs.base()).equals(revisions.members().get("base"))
          || !new JsonString(inputs.ours()).equals(revisions.members().get("ours"))
          || !new JsonString(inputs.theirs()).equals(revisions.members().get("theirs")))
        return Map.of();
      var out = new TreeMap<String, Resolution>();
      var decisions = (JsonObject) json.members().get("resolutions");
      for (var e : decisions.members().entrySet()) {
        if (result.conflict(e.getKey()).isEmpty()) continue;
        var d = (JsonObject) e.getValue();
        if (d.members().get("side") instanceof JsonString side)
          out.put(e.getKey(), Resolution.of(Resolution.Side.parse(side.value())));
        else if (d.members().containsKey("value"))
          out.put(e.getKey(), Resolution.value(d.members().get("value")));
      }
      return out;
    } catch (IOException | JsonSyntaxException | RuntimeException e) {
      return Map.of();
    }
  }

  public void discardDraft() throws IOException {
    Files.deleteIfExists(draftFile());
  }

  // ---- applying ---------------------------------------------------------------------------

  /**
   * What applying did.
   *
   * @param written model-relative record paths written
   * @param deleted model-relative record paths deleted
   * @param staged repository paths staged
   * @param backup where the work tree's previous model files were copied
   */
  public record Applied(
      MergeResult.Resolved resolved,
      List<String> written,
      List<String> deleted,
      List<String> staged,
      Path backup) {}

  /** The resolved model is invalid and {@code allowInvalid} was not given. */
  public static final class InvalidResultException extends Exception {
    private final MergeResult.Resolved resolved;

    InvalidResultException(MergeResult.Resolved resolved) {
      super(
          "The resolved model has "
              + resolved.diagnostics().stream().filter(Diagnostic::isError).count()
              + " validation error(s)");
      this.resolved = resolved;
    }

    public MergeResult.Resolved resolved() {
      return resolved;
    }
  }

  /**
   * Resolves, writes and stages the model. The model must not be open for editing (its lock is
   * needed). Nothing is written if a resolution is missing or invalid, or if the result has
   * validation errors and {@code allowInvalid} is false.
   */
  public Applied apply(Map<String, Resolution> resolutions, boolean allowInvalid)
      throws IOException, MergeResult.ResolutionException, InvalidResultException {
    var resolved = result.resolve(resolutions);
    if (!resolved.valid() && !allowInvalid) throw new InvalidResultException(resolved);
    var current = git.state().inputs();
    if (current == null
        || !current.base().equals(inputs.base())
        || !current.ours().equals(inputs.ours())
        || !current.theirs().equals(inputs.theirs()))
      throw new GitException(
          "The repository moved on since the conflicts were read; start resolution again");
    var local = localChanges();
    if (!local.isEmpty())
      throw new GitException(
          "Model files have uncommitted changes that are not part of the "
              + inputs.operation().label().toLowerCase(Locale.ROOT)
              + " and would be lost: "
              + String.join(", ", local)
              + ". Commit or stash them first.");
    var backup = backup();
    var save = ModelStore.replace(git.modelDirectory(), resolved.snapshot());
    var paths = new TreeSet<String>();
    for (var p : save.written()) paths.add(git.repositoryPath(p));
    for (var p : save.deleted()) paths.add(git.repositoryPath(p));
    for (var f : git.status().modelFiles()) if (f.unmerged()) paths.add(f.path());
    git.stage(paths);
    discardDraft();
    return new Applied(resolved, save.written(), save.deleted(), List.copyOf(paths), backup);
  }

  /**
   * Model record files with work tree changes that Git did not make for the operation (unstaged
   * edits or untracked records). Applying would replace them, so it is refused while there are any.
   */
  public List<String> localChanges() throws IOException {
    var out = new ArrayList<String>();
    for (var f : git.status().modelFiles())
      if (f.record() != null && !f.unmerged() && f.hasUnstagedChange()) out.add(f.path());
    return out;
  }

  /** Copies the work tree's model records into the local merge backup, replacing an older one. */
  private Path backup() throws IOException {
    var root = git.modelDirectory();
    var target = root.resolve(ModelLayout.LOCAL).resolve("merge").resolve(BACKUP);
    Git.deleteTree(target);
    Files.createDirectories(target);
    var manifest = root.resolve(ModelLayout.MANIFEST);
    if (Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS))
      Files.copy(manifest, target.resolve(ModelLayout.MANIFEST));
    for (var dir : List.of(ModelLayout.ELEMENTS, ModelLayout.DIAGRAMS)) {
      var start = root.resolve(dir);
      if (!Files.isDirectory(start, LinkOption.NOFOLLOW_LINKS)) continue;
      try (var walk = Files.walk(start)) {
        for (var file : walk.toList()) {
          if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
          var copy = ModelLayout.resolve(target, ModelLayout.relative(root, file));
          Files.createDirectories(copy.getParent());
          Files.copy(file, copy);
        }
      }
    }
    return target;
  }
}
