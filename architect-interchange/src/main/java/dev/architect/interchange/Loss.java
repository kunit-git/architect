package dev.architect.interchange;

import dev.architect.model.json.JsonValue;
import java.util.*;

/**
 * One entry of an interchange report (ADR 0008 §6): something in the source that the target cannot
 * hold exactly, and what was done instead. Import reports list XMI content that was not imported or
 * was imported differently; export reports list model content the XMI does not carry.
 *
 * @param code stable code, for example {@code UNSUPPORTED_METACLASS}
 * @param externalId the XMI ID concerned, or null when the source element has none
 * @param metaclass the UML metaclass (import) or native kind (export) concerned, or null
 * @param message what was lost or changed, for a person
 */
public record Loss(String code, String externalId, String metaclass, String message) {
  public static final Comparator<Loss> ORDER =
      Comparator.comparing(Loss::code)
          .thenComparing(l -> Objects.toString(l.externalId(), ""))
          .thenComparing(l -> Objects.toString(l.metaclass(), ""))
          .thenComparing(Loss::message);

  public Loss {
    Objects.requireNonNull(code);
    Objects.requireNonNull(message);
  }

  /**
   * Entries as a JSON array of objects with {@code code}, {@code externalId}, … ({@code null}s
   * kept).
   */
  public static JsonValue toJson(List<Loss> entries) {
    var out = new ArrayList<JsonValue>();
    for (var l : entries) {
      var m = new LinkedHashMap<String, JsonValue>();
      m.put("code", new JsonValue.JsonString(l.code()));
      m.put(
          "externalId",
          l.externalId() == null
              ? JsonValue.JsonNull.INSTANCE
              : new JsonValue.JsonString(l.externalId()));
      m.put(
          "metaclass",
          l.metaclass() == null
              ? JsonValue.JsonNull.INSTANCE
              : new JsonValue.JsonString(l.metaclass()));
      m.put("message", new JsonValue.JsonString(l.message()));
      out.add(new JsonValue.JsonObject(m));
    }
    return new JsonValue.JsonArray(out);
  }

  @Override
  public String toString() {
    return code
        + (externalId == null ? "" : " " + externalId)
        + (metaclass == null ? "" : " (" + metaclass + ")")
        + ": "
        + message;
  }
}
