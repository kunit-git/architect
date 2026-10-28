package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import java.util.*;

/**
 * Resolves a root profile's dependency closure against an offline {@link Repository}
 * (PLAN_PROFILE.md §6.2, ADR 0013 §2). Dependencies name exact versions; one version per profile
 * namespace is allowed, and conflicting requirements are an error rather than a reason to pick the
 * newest. Resolving from a lock checks that the same packages, by digest, are still available.
 */
public final class Resolver {
  /**
   * The resolved packages, dependencies before the packages depending on them and the root last,
   * and the lock describing them; empty with problems when resolution failed.
   */
  public record Resolution(
      List<ProfilePackage> packages, ProfileLock lock, List<Diagnostic> problems) {
    public Resolution {
      packages = List.copyOf(packages);
      problems = problems.stream().sorted(Diagnostic.ORDER).toList();
    }

    public boolean ok() {
      return lock != null && problems.stream().noneMatch(Diagnostic::isError);
    }

    public ProfilePackage root() {
      return packages.getLast();
    }
  }

  private Resolver() {}

  /** Resolves {@code root}, which need not be in the repository (a draft being validated). */
  public static Resolution resolve(ProfilePackage root, Repository repository) {
    var problems = new ArrayList<Diagnostic>();
    var chosen = new TreeMap<ProfileId, ProfilePackage>();
    var requiredBy = new HashMap<ProfileId, String>();
    chosen.put(root.id(), root);
    requiredBy.put(root.id(), "the root profile");
    var queue = new ArrayDeque<ProfilePackage>(List.of(root));
    while (!queue.isEmpty()) {
      var p = queue.poll();
      var deps = p.manifest().dependencies();
      for (int i = 0; i < deps.size(); i++) {
        var d = deps.get(i);
        var where = p.key() + "/" + ProfileManifest.FILE + "#/dependencies/" + i;
        var existing = chosen.get(d.id());
        if (existing != null) {
          if (!existing.version().equals(d.version()))
            problems.add(
                Diagnostic.error(
                    "DEPENDENCY_CONFLICT",
                    where,
                    p.key()
                        + " requires "
                        + d.id()
                        + "@"
                        + d.version()
                        + " but "
                        + requiredBy.get(d.id())
                        + " requires "
                        + existing.key()));
          continue;
        }
        var found = repository.find(d.id(), d.version());
        if (found.isEmpty()) {
          var available =
              repository.versions(d.id()).stream().map(v -> v.version().toString()).toList();
          problems.add(
              Diagnostic.error(
                  "MISSING_DEPENDENCY",
                  where,
                  d.id()
                      + "@"
                      + d.version()
                      + " is not available"
                      + (available.isEmpty()
                          ? ""
                          : " (available: " + String.join(", ", available) + ")")));
          continue;
        }
        chosen.put(d.id(), found.get());
        requiredBy.put(d.id(), p.key());
        queue.add(found.get());
      }
    }
    var ordered = order(root, chosen, problems);
    if (problems.stream().anyMatch(Diagnostic::isError))
      return new Resolution(List.of(), null, problems);
    return new Resolution(ordered, lockOf(root.id(), ordered), problems);
  }

  /**
   * Resolves the packages a lock names from the repository, checking each digest and that the lock
   * agrees with the packages' manifests. Nothing newer is substituted (ADR 0015 §6).
   */
  public static Resolution verify(ProfileLock lock, Repository repository) {
    var problems = new ArrayList<Diagnostic>();
    var chosen = new TreeMap<ProfileId, ProfilePackage>();
    for (var locked : lock.packages()) {
      var key = locked.id() + "@" + locked.version();
      var found = repository.find(locked.id(), locked.version());
      if (found.isEmpty()) {
        problems.add(
            Diagnostic.error("MISSING_PACKAGE", key, "the locked package is not available"));
        continue;
      }
      if (!found.get().digest().equals(locked.digest())) {
        problems.add(
            Diagnostic.error(
                "DIGEST_MISMATCH",
                key,
                "the available package has digest "
                    + found.get().digest()
                    + ", the lock "
                    + locked.digest()));
        continue;
      }
      var declared =
          found.get().manifest().dependencies().stream()
              .sorted(Comparator.comparing(ProfileManifest.Dependency::id))
              .toList();
      if (!declared.equals(locked.dependencies()))
        problems.add(
            Diagnostic.error(
                "LOCK_INCONSISTENT", key, "the lock's dependencies differ from the manifest"));
      chosen.put(locked.id(), found.get());
    }
    for (var locked : lock.packages())
      for (var d : locked.dependencies()) {
        var target = lock.packages().stream().filter(p -> p.id().equals(d.id())).findFirst();
        if (target.isEmpty() || !target.get().version().equals(d.version()))
          problems.add(
              Diagnostic.error(
                  "LOCK_INCONSISTENT",
                  locked.id() + "@" + locked.version(),
                  "dependency " + d.id() + "@" + d.version() + " is not the locked version"));
      }
    if (problems.stream().anyMatch(Diagnostic::isError))
      return new Resolution(List.of(), null, problems);
    var root = chosen.get(lock.root());
    var ordered = order(root, chosen, problems);
    if (ordered.size() != chosen.size())
      problems.add(
          Diagnostic.error(
              "LOCK_INCONSISTENT",
              lock.root().value(),
              "the lock names packages the root does not need"));
    var expected = lockOf(lock.root(), ordered);
    if (!expected.capabilities().equals(lock.capabilities()))
      problems.add(
          Diagnostic.error(
              "LOCK_INCONSISTENT",
              lock.root().value(),
              "the lock's capabilities differ from the manifests"));
    if (problems.stream().anyMatch(Diagnostic::isError))
      return new Resolution(List.of(), null, problems);
    return new Resolution(ordered, lock, problems);
  }

  /** Dependencies first (by ID among siblings), root last; a cycle is a problem. */
  private static List<ProfilePackage> order(
      ProfilePackage root, Map<ProfileId, ProfilePackage> chosen, List<Diagnostic> problems) {
    var ordered = new ArrayList<ProfilePackage>();
    var done = new HashSet<ProfileId>();
    var stack = new LinkedHashSet<ProfileId>();
    visit(root, chosen, done, stack, ordered, problems);
    return ordered;
  }

  private static void visit(
      ProfilePackage p,
      Map<ProfileId, ProfilePackage> chosen,
      Set<ProfileId> done,
      LinkedHashSet<ProfileId> stack,
      List<ProfilePackage> ordered,
      List<Diagnostic> problems) {
    if (done.contains(p.id())) return;
    if (!stack.add(p.id())) {
      var cycle = new ArrayList<String>();
      var in = false;
      for (var id : stack) if (in || (in = id.equals(p.id()))) cycle.add(id.value());
      cycle.add(p.id().value());
      problems.add(
          Diagnostic.error(
              "DEPENDENCY_CYCLE",
              p.key() + "/" + ProfileManifest.FILE + "#/dependencies",
              String.join(" -> ", cycle)));
      return;
    }
    p.manifest().dependencies().stream()
        .map(ProfileManifest.Dependency::id)
        .sorted()
        .map(chosen::get)
        .filter(Objects::nonNull)
        .forEach(d -> visit(d, chosen, done, stack, ordered, problems));
    stack.remove(p.id());
    if (done.add(p.id())) ordered.add(p);
  }

  private static ProfileLock lockOf(ProfileId root, List<ProfilePackage> packages) {
    var locked = new ArrayList<ProfileLock.Locked>();
    var capabilities = new ArrayList<ProfileManifest.CapabilityRef>();
    for (var p : packages) {
      locked.add(
          new ProfileLock.Locked(p.id(), p.version(), p.digest(), p.manifest().dependencies()));
      capabilities.addAll(p.manifest().capabilities());
    }
    return new ProfileLock(root, locked, capabilities);
  }
}
