package dev.architect.storage;

import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;

/** Exclusive single-writer lock on {@code .architect-local/lock}. */
public final class ModelLock implements AutoCloseable {
  private final FileChannel channel;
  private final FileLock lock;

  private ModelLock(FileChannel channel, FileLock lock) {
    this.channel = channel;
    this.lock = lock;
  }

  public static ModelLock acquire(Path root) throws IOException {
    root = SafePaths.root(root);
    var local = root.resolve(ModelLayout.LOCAL);
    SafePaths.check(root, local.resolve("lock"));
    Files.createDirectories(local);
    var channel =
        FileChannel.open(
            local.resolve("lock"),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS);
    FileLock lock;
    try {
      lock = channel.tryLock();
    } catch (OverlappingFileLockException e) {
      lock = null;
    } catch (IOException e) {
      channel.close();
      throw e;
    }
    if (lock == null) {
      channel.close();
      throw new ModelLockedException(
          "The model is open for editing in another Architect session. Attach to that session"
              + " instead of opening a second writer: "
              + root);
    }
    return new ModelLock(channel, lock);
  }

  @Override
  public void close() throws IOException {
    try {
      lock.release();
    } finally {
      channel.close();
    }
  }

  boolean isValid() {
    return lock.isValid();
  }
}
