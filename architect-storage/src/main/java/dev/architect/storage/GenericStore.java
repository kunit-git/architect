package dev.architect.storage;

import dev.architect.model.Diagnostic;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * A format-2 model directory opened for editing: the write lock, the last loaded or saved snapshot
 * and the SHA-256 baseline of every file read, used to detect external changes. Saves write only
 * dirty records through the journal; a profile binding change writes its package copies, the lock
 * and the manifest in the same journaled transaction as the records, so crash recovery completes or
 * undoes all of them together (ADR 0013 §6).
 */
public final class GenericStore implements AutoCloseable {
  private final Path root;
  private final ModelLock lock;
  private Snapshot snapshot;
  private final Map<String, String> baseline;
  private List<Diagnostic> diagnostics;
  private boolean closed;
  private boolean recoveryRequired;

  private GenericStore(
      Path root,
      ModelLock lock,
      Snapshot snapshot,
      Map<String, String> baseline,
      List<Diagnostic> diagnostics) {
    this.root = root;
    this.lock = lock;
    this.snapshot = snapshot;
    this.baseline = new HashMap<>(baseline);
    this.diagnostics = diagnostics;
  }

  /**
   * Creates a model with {@code initial}'s content in an absent or empty directory (operating
   * system metadata such as {@code .DS_Store} aside), opened.
   */
  public static GenericStore create(Path root, Snapshot initial) throws IOException {
    checkSavable(null, initial);
    Files.createDirectories(root);
    root = SafePaths.root(root);
    try (var entries = Files.list(root)) {
      if (entries.anyMatch(p -> !ModelFiles.isOsMetadata(p.getFileName().toString())))
        throw new FileAlreadyExistsException(root.toString(), null, "Directory is not empty");
    }
    Files.writeString(
        root.resolve(".gitattributes"), ModelFiles.GITATTRIBUTES, StandardCharsets.UTF_8);
    Files.writeString(root.resolve(".gitignore"), ModelFiles.GITIGNORE, StandardCharsets.UTF_8);
    var lock = ModelLock.acquire(root);
    var store = new GenericStore(root, lock, null, Map.of(), List.of());
    try {
      store.save(initial);
    } catch (IOException | RuntimeException e) {
      store.close();
      throw e;
    }
    return store;
  }

  /** Locks and loads a model; fails without keeping the lock if it is not writable. */
  public static GenericStore open(Path root, Capabilities capabilities) throws IOException {
    root = SafePaths.root(root);
    var lock = ModelLock.acquire(root);
    try {
      var result = GenericReader.load(root, capabilities);
      if (!result.writable()) throw new ModelNotWritableException(result.diagnostics());
      return new GenericStore(
          root, lock, result.snapshot(), result.baseline(), result.diagnostics());
    } catch (IOException | RuntimeException e) {
      lock.close();
      throw e;
    }
  }

  /**
   * Writes {@code content} as the complete model in one journaled transaction, replacing every
   * record and profile file, including unreadable ones (Git conflict markers after a merge). Files
   * of the layout without a counterpart in {@code content} are deleted; other files are left alone.
   * Refuses a directory with an interrupted save or another model's manifest.
   */
  public static SaveResult replace(Path root, Snapshot content, Capabilities capabilities)
      throws IOException {
    root = SafePaths.root(root);
    try (var lock = ModelLock.acquire(root)) {
      if (Journal.pending(root))
        throw new ModelNotWritableException(
            List.of(
                Diagnostic.error(
                    "RECOVERY_PENDING",
                    ModelLayout.LOCAL + "/" + Journal.DIRECTORY,
                    "An interrupted save must be recovered first (architect recover)")));
      var current = GenericReader.load(root, capabilities).snapshot();
      if (current != null && !current.modelId().equals(content.modelId()))
        throw new IllegalArgumentException("The content belongs to another model");
      checkSavable(null, content);
      var target = GenericRecords.all(content);
      var operations = new ArrayList<Journal.Operation>();
      for (var entry : target.entrySet()) {
        readable(entry.getKey(), entry.getValue());
        var file = ModelLayout.resolve(root, entry.getKey());
        SafePaths.check(root, file);
        var hash = Journal.hashOrNull(file);
        if (!Hashes.sha256(entry.getValue()).equals(hash))
          operations.add(new Journal.Operation(entry.getKey(), entry.getValue(), hash));
      }
      for (var path : layoutFiles(root))
        if (!target.containsKey(path))
          operations.add(
              new Journal.Operation(
                  path, null, Journal.hashOrNull(ModelLayout.resolve(root, path))));
      if (operations.isEmpty()) return new SaveResult(List.of(), List.of());
      Journal.commit(root, operations, Journal.Hook.NONE);
      var written = new ArrayList<String>();
      var deleted = new ArrayList<String>();
      for (var op : operations) (op.content() == null ? deleted : written).add(op.path());
      return new SaveResult(written, deleted);
    }
  }

  /** Model-relative paths of the files matching the format-2 layout, sorted. */
  private static SortedSet<String> layoutFiles(Path root) throws IOException {
    var paths = new TreeSet<String>();
    for (var dir :
        List.of(
            ModelLayout.MANIFEST,
            GenericLayout.PROFILES,
            ModelLayout.ELEMENTS,
            ModelLayout.DIAGRAMS)) {
      var start = ModelLayout.resolve(root, dir);
      if (!Files.exists(start, LinkOption.NOFOLLOW_LINKS)) continue;
      try (var files = Files.walk(start)) {
        for (var file : (Iterable<Path>) files::iterator) {
          if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
          var path = ModelLayout.relative(root, file);
          if (Journal.isRecordPath(path)) paths.add(path);
        }
      }
    }
    return paths;
  }

  public Path root() {
    return root;
  }

  public synchronized Snapshot snapshot() {
    if (recoveryRequired)
      throw new IllegalStateException("Save failed; close, recover and reopen the model");
    return snapshot;
  }

  /** Warnings from loading (errors prevent opening). */
  public List<Diagnostic> diagnostics() {
    return diagnostics;
  }

  public synchronized boolean isRecoveryRequired() {
    return recoveryRequired;
  }

  /** Paths whose bytes on disk differ from this store's baseline; {@code disk} is a fresh load. */
  public synchronized SortedSet<String> changedOnDisk(GenericLoad disk) {
    checkOpen();
    var changed = new TreeSet<String>();
    disk.baseline()
        .forEach(
            (path, hash) -> {
              if (!hash.equals(baseline.get(path))) changed.add(path);
            });
    for (var path : baseline.keySet()) if (!disk.baseline().containsKey(path)) changed.add(path);
    for (var d : disk.diagnostics())
      if (d.isError() && d.path() != null && !disk.baseline().containsKey(d.path()))
        changed.add(d.path());
    return changed;
  }

  /** Makes freshly read disk content the new baseline and saved snapshot. */
  public synchronized void adopt(GenericLoad disk) throws ModelNotWritableException {
    checkOpen();
    if (!disk.writable()) throw new ModelNotWritableException(disk.diagnostics());
    checkSavable(snapshot, disk.snapshot());
    snapshot = disk.snapshot();
    baseline.clear();
    baseline.putAll(disk.baseline());
    diagnostics = disk.diagnostics();
  }

  public SaveResult save(Snapshot next) throws IOException {
    return save(next, Journal.Hook.NONE);
  }

  synchronized SaveResult save(Snapshot next, Journal.Hook hook) throws IOException {
    checkOpen();
    long start = System.nanoTime();
    checkSavable(snapshot, next);
    double checkMs = Trace.ms(start);
    long diffStart = System.nanoTime();
    var changes = GenericRecords.between(snapshot, next);
    double diffMs = Trace.ms(diffStart);
    long writeStart = System.nanoTime();
    var result = write(changes, hook);
    Trace.log(
        "save %s: %.0f ms (check %.0f, diff+encode %.0f, journaled write %.0f); %d written, %d"
            + " deleted",
        root.getFileName(),
        Trace.ms(start),
        checkMs,
        diffMs,
        Trace.ms(writeStart),
        result.written().size(),
        result.deleted().size());
    Trace.changes(snapshot, next);
    snapshot = next;
    return result;
  }

  /**
   * Refuses a record the reader would refuse (over {@link ModelLayout#MAX_RECORD_BYTES}, or nested
   * deeper than JSON parsing allows) before anything is written, so a save never leaves a model
   * that cannot be opened again. Package copies are checked when they are installed.
   */
  private static void readable(String path, byte[] bytes) throws IOException {
    if (bytes == null || path.startsWith(GenericLayout.PROFILES + "/")) return;
    if (bytes.length > ModelLayout.MAX_RECORD_BYTES)
      throw new IOException("Record exceeds 1 MiB: " + path);
    try {
      StrictJson.parse(bytes);
    } catch (JsonSyntaxException e) {
      throw new IOException("Record cannot be read back: " + path + ": " + e.getMessage(), e);
    }
  }

  /** Rewrites files reported as non-canonical with their canonical bytes. */
  public synchronized SaveResult canonicalize() throws IOException {
    checkOpen();
    var nonCanonical = new HashSet<String>();
    for (var d : diagnostics)
      if (d.code().equals(ModelFiles.NON_CANONICAL)) nonCanonical.add(d.path());
    var changes = new TreeMap<String, byte[]>();
    GenericRecords.all(snapshot)
        .forEach(
            (path, bytes) -> {
              if (nonCanonical.contains(path)) changes.put(path, bytes);
            });
    var result = write(changes, Journal.Hook.NONE);
    diagnostics =
        diagnostics.stream().filter(d -> !d.code().equals(ModelFiles.NON_CANONICAL)).toList();
    return result;
  }

  private SaveResult write(SortedMap<String, byte[]> changes, Journal.Hook hook)
      throws IOException {
    if (changes.isEmpty()) return new SaveResult(List.of(), List.of());
    for (var change : changes.entrySet()) readable(change.getKey(), change.getValue());
    var conflicts = new ArrayList<String>();
    // Record bytes are meaningful only under the binding this store loaded. An external
    // upgrade must be reconciled even when this save does not write either binding file.
    for (var path : List.of(ModelLayout.MANIFEST, GenericLayout.LOCK)) {
      if (changes.containsKey(path)) continue;
      var file = ModelLayout.resolve(root, path);
      SafePaths.check(root, file);
      if (!Objects.equals(baseline.get(path), Journal.hashOrNull(file))) conflicts.add(path);
    }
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

  /**
   * Storage-level preconditions; semantic validity is the validator's concern. Every changed item
   * must encode without loss under the environment, so a value its stereotype does not declare is
   * refused rather than dropped from the file.
   */
  private static void checkSavable(Snapshot previous, Snapshot next) {
    if (next.manifest().formatVersion() != Manifest.CURRENT_VERSION)
      throw new IllegalArgumentException("Only format version 2 can be written");
    if (previous != null && !previous.modelId().equals(next.modelId()))
      throw new IllegalArgumentException("The model ID cannot change");
    if (next.item(next.modelId()).isEmpty())
      throw new IllegalArgumentException("The snapshot has no root item");
    for (var node : next.nodes().values())
      if (!next.diagrams().containsKey(node.diagramId()))
        throw new IllegalArgumentException("Node view " + node.id() + " has no diagram");
    for (var edge : next.edges().values())
      if (!next.diagrams().containsKey(edge.diagramId()))
        throw new IllegalArgumentException("Edge view " + edge.id() + " has no diagram");
    var env = next.environment();
    var sameEnv = previous != null && previous.binding().equals(next.binding());
    for (var item : next.itemMap().values()) {
      if (sameEnv && item.equals(previous.itemMap().get(item.id()))) continue;
      try {
        var decoded = GenericCodec.decodeItem(env, GenericCodec.encode(env, item));
        if (!decoded.equals(item))
          throw new IllegalArgumentException(
              "Item "
                  + item.id()
                  + " has values its stereotype "
                  + item.stereotype()
                  + " does not declare");
      } catch (FormatException e) {
        throw new IllegalArgumentException(
            "Item " + item.id() + " cannot be stored: " + e.getMessage());
      }
    }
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
}
