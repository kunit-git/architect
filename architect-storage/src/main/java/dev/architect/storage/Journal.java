package dev.architect.storage;

import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Journaled multi-file save under {@code .architect-local/journal/<txid>/}. Staged and backup bytes
 * are flushed before the journal is atomically renamed into place (the commit point); only then are
 * model files replaced. See docs/format-v1.md section 7.
 */
public final class Journal {
  static final String DIRECTORY = "journal";
  private static final String JOURNAL = "journal.json";
  private static final int SYNC_THREADS = 16;

  private Journal() {}

  /** One file change: {@code content} null deletes; {@code oldHash} null means "must not exist". */
  record Operation(String path, byte[] content, String oldHash) {}

  /** Fault-injection hook called at save checkpoints; tests throw to simulate crashes. */
  @FunctionalInterface
  interface Hook {
    Hook NONE = step -> {};

    void after(String step) throws IOException;
  }

  static void commit(Path root, List<Operation> operations, Hook hook) throws IOException {
    long start = System.nanoTime();
    var tx = journalDir(root).resolve(UUID.randomUUID().toString());
    SafePaths.check(root, tx);
    Files.createDirectories(tx.resolve("staged"));
    Files.createDirectories(tx.resolve("backup"));
    var entries = new ArrayList<JsonValue>();
    // Staged and backup copies are written first and flushed together afterwards: on file systems
    // that flush the whole volume per call (APFS F_FULLFSYNC), N files then cost about one flush
    // instead of N. Every copy is still durable before the journal reaches its commit point.
    var unflushed = new ArrayList<Path>();
    boolean committed = false;
    double stageMs, flushMs;
    try {
      for (int i = 0; i < operations.size(); i++) {
        var op = operations.get(i);
        var entry = new LinkedHashMap<String, JsonValue>();
        entry.put("path", new JsonString(op.path()));
        entry.put("action", new JsonString(op.content() == null ? "delete" : "write"));
        entry.put(
            "oldSha256", op.oldHash() == null ? JsonNull.INSTANCE : new JsonString(op.oldHash()));
        entry.put(
            "newSha256",
            op.content() == null ? JsonNull.INSTANCE : new JsonString(Hashes.sha256(op.content())));
        if (op.content() != null) {
          var staged = tx.resolve("staged").resolve(Integer.toString(i));
          write(staged, op.content());
          unflushed.add(staged);
          hook.after("stage:" + i);
        }
        if (op.oldHash() != null) {
          SafePaths.check(root, ModelLayout.resolve(root, op.path()));
          var current = Files.readAllBytes(ModelLayout.resolve(root, op.path()));
          if (!Hashes.sha256(current).equals(op.oldHash()))
            throw new ExternalChangeException(List.of(op.path()));
          var backup = tx.resolve("backup").resolve(Integer.toString(i));
          write(backup, current);
          unflushed.add(backup);
          hook.after("backup:" + i);
        }
        entries.add(new JsonObject(entry));
      }
      stageMs = Trace.ms(start);
      long flushStart = System.nanoTime();
      for (var file : unflushed) flush(file);
      flushMs = Trace.ms(flushStart);
      var journal = new LinkedHashMap<String, JsonValue>();
      journal.put("journalVersion", new JsonNumber("1"));
      journal.put("operations", new JsonArray(entries));
      var temp = tx.resolve(JOURNAL + ".tmp");
      writeDurably(temp, StrictJson.write(new JsonObject(journal)));
      hook.after("prepared");
      syncDirectory(tx.resolve("staged"));
      syncDirectory(tx.resolve("backup"));
      syncAncestors(root, tx);
      hook.after("staging-durable");
      for (var op : operations) requireHash(root, op.path(), op.oldHash());
      Files.move(temp, tx.resolve(JOURNAL), StandardCopyOption.ATOMIC_MOVE);
      committed = true;
      syncDirectory(tx);
      hook.after("committed");
    } catch (IOException e) {
      if (!committed) {
        try {
          discard(tx);
        } catch (IOException cleanup) {
          e.addSuppressed(cleanup);
        }
      }
      throw e;
    }
    double commitMs = Trace.ms(start);
    long applyStart = System.nanoTime();
    try {
      apply(root, tx, operations.size(), hook);
      Trace.log(
          "  journal: %d operations; stage %.0f ms, flush %.0f ms, commit %.0f ms, apply %.0f ms",
          operations.size(), stageMs, flushMs, commitMs, Trace.ms(applyStart));
    } catch (IOException e) {
      // A real I/O failure after the commit point: try to finish or undo it right away.
      try {
        var result = recoverTransaction(root, tx);
        if (!result.resolved())
          e.addSuppressed(new IOException("Recovery blocked: " + result.problems()));
      } catch (IOException recovery) {
        e.addSuppressed(recovery);
      }
      throw e;
    }
  }

  private static void apply(Path root, Path tx, int count, Hook hook) throws IOException {
    SafePaths.tree(root, tx);
    var ops = readJournal(root, tx);
    for (var op : ops) requireHash(root, op.path, op.oldHash);
    for (int i = 0; i < count; i++) {
      var op = ops.get(i);
      var target = ModelLayout.resolve(root, op.path);
      requireHash(root, op.path, op.oldHash);
      if (op.newHash != null) {
        Files.createDirectories(target.getParent());
        Files.move(
            tx.resolve("staged").resolve(Integer.toString(i)),
            target,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING);
      } else {
        Files.deleteIfExists(target);
        prune(root, target.getParent());
      }
      hook.after("applied:" + i);
    }
    syncTargets(root, ops);
    hook.after("targets-durable");
    discard(tx);
  }

  /** True when an interrupted save is waiting for recovery. */
  public static boolean pending(Path root) throws IOException {
    root = SafePaths.root(root);
    var dir = journalDir(root);
    SafePaths.check(root, dir);
    if (!Files.isDirectory(dir)) return false;
    try (var entries = Files.list(dir)) {
      return entries.findAny().isPresent();
    }
  }

  /** Resolves every interrupted save. Takes the model lock for the duration. */
  public static RecoveryResult recover(Path root) throws IOException {
    root = SafePaths.root(root);
    SafePaths.check(root, journalDir(root));
    try (var lock = ModelLock.acquire(root)) {
      var dir = journalDir(root);
      if (!Files.isDirectory(dir)) return new RecoveryResult(List.of(), List.of());
      List<Path> transactions;
      try (var entries = Files.list(dir)) {
        transactions = entries.sorted().toList();
      }
      var outcomes = new ArrayList<RecoveryResult.Outcome>();
      var problems = new ArrayList<String>();
      for (var tx : transactions) {
        var result = recoverTransaction(root, tx);
        outcomes.addAll(result.outcomes());
        problems.addAll(result.problems());
      }
      return new RecoveryResult(outcomes, problems);
    }
  }

  private record Entry(String path, String oldHash, String newHash) {}

  private static RecoveryResult recoverTransaction(Path root, Path tx) throws IOException {
    try {
      SafePaths.tree(root, tx);
    } catch (IOException e) {
      return blocked("Unsafe journal path: " + e.getMessage());
    }
    if (!Files.exists(tx.resolve(JOURNAL))) {
      discard(tx);
      return outcome(RecoveryResult.Outcome.DISCARDED_UNCOMMITTED);
    }
    List<Entry> ops;
    try {
      ops = readJournal(root, tx);
      for (var op : ops) SafePaths.check(root, ModelLayout.resolve(root, op.path));
    } catch (IOException e) {
      return blocked("Journal " + tx.getFileName() + " is unreadable: " + e.getMessage());
    }
    var current = new ArrayList<String>();
    var problems = new ArrayList<String>();
    boolean canRollForward = true, canRollBack = true;
    for (int i = 0; i < ops.size(); i++) {
      var op = ops.get(i);
      var hash = hashOrNull(ModelLayout.resolve(root, op.path));
      current.add(hash);
      boolean isNew = Objects.equals(hash, op.newHash);
      boolean isOld = Objects.equals(hash, op.oldHash);
      if (!isNew && !isOld)
        problems.add(op.path + " was modified outside Architect after the interrupted save");
      if (!isNew && op.newHash != null && !hashMatches(staged(tx, i), op.newHash))
        canRollForward = false;
      if (!isOld && op.oldHash != null && !hashMatches(backup(tx, i), op.oldHash))
        canRollBack = false;
    }
    if (!problems.isEmpty())
      return new RecoveryResult(List.of(RecoveryResult.Outcome.BLOCKED), problems);
    if (canRollForward) {
      for (int i = 0; i < ops.size(); i++) {
        var op = ops.get(i);
        requireHash(root, op.path, current.get(i));
        if (Objects.equals(current.get(i), op.newHash)) continue;
        var target = ModelLayout.resolve(root, op.path);
        if (op.newHash == null) {
          Files.deleteIfExists(target);
          prune(root, target.getParent());
        } else {
          Files.createDirectories(target.getParent());
          Files.move(
              staged(tx, i),
              target,
              StandardCopyOption.ATOMIC_MOVE,
              StandardCopyOption.REPLACE_EXISTING);
        }
      }
      syncTargets(root, ops);
      discard(tx);
      return outcome(RecoveryResult.Outcome.ROLLED_FORWARD);
    }
    if (canRollBack) {
      for (int i = 0; i < ops.size(); i++) {
        var op = ops.get(i);
        requireHash(root, op.path, current.get(i));
        if (Objects.equals(current.get(i), op.oldHash)) continue;
        var target = ModelLayout.resolve(root, op.path);
        if (op.oldHash == null) {
          Files.deleteIfExists(target);
          prune(root, target.getParent());
        } else {
          Files.createDirectories(target.getParent());
          var temp = tx.resolve("restore-" + i);
          writeDurably(temp, Files.readAllBytes(backup(tx, i)));
          Files.move(
              temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
      }
      syncTargets(root, ops);
      discard(tx);
      return outcome(RecoveryResult.Outcome.ROLLED_BACK);
    }
    return blocked(
        "Transaction "
            + tx.getFileName()
            + " can be neither completed nor undone: staged and backup copies are damaged");
  }

  private static RecoveryResult outcome(RecoveryResult.Outcome outcome) {
    return new RecoveryResult(List.of(outcome), List.of());
  }

  private static RecoveryResult blocked(String problem) {
    return new RecoveryResult(List.of(RecoveryResult.Outcome.BLOCKED), List.of(problem));
  }

  private static List<Entry> readJournal(Path root, Path tx) throws IOException {
    try {
      var json = StrictJson.parse(Files.readAllBytes(tx.resolve(JOURNAL)));
      var f = new Fields(json, "Journal");
      if (f.integer("journalVersion") != 1) throw new IOException("Unsupported journal version");
      var entries = new ArrayList<Entry>();
      var paths = new HashSet<String>();
      for (var value : f.array("operations").elements()) {
        var e = new Fields(value, "Journal operation");
        var path = e.string("path");
        if (!isRecordPath(path)) throw new IOException("Journal names an invalid path: " + path);
        if (!paths.add(path)) throw new IOException("Duplicate journal path: " + path);
        var action = e.string("action");
        var oldHash = e.stringOrNull("oldSha256");
        var newHash = e.stringOrNull("newSha256");
        if ((oldHash != null && !oldHash.matches("[0-9a-f]{64}"))
            || (newHash != null && !newHash.matches("[0-9a-f]{64}")))
          throw new IOException("Invalid journal hash for " + path);
        if (!action.equals(newHash == null ? "delete" : "write"))
          throw new IOException("Inconsistent journal operation for " + path);
        e.end();
        entries.add(new Entry(path, oldHash, newHash));
      }
      f.end();
      return entries;
    } catch (JsonSyntaxException | FormatException e) {
      throw new IOException(e.getMessage(), e);
    }
  }

  /**
   * Journals may only touch record files, never arbitrary paths: the manifest, element and diagram
   * records and, in format 2, the profile lock and package copies.
   */
  static boolean isRecordPath(String path) {
    var uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    return path.equals(ModelLayout.MANIFEST)
        || GenericLayout.isProfilePath(path)
        || path.matches("elements/[0-9a-f]{2}/" + uuid + "\\.json")
        || path.matches("diagrams/" + uuid + "/(diagram\\.json|(nodes|edges)/" + uuid + "\\.json)");
  }

  private static Path staged(Path tx, int i) {
    return tx.resolve("staged").resolve(Integer.toString(i));
  }

  private static Path backup(Path tx, int i) {
    return tx.resolve("backup").resolve(Integer.toString(i));
  }

  private static boolean hashMatches(Path file, String hash) throws IOException {
    return hash.equals(hashOrNull(file));
  }

  private static void requireHash(Path root, String path, String expected) throws IOException {
    var target = ModelLayout.resolve(root, path);
    SafePaths.check(root, target);
    if (!Objects.equals(expected, hashOrNull(target)))
      throw new ExternalChangeException(List.of(path));
  }

  static String hashOrNull(Path file) throws IOException {
    try {
      return Hashes.sha256(Files.readAllBytes(file));
    } catch (NoSuchFileException e) {
      return null;
    }
  }

  private static Path journalDir(Path root) {
    return root.resolve(ModelLayout.LOCAL).resolve(DIRECTORY);
  }

  private static void writeDurably(Path file, byte[] bytes) throws IOException {
    write(file, bytes);
    flush(file);
  }

  private static void write(Path file, byte[] bytes) throws IOException {
    try (var channel =
        FileChannel.open(
            file,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS)) {
      var buffer = java.nio.ByteBuffer.wrap(bytes);
      while (buffer.hasRemaining()) channel.write(buffer);
    }
  }

  private static void flush(Path file) throws IOException {
    try (var channel =
        FileChannel.open(file, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
      channel.force(true);
    }
  }

  /** Windows' Java provider cannot open directory handles; other I/O failures must surface. */
  private static void syncDirectory(Path dir) throws IOException {
    if (System.getProperty("os.name").startsWith("Windows")) return;
    try (var channel = FileChannel.open(dir, StandardOpenOption.READ)) {
      channel.force(true);
    } catch (UnsupportedOperationException e) {
      throw new IOException("Directory flush is unsupported: " + dir, e);
    }
  }

  private static void syncAncestors(Path root, Path dir) throws IOException {
    while (dir != null && dir.startsWith(root)) {
      if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) syncDirectory(dir);
      dir = dir.getParent();
    }
  }

  /**
   * Flushes every directory holding a written or deleted record, deepest level first. A directory
   * that received renames costs a full device flush each (about 6 ms on APFS), so the directories
   * of one level are flushed concurrently, which the device coalesces; all are durable before the
   * journal is discarded.
   */
  private static void syncTargets(Path root, List<Entry> ops) throws IOException {
    var levels = new TreeMap<Integer, Set<Path>>(Comparator.reverseOrder());
    for (var op : ops) {
      var dir = ModelLayout.resolve(root, op.path).getParent();
      while (dir != null && dir.startsWith(root)) {
        levels.computeIfAbsent(dir.getNameCount(), k -> new TreeSet<>()).add(dir);
        dir = dir.getParent();
      }
    }
    for (var level : levels.values()) {
      var dirs =
          level.stream().filter(d -> Files.isDirectory(d, LinkOption.NOFOLLOW_LINKS)).toList();
      if (dirs.size() <= 1) {
        for (var dir : dirs) syncDirectory(dir);
        continue;
      }
      try (var pool = Executors.newFixedThreadPool(Math.min(SYNC_THREADS, dirs.size()))) {
        var futures = new ArrayList<Future<?>>();
        for (var dir : dirs)
          futures.add(
              pool.submit(
                  () -> {
                    syncDirectory(dir);
                    return null;
                  }));
        IOException failure = null;
        for (var future : futures) {
          try {
            future.get();
          } catch (ExecutionException e) {
            var cause = e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
            if (failure == null) failure = cause;
            else failure.addSuppressed(cause);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while flushing model directories");
          }
        }
        if (failure != null) throw failure;
      }
    }
  }

  private static void discard(Path tx) throws IOException {
    deleteTree(tx);
    syncDirectory(tx.getParent());
  }

  /** Removes empty record directories up to, but excluding, elements/, diagrams/ and packages/. */
  static void prune(Path root, Path dir) throws IOException {
    var stop =
        Set.of(
            root.resolve(ModelLayout.ELEMENTS),
            root.resolve(ModelLayout.DIAGRAMS),
            ModelLayout.resolve(root, GenericLayout.PACKAGES),
            root);
    while (dir != null && !stop.contains(dir) && dir.startsWith(root) && Files.isDirectory(dir)) {
      try (var entries = Files.list(dir)) {
        if (entries.findAny().isPresent()) return;
      }
      Files.delete(dir);
      dir = dir.getParent();
    }
  }

  static void deleteTree(Path dir) throws IOException {
    if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return;
    try (var walk = Files.walk(dir)) {
      for (var path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
    }
  }
}
