package dev.architect.interchange.uml;

import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;
import java.util.function.Function;

/**
 * Architect's diagram and view records as an XMI file carries them: the model format's canonical
 * JSON without the model's own UUIDs, so the file does not depend on the model it came from and an
 * imported model writes the same file. A record's own ID, its item and a member end's ID are left
 * out (the element holding the record gives them); its diagram owner, parent view and line end
 * views are XMI IDs; the external identity Architect keeps for re-imports is left out.
 */
final class PortableViews {
  private PortableViews() {}

  /** {@code record} with UUIDs replaced by XMI IDs ({@code xmiId}) and model-only keys removed. */
  static JsonValue portable(JsonValue record, Function<UUID, String> xmiId) {
    if (!(record instanceof JsonObject o)) return record;
    var out = new LinkedHashMap<String, JsonValue>();
    for (var e : o.members().entrySet()) {
      switch (e.getKey()) {
        case "id", "itemId" -> {}
        case "ownerId" -> out.put("owner", reference(e.getValue(), xmiId));
        case "parentId" -> out.put("parent", reference(e.getValue(), xmiId));
        case "ends" -> {
          var ends = new ArrayList<JsonValue>();
          if (e.getValue() instanceof JsonArray a)
            for (var end : a.elements()) {
              if (!(end instanceof JsonObject eo)) continue;
              var copy = new LinkedHashMap<String, JsonValue>();
              for (var f : eo.members().entrySet())
                switch (f.getKey()) {
                  case "viewId" -> copy.put("view", reference(f.getValue(), xmiId));
                  case "memberId" -> {}
                  default -> copy.put(f.getKey(), f.getValue());
                }
              ends.add(new JsonObject(copy));
            }
          out.put("ends", new JsonArray(ends));
        }
        case "extensions" -> {
          if (e.getValue() instanceof JsonObject x) {
            var kept = new LinkedHashMap<>(x.members());
            kept.remove(ExternalIds.KEY);
            if (!kept.isEmpty()) out.put("extensions", new JsonObject(kept));
          }
        }
        default -> out.put(e.getKey(), e.getValue());
      }
    }
    return new JsonObject(out);
  }

  /**
   * The record a {@link #portable} one stands for in the importing model: {@code id} and {@code
   * item} given, XMI IDs mapped by {@code view} (null when an element was not imported, which
   * leaves the key out). Member ends are matched by the importer.
   */
  static JsonValue restore(
      JsonValue portable, UUID id, UUID item, Function<String, UUID> view, UUID owner) {
    if (!(portable instanceof JsonObject o)) return portable;
    var out = new LinkedHashMap<String, JsonValue>();
    out.put("id", new JsonString(id.toString()));
    if (item != null) out.put("itemId", new JsonString(item.toString()));
    if (owner != null) out.put("ownerId", new JsonString(owner.toString()));
    for (var e : o.members().entrySet()) {
      switch (e.getKey()) {
        case "owner" -> {}
        case "parent" -> {
          var p = e.getValue() instanceof JsonString s ? view.apply(s.value()) : null;
          if (p != null) out.put("parentId", new JsonString(p.toString()));
        }
        case "ends" -> {
          var ends = new ArrayList<JsonValue>();
          if (e.getValue() instanceof JsonArray a)
            for (var end : a.elements()) {
              if (!(end instanceof JsonObject eo)) continue;
              var copy = new LinkedHashMap<String, JsonValue>();
              for (var f : eo.members().entrySet())
                if (f.getKey().equals("view")) {
                  var v = f.getValue() instanceof JsonString s ? view.apply(s.value()) : null;
                  copy.put("viewId", new JsonString((v == null ? new UUID(0, 0) : v).toString()));
                } else copy.put(f.getKey(), f.getValue());
              ends.add(new JsonObject(copy));
            }
          out.put("ends", new JsonArray(ends));
        }
        default -> out.put(e.getKey(), e.getValue());
      }
    }
    return new JsonObject(out);
  }

  /** The XMI ID a portable record names under {@code key}, or null. */
  static String reference(JsonValue portable, String key) {
    return portable instanceof JsonObject o && o.members().get(key) instanceof JsonString s
        ? s.value()
        : null;
  }

  private static JsonValue reference(JsonValue uuid, Function<UUID, String> xmiId) {
    if (!(uuid instanceof JsonString s)) return uuid;
    try {
      var mapped = xmiId.apply(UUID.fromString(s.value()));
      return mapped == null ? JsonNull.INSTANCE : new JsonString(mapped);
    } catch (IllegalArgumentException e) {
      return uuid;
    }
  }
}
