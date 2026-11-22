package dev.architect.profiles.model;

import dev.architect.model.Extensions;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;

/**
 * The foreign items a model references, kept as the extension {@value #KEY} of its root item:
 * {@code {"<item id>": {"model": "<model id>", "stereotype": "<id>", "name": "<name>"}}}. It tells
 * a reference to another model's item from a dangling one, so the model validates on its own
 * (unresolved foreign references are warnings), and keeps the target's stereotype and name for
 * showing it when the other model is not available. It is ordinary model content: saved, undone,
 * diffed and merged with the root item.
 */
public final class ForeignRefs {
  public static final String KEY = "architect:references";

  /** What the model knows about one foreign target. */
  public record Entry(UUID model, StereotypeId stereotype, String name) {}

  private ForeignRefs() {}

  /** The table of a snapshot's root item; empty when there is none or it is malformed. */
  public static SortedMap<UUID, Entry> of(Snapshot snapshot) {
    return snapshot
        .item(snapshot.modelId())
        .map(ForeignRefs::of)
        .orElse(Collections.emptySortedMap());
  }

  public static SortedMap<UUID, Entry> of(Item root) {
    return parse(root.extensions().values().get(KEY));
  }

  /**
   * The table stored as the extension's JSON value (for example read straight from the root
   * record); empty when it is absent or not an object, without its malformed entries.
   */
  public static SortedMap<UUID, Entry> parse(JsonValue value) {
    var out = new TreeMap<UUID, Entry>();
    if (!(value instanceof JsonObject table)) return out;
    for (var e : table.members().entrySet()) {
      try {
        var o = (JsonObject) e.getValue();
        out.put(
            UUID.fromString(e.getKey()),
            new Entry(
                UUID.fromString(((JsonString) o.members().get("model")).value()),
                StereotypeId.parse(((JsonString) o.members().get("stereotype")).value()),
                o.members().get("name") instanceof JsonString n ? n.value() : ""));
      } catch (RuntimeException ignored) {
        // A malformed entry is not a known foreign target.
      }
    }
    return out;
  }

  /** {@code root} with the table replaced by {@code table} (removed when empty). */
  public static Item with(Item root, SortedMap<UUID, Entry> table) {
    var values = new TreeMap<>(root.extensions().values());
    if (table.isEmpty()) values.remove(KEY);
    else {
      var members = new LinkedHashMap<String, JsonValue>();
      table.forEach(
          (id, e) -> {
            var o = new LinkedHashMap<String, JsonValue>();
            o.put("model", new JsonString(e.model().toString()));
            o.put("name", new JsonString(e.name()));
            o.put("stereotype", new JsonString(e.stereotype().toString()));
            members.put(id.toString(), new JsonObject(o));
          });
      values.put(KEY, new JsonObject(members));
    }
    return root.withExtensions(Extensions.of(values));
  }

  /** The models a snapshot references, from its table. */
  public static SortedSet<UUID> models(Snapshot snapshot) {
    var out = new TreeSet<UUID>();
    for (var e : of(snapshot).values()) out.add(e.model());
    return out;
  }
}
