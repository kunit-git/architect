package dev.architect.profile.uml;

import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * Builds UML-profile models for tests, item by item, with the profile's defaults. Values are given
 * as key-value pairs and converted by type: a {@link String} is a text, or a literal for the
 * enumeration keys ({@code visibility}, {@code direction}, {@code kind}, …); a {@link Boolean} a
 * boolean, a {@link UUID} a reference, an {@link Integer} an integer, a {@link
 * java.math.BigDecimal} a decimal, a {@link List} a list of such values, a {@link Value} itself. A
 * {@link OrderKey} among the values is the item's order key and {@link Extensions} its extensions.
 * Null values are left out.
 *
 * <pre>
 * var b = UmlModels.create(MODEL, "Shop");
 * b.add(ORDER, SALES, "Class", "name", "Order", "isAbstract", true);
 * b.add(LINES, ORDER, "Property", new OrderKey("V"), "name", "lines", "type", LINE);
 * b.association(OWNS, ORDER, "owns", end(LINE_END_0), end(LINE_END_1).type(LINE));
 * </pre>
 */
public final class UmlModels {
  private static final Set<String> LITERALS =
      Set.of(
          "visibility",
          "direction",
          "kind",
          "messageSort",
          "interactionOperator",
          "aggregation",
          "effect",
          "concurrency",
          "ordering",
          "mode",
          "beforeEnd",
          "afterEnd");

  private final Snapshot.Builder builder;

  private UmlModels(Snapshot.Builder builder) {
    this.builder = builder;
  }

  /** A new model with only its root, named {@code name}. */
  public static UmlModels create(UUID modelId, String name) {
    return new UmlModels(Snapshot.create(modelId, name, UmlSamples.environment()).edit());
  }

  /** Adds to an existing model. */
  public static UmlModels edit(Snapshot snapshot) {
    return new UmlModels(snapshot.edit());
  }

  /** Adds (or replaces) an item of the stereotype {@code kind}. */
  public UmlModels add(UUID id, UUID owner, String kind, Object... pairs) {
    builder.put(item(id, owner, kind, pairs));
    return this;
  }

  /** Adds an item owned in containment role {@code role}, for owners offering several. */
  public UmlModels part(UUID id, UUID owner, String role, String kind, Object... pairs) {
    builder.put(item(id, owner, kind, pairs).withOwner(owner, role));
    return this;
  }

  public UmlModels remove(UUID id) {
    builder.removeItem(id);
    return this;
  }

  public UmlModels put(Item item) {
    builder.put(item);
    return this;
  }

  public UmlModels put(Diagram diagram) {
    builder.put(diagram);
    return this;
  }

  public UmlModels put(NodeView node) {
    builder.put(node);
    return this;
  }

  public UmlModels put(EdgeView edge) {
    builder.put(edge);
    return this;
  }

  /** Adds an association owned by end 0's type, {@code owner}. */
  public UmlModels association(UUID id, UUID owner, String name, End first, End second) {
    return add(id, owner, "Association", "name", name, "ends", ends(first, second));
  }

  public Snapshot build() {
    return builder.build();
  }

  /** The values of an item given as pairs, with order key and extensions taken out. */
  public static Item item(UUID id, UUID owner, String kind, Object... pairs) {
    var values = new TreeMap<String, Value>();
    OrderKey order = null;
    var extensions = Extensions.NONE;
    for (int i = 0; i < pairs.length; i++) {
      var p = pairs[i];
      if (p instanceof OrderKey k) {
        order = k;
        continue;
      }
      if (p instanceof Extensions e) {
        extensions = e;
        continue;
      }
      var key = (String) p;
      var v = value(key, pairs[++i]);
      if (v != null) values.put(key, v);
    }
    var stereotype = Uml.id(kind);
    var env = UmlSamples.environment();
    if (env.stereotype(stereotype).isEmpty())
      throw new IllegalArgumentException("No UML stereotype " + kind);
    for (var p : env.properties(stereotype))
      if (!p.derived() && p.defaultValue() != null) values.putIfAbsent(p.key(), p.defaultValue());
    return new Item(id, owner, null, order, stereotype, values, extensions);
  }

  static Value value(String key, Object v) {
    return switch (v) {
      case null -> null;
      case Value value -> value;
      case String s -> LITERALS.contains(key) ? new Literal(s) : new Text(s);
      case Boolean b -> new Bool(b);
      case UUID u -> new Ref(u);
      case Integer n -> Int.of(n);
      case java.math.BigDecimal d -> new Decimal(d);
      case List<?> list -> new Many(list.stream().map(e -> value(key, e)).toList());
      default -> throw new IllegalArgumentException(key + ": " + v);
    };
  }

  /** A member of an identified structure list (an end, a role binding), its values by key. */
  public static Struct member(UUID id, Object... keyValues) {
    var fields = new TreeMap<String, Value>();
    for (int i = 0; i < keyValues.length; i += 2)
      fields.put((String) keyValues[i], value((String) keyValues[i], keyValues[i + 1]));
    return new Struct(id, fields);
  }

  /** One association end; end 0's type is the association's owner and is not stored. */
  public record End(
      UUID id, UUID type, String name, String multiplicity, String aggregation, boolean navigable) {
    public End type(UUID t) {
      return new End(id, t, name, multiplicity, aggregation, navigable);
    }

    public End name(String n) {
      return new End(id, type, n, multiplicity, aggregation, navigable);
    }

    public End multiplicity(String m) {
      return new End(id, type, name, m, aggregation, navigable);
    }

    /** UML sets the aggregation on the part's end (UML 2.5.1 §11.5.4). */
    public End aggregation(String a) {
      return new End(id, type, name, multiplicity, a, navigable);
    }

    public End asNavigable() {
      return new End(id, type, name, multiplicity, aggregation, true);
    }
  }

  public static End end(UUID id) {
    return new End(id, null, "", "1", "none", false);
  }

  public static Many ends(End first, End second) {
    var out = new ArrayList<Value>();
    for (var e : List.of(first, second)) {
      var f = new TreeMap<String, Value>();
      if (e == second) f.put("type", new Ref(Objects.requireNonNull(e.type(), "end 1 type")));
      if (!e.name().isEmpty()) f.put("name", new Text(e.name()));
      f.put("multiplicity", new Text(e.multiplicity()));
      f.put("aggregation", new Literal(e.aggregation()));
      f.put("navigable", new Bool(e.navigable()));
      out.add(new Struct(e.id(), f));
    }
    return new Many(out);
  }

  /** Tagged values of a stereotype application, with the member IDs the converter gives. */
  public static Many taggedValues(UUID application, Map<UUID, String> values) {
    var out = new ArrayList<Value>();
    for (var e : new TreeMap<>(values).entrySet()) {
      var f = new TreeMap<String, Value>();
      f.put("tag", new Ref(e.getKey()));
      f.put("value", new Text(e.getValue()));
      out.add(
          new Struct(
              UUID.nameUUIDFromBytes(
                  (application + "/" + e.getKey())
                      .getBytes(java.nio.charset.StandardCharsets.UTF_8)),
              f));
    }
    return new Many(out);
  }

  /** Adds a stereotype extending {@code metaclasses}, with one extension item each. */
  public UmlModels stereotype(UUID id, UUID profile, String name, String... metaclasses) {
    add(id, profile, "Stereotype", "name", name);
    for (var m : metaclasses) add(extension(id, m), id, "Extension", "metaclass", new Literal(m));
    return this;
  }

  /** The ID {@link #stereotype} gives a stereotype's extension of {@code metaclass}. */
  public static UUID extension(UUID stereotype, String metaclass) {
    return UUID.nameUUIDFromBytes(
        (stereotype + "/extension/" + metaclass).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  // Reading values in assertions.

  public static String text(Item item, String key) {
    return Uml.text(item, key);
  }

  public static String literal(Item item, String key) {
    return Uml.literal(item, key);
  }

  public static UUID ref(Item item, String key) {
    return Uml.ref(item, key);
  }

  public static boolean bool(Item item, String key) {
    return Uml.bool(item, key);
  }

  /** Field {@code field} of association end {@code index}. */
  public static Value endField(Item association, int index, String field) {
    var m = (Many) association.values().get("ends");
    return ((Struct) m.values().get(index)).fields().get(field);
  }

  public static UUID endId(Item association, int index) {
    var m = (Many) association.values().get("ends");
    return ((Struct) m.values().get(index)).memberId();
  }
}
