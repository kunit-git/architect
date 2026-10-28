package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * The profile packages available offline: bundled ones, a model's own copies, or folders a user
 * names. A repository never downloads anything; resolution only picks what is listed here
 * (PLAN_PROFILE.md §12).
 */
public interface Repository {
  /** The packages of {@code id}, by ascending version. */
  List<ProfilePackage> versions(ProfileId id);

  /** Every package, by ID and version. */
  List<ProfilePackage> all();

  default Optional<ProfilePackage> find(ProfileId id, Version version) {
    return versions(id).stream().filter(p -> p.version().equals(version)).findFirst();
  }

  static Repository empty() {
    return of(List.of());
  }

  /** A repository of the given packages; the first of two with the same ID and version wins. */
  static Repository of(Collection<ProfilePackage> packages) {
    var byId = new TreeMap<ProfileId, TreeMap<Version, ProfilePackage>>();
    for (var p : packages)
      byId.computeIfAbsent(p.id(), k -> new TreeMap<>()).putIfAbsent(p.version(), p);
    return new Repository() {
      @Override
      public List<ProfilePackage> versions(ProfileId id) {
        var versions = byId.get(id);
        return versions == null ? List.of() : List.copyOf(versions.values());
      }

      @Override
      public List<ProfilePackage> all() {
        return byId.values().stream().flatMap(v -> v.values().stream()).toList();
      }
    };
  }

  /** A repository scanned from folders, with the problems of the packages that did not load. */
  record Scan(Repository repository, List<Diagnostic> problems) {
    public Scan {
      problems = problems.stream().sorted(Diagnostic.ORDER).toList();
    }
  }

  /**
   * Scans each root: a folder containing {@code profile.json} is one package; otherwise each of its
   * immediate subfolders containing one is. Two different packages with the same ID and version are
   * a {@code DUPLICATE_PACKAGE} error, since nothing could tell which one a lock means.
   */
  static Scan scan(List<Path> roots) {
    var problems = new ArrayList<Diagnostic>();
    var packages = new ArrayList<ProfilePackage>();
    var seen = new HashMap<String, ProfilePackage>();
    for (var root : roots) {
      var dirs = new ArrayList<Path>();
      if (Files.isRegularFile(root.resolve(ProfileManifest.FILE))) dirs.add(root);
      else if (Files.isDirectory(root)) {
        try (var children = Files.list(root)) {
          children
              .filter(
                  d ->
                      Files.isRegularFile(
                          d.resolve(ProfileManifest.FILE), LinkOption.NOFOLLOW_LINKS))
              .sorted()
              .forEach(dirs::add);
        } catch (IOException e) {
          problems.add(Diagnostic.error("UNREADABLE_PACKAGE", root.toString(), e.getMessage()));
        }
      } else problems.add(Diagnostic.error("MISSING_PACKAGE", root.toString(), "no such folder"));
      for (var dir : dirs) {
        var loaded = ProfilePackage.read(dir);
        problems.addAll(loaded.problems());
        var p = loaded.profilePackage();
        if (p == null) continue;
        var previous = seen.putIfAbsent(p.key(), p);
        if (previous == null) packages.add(p);
        else if (!previous.digest().equals(p.digest()))
          problems.add(
              Diagnostic.error(
                  "DUPLICATE_PACKAGE",
                  p.key(),
                  "two different packages with this ID and version: " + dir));
      }
    }
    return new Scan(of(packages), problems);
  }
}
