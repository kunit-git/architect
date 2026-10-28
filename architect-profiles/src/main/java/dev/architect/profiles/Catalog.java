package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The headless catalog of a compiled environment: the selected profile with its versions, digest,
 * dependencies and capabilities, and every stereotype (effective properties, roles, containment,
 * presentations), diagram type (owners, palette, recipes) and constraint. It is generated from the
 * environment, never maintained by hand, so the CLI, MCP discovery and the desktop describe the
 * same language (PLAN_PROFILE.md §12).
 */
public final class Catalog {
  private Catalog() {}

  public static JsonObject describe(ProfileEnvironment env) {
    var root = env.root();
    var out = new LinkedHashMap<String, JsonValue>();
    out.put("profile", str(root.id().value()));
    out.put("label", str(root.label()));
    out.put("packageVersion", str(root.packageVersion().toString()));
    out.put("schemaVersion", num(root.schemaVersion()));
    if (root.baseline() != null) out.put("baseline", str(root.baseline()));
    out.put("license", str(root.license()));
    out.put("digest", str(env.digest()));
    out.put("rootStereotype", str(env.rootStereotype().toString()));
    out.put("lock", env.lock().toJson());
    out.put(
        "entryDiagrams", arr(env.entryDiagrams().stream().map(d -> str(d.toString())).toList()));
    var stereotypes = new ArrayList<JsonValue>();
    for (var s : env.stereotypes()) stereotypes.add(stereotype(env, s));
    out.put("stereotypes", arr(stereotypes));
    var diagrams = new ArrayList<JsonValue>();
    for (var d : env.diagramTypes()) diagrams.add(diagram(d));
    out.put("diagramTypes", arr(diagrams));
    var constraints = new ArrayList<JsonValue>();
    for (var c : env.constraints()) {
      var o = new LinkedHashMap<String, JsonValue>();
      o.put("code", str(c.code()));
      o.put("category", str(c.category().jsonName()));
      o.put("severity", str(c.severity().name().toLowerCase(Locale.ROOT)));
      o.put("targets", ids(c.targets()));
      o.put(
          c.rule() != null ? "rule" : "capability",
          str(c.rule() != null ? "declarative" : c.capability()));
      o.put("message", str(c.message()));
      constraints.add(new JsonObject(o));
    }
    out.put("constraints", arr(constraints));
    return new JsonObject(out);
  }

  private static JsonObject stereotype(ProfileEnvironment env, Stereotype s) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", str(s.id().toString()));
    o.put("label", str(s.label()));
    o.put("abstract", new JsonBoolean(s.isAbstract()));
    o.put("specializes", ids(s.specializes()));
    o.put("linearization", ids(env.linearization(s.id())));
    o.put("connection", new JsonBoolean(env.isConnection(s.id())));
    var props = new ArrayList<JsonValue>();
    for (var p : env.properties(s.id())) props.add(property(p));
    o.put("properties", arr(props));
    var contains = new ArrayList<JsonValue>();
    for (var c : env.containments(s.id())) {
      var co = new LinkedHashMap<String, JsonValue>();
      co.put("role", str(c.role()));
      co.put("targets", ids(c.targets()));
      if (c.bounded()) co.put("multiplicity", str(c.multiplicity()));
      contains.add(new JsonObject(co));
    }
    o.put("contains", arr(contains));
    var roles = new ArrayList<JsonValue>();
    for (var r : env.roles(s.id())) {
      var ro = new LinkedHashMap<String, JsonValue>();
      ro.put("id", str(r.id()));
      ro.put(
          "binding",
          str(
              switch (r) {
                case Role.Owner x -> "owner";
                case Role.Property x -> "property " + x.key();
                case Role.Ends x ->
                    "ends "
                        + x.key()
                        + "."
                        + x.typeField()
                        + (x.firstIsOwner() ? " (first is owner)" : "");
              }));
      ro.put("targets", ids(env.roleTargets(s.id(), r)));
      roles.add(new JsonObject(ro));
    }
    o.put("roles", arr(roles));
    o.put("presentations", arr(env.presentations(s.id()).stream().map(n -> str(n.id())).toList()));
    return new JsonObject(o);
  }

  private static JsonObject property(PropertyDescriptor p) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("key", str(p.key()));
    o.put("label", str(p.label()));
    o.put("type", type(p.type()));
    o.put("multiplicity", str(p.multiplicity()));
    if (p.defaultValue() != null) o.put("default", ValueCodec.encode(p, p.defaultValue()));
    if (p.derived()) o.put("derived", new JsonBoolean(true));
    return new JsonObject(o);
  }

  private static JsonValue type(ValueType type) {
    return switch (type) {
      case ValueType.Primitive p -> str(p.jsonName());
      case ValueType.Enumeration e ->
          new JsonObject(Map.of("enum", arr(e.literals().stream().map(Catalog::str).toList())));
      case ValueType.Reference r -> {
        var o = new LinkedHashMap<String, JsonValue>();
        o.put("reference", ids(r.targets()));
        o.put("onDelete", str(r.onTargetDeleted().name().toLowerCase(Locale.ROOT)));
        yield new JsonObject(o);
      }
      case ValueType.Structure s -> {
        var o = new LinkedHashMap<String, JsonValue>();
        o.put("structure", str(s.name()));
        o.put("identified", new JsonBoolean(s.identified()));
        o.put("fields", arr(s.fields().stream().map(f -> (JsonValue) property(f)).toList()));
        yield new JsonObject(o);
      }
    };
  }

  private static JsonObject diagram(DiagramType d) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", str(d.id().toString()));
    o.put("label", str(d.label()));
    o.put("owners", ids(d.owners()));
    o.put("presentations", arr(d.presentations().stream().map(Catalog::str).toList()));
    var palette = new ArrayList<JsonValue>();
    for (var g : d.palette()) {
      var go = new LinkedHashMap<String, JsonValue>();
      go.put("label", str(g.label()));
      var tools = new ArrayList<JsonValue>();
      for (var t : g.tools()) {
        var to = new LinkedHashMap<String, JsonValue>();
        to.put("id", str(t.id()));
        to.put("label", str(t.label()));
        var recipe = d.recipe(t.recipe()).orElseThrow();
        to.put("inputs", arr(recipe.inputs().stream().map(i -> str(i.id())).toList()));
        tools.add(new JsonObject(to));
      }
      go.put("tools", arr(tools));
      palette.add(new JsonObject(go));
    }
    o.put("palette", arr(palette));
    o.put("layout", str(d.layout()));
    return new JsonObject(o);
  }

  /** A plain-text summary of {@link #describe}, for people. */
  public static String text(ProfileEnvironment env) {
    var root = env.root();
    var out = new StringBuilder();
    out.append("Profile ").append(root.label()).append(" (").append(root.key()).append(")\n");
    out.append("  schema ")
        .append(root.schemaVersion())
        .append(", license ")
        .append(root.license());
    if (root.baseline() != null) out.append(", baseline ").append(root.baseline());
    out.append("\n  digest ").append(env.digest()).append('\n');
    out.append("  root stereotype ").append(env.rootStereotype()).append('\n');
    for (var p : env.lock().packages())
      if (!p.id().equals(root.id()))
        out.append("  depends on ")
            .append(p.id())
            .append('@')
            .append(p.version())
            .append(' ')
            .append(p.digest())
            .append('\n');
    for (var c : env.lock().capabilities())
      out.append("  capability ").append(c.id()).append('/').append(c.version()).append('\n');
    out.append("\nStereotypes (").append(env.stereotypes().size()).append(")\n");
    for (var s : env.stereotypes()) {
      out.append("  ").append(s.id());
      if (s.isAbstract()) out.append(" (abstract)");
      if (env.isConnection(s.id())) out.append(" (connection)");
      if (!s.specializes().isEmpty())
        out.append(" specializes ")
            .append(
                String.join(", ", s.specializes().stream().map(StereotypeId::toString).toList()));
      out.append('\n');
      for (var p : env.properties(s.id())) out.append("    ").append(propertyText(p)).append('\n');
      for (var c : env.containments(s.id()))
        out.append("    contains ")
            .append(c.role())
            .append(c.bounded() ? " [" + c.multiplicity() + "]" : "")
            .append(": ")
            .append(joinIds(c.targets()))
            .append('\n');
      for (var r : env.roles(s.id()))
        out.append("    role ")
            .append(r.id())
            .append(" -> ")
            .append(joinIds(env.roleTargets(s.id(), r)))
            .append('\n');
      for (var n : env.presentations(s.id()))
        out.append("    presentation ").append(n.id()).append('\n');
    }
    out.append("\nDiagram types (").append(env.diagramTypes().size()).append(")\n");
    for (var d : env.diagramTypes()) {
      out.append("  ").append(d.id()).append(" \"").append(d.label()).append("\"");
      if (env.entryDiagrams().contains(d.id())) out.append(" (entry point)");
      out.append('\n');
      for (var g : d.palette()) {
        out.append("    ").append(g.label()).append(": ");
        out.append(String.join(", ", g.tools().stream().map(DiagramType.Tool::label).toList()))
            .append('\n');
      }
    }
    out.append("\nConstraints (").append(env.constraints().size()).append(")\n");
    for (var c : env.constraints())
      out.append("  ")
          .append(c.code())
          .append(" (")
          .append(c.category().jsonName())
          .append(' ')
          .append(c.severity().name().toLowerCase(Locale.ROOT))
          .append(") on ")
          .append(joinIds(c.targets()))
          .append('\n');
    return out.toString();
  }

  private static String compact(JsonValue json) {
    return new String(StrictJson.write(json), StandardCharsets.UTF_8)
        .strip()
        .replaceAll("\\s*\n\\s*", " ");
  }

  private static String propertyText(PropertyDescriptor p) {
    var out = new StringBuilder(p.key()).append(": ").append(typeText(p.type()));
    out.append(" [").append(p.multiplicity()).append(']');
    if (p.defaultValue() != null)
      out.append(" = ").append(compact(ValueCodec.encode(p, p.defaultValue())));
    if (p.derived()) out.append(" (derived)");
    return out.toString();
  }

  private static String typeText(ValueType type) {
    return switch (type) {
      case ValueType.Primitive p -> p.jsonName();
      case ValueType.Enumeration e -> String.join("|", e.literals());
      case ValueType.Reference r ->
          "-> "
              + (r.targets().isEmpty() ? "any" : joinIds(r.targets()))
              + " (on delete "
              + r.onTargetDeleted().name().toLowerCase(Locale.ROOT)
              + ")";
      case ValueType.Structure s ->
          s.name()
              + (s.identified() ? " (identified)" : "")
              + " {"
              + String.join(", ", s.fields().stream().map(Catalog::propertyText).toList())
              + "}";
    };
  }

  private static String joinIds(Collection<StereotypeId> ids) {
    return ids.isEmpty()
        ? "any"
        : String.join(", ", ids.stream().map(StereotypeId::toString).toList());
  }

  private static JsonString str(String s) {
    return new JsonString(s);
  }

  private static JsonNumber num(int n) {
    return new JsonNumber(Integer.toString(n));
  }

  private static JsonArray arr(List<? extends JsonValue> values) {
    return new JsonArray(new ArrayList<JsonValue>(values));
  }

  private static JsonArray ids(Collection<StereotypeId> ids) {
    return arr(ids.stream().map(i -> str(i.toString())).toList());
  }
}
