package dev.architect.project;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The project lock (docs/projects.md): held briefly while the project file or the profile library
 * changes, so that two Architect processes (the desktop and the CLI, two desktops) never overwrite
 * each other's change. It is exclusive across processes (a file lock on {@code
 * .architect-local/project.lock}, a folder that ignores itself in Git) and re-entrant within one
 * process. Models keep their own locks while they are edited; this lock never covers editing.
 */
public final class ProjectLock implements AutoCloseable {
  /** How long to wait for another process's change to finish; tests shorten it. */
  static volatile long waitMillis = 10_000;

  static final String FOLDER = ".architect-local";
  static final String FILE = "project.lock";

  private static final class Held {
    final ReentrantLock local = new ReentrantLock();
    FileChannel channel;
    FileLock lock;
  }

  private static final ConcurrentHashMap<Path, Held> HELD = new ConcurrentHashMap<>();

  private final Held held;

  private ProjectLock(Held held) {
    this.held = held;
  }

  /**
   * Waits for and takes the lock of the project in {@code root}; a {@code PROJECT_IN_USE} error
   * when another process keeps it longer than ten seconds.
   */
  public static ProjectLock acquire(Path root) throws IOException {
    var key = root.toAbsolutePath().normalize();
    var held = HELD.computeIfAbsent(key, k -> new Held());
    var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
    try {
      if (!held.local.tryLock(waitMillis, TimeUnit.MILLISECONDS)) throw inUse(key);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while waiting for the project lock", e);
    }
    if (held.local.getHoldCount() > 1) return new ProjectLock(held);
    try {
      var folder = key.resolve(FOLDER);
      Files.createDirectories(folder);
      var ignore = folder.resolve(".gitignore");
      if (!Files.exists(ignore)) Files.writeString(ignore, "*\n");
      var channel =
          FileChannel.open(
              folder.resolve(FILE),
              StandardOpenOption.CREATE,
              StandardOpenOption.WRITE,
              LinkOption.NOFOLLOW_LINKS);
      FileLock lock = null;
      while (lock == null) {
        try {
          lock = channel.tryLock();
        } catch (OverlappingFileLockException e) {
          lock = null;
        }
        if (lock != null) break;
        if (System.nanoTime() > deadline) {
          channel.close();
          throw inUse(key);
        }
        try {
          Thread.sleep(50);
        } catch (InterruptedException e) {
          channel.close();
          Thread.currentThread().interrupt();
          throw new IOException("Interrupted while waiting for the project lock", e);
        }
      }
      held.channel = channel;
      held.lock = lock;
      return new ProjectLock(held);
    } catch (IOException | RuntimeException e) {
      held.local.unlock();
      throw e;
    }
  }

  private static ProjectException inUse(Path root) {
    return new ProjectException(
        "PROJECT_IN_USE",
        "Another Architect process is changing the project " + root + "; try again");
  }

  @Override
  public void close() throws IOException {
    try {
      if (held.local.getHoldCount() == 1 && held.channel != null) {
        try {
          held.lock.release();
        } finally {
          held.channel.close();
          held.channel = null;
          held.lock = null;
        }
      }
    } finally {
      held.local.unlock();
    }
  }
}
