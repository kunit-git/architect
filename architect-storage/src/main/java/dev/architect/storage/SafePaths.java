package dev.architect.storage;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/** Rejects links and redirected paths inside the selected model directory. */
final class SafePaths {
  private SafePaths() {}

  static Path root(Path root) throws IOException {
    if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(root))
      throw new IOException("Model root must be a real directory: " + root);
    // Parent aliases outside the model (for example macOS /var) are harmless.
    return root.toRealPath();
  }

  static void check(Path root, Path path) throws IOException {
    root = root.toAbsolutePath().normalize();
    path = path.toAbsolutePath().normalize();
    if (!path.startsWith(root)) throw new IOException("Path escapes model: " + path);
    checkEntry(root);
    var current = root;
    for (var part : root.relativize(path)) {
      current = current.resolve(part);
      checkEntry(current);
    }
  }

  private static void checkEntry(Path path) throws IOException {
    try {
      var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (attrs.isSymbolicLink()
          || (!attrs.isDirectory() && !attrs.isRegularFile())
          || !path.toRealPath().equals(path.toAbsolutePath().normalize()))
        throw new IOException("Unsafe linked or redirected model path: " + path);
    } catch (NoSuchFileException e) {
      // New records and directories are allowed.
    }
  }

  static void tree(Path root, Path dir) throws IOException {
    check(root, dir);
    if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return;
    try (var paths = Files.walk(dir)) {
      for (var path : paths.toList()) check(root, path);
    }
  }
}
