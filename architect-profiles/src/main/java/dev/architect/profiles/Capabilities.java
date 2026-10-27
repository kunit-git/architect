package dev.architect.profiles;

import java.util.*;

/**
 * The capabilities installed in this Architect: reviewed Java services that profiles reference by
 * stable ID and contract version (ADR 0014 §1). Profiles cannot add capabilities; a profile that
 * requires one that is not installed, or not in that version, does not compile.
 */
public record Capabilities(SortedMap<String, SortedSet<Integer>> installed) {
  public Capabilities {
    var copy = new TreeMap<String, SortedSet<Integer>>();
    installed.forEach((k, v) -> copy.put(k, Collections.unmodifiableSortedSet(new TreeSet<>(v))));
    installed = Collections.unmodifiableSortedMap(copy);
  }

  public static Capabilities none() {
    return new Capabilities(new TreeMap<>());
  }

  public static Capabilities of(ProfileManifest.CapabilityRef... refs) {
    var map = new TreeMap<String, SortedSet<Integer>>();
    for (var r : refs) map.computeIfAbsent(r.id(), k -> new TreeSet<>()).add(r.version());
    return new Capabilities(map);
  }

  public boolean knows(String id) {
    return installed.containsKey(id);
  }

  public boolean supports(ProfileManifest.CapabilityRef ref) {
    return installed.getOrDefault(ref.id(), Collections.emptySortedSet()).contains(ref.version());
  }
}
