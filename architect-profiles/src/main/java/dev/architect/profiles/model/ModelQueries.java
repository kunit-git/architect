package dev.architect.profiles.model;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.Values;
import java.util.*;

/**
 * The whole-model queries of the rule language ({@code items} and {@code referrers}), answered from
 * maps built once per validation run instead of a scan per evaluated item (FIX_ARCH.md B1, P1).
 * Both maps are built lazily, on the first query, by one pass over {@code lookup.items()}: the
 * authored items only, so resident-library and foreign items are never in an extent or among
 * referrers. Results keep the order of {@code lookup.items()}, as the scans they replace did.
 *
 * <p>An instance describes one immutable lookup; build a new one for another state. It is not
 * thread-safe beyond the synchronized initialization.
 */
public final class ModelQueries {
  private final ProfileEnvironment env;
  private final ItemLookup lookup;

  private Map<StereotypeId, List<Item>> byStereotype;
  private Map<UUID, Integer> position;
  private final Map<StereotypeId, List<Item>> extents = new HashMap<>();
  private Map<Incoming, List<Item>> incoming;

  /** A reference to {@code target} whose value path's last key segment is {@code key}. */
  private record Incoming(UUID target, String key) {}

  private ModelQueries(ProfileEnvironment env, ItemLookup lookup) {
    this.env = env;
    this.lookup = lookup;
  }

  /** Queries over {@code lookup}, answered from maps built on first use. */
  public static ModelQueries scan(ProfileEnvironment env, ItemLookup lookup) {
    return new ModelQueries(env, lookup);
  }

  private void index() {
    if (byStereotype != null) return;
    byStereotype = new HashMap<>();
    position = new HashMap<>();
    int n = 0;
    for (var item : lookup.items()) {
      byStereotype.computeIfAbsent(item.stereotype(), k -> new ArrayList<>()).add(item);
      position.put(item.id(), n++);
    }
  }

  /** The authored items of {@code stereotype} or a specialization of it, in lookup order. */
  public synchronized List<Item> extent(StereotypeId stereotype) {
    var cached = extents.get(stereotype);
    if (cached != null) return cached;
    index();
    var parts = new ArrayList<List<Item>>();
    for (var e : byStereotype.entrySet())
      if (env.isA(e.getKey(), stereotype)) parts.add(e.getValue());
    List<Item> result;
    if (parts.isEmpty()) result = List.of();
    else if (parts.size() == 1) result = List.copyOf(parts.getFirst());
    else {
      var all = new ArrayList<Item>();
      for (var p : parts) all.addAll(p);
      all.sort(Comparator.comparingInt(i -> position.get(i.id())));
      result = List.copyOf(all);
    }
    extents.put(stereotype, result);
    return result;
  }

  /**
   * The authored items holding a reference to {@code target} whose value path ends in the key
   * {@code key} (at any depth of structured values, list indexes ignored), each once, in lookup
   * order.
   */
  public synchronized List<Item> referrers(UUID target, String key) {
    if (incoming == null) {
      incoming = new HashMap<>();
      for (var item : lookup.items())
        for (var reference : Values.references(env, item)) {
          String last = null;
          var segments = reference.path().segments();
          for (int i = segments.size() - 1; i >= 0 && last == null; i--)
            if (segments.get(i) instanceof String s) last = s;
          if (last == null) continue;
          var list =
              incoming.computeIfAbsent(
                  new Incoming(reference.target(), last), k -> new ArrayList<>());
          if (list.isEmpty() || list.getLast() != item) list.add(item);
        }
    }
    return incoming.getOrDefault(new Incoming(target, key), List.of());
  }

  /** {@link #referrers(UUID, String)} of several targets: each referrer once, in lookup order. */
  public synchronized List<Item> referrers(Collection<UUID> targets, String key) {
    if (targets.size() == 1) return referrers(targets.iterator().next(), key);
    var seen = new LinkedHashMap<UUID, Item>();
    for (var t : targets) for (var item : referrers(t, key)) seen.putIfAbsent(item.id(), item);
    if (seen.size() < 2) return List.copyOf(seen.values());
    index();
    var out = new ArrayList<>(seen.values());
    out.sort(Comparator.comparingInt(i -> position.get(i.id())));
    return out;
  }
}
