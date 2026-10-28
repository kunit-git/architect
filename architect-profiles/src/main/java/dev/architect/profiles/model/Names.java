package dev.architect.profiles.model;

import dev.architect.model.generic.Value;
import dev.architect.profiles.Stereotype;
import java.util.*;

/**
 * Names of items and diagrams for people: the {@code name} property when it is set, otherwise the
 * stereotype's label; qualified names join the owners' names with {@code ::}. Used wherever a
 * record is shown in text (reviews, conflicts, reports, trees).
 */
public final class Names {
  private Names() {}

  /** The item's name, its stereotype label when it has none, or a diagram's name, or the ID. */
  public static String name(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) {
      var d = s.diagrams().get(id);
      return d == null ? id.toString() : d.name();
    }
    if (item.get("name").orElse(null) instanceof Value.Text t && !t.value().isBlank())
      return t.value();
    return kind(s, id);
  }

  /** The stereotype label of an item, "Diagram" for a diagram, or empty for an unknown ID. */
  public static String kind(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) return s.diagrams().containsKey(id) ? "Diagram" : "";
    return s.environment()
        .stereotype(item.stereotype())
        .map(Stereotype::label)
        .orElse(item.stereotype().name());
  }

  /**
   * The item's name preceded by its owners' names, without the model root: {@code Sales::Order}. A
   * diagram is qualified by its owner. Cycles and missing owners end the chain.
   */
  public static String qualified(Snapshot s, UUID id) {
    var parts = new ArrayDeque<String>();
    var seen = new HashSet<UUID>();
    var d = s.diagrams().get(id);
    UUID current = id;
    if (d != null && s.item(id).isEmpty()) {
      parts.push(d.name());
      current = d.ownerId();
    }
    while (current != null && seen.add(current)) {
      var item = s.item(current).orElse(null);
      if (item == null || item.ownerId() == null) break;
      parts.push(name(s, current));
      current = item.ownerId();
    }
    if (parts.isEmpty()) parts.push(name(s, id));
    return String.join("::", parts);
  }

  /** {@code kind qualified}, for example {@code Class Sales::Order}. */
  public static String describe(Snapshot s, UUID id) {
    var kind = kind(s, id);
    return kind.isEmpty() ? id.toString() : kind + " " + qualified(s, id);
  }
}
