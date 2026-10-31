package dev.architect.storage;

import dev.architect.model.json.StrictJson;
import dev.architect.profiles.PackageArchive;
import dev.architect.profiles.ProfilePackage;
import dev.architect.profiles.model.*;
import java.util.*;
import java.util.function.Function;

/**
 * The file changes between two format-2 snapshots: changed records are encoded, removed ones
 * deleted, unchanged ones never re-encoded. The lock and package copies are written only when the
 * binding changes, so an ordinary edit never touches them (ADR 0013 §6); a binding change writes
 * the new packages, the lock and the manifest with the affected records in one save, and deletes
 * the package copies no longer locked. A bundled package is copied as its canonical archive, any
 * other package file by file.
 */
public final class GenericRecords {
  private GenericRecords() {}

  /** Model-relative path to new canonical bytes, or to null for a deletion, sorted by path. */
  public static SortedMap<String, byte[]> between(Snapshot base, Snapshot next) {
    var changes = new TreeMap<String, byte[]>();
    if (base == null || !base.manifest().equals(next.manifest()))
      changes.put(ModelLayout.MANIFEST, StrictJson.write(GenericCodec.encode(next.manifest())));
    if (base == null || !base.binding().equals(next.binding())) profile(base, next, changes);
    var env = next.environment();
    diff(
        base == null ? Map.of() : base.itemMap(),
        next.itemMap(),
        i -> ModelLayout.element(i.id()),
        i -> GenericCodec.encode(env, i),
        changes);
    diff(
        base == null ? Map.of() : base.diagrams(),
        next.diagrams(),
        d -> ModelLayout.diagram(d.id()),
        GenericCodec::encode,
        changes);
    diff(
        base == null ? Map.of() : base.nodes(),
        next.nodes(),
        n -> ModelLayout.node(n.diagramId(), n.id()),
        GenericCodec::encode,
        changes);
    diff(
        base == null ? Map.of() : base.edges(),
        next.edges(),
        e -> ModelLayout.edge(e.diagramId(), e.id()),
        GenericCodec::encode,
        changes);
    return changes;
  }

  /** Canonical bytes of every file of a snapshot, profile copies included, by path. */
  public static SortedMap<String, byte[]> all(Snapshot snapshot) {
    return between(null, snapshot);
  }

  private static void profile(Snapshot base, Snapshot next, Map<String, byte[]> changes) {
    var env = next.environment();
    var lock = env.lock().bytes();
    if (base == null || !Arrays.equals(base.environment().lock().bytes(), lock))
      changes.put(GenericLayout.LOCK, lock);
    var before = new TreeMap<String, ProfilePackage>();
    if (base != null) for (var p : base.environment().packages()) before.put(p.digest(), p);
    var after = new TreeMap<String, ProfilePackage>();
    for (var p : env.packages()) after.put(p.digest(), p);
    for (var p : after.values())
      if (!before.containsKey(p.digest())) {
        if (p.bundled())
          changes.put(GenericLayout.packageArchive(p.digest()), PackageArchive.write(p));
        else
          for (var path : p.paths())
            changes.put(GenericLayout.packageFile(p.digest(), path), p.bytes(path).orElseThrow());
      }
    // Either form of a package no longer locked is deleted: a bundled package may still be a
    // directory in a model written before bundled packages were archived.
    for (var p : before.values())
      if (!after.containsKey(p.digest())) {
        changes.put(GenericLayout.packageArchive(p.digest()), null);
        for (var path : p.paths()) changes.put(GenericLayout.packageFile(p.digest(), path), null);
      }
  }

  private static <T> void diff(
      Map<UUID, T> before,
      Map<UUID, T> after,
      Function<T, String> path,
      Function<T, dev.architect.model.json.JsonValue> encode,
      Map<String, byte[]> changes) {
    for (var entry : after.entrySet()) {
      var old = before.get(entry.getKey());
      if (entry.getValue().equals(old)) continue;
      if (old != null && !path.apply(old).equals(path.apply(entry.getValue())))
        changes.put(path.apply(old), null);
      changes.put(path.apply(entry.getValue()), StrictJson.write(encode.apply(entry.getValue())));
    }
    for (var entry : before.entrySet())
      if (!after.containsKey(entry.getKey()))
        changes.putIfAbsent(path.apply(entry.getValue()), null);
  }
}
