package dev.architect.testkit;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Byte-level snapshots of a directory tree, excluding local state and Git metadata. */
public final class DirectoryContents {
  private DirectoryContents() {}

  /** Relative path ({@code /} separators) to bytes, sorted by path. */
  public static SortedMap<String, byte[]> read(Path root) throws IOException {
    var result = new TreeMap<String, byte[]>();
    try (var walk = Files.walk(root)) {
      for (var file : walk.filter(Files::isRegularFile).toList()) {
        var relative = root.relativize(file).toString().replace(File.separatorChar, '/');
        if (relative.startsWith(".architect-local/") || relative.startsWith(".git/")) continue;
        result.put(relative, Files.readAllBytes(file));
      }
    }
    return result;
  }

  /** Relative path to last-modified time, for "nothing was rewritten" assertions. */
  public static SortedMap<String, FileTime> modificationTimes(Path root) throws IOException {
    var result = new TreeMap<String, FileTime>();
    for (var path : read(root).keySet())
      result.put(path, Files.getLastModifiedTime(root.resolve(path)));
    return result;
  }

  /** Paths whose bytes differ, were added or were removed between two snapshots. */
  public static SortedSet<String> changedPaths(
      SortedMap<String, byte[]> before, SortedMap<String, byte[]> after) {
    var changed = new TreeSet<String>();
    for (var path : before.keySet())
      if (!after.containsKey(path) || !Arrays.equals(before.get(path), after.get(path)))
        changed.add(path);
    for (var path : after.keySet()) if (!before.containsKey(path)) changed.add(path);
    return changed;
  }

  public static void copy(Path source, Path target) throws IOException {
    try (var walk = Files.walk(source)) {
      for (var path : walk.toList()) {
        var destination = target.resolve(source.relativize(path).toString());
        if (Files.isDirectory(path)) Files.createDirectories(destination);
        else Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
      }
    }
  }
}
