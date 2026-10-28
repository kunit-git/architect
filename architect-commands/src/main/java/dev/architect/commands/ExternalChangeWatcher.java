package dev.architect.commands;

import dev.architect.storage.ModelLayout;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/**
 * Watches a session's model directories and, after file activity settles, verifies the files
 * against the session's baseline with its disk check ({@code checkDisk()} of a session). The
 * listener is called on the watcher's daemon thread only when verified differences exist; the
 * session's own saves produce none. File-system events are hints: saves verify the files again
 * regardless, so a missed event can never cause an overwrite.
 */
public final class ExternalChangeWatcher implements AutoCloseable {
  private final Path root;
  private final java.util.function.Supplier<SortedSet<String>> check;
  private final Consumer<SortedSet<String>> listener;
  private final WatchService watcher;
  private final long settleMillis;
  private final Thread thread;
  private volatile boolean closed;

  private ExternalChangeWatcher(
      Path root,
      java.util.function.Supplier<SortedSet<String>> check,
      Consumer<SortedSet<String>> listener,
      long settleMillis)
      throws IOException {
    this.root = root;
    this.check = check;
    this.listener = listener;
    this.settleMillis = settleMillis;
    this.watcher = root.getFileSystem().newWatchService();
    registerTree(root);
    thread = new Thread(this::run, "architect-model-watcher");
    thread.setDaemon(true);
  }

  /**
   * Starts watching {@code root}, verifying with {@code check}, which returns the model-relative
   * paths that differ from the session's baseline.
   *
   * @param listener receives the changed model-relative paths
   * @param settleMillis quiet period after the last event before verifying (debounce)
   */
  public static ExternalChangeWatcher start(
      Path root,
      java.util.function.Supplier<SortedSet<String>> check,
      Consumer<SortedSet<String>> listener,
      long settleMillis)
      throws IOException {
    var watcher = new ExternalChangeWatcher(root, check, listener, settleMillis);
    watcher.thread.start();
    return watcher;
  }

  private void registerTree(Path root) throws IOException {
    try (var paths = Files.walk(root)) {
      for (var dir : paths.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).toList())
        register(dir);
    }
  }

  private void register(Path dir) throws IOException {
    var relative = root.relativize(dir);
    if (relative.getNameCount() > 0) {
      var first = relative.getName(0).toString();
      if (first.equals(ModelLayout.LOCAL) || first.equals(".git")) return;
    }
    dir.register(
        watcher,
        StandardWatchEventKinds.ENTRY_CREATE,
        StandardWatchEventKinds.ENTRY_DELETE,
        StandardWatchEventKinds.ENTRY_MODIFY);
  }

  private void run() {
    try {
      while (!closed) {
        var key = watcher.take();
        boolean relevant = drain(key);
        // Debounce: keep collecting until no event arrives for the settle period.
        while (true) {
          var next = watcher.poll(settleMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
          if (next == null) break;
          relevant |= drain(next);
        }
        if (relevant && !closed) verify();
      }
    } catch (InterruptedException | ClosedWatchServiceException e) {
      // Closed.
    }
  }

  private boolean drain(WatchKey key) {
    boolean relevant = false;
    var dir = (Path) key.watchable();
    for (var event : key.pollEvents()) {
      if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
        relevant = true;
        continue;
      }
      var path = dir.resolve((Path) event.context());
      var relative = root.relativize(path);
      var first = relative.getNameCount() == 0 ? "" : relative.getName(0).toString();
      if (first.equals(ModelLayout.LOCAL) || first.equals(".git")) continue;
      relevant = true;
      if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE
          && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
        try {
          registerTree(path);
        } catch (IOException ignored) {
          // The directory vanished again; the verification below still compares all files.
        }
      }
    }
    key.reset();
    return relevant;
  }

  private void verify() {
    try {
      var changed = check.get();
      if (!changed.isEmpty()) listener.accept(changed);
    } catch (IllegalStateException e) {
      // Session closed or awaiting recovery; nothing to report.
    } catch (RuntimeException e) {
      var t = Thread.currentThread();
      t.getUncaughtExceptionHandler().uncaughtException(t, e);
    }
  }

  @Override
  public void close() throws IOException {
    closed = true;
    watcher.close();
    thread.interrupt();
  }
}
