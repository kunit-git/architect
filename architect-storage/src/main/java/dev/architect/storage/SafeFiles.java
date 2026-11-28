package dev.architect.storage;

import java.io.IOException;
import java.nio.file.*;

/**
 * Writes inside a folder Architect owns (a project or model folder) that never follow a link out of
 * it. Such a folder may come from someone else, through Git or a copy, and Git checks out symbolic
 * links: a planted link where Architect writes would otherwise redirect the write to any file the
 * user can change.
 *
 * <p>Every folder and file on the way from the root is checked: a symbolic link, or a path that
 * resolves elsewhere, is refused. A temporary file is always created fresh, with a random name, so
 * no existing entry is ever opened for writing.
 */
public final class SafeFiles {
  private SafeFiles() {}

  /**
   * Replaces {@code file} under {@code root} atomically (where the file system allows) with {@code
   * bytes}, creating its missing parent folders.
   *
   * @throws IOException when the file or a folder on the way is a link or resolves elsewhere
   */
  public static void replace(Path root, Path file, byte[] bytes) throws IOException {
    var real = realRoot(root);
    var target = rebase(root, real, file);
    var parent = directories(real, target.getParent());
    SafePaths.check(real, target);
    var temp = Files.createTempFile(parent, "." + target.getFileName(), ".tmp");
    try {
      Files.write(temp, bytes, LinkOption.NOFOLLOW_LINKS);
      try {
        Files.move(
            temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  /**
   * Creates {@code dir} under {@code root} and any missing folders on the way, and returns it.
   *
   * @throws IOException when a folder on the way is a link, not a folder, or resolves elsewhere
   */
  public static Path directories(Path root, Path dir) throws IOException {
    var real = realRoot(root);
    var target = rebase(root, real, dir);
    var current = real;
    for (var part : real.relativize(target)) {
      current = current.resolve(part);
      try {
        Files.createDirectory(current);
      } catch (FileAlreadyExistsException e) {
        // Checked below: it must be a real folder.
      }
      SafePaths.check(real, current);
      if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS))
        throw new IOException("Not a folder: " + current);
    }
    return target;
  }

  /**
   * Checks that {@code path} under {@code root}, and every folder on the way, is neither a link nor
   * resolves elsewhere; missing entries are allowed.
   */
  public static void check(Path root, Path path) throws IOException {
    var real = realRoot(root);
    SafePaths.check(real, rebase(root, real, path));
  }

  /**
   * The root's local folder ({@link ModelLayout#LOCAL}), created if needed with a {@code
   * .gitignore} that ignores the folder itself.
   */
  public static Path localFolder(Path root) throws IOException {
    var real = realRoot(root);
    var folder = directories(real, real.resolve(ModelLayout.LOCAL));
    var ignore = folder.resolve(".gitignore");
    SafePaths.check(real, ignore);
    try {
      // CREATE_NEW refuses any existing entry, including a link that points nowhere.
      Files.writeString(ignore, "*\n", StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    } catch (FileAlreadyExistsException e) {
      // Kept as it is.
    }
    return folder;
  }

  /**
   * The root as the file system resolves it. The root itself was chosen by the user and may be
   * reached through a link; only what lies inside it is checked.
   */
  private static Path realRoot(Path root) throws IOException {
    var real = root.toRealPath();
    if (!Files.isDirectory(real)) throw new IOException("Not a folder: " + root);
    return real;
  }

  /** {@code path} (under {@code root}) expressed under {@code real}, root's resolved form. */
  private static Path rebase(Path root, Path real, Path path) throws IOException {
    var base = root.toAbsolutePath().normalize();
    var p = path.toAbsolutePath().normalize();
    if (p.startsWith(real)) return p;
    if (!p.startsWith(base)) throw new IOException("Path escapes " + base + ": " + p);
    return real.resolve(base.relativize(p).toString());
  }
}
