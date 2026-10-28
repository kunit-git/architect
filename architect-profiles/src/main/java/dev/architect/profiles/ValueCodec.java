package dev.architect.profiles;

import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.regex.Pattern;

/**
 * JSON encoding of typed values and items (ADR 0013 §3). Values are decoded against the compiled
 * descriptors, so a reference and a text containing a UUID share a JSON shape but not a type, and a
 * wrong shape or an unknown key is an error at its path rather than something guessed.
 */
public final class ValueCodec {
  private static final Pattern UUID_TEXT =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private static final Pattern INTEGER = Pattern.compile("-?(0|[1-9][0-9]*)");
  private static final Pattern DECIMAL = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?");

  private static final Set<String> ITEM_FIELDS =
      Set.of("id", "ownerId", "order", "stereotype", "ownerRole", "properties", "extensions");

  /** The key of a structured member's ID. */
  public static final String MEMBER_ID = "$id";

  private ValueCodec() {}

  /**
   * Canonical JSON of an item (ADR 0013 §3): {@code id}, {@code ownerId}, {@code order}, {@code
   * stereotype}, {@code ownerRole}, then properties by key (code point order) and, when present,
   * extensions. Absent optional fields are absent keys.
   */
  public static JsonObject encode(ProfileEnvironment env, Item item) {
    var properties = new TreeMap<String, JsonValue>(JsonValue.CODE_POINT_ORDER);
    for (var p : env.properties(item.stereotype()))
      item.get(p.key()).ifPresent(v -> properties.put(p.key(), encode(p, v)));
    var out = new LinkedHashMap<String, JsonValue>();
    out.put("id", new JsonString(item.id().toString()));
    if (item.ownerId() != null) out.put("ownerId", new JsonString(item.ownerId().toString()));
    if (item.order() != null) out.put("order", new JsonString(item.order().value()));
    out.put("stereotype", new JsonString(item.stereotype().toString()));
    if (item.ownerRole() != null) out.put("ownerRole", new JsonString(item.ownerRole()));
    out.put("properties", new JsonObject(properties));
    if (!item.extensions().isEmpty())
      out.put("extensions", new JsonObject(item.extensions().values()));
    return new JsonObject(out);
  }

  public static JsonValue encode(PropertyDescriptor p, Value value) {
    if (p.many() && value instanceof Many m)
      return new JsonArray(m.values().stream().map(v -> encodeOne(p.type(), v)).toList());
    return encodeOne(p.type(), value);
  }

  private static JsonValue encodeOne(ValueType type, Value value) {
    return switch (value) {
      case Text t -> new JsonString(t.value());
      case Bool b -> new JsonBoolean(b.value());
      case Int i -> new JsonNumber(i.value().toString());
      case Decimal d -> new JsonNumber(d.value().toPlainString());
      case Literal l -> new JsonString(l.name());
      case Ref r -> new JsonString(r.target().toString());
      case Many m -> throw new IllegalArgumentException("Nested lists are not supported");
      case Struct s -> {
        var structure = (ValueType.Structure) type;
        var fields = new TreeMap<String, JsonValue>(JsonValue.CODE_POINT_ORDER);
        if (s.memberId() != null) fields.put(MEMBER_ID, new JsonString(s.memberId().toString()));
        for (var f : structure.fields())
          if (s.fields().containsKey(f.key()))
            fields.put(f.key(), encode(f, s.fields().get(f.key())));
        yield new JsonObject(fields);
      }
    };
  }

  /** Decodes an item; throws {@link ValueFormatException} at the first misshapen value. */
  public static Item decode(ProfileEnvironment env, JsonValue json) {
    if (!(json instanceof JsonObject o)) throw new ValueFormatException("", "expected an object");
    for (var key : o.members().keySet())
      if (!ITEM_FIELDS.contains(key))
        throw new ValueFormatException("UNKNOWN_FIELD", key, "unknown field");
    var stereotype = StereotypeId.parse(text(o.members().get("stereotype"), "stereotype"));
    if (env.stereotype(stereotype).isEmpty())
      throw new ValueFormatException("UNKNOWN_STEREOTYPE", "stereotype", "unknown " + stereotype);
    var values = new TreeMap<String, Value>();
    if (!(o.members().get("properties") instanceof JsonObject properties))
      throw new ValueFormatException("properties", "expected an object");
    for (var e : properties.members().entrySet()) {
      var p =
          env.property(stereotype, e.getKey())
              .orElseThrow(
                  () ->
                      new ValueFormatException("UNKNOWN_PROPERTY", e.getKey(), "unknown property"));
      values.put(e.getKey(), decode(p, e.getValue(), e.getKey()));
    }
    var owner = o.members().get("ownerId");
    var role = o.members().get("ownerRole");
    var order = o.members().get("order");
    return new Item(
        uuid(text(o.members().get("id"), "id"), "id"),
        owner == null ? null : uuid(text(owner, "ownerId"), "ownerId"),
        role == null ? null : text(role, "ownerRole"),
        order == null ? null : orderKey(text(order, "order")),
        stereotype,
        values,
        extensions(o.members().get("extensions")));
  }

  private static OrderKey orderKey(String text) {
    try {
      return new OrderKey(text);
    } catch (IllegalArgumentException e) {
      throw new ValueFormatException("order", e.getMessage());
    }
  }

  /** Extensions of a record; an empty object is not canonical and is rejected like a null. */
  public static Extensions extensions(JsonValue json) {
    if (json == null) return Extensions.NONE;
    if (!(json instanceof JsonObject o) || o.members().isEmpty())
      throw new ValueFormatException("extensions", "expected a non-empty object");
    try {
      return Extensions.of(o.members());
    } catch (IllegalArgumentException e) {
      throw new ValueFormatException("extensions", e.getMessage());
    }
  }

  public static Value decode(PropertyDescriptor p, JsonValue json, String at) {
    if (!p.many()) return decodeOne(p.type(), json, at);
    if (!(json instanceof JsonArray array)) throw new ValueFormatException(at, "expected a list");
    var values = new ArrayList<Value>();
    for (int i = 0; i < array.elements().size(); i++)
      values.add(decodeOne(p.type(), array.elements().get(i), at + "[" + i + "]"));
    return new Many(values);
  }

  public static Value decodeOne(ValueType type, JsonValue json, String at) {
    return switch (type) {
      case ValueType.Primitive t ->
          switch (t) {
            case TEXT -> new Text(text(json, at));
            case BOOLEAN -> {
              if (!(json instanceof JsonBoolean b))
                throw new ValueFormatException(at, "expected a Boolean");
              yield new Bool(b.value());
            }
            case INTEGER -> {
              if (!(json instanceof JsonNumber n) || !INTEGER.matcher(n.lexeme()).matches())
                throw new ValueFormatException(at, "expected an integer");
              yield new Int(new BigInteger(n.lexeme()));
            }
            case DECIMAL -> {
              if (!(json instanceof JsonNumber n) || !DECIMAL.matcher(n.lexeme()).matches())
                throw new ValueFormatException(at, "expected a decimal without exponent");
              yield new Decimal(new BigDecimal(n.lexeme()));
            }
          };
      case ValueType.Enumeration e -> {
        var name = text(json, at);
        if (!e.literals().contains(name))
          throw new ValueFormatException(at, name + " is not one of " + e.literals());
        yield new Literal(name);
      }
      case ValueType.Reference r -> new Ref(uuid(text(json, at), at));
      case ValueType.Structure s -> {
        if (!(json instanceof JsonObject o))
          throw new ValueFormatException(at, "expected an object");
        UUID member = null;
        var fields = new TreeMap<String, Value>();
        for (var e : o.members().entrySet()) {
          if (e.getKey().equals(MEMBER_ID)) {
            member = uuid(text(e.getValue(), at + "." + MEMBER_ID), at + "." + MEMBER_ID);
            continue;
          }
          var f =
              s.field(e.getKey())
                  .orElseThrow(
                      () ->
                          new ValueFormatException(
                              "UNKNOWN_FIELD", at + "." + e.getKey(), "unknown field"));
          fields.put(e.getKey(), decode(f, e.getValue(), at + "." + e.getKey()));
        }
        yield new Struct(member, fields);
      }
    };
  }

  static UUID uuid(String text, String at) {
    if (!UUID_TEXT.matcher(text).matches())
      throw new ValueFormatException(at, "not a canonical lowercase UUID");
    return UUID.fromString(text);
  }

  private static String text(JsonValue json, String at) {
    if (json instanceof JsonString s) return s.value();
    throw new ValueFormatException(at, "expected a string");
  }
}
