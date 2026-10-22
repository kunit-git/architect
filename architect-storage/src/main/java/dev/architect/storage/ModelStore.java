package dev.architect.storage;

import dev.architect.model.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * A model directory opened for editing: holds the write lock, the last loaded or saved snapshot and
 * the SHA-256 baseline used to detect external changes. Saves write only dirty records.
 */
public final class ModelStore implements AutoCloseable {
  static final String GITATTRIBUTES = "*.json text eol=lf\n";
  static final String GITIGNORE = ModelLayout.LOCAL + "/\n";

  private final Path root;
  private final ModelLock lock;
  private ModelSnapshot snapshot;
  private final Map<String, String> baseline;
  private List<Diagnostic> diagnostics;
  private boolean closed;
  private boolean recoveryRequired;

  private ModelStore(
      Path root,
      ModelLock lock,
      ModelSnapshot snapshot,
      Map<String, String> baseline,
      List<Diagnostic> diagnostics) {
    this.root = root;
    this.lock = lock;
    this.snapshot = snapshot;
    this.baseline = new HashMap<>(baseline);
    this.diagnostics = diagnostics;
  }

  /** Creates a new model in an absent or empty directory and opens it for editing. */
  public static ModelStore create(Path root, UUID modelId, String name) throws IOException {
    var initial = ModelSnapshot.create(modelId, name);
    validateRecords(DirtyRecords.all(initial));
    Files.createDirectories(root);
    root = SafePaths.root(root);
    try (var entries = Files.list(root)) {
      if (entries.findAny().isPresent())
        throw new FileAlreadyExistsException(root.toString(), null, "Directory is not empty");
    }
    Files.writeString(root.resolve(".gitattributes"), GITATTRIBUTES, StandardCharsets.UTF_8);
    Files.writeString(root.resolve(".gitignore"), GITIGNORE, StandardCharsets.UTF_8);
    var lock = ModelLock.acquire(root);
    var store = new ModelStore(root, lock, null, Map.of(), List.of());
    try {
      store.save(initial);
    } catch (IOException | RuntimeException e) {
      store.close();
      throw e;
    }
    return store;
  }

  /** Locks and loads a model; fails without keeping the lock if it is not writable. */
  public static ModelStore open(Path root) throws IOException {
    root = SafePaths.root(root);
    var lock = ModelLock.acquire(root);
    try {
      var result = ModelReader.load(root);
      if (!result.writable()) throw new ModelNotWritableException(result.diagnostics());
      return new ModelStore(root, lock, result.snapshot(), result.baseline(), result.diagnostics());
    } catch (IOException | RuntimeException e) {
      lock.close();
      throw e;
    }
  }

  /**
   * Writes {@code content} as the complete model in one journaled transaction, replacing every
   * record file, including files that cannot be read (for example files with Git conflict markers
   * after a merge). Record files without a record in {@code content} are deleted; files outside the
   * record layout are left alone. Takes the model lock for the duration and refuses a directory
   * with an interrupted save or another model's manifest.
   *
   * @return the record paths written and deleted
   */
  public static SaveResult replace(Path root, ModelSnapshot content) throws IOException {
    root = SafePaths.root(root);
    try (var lock = ModelLock.acquire(root)) {
      if (Journal.pending(root))
        throw new ModelNotWritableException(
            List.of(
                Diagnostic.error(
                    "RECOVERY_PENDING",
                    ModelLayout.LOCAL + "/" + Journal.DIRECTORY,
                    "An interrupted save must be recovered first (architect recover)")));
      var current = ModelReader.load(root).snapshot();
      if (current != null && !current.modelId().equals(content.modelId()))
        throw new IllegalArgumentException("The content belongs to another model");
      var store = new ModelStore(root, lock, null, Map.of(), List.of());
      store.checkSavable(content);
      var target = DirtyRecords.all(content);
      var operations = new ArrayList<Journal.Operation>();
      var existing = recordFiles(root);
      for (var entry : target.entrySet()) {
        var file = ModelLayout.resolve(root, entry.getKey());
        SafePaths.check(root, file);
        var hash = Journal.hashOrNull(file);
        if (!Hashes.sha256(entry.getValue()).equals(hash))
          operations.add(new Journal.Operation(entry.getKey(), entry.getValue(), hash));
      }
      for (var path : existing)
        if (!target.containsKey(path))
          operations.add(
              new Journal.Operation(
                  path, null, Journal.hashOrNull(ModelLayout.resolve(root, path))));
      if (operations.isEmpty()) return new SaveResult(List.of(), List.of());
      validateRecords(target);
      Journal.commit(root, operations, Journal.Hook.NONE);
      var written = new ArrayList<String>();
      var deleted = new ArrayList<String>();
      for (var op : operations) (op.content() == null ? deleted : written).add(op.path());
      return new SaveResult(written, deleted);
    }
  }

  /** Model-relative paths of the files that match the record layout, sorted. */
  private static SortedSet<String> recordFiles(Path root) throws IOException {
    var paths = new TreeSet<String>();
    var manifest = root.resolve(ModelLayout.MANIFEST);
    if (Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) paths.add(ModelLayout.MANIFEST);
    for (var dir : List.of(ModelLayout.ELEMENTS, ModelLayout.DIAGRAMS)) {
      var start = root.resolve(dir);
      if (!Files.isDirectory(start, LinkOption.NOFOLLOW_LINKS)) continue;
      try (var files = Files.walk(start)) {
        for (var file : (Iterable<Path>) files::iterator) {
          if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
          var path = ModelLayout.relative(root, file);
          if (RECORD_PATH.matcher(path).matches()) paths.add(path);
        }
      }
    }
    return paths;
  }

  private static final String UUID_PATTERN =
      "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
  private static final java.util.regex.Pattern RECORD_PATH =
      java.util.regex.Pattern.compile(
          "elements/[0-9a-f]{2}/"
              + UUID_PATTERN
              + "\\.json|diagrams/"
              + UUID_PATTERN
              + "/(diagram\\.json|(nodes|edges)/"
              + UUID_PATTERN
              + "\\.json)");

  public Path root() {
    return root;
  }

  public synchronized ModelSnapshot snapshot() {
    if (recoveryRequired)
      throw new IllegalStateException("Save failed; close, recover and reopen the model");
    return snapshot;
  }

  /** Warnings from loading (errors prevent opening). */
  public List<Diagnostic> diagnostics() {
    return diagnostics;
  }

  /** True after a failed journaled save: close, recover and reopen before continuing. */
  public synchronized boolean isRecoveryRequired() {
    return recoveryRequired;
  }

  /**
   * Model-relative paths whose bytes on disk differ from this store's baseline (the content last
   * loaded, saved or adopted): modified, deleted and newly created record files, sorted. {@code
   * disk} must be a fresh {@link ModelReader#load} of this store's root.
   */
  public synchronized SortedSet<String> changedOnDisk(LoadResult disk) {
    checkOpen();
    var changed = new TreeSet<String>();
    disk.baseline()
        .forEach(
            (path, hash) -> {
              if (!hash.equals(baseline.get(path))) changed.add(path);
            });
    for (var path : baseline.keySet()) if (!disk.baseline().containsKey(path)) changed.add(path);
    // Unreadable files have no hash; report them so callers never assume the disk is unchanged.
    for (var d : disk.diagnostics())
      if (d.isError() && d.path() != null && !disk.baseline().containsKey(d.path()))
        changed.add(d.path());
    return changed;
  }

  /**
   * Makes freshly read disk content the new baseline and saved snapshot, after an external change
   * was reconciled. Later saves are checked against these bytes.
   */
  public synchronized void adopt(LoadResult disk) throws ModelNotWritableException {
    checkOpen();
    if (!disk.writable()) throw new ModelNotWritableException(disk.diagnostics());
    checkSavable(disk.snapshot());
    snapshot = disk.snapshot();
    baseline.clear();
    baseline.putAll(disk.baseline());
    diagnostics = disk.diagnostics();
  }

  public SaveResult save(ModelSnapshot next) throws IOException {
    return save(next, Journal.Hook.NONE);
  }

  synchronized SaveResult save(ModelSnapshot next, Journal.Hook hook) throws IOException {
    checkOpen();
    checkSavable(next);
    var changes = DirtyRecords.between(snapshot, next);
    var result = write(changes, hook);
    snapshot = next;
    return result;
  }

  /** Rewrites files reported as non-canonical with their canonical bytes. */
  public synchronized SaveResult canonicalize() throws IOException {
    checkOpen();
    var nonCanonical = new HashSet<String>();
    for (var d : diagnostics)
      if (d.code().equals(ModelReader.NON_CANONICAL)) nonCanonical.add(d.path());
    var changes = new TreeMap<String, byte[]>();
    DirtyRecords.all(snapshot)
        .forEach(
            (path, bytes) -> {
              if (nonCanonical.contains(path)) changes.put(path, bytes);
            });
    var result = write(changes, Journal.Hook.NONE);
    diagnostics =
        diagnostics.stream().filter(d -> !d.code().equals(ModelReader.NON_CANONICAL)).toList();
    return result;
  }

  private SaveResult write(SortedMap<String, byte[]> changes, Journal.Hook hook)
      throws IOException {
    if (changes.isEmpty()) return new SaveResult(List.of(), List.of());
    validateRecords(changes);
    var conflicts = new ArrayList<String>();
    var operations = new ArrayList<Journal.Operation>();
    for (var change : changes.entrySet()) {
      var expected = baseline.get(change.getKey());
      SafePaths.check(root, ModelLayout.resolve(root, change.getKey()));
      var actual = Journal.hashOrNull(ModelLayout.resolve(root, change.getKey()));
      if (!Objects.equals(expected, actual)) conflicts.add(change.getKey());
      else if (change.getValue() != null || expected != null)
        operations.add(new Journal.Operation(change.getKey(), change.getValue(), expected));
    }
    if (!conflicts.isEmpty()) throw new ExternalChangeException(conflicts);
    if (operations.isEmpty()) return new SaveResult(List.of(), List.of());
    try {
      Journal.commit(root, operations, hook);
    } catch (IOException | RuntimeException e) {
      recoveryRequired = true;
      throw e;
    }
    var written = new ArrayList<String>();
    var deleted = new ArrayList<String>();
    for (var op : operations) {
      if (op.content() == null) {
        baseline.remove(op.path());
        deleted.add(op.path());
      } else {
        baseline.put(op.path(), Hashes.sha256(op.content()));
        written.add(op.path());
      }
    }
    return new SaveResult(written, deleted);
  }

  /** Storage-level preconditions; semantic validity is the validator's concern. */
  private void checkSavable(ModelSnapshot next) {
    if (next.manifest().formatVersion() != ModelManifest.CURRENT_VERSION)
      throw new IllegalArgumentException("Only format version 1 can be written");
    if (snapshot != null && !snapshot.modelId().equals(next.modelId()))
      throw new IllegalArgumentException("The model ID cannot change");
    if (!(next.elements().get(next.modelId()) instanceof UmlModel))
      throw new IllegalArgumentException("The snapshot has no Model root element");
    for (var node : next.nodes().values())
      if (!next.diagrams().containsKey(node.diagramId()))
        throw new IllegalArgumentException("Node view " + node.id() + " has no diagram");
    for (var edge : next.edges().values())
      if (!next.diagrams().containsKey(edge.diagramId()))
        throw new IllegalArgumentException("Edge view " + edge.id() + " has no diagram");
  }

  @Override
  public synchronized void close() throws IOException {
    if (closed) return;
    closed = true;
    lock.close();
  }

  private void checkOpen() {
    if (closed || !lock.isValid()) throw new IllegalStateException("Model store is closed");
    if (recoveryRequired)
      throw new IllegalStateException("Save failed; close, recover and reopen the model");
  }

  private static void validateRecords(Map<String, byte[]> records) throws IOException {
    for (var record : records.entrySet())
      if (record.getValue() != null)
        RecordCodec.validateEncoded(record.getKey(), record.getValue());
  }
}
