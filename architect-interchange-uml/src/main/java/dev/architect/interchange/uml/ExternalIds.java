package dev.architect.interchange.uml;

import dev.architect.model.Extensions;
import dev.architect.model.generic.Item;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;

/**
 * The {@code architect:interchange} extension of an imported item (ADR 0008 §6): its XMI ID ({@code
 * id}), the tool GUID ({@code uuid}, from {@code xmi:uuid}) when there was one, the XMI IDs of an
 * association's or communication path's two end properties ({@code ends}) and a profile's namespace
 * URI ({@code uri}). A re-import finds the element by source and XMI ID, and export writes these
 * values back. Native UUIDs are never derived from them.
 *
 * <p>The source key scopes file-local IDs; an external primitive's resource URI is stored as {@code
 * href}, never as an XML ID.
 *
 * <p>An element without the extension is exported under its native XMI ID, {@code _} followed by
 * its UUID, and an Architect export naming that ID matches the element itself, so exporting a model
 * and importing the file back changes nothing.
 */
public final class ExternalIds {
  public static final String KEY = "architect:interchange";

  private ExternalIds() {}

  /** The record of one element's external identity; null fields are absent. */
  public record Identity(
      String id, String uuid, List<String> ends, String uri, String source, String href) {
    public Identity {
      ends = ends == null ? List.of() : List.copyOf(ends);
    }

    JsonValue toJson() {
      var members = new LinkedHashMap<String, JsonValue>();
      if (!ends.isEmpty())
        members.put(
            "ends", new JsonArray(ends.stream().map(e -> (JsonValue) new JsonString(e)).toList()));
      if (source != null) members.put("source", new JsonString(source));
      if (href != null) members.put("href", new JsonString(href));
      if (id != null) members.put("id", new JsonString(id));
      if (uri != null) members.put("uri", new JsonString(uri));
      if (uuid != null) members.put("uuid", new JsonString(uuid));
      return new JsonObject(members);
    }
  }

  /** The element's stored external identity, if it has a well-formed one. */
  public static Optional<Identity> of(Item e) {
    return fromJson(e.extensions().values().get(KEY));
  }

  static Optional<Identity> fromJson(JsonValue value) {
    if (!(value instanceof JsonObject o)) return Optional.empty();
    var ends = new ArrayList<String>();
    if (o.members().get("ends") instanceof JsonArray a)
      for (var v : a.elements()) if (v instanceof JsonString s) ends.add(s.value());
    return Optional.of(
        new Identity(
            string(o, "id"),
            string(o, "uuid"),
            ends.size() == 2 ? ends : null,
            string(o, "uri"),
            string(o, "source"),
            string(o, "href")));
  }

  private static String string(JsonObject o, String key) {
    return o.members().get(key) instanceof JsonString s && !s.value().isEmpty() ? s.value() : null;
  }

  /** {@code extensions} with the identity set, or removed when {@code identity} is null. */
  public static Extensions with(Extensions extensions, Identity identity) {
    var values = new TreeMap<>(extensions.values());
    if (identity == null) values.remove(KEY);
    else values.put(KEY, identity.toJson());
    return Extensions.of(values);
  }

  /** The XMI ID of a native element without a stored one: {@code _} and its UUID. */
  public static String nativeId(UUID id) {
    return "_" + id;
  }

  /** The UUID of a native XMI ID ({@link #nativeId}), if {@code xmiId} is one. */
  public static Optional<UUID> parseNativeId(String xmiId) {
    if (xmiId == null || xmiId.length() != 37 || xmiId.charAt(0) != '_') return Optional.empty();
    try {
      var id = UUID.fromString(xmiId.substring(1));
      return id.toString().equals(xmiId.substring(1)) ? Optional.of(id) : Optional.empty();
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }
}
