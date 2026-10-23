package dev.architect.storage;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.math.BigDecimal;
import java.util.*;

/** Strict reader over one JSON object: every field must be read exactly once. */
final class Fields {
  private final Map<String, JsonValue> members;
  private final Set<String> consumed = new HashSet<>();
  private final String context;

  Fields(JsonValue value, String context) throws FormatException {
    if (!(value instanceof JsonObject object))
      throw new FormatException("INVALID_VALUE", context + " must be a JSON object");
    this.members = object.members();
    this.context = context;
  }

  boolean has(String key) {
    return members.containsKey(key);
  }

  JsonValue raw(String key) throws FormatException {
    if (!members.containsKey(key))
      throw new FormatException("MISSING_FIELD", context + " is missing \"" + key + "\"");
    consumed.add(key);
    return members.get(key);
  }

  String string(String key) throws FormatException {
    if (raw(key) instanceof JsonString s) return s.value();
    throw invalid(key, "a string");
  }

  String stringOrNull(String key) throws FormatException {
    var value = raw(key);
    if (value == JsonNull.INSTANCE) return null;
    if (value instanceof JsonString s) return s.value();
    throw invalid(key, "a string or null");
  }

  /** A name: non-blank, without ISO control characters. */
  String name(String key) throws FormatException {
    var name = string(key);
    if (name.isBlank()) throw invalid(key, "a non-blank name");
    checkNoControl(key, name, false);
    return name;
  }

  /** A relationship name: empty means unnamed, otherwise the name rules apply. */
  String optionalName(String key) throws FormatException {
    var name = string(key);
    if (!name.isEmpty() && name.isBlank()) throw invalid(key, "empty or a non-blank name");
    checkNoControl(key, name, false);
    return name;
  }

  /** Free text: any characters except CR and NUL. */
  String text(String key) throws FormatException {
    return checkText(key, string(key));
  }

  String textOrNull(String key) throws FormatException {
    var value = stringOrNull(key);
    return value == null ? null : checkText(key, value);
  }

  private String checkText(String key, String value) throws FormatException {
    if (value.indexOf('\r') >= 0 || value.indexOf('\0') >= 0)
      throw invalid(key, "text without CR or NUL characters (use LF line endings)");
    return value;
  }

  private void checkNoControl(String key, String value, boolean allowLf) throws FormatException {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if ((c < 0x20 && !(allowLf && c == '\n')) || c == 0x7f)
        throw invalid(key, "text without control characters");
    }
  }

  boolean bool(String key) throws FormatException {
    if (raw(key) instanceof JsonBoolean b) return b.value();
    throw invalid(key, "true or false");
  }

  int integer(String key) throws FormatException {
    if (raw(key) instanceof JsonNumber n && n.lexeme().matches("-?(0|[1-9][0-9]{0,8})"))
      return Integer.parseInt(n.lexeme());
    throw invalid(key, "an integer");
  }

  UUID uuid(String key) throws FormatException {
    return parseUuid(key, string(key));
  }

  UUID uuidOrNull(String key) throws FormatException {
    var value = stringOrNull(key);
    return value == null ? null : parseUuid(key, value);
  }

  private UUID parseUuid(String key, String value) throws FormatException {
    if (!RecordCodec.isCanonicalUuid(value)) throw invalid(key, "a lowercase canonical UUID");
    return UUID.fromString(value);
  }

  BigDecimal decimal(String key) throws FormatException {
    if (raw(key) instanceof JsonNumber n) {
      try {
        return Geometry.canonical(new BigDecimal(n.lexeme()));
      } catch (IllegalArgumentException e) {
        throw invalid(key, "a decimal with at most two fractional digits and |value| <= 1000000");
      }
    }
    throw invalid(key, "a number");
  }

  Visibility visibility(String key) throws FormatException {
    return enumValue(key, Visibility::fromJson);
  }

  Multiplicity multiplicity(String key) throws FormatException {
    return enumValue(key, Multiplicity::parse);
  }

  OrderKey order(String key) throws FormatException {
    return enumValue(key, OrderKey::new);
  }

  <T> T enumValue(String key, java.util.function.Function<String, T> parser)
      throws FormatException {
    var value = string(key);
    try {
      return parser.apply(value);
    } catch (IllegalArgumentException e) {
      throw new FormatException(
          "INVALID_VALUE", context + " field \"" + key + "\": " + e.getMessage());
    }
  }

  JsonArray array(String key) throws FormatException {
    if (raw(key) instanceof JsonArray a) return a;
    throw invalid(key, "an array");
  }

  /** A stereotype's metaclasses: an array of distinct stereotypable kind names. */
  Set<ElementKind> metaclasses(String key) throws FormatException {
    var kinds = EnumSet.noneOf(ElementKind.class);
    for (var value : array(key).elements()) {
      if (!(value instanceof JsonString s)) throw invalid(key, "an array of element kind names");
      ElementKind kind;
      try {
        kind = ElementKind.fromJson(s.value());
      } catch (IllegalArgumentException e) {
        throw invalid(key, "an array of element kind names, not \"" + s.value() + "\"");
      }
      if (!UmlRules.STEREOTYPABLE.contains(kind))
        throw invalid(key, "an array of kinds a stereotype can extend, not " + kind.jsonName());
      if (!kinds.add(kind)) throw invalid(key, "an array without duplicates");
    }
    return kinds;
  }

  /** Tagged values: an object from tag definition IDs to text. */
  Map<UUID, String> tagValues(String key) throws FormatException {
    var fields = new Fields(raw(key), context + " " + key);
    var values = new HashMap<UUID, String>();
    for (var tag : fields.members.keySet())
      values.put(fields.parseUuid(tag, tag), fields.text(tag));
    return values;
  }

  Extensions extensions() throws FormatException {
    var fields = new Fields(raw("extensions"), context + " extensions");
    var values = new TreeMap<String, JsonValue>();
    for (var key : fields.members.keySet()) values.put(key, fields.raw(key));
    try {
      return Extensions.of(values);
    } catch (IllegalArgumentException e) {
      throw new FormatException("INVALID_VALUE", context + ": " + e.getMessage());
    }
  }

  Style style() throws FormatException {
    var fields = new Fields(raw("style"), context + " style");
    String fill = fields.has("fillColor") ? fields.color("fillColor") : null;
    String line = fields.has("lineColor") ? fields.color("lineColor") : null;
    String text = fields.has("textColor") ? fields.color("textColor") : null;
    fields.end();
    return new Style(fill, line, text);
  }

  private String color(String key) throws FormatException {
    var value = string(key);
    if (!value.matches("#[0-9a-f]{6}")) throw invalid(key, "a lowercase #rrggbb color");
    return value;
  }

  /** Fails if the object has fields that were not read. */
  void end() throws FormatException {
    for (var key : members.keySet())
      if (!consumed.contains(key))
        throw new FormatException(
            "UNKNOWN_FIELD", context + " has unexpected field \"" + key + "\"");
  }

  private FormatException invalid(String key, String expected) {
    return new FormatException(
        "INVALID_VALUE", context + " field \"" + key + "\" must be " + expected);
  }
}
