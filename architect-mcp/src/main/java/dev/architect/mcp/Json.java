package dev.architect.mcp;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.storage.RecordCodec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * Tool result values. Records are returned in their native format version 1 form (the same fields
 * and values as the model files), so agents see exactly what a save writes.
 */
final class Json {
  private Json() {}

  /** A native JSON value as plain Java values (maps, lists, strings, numbers, booleans, null). */
  static Object java(JsonValue value) {
    return switch (value) {
      case JsonValue.JsonObject o -> {
        var out = new LinkedHashMap<String, Object>();
        o.members().forEach((k, v) -> out.put(k, java(v)));
        yield out;
      }
      case JsonValue.JsonArray a -> {
        var out = new ArrayList<>();
        for (var v : a.elements()) out.add(java(v));
        yield out;
      }
      case JsonValue.JsonString s -> s.value();
      case JsonValue.JsonNumber n -> new BigDecimal(n.lexeme());
      case JsonValue.JsonBoolean b -> b.value();
      case JsonValue.JsonNull n -> null;
    };
  }

  /** A plain Java value (as decoded from tool arguments) as a native JSON value. */
  static JsonValue nativeValue(Object value) {
    return switch (value) {
      case null -> JsonValue.JsonNull.INSTANCE;
      case String s -> new JsonValue.JsonString(s);
      case Boolean b -> new JsonValue.JsonBoolean(b);
      case BigDecimal d -> new JsonValue.JsonNumber(d.toString());
      case Number n -> new JsonValue.JsonNumber(new BigDecimal(n.toString()).toString());
      case Map<?, ?> m -> {
        var members = new LinkedHashMap<String, JsonValue>();
        m.forEach((k, v) -> members.put(String.valueOf(k), nativeValue(v)));
        yield new JsonValue.JsonObject(members);
      }
      case List<?> l -> new JsonValue.JsonArray(l.stream().map(Json::nativeValue).toList());
      default -> throw ToolError.invalid("Unsupported JSON value: " + value);
    };
  }

  /** Deterministic text of a value with object keys sorted: the basis of request fingerprints. */
  static String canonical(Object value) {
    var out = new StringBuilder();
    canonical(value, out);
    return out.toString();
  }

  private static void canonical(Object value, StringBuilder out) {
    switch (value) {
      case null -> out.append("null");
      case String s -> {
        out.append('"');
        s.chars()
            .forEach(
                c -> {
                  if (c == '"' || c == '\\') out.append('\\').append((char) c);
                  else if (c < 0x20) out.append(String.format("\\u%04x", c));
                  else out.append((char) c);
                });
        out.append('"');
      }
      case Map<?, ?> m -> {
        out.append('{');
        var keys = new TreeMap<String, Object>(JsonValue.CODE_POINT_ORDER);
        m.forEach((k, v) -> keys.put(String.valueOf(k), v));
        var first = true;
        for (var e : keys.entrySet()) {
          if (!first) out.append(',');
          first = false;
          canonical(e.getKey(), out);
          out.append(':');
          canonical(e.getValue(), out);
        }
        out.append('}');
      }
      case List<?> l -> {
        out.append('[');
        for (int i = 0; i < l.size(); i++) {
          if (i > 0) out.append(',');
          canonical(l.get(i), out);
        }
        out.append(']');
      }
      case Number n ->
          out.append(new BigDecimal(n.toString()).stripTrailingZeros().toPlainString());
      default -> out.append(value);
    }
  }

  static String sha256(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  // Model values.

  static Map<String, Object> summary(Element e, ModelState state) {
    var out = new LinkedHashMap<String, Object>();
    out.put("id", e.id().toString());
    out.put("kind", e.kind().jsonName());
    out.put("label", e.label());
    var name = ModelIndex.nameOf(e);
    if (name != null) out.put("name", name);
    out.put("ownerId", e.ownerId() == null ? null : e.ownerId().toString());
    out.put(
        "hasChildren",
        !state.index().children(e.id()).isEmpty() || !state.index().diagrams(e.id()).isEmpty());
    return out;
  }

  static Map<String, Object> summary(Diagram d) {
    var out = new LinkedHashMap<String, Object>();
    out.put("id", d.id().toString());
    out.put("kind", "Diagram");
    out.put("diagramKind", d.kind().jsonName());
    out.put("label", d.name());
    out.put("name", d.name());
    out.put("ownerId", d.ownerId().toString());
    out.put("hasChildren", false);
    return out;
  }

  /**
   * The element's native record plus its label and owner path, and derived semantics: the
   * interfaces a class, component or port provides and requires, a connector's kind, a use case's
   * subject (its owning class or component, ADR 0008), and the stereotypes applied to the element
   * with their tagged values by tag name.
   */
  static Map<String, Object> detail(Element e, ModelState state) {
    var out = new LinkedHashMap<String, Object>();
    out.put("label", e.label());
    out.put("path", ownerPath(e.ownerId(), state));
    out.put("record", java(RecordCodec.encode(e)));
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    if (e instanceof UmlClass || e instanceof UmlComponent || e instanceof UmlPort) {
      var interfaces = ComponentRules.interfaces(lookup, e.id());
      out.put("providedInterfaces", interfaces.provided().stream().map(UUID::toString).toList());
      out.put("requiredInterfaces", interfaces.required().stream().map(UUID::toString).toList());
    }
    if (e instanceof Connector c)
      out.put(
          "connectorKind",
          ComponentRules.connectorKind(lookup, c)
              .map(k -> k.name().toLowerCase(Locale.ROOT))
              .orElse("invalid"));
    if (e instanceof UmlUseCase u)
      state
          .snapshot()
          .element(u.ownerId())
          .filter(owner -> UmlRules.SUBJECTS.contains(owner.kind()))
          .ifPresent(owner -> out.put("subjectId", owner.id().toString()));
    var applications = Stereotypes.applications(lookup, e.id());
    if (!applications.isEmpty()) {
      var stereotypes = new ArrayList<Map<String, Object>>();
      for (var a : applications) {
        var entry = new LinkedHashMap<String, Object>();
        entry.put("applicationId", a.id().toString());
        entry.put("stereotypeId", a.stereotypeId().toString());
        entry.put("name", state.snapshot().elements().get(a.stereotypeId()).label());
        var values = new TreeMap<String, Object>();
        a.values()
            .forEach(
                (tag, value) ->
                    state.snapshot().element(tag).ifPresent(t -> values.put(t.label(), value)));
        entry.put("values", values);
        stereotypes.add(entry);
      }
      out.put("appliedStereotypes", stereotypes);
    }
    return out;
  }

  static Map<String, Object> detail(Diagram d, ModelState state) {
    var out = new LinkedHashMap<String, Object>();
    out.put("label", d.name());
    out.put("path", ownerPath(d.ownerId(), state));
    out.put("record", java(RecordCodec.encode(d)));
    return out;
  }

  /** Labels of the owners from the root down to {@code ownerId}. */
  static List<String> ownerPath(UUID ownerId, ModelState state) {
    var path = new ArrayList<String>();
    var seen = new HashSet<UUID>();
    var current = ownerId;
    while (current != null && seen.add(current)) {
      var owner = state.snapshot().elements().get(current);
      if (owner == null) break;
      path.add(owner.label());
      current = owner.ownerId();
    }
    Collections.reverse(path);
    return path;
  }

  static Map<String, Object> diagnostic(Diagnostic d, boolean structural) {
    var out = new LinkedHashMap<String, Object>();
    out.put("severity", d.severity().name().toLowerCase(Locale.ROOT));
    out.put("code", d.code());
    out.put("message", d.message());
    out.put("structural", structural);
    if (d.path() != null) out.put("path", d.path());
    out.put("ids", ids(d.ids()));
    return out;
  }

  static List<String> ids(Collection<UUID> ids) {
    return ids.stream().map(UUID::toString).toList();
  }

  /** Diagnostic identity that ignores message text, as the command engine compares them. */
  static Object identity(Diagnostic d) {
    return List.of(d.code(), Objects.toString(d.path()), d.ids());
  }

  /** Findings of {@code after} that {@code before} does not have. */
  static List<Diagnostic> added(List<Diagnostic> before, List<Diagnostic> after) {
    var known = new HashSet<Object>();
    for (var d : before) known.add(identity(d));
    return after.stream().filter(d -> !known.contains(identity(d))).toList();
  }

  /** Created, updated and removed records of a delta, by record type. */
  static Map<String, Object> changes(ModelDelta delta) {
    var out = new LinkedHashMap<String, Object>();
    var created = new ArrayList<Map<String, Object>>();
    var updated = new ArrayList<Map<String, Object>>();
    var removed = new ArrayList<Map<String, Object>>();
    delta
        .elements()
        .forEach((id, c) -> sort(created, updated, removed, id, c, kindOf(c), "element"));
    delta
        .diagrams()
        .forEach((id, c) -> sort(created, updated, removed, id, c, "Diagram", "diagram"));
    delta.nodes().forEach((id, c) -> sort(created, updated, removed, id, c, "Node", "view"));
    delta.edges().forEach((id, c) -> sort(created, updated, removed, id, c, "Edge", "view"));
    out.put("created", created);
    out.put("updated", updated);
    out.put("removed", removed);
    out.put("recordCount", delta.size());
    return out;
  }

  private static String kindOf(ModelDelta.Change<Element> c) {
    return (c.after() != null ? c.after() : c.before()).kind().jsonName();
  }

  private static void sort(
      List<Map<String, Object>> created,
      List<Map<String, Object>> updated,
      List<Map<String, Object>> removed,
      UUID id,
      ModelDelta.Change<?> change,
      String kind,
      String type) {
    var entry = new LinkedHashMap<String, Object>();
    entry.put("id", id.toString());
    entry.put("type", type);
    entry.put("kind", kind);
    var value = change.after() != null ? change.after() : change.before();
    if (value instanceof Element e) entry.put("label", e.label());
    if (value instanceof Diagram d) entry.put("label", d.name());
    (change.isAddition() ? created : change.isRemoval() ? removed : updated).add(entry);
  }
}
