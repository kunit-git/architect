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
 * same language (docs/mcp.md).
 */
public final class Catalog {
  private Catalog() {}

  public static JsonObject describe(ProfileEnvironment env) {
    var out = header(env);
    out.put("lock", env.lock().toJson());
    var stereotypes = new ArrayList<JsonValue>();
    for (var s : env.stereotypes()) stereotypes.add(stereotype(env, s));
    out.put("stereotypes", arr(stereotypes));
    var diagrams = new ArrayList<JsonValue>();
    for (var d : env.diagramTypes()) diagrams.add(diagram(d, null));
    out.put("diagramTypes", arr(diagrams));
    var constraints = new ArrayList<JsonValue>();
    for (var c : env.constraints()) constraints.add(constraint(c));
    out.put("constraints", arr(constraints));
    return new JsonObject(out);
  }

  private static LinkedHashMap<String, JsonValue> header(ProfileEnvironment env) {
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
    out.put(
        "entryDiagrams", arr(env.entryDiagrams().stream().map(d -> str(d.toString())).toList()));
    return out;
  }

  /**
   * An index of {@link #describe}, small enough for any client: every stereotype and diagram type
   * by ID and label, each diagram type's recipe IDs, and the constraint codes. {@link #select}
   * gives the full entries.
   */
  public static JsonObject summary(ProfileEnvironment env) {
    var out = header(env);
    var stereotypes = new ArrayList<JsonValue>();
    for (var s : env.stereotypes()) {
      var o = new LinkedHashMap<String, JsonValue>();
      o.put("id", str(s.id().toString()));
      o.put("label", str(s.label()));
      if (s.isAbstract()) o.put("abstract", new JsonBoolean(true));
      if (env.isConnection(s.id())) o.put("connection", new JsonBoolean(true));
      stereotypes.add(new JsonObject(o));
    }
    out.put("stereotypes", arr(stereotypes));
    var diagrams = new ArrayList<JsonValue>();
    for (var d : env.diagramTypes()) {
      var o = new LinkedHashMap<String, JsonValue>();
      o.put("id", str(d.id().toString()));
      o.put("label", str(d.label()));
      o.put("recipes", arr(d.recipes().stream().map(r -> str(r.id())).toList()));
      diagrams.add(new JsonObject(o));
    }
    out.put("diagramTypes", arr(diagrams));
    out.put("constraints", arr(env.constraints().stream().map(c -> str(c.code())).toList()));
    out.put("libraries", libraries(env));
    return new JsonObject(out);
  }

  /**
   * The libraries a model can add (MCP {@code add_library}): ID, label, description, the IDs and
   * names of their top-level items and how many items they hold.
   */
  static JsonArray libraries(ProfileEnvironment env) {
    var out = new ArrayList<JsonValue>();
    for (var l : env.libraries().values()) {
      var o = new LinkedHashMap<String, JsonValue>();
      o.put("id", str(l.id()));
      o.put("label", str(l.label()));
      if (l.description() != null) o.put("description", str(l.description()));
      if (l.resident()) o.put("resident", new JsonBoolean(true));
      var roots = new ArrayList<JsonValue>();
      for (var r : l.roots()) {
        var root = new LinkedHashMap<String, JsonValue>();
        root.put("id", str(r.id().toString()));
        root.put("stereotype", str(r.stereotype().toString()));
        var name = dev.architect.profiles.model.Names.storedName(env, r);
        if (!name.isEmpty()) root.put("name", str(name));
        roots.add(new JsonObject(root));
      }
      o.put("roots", arr(roots));
      o.put("items", new JsonNumber(Integer.toString(l.items().size())));
      out.add(new JsonObject(o));
    }
    return arr(out);
  }

  /**
   * The full {@link #describe} entries of some stereotypes, diagram types and constraints, with the
   * requested IDs that are unknown under {@code missing}. A diagram type's recipes may be narrowed
   * to {@code recipes}, which alone selects the diagram types that have one of them; null selects
   * all of a kind, an empty set none.
   */
  public static JsonObject select(
      ProfileEnvironment env,
      Set<String> stereotypes,
      Set<String> diagramTypes,
      Set<String> recipes,
      Set<String> constraints) {
    var out = new LinkedHashMap<String, JsonValue>();
    out.put("profile", str(env.root().id().value()));
    out.put("digest", str(env.digest()));
    var missing = new LinkedHashMap<String, JsonValue>();
    var found = new ArrayList<JsonValue>();
    var seen = new HashSet<String>();
    for (var s : env.stereotypes())
      if (stereotypes == null || stereotypes.contains(s.id().toString())) {
        found.add(stereotype(env, s));
        seen.add(s.id().toString());
      }
    out.put("stereotypes", arr(found));
    if (stereotypes != null) missing.put("stereotypes", unknown(stereotypes, seen));
    found = new ArrayList<>();
    seen = new HashSet<>();
    var seenRecipes = new HashSet<String>();
    for (var d : env.diagramTypes())
      if (diagramTypes == null
          ? recipes == null || d.recipes().stream().anyMatch(r -> recipes.contains(r.id()))
          : diagramTypes.contains(d.id().toString())) {
        found.add(diagram(d, recipes));
        seen.add(d.id().toString());
        d.recipes().forEach(r -> seenRecipes.add(r.id()));
      }
    out.put("diagramTypes", arr(found));
    if (diagramTypes != null) missing.put("diagramTypes", unknown(diagramTypes, seen));
    if (recipes != null) missing.put("recipes", unknown(recipes, seenRecipes));
    found = new ArrayList<>();
    seen = new HashSet<>();
    for (var c : env.constraints())
      if (constraints == null || constraints.contains(c.code())) {
        found.add(constraint(c));
        seen.add(c.code());
      }
    out.put("constraints", arr(found));
    if (constraints != null) missing.put("constraints", unknown(constraints, seen));
    out.put("missing", new JsonObject(missing));
    return new JsonObject(out);
  }

  private static JsonArray unknown(Set<String> requested, Set<String> seen) {
    return arr(
        requested.stream().filter(r -> !seen.contains(r)).sorted().map(Catalog::str).toList());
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
    if (p.sequence() != null) o.put("sequence", str(p.sequence()));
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

  private static JsonObject constraint(Constraint c) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("code", str(c.code()));
    o.put("category", str(c.category().jsonName()));
    o.put("severity", str(c.severity().name().toLowerCase(Locale.ROOT)));
    o.put("targets", ids(c.targets()));
    if (c.modelScoped()) o.put("scope", str("model"));
    o.put(
        c.declarative() ? "rule" : "capability",
        str(c.declarative() ? "declarative" : c.capability()));
    o.put("message", str(c.message()));
    return new JsonObject(o);
  }

  /**
   * A diagram type with its palette (each tool naming the recipe it runs) and the full contract of
   * every recipe in {@code recipes} (null: all): its ID, which {@code run_recipe} takes as is, its
   * inputs with accepted stereotypes and counts, and its steps, whose names {@code existing} keys.
   */
  private static JsonObject diagram(DiagramType d, Set<String> recipes) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", str(d.id().toString()));
    o.put("label", str(d.label()));
    o.put("owners", ids(d.owners()));
    if (d.subject() != null)
      o.put(
          "subject",
          new JsonObject(
              Map.of(
                  "stereotype", str(d.subject().stereotype().toString()),
                  "presentation", str(d.subject().presentation()),
                  "nameProperty", str(d.subject().nameProperty()))));
    if (!d.graphical()) {
      // A table or matrix is not drawn: it has presets instead of presentations and a palette.
      o.put("kind", str(d.kind()));
      if (d.table() != null) {
        var t = new LinkedHashMap<String, JsonValue>();
        t.put("rowTypes", ids(d.table().rowTypes()));
        t.put("recursive", new JsonValue.JsonBoolean(d.table().recursive()));
        t.put(
            "columns",
            arr(
                d.table().columns().stream()
                    .map(dev.architect.profiles.views.ViewSpecs::encode)
                    .toList()));
        o.put("table", new JsonObject(t));
      }
      if (d.matrix() != null) {
        var m = new LinkedHashMap<String, JsonValue>();
        m.put("rowTypes", ids(d.matrix().rowTypes()));
        m.put("columnTypes", ids(d.matrix().columnTypes()));
        m.put("relationships", ids(d.matrix().relationships()));
        m.put("recursive", new JsonValue.JsonBoolean(d.matrix().recursive()));
        o.put("matrix", new JsonObject(m));
      }
      if (d.text() != null)
        o.put("text", new JsonObject(Map.of("notation", str(d.text().notation()))));
      return new JsonObject(o);
    }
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
        to.put("recipe", str(t.recipe()));
        tools.add(new JsonObject(to));
      }
      go.put("tools", arr(tools));
      palette.add(new JsonObject(go));
    }
    o.put("palette", arr(palette));
    var list = new ArrayList<JsonValue>();
    for (var r : d.recipes()) if (recipes == null || recipes.contains(r.id())) list.add(recipe(r));
    o.put("recipes", arr(list));
    o.put("layout", str(d.layout()));
    return new JsonObject(o);
  }

  private static JsonObject recipe(Recipe r) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", str(r.id()));
    o.put("label", str(r.label()));
    o.put("inputs", arr(r.inputs().stream().map(Catalog::input).toList()));
    var steps = new ArrayList<JsonValue>();
    for (var step : r.steps()) {
      var so = new LinkedHashMap<String, JsonValue>();
      switch (step) {
        case Recipe.Step.Create c -> {
          so.put("create", str(c.stereotype().toString()));
          so.put("as", str(c.as()));
          if (c.owner() != null)
            so.put(
                "owner",
                new JsonObject(
                    Map.of(
                        c.owner().input() ? Recipe.Placeholder.INPUT : Recipe.Placeholder.STEP,
                        str(c.owner().name()))));
          if (c.ownerRole() != null) so.put("ownerRole", str(c.ownerRole()));
          if (c.reuse()) so.put("reuse", new JsonBoolean(true));
          if (c.match()) so.put("match", new JsonBoolean(true));
        }
        case Recipe.Step.Place p -> {
          so.put(
              "place",
              p.existing() != null
                  ? new JsonObject(Map.of("$item", str(p.existing().toString())))
                  : str(p.item()));
          so.put("presentation", str(p.presentation()));
        }
      }
      steps.add(new JsonObject(so));
    }
    o.put("steps", arr(steps));
    return new JsonObject(o);
  }

  /**
   * An input: its ID (the key in {@code run_recipe} inputs), the stereotypes it accepts, whether a
   * palette binds it from the click, and how many elements it takes (more than one: pass a list).
   */
  private static JsonValue input(Recipe.Input input) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", str(input.id()));
    o.put("label", str(input.label()));
    o.put("targets", ids(input.targets()));
    if (input.context()) o.put("context", new JsonBoolean(true));
    o.put("count", str(input.multiplicity()));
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
      if (!d.graphical()) out.append(" [").append(d.kind()).append(']');
      if (env.entryDiagrams().contains(d.id())) out.append(" (entry point)");
      out.append('\n');
      if (d.table() != null)
        out.append("    columns: ")
            .append(
                String.join(
                    ", ", d.table().columns().stream().map(DiagramType.Column::label).toList()))
            .append('\n');
      if (d.matrix() != null)
        out.append("    relationships: ")
            .append(
                String.join(
                    ", ", d.matrix().relationships().stream().map(Object::toString).toList()))
            .append('\n');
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
    if (p.sequence() != null) out.append(" (unique, assigned ").append(p.sequence()).append(')');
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
