package dev.architect.mcp;

import dev.architect.commands.generic.*;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.model.json.JsonValue;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import java.util.function.Supplier;

/**
 * Turns the typed operations of a profile change set into generic {@link Edit}s. Stereotypes,
 * roles, diagram types, recipes and presentations are qualified profile IDs, property values are
 * the canonical item JSON of the format (references are UUID strings, structured members objects),
 * decoded against the selected profile's descriptors, so an agent edits a file-defined stereotype
 * exactly like a bundled one. An ID may be {@code "$alias"} of an earlier create, also inside
 * values.
 */
final class ProfileChangeSet {
  static final int MAX_OPERATIONS = 200;

  static final List<String> OPS =
      List.of(
          "create",
          "connect",
          "run_recipe",
          "set",
          "move",
          "retype",
          "delete",
          "duplicate",
          "create_diagram",
          "rename_diagram",
          "add_node",
          "add_edge",
          "show_with_contents",
          "place_node",
          "set_route",
          "set_label",
          "remove_views",
          "add_library");

  record Built(List<Edit> edits, Map<String, UUID> aliases, boolean deletes) {}

  private final Snapshot snapshot;
  private final ProfileEnvironment env;
  private final Supplier<UUID> ids;
  private final Map<String, UUID> aliases = new LinkedHashMap<>();
  private final Map<UUID, StereotypeId> created = new HashMap<>();

  private ProfileChangeSet(Snapshot snapshot, Supplier<UUID> ids) {
    this.snapshot = snapshot;
    this.env = snapshot.environment();
    this.ids = ids;
  }

  static Built build(List<?> operations, Snapshot snapshot, Supplier<UUID> ids) {
    if (operations.isEmpty()) throw ToolError.invalid("'operations' must not be empty");
    var b = new ProfileChangeSet(snapshot, ids);
    var edits = new ArrayList<Edit>();
    boolean deletes = false;
    for (int i = 0; i < operations.size(); i++) {
      var where = "operations[" + i + "]";
      var op = Args.of(operations.get(i), where, allowed(operations.get(i), where));
      var kind = op.string("op", true, 40);
      if (kind.equals("delete")) deletes = true;
      edits.add(b.edit(kind, op, where));
    }
    return new Built(edits, b.aliases, deletes);
  }

  private static Set<String> allowed(Object op, String where) {
    var kind = op instanceof Map<?, ?> m && m.get("op") instanceof String s ? s : null;
    if (kind == null) throw ToolError.invalid(where + ": 'op' is required");
    var keys =
        switch (kind) {
          case "create" -> List.of("alias", "stereotype", "ownerId", "ownerRole", "values");
          case "connect" -> List.of("alias", "stereotype", "endpoints", "ownerId", "values");
          case "run_recipe" ->
              List.of("diagramId", "recipe", "inputs", "existing", "x", "y", "parentId");
          case "set" -> List.of("id", "path", "value");
          case "move" -> List.of("id", "ownerId", "ownerRole");
          case "retype" -> List.of("id", "stereotype");
          case "delete", "remove_views" -> List.of("ids");
          case "duplicate" -> List.of("ids", "ownerId");
          case "create_diagram" -> List.of("alias", "diagramType", "ownerId", "name");
          case "rename_diagram" -> List.of("id", "name");
          case "add_node" ->
              List.of(
                  "alias",
                  "diagramId",
                  "itemId",
                  "presentation",
                  "parentId",
                  "x",
                  "y",
                  "width",
                  "height");
          case "add_edge" -> List.of("alias", "diagramId", "itemId", "presentation");
          case "show_with_contents" -> List.of("diagramId", "itemId", "x", "y");
          case "place_node" -> List.of("id", "parentId", "x", "y", "width", "height");
          case "set_route" -> List.of("id", "points", "hub");
          case "set_label" -> List.of("id", "label", "offset");
          case "add_library" -> List.of("library", "ownerId");
          default -> throw ToolError.invalid(where + ": unknown op '" + kind + "'; ops are " + OPS);
        };
    var out = new HashSet<String>(keys);
    out.add("op");
    return out;
  }

  private Edit edit(String kind, Args op, String where) {
    return switch (kind) {
      case "create" -> {
        var stereotype = stereotype(op, where);
        var id = alias(op, where, stereotype);
        yield new CreateItem(
            id,
            stereotype,
            id(op, "ownerId", true, where),
            op.string("ownerRole", false, 100),
            values(stereotype, op.object("values", false), where + ".values"));
      }
      case "connect" -> {
        var stereotype = stereotype(op, where);
        if (!env.isConnection(stereotype))
          throw ToolError.invalid(where + ": " + stereotype + " is not a connection stereotype");
        var id = alias(op, where, stereotype);
        var endpoints = new LinkedHashMap<String, List<UUID>>();
        var given = op.object("endpoints", true);
        for (var e : given.entrySet()) {
          if (env.role(stereotype, e.getKey()).isEmpty())
            throw ToolError.invalid(
                where + ".endpoints: " + stereotype + " has no role '" + e.getKey() + "'");
          var list = new ArrayList<UUID>();
          var raw = e.getValue() instanceof List<?> l ? l : List.of(e.getValue());
          for (var r : raw) list.add(resolve(r, where + ".endpoints." + e.getKey()));
          endpoints.put(e.getKey(), list);
        }
        yield new CreateConnection(
            id,
            stereotype,
            endpoints,
            id(op, "ownerId", false, where),
            values(stereotype, op.object("values", false), where + ".values"));
      }
      case "run_recipe" -> {
        // A repeating input takes a list of ids.
        var inputs = new LinkedHashMap<String, List<UUID>>();
        var given = op.object("inputs", false);
        if (given != null)
          for (var e : given.entrySet()) {
            var list = new ArrayList<UUID>();
            var raw = e.getValue() instanceof List<?> l ? l : List.of(e.getValue());
            for (var r : raw) list.add(resolve(r, where + ".inputs." + e.getKey()));
            inputs.put(e.getKey(), list);
          }
        var existing = new LinkedHashMap<String, UUID>();
        var reused = op.object("existing", false);
        if (reused != null)
          for (var e : reused.entrySet())
            existing.put(e.getKey(), resolve(e.getValue(), where + ".existing." + e.getKey()));
        var x = op.decimal("x", false);
        var y = op.decimal("y", false);
        yield new RunRecipe(
            id(op, "diagramId", true, where),
            op.string("recipe", true, 200),
            inputs,
            x == null && y == null
                ? null
                : new Point(
                    x == null ? java.math.BigDecimal.ZERO : x,
                    y == null ? java.math.BigDecimal.ZERO : y),
            id(op, "parentId", false, where),
            existing);
      }
      case "set" -> {
        var item = id(op, "id", true, where);
        var pathText = op.string("path", true, 400);
        ValuePath path;
        try {
          path = ValuePath.parse(pathText);
        } catch (IllegalArgumentException e) {
          throw ToolError.invalid(where + ": " + e.getMessage());
        }
        var raw = op.raw("value");
        Value value = null;
        if (raw != null) value = valueAt(stereotypeOf(item, where), path, raw, where + ".value");
        yield new SetValue(item, path, value);
      }
      case "move" ->
          new MoveItem(
              id(op, "id", true, where),
              id(op, "ownerId", true, where),
              op.string("ownerRole", false, 100));
      case "retype" -> new Retype(id(op, "id", true, where), stereotype(op, where));
      case "delete" -> new DeleteItems(new TreeSet<>(idList(op, where)));
      case "add_library" -> {
        var library = op.string("library", true, 200);
        if (env.library(library).isEmpty())
          throw ToolError.invalid(
              where
                  + ": no library '"
                  + library
                  + "'; the catalog lists "
                  + env.libraries().keySet());
        yield new AddLibrary(library, id(op, "ownerId", true, where));
      }
      case "remove_views" -> new RemoveViews(new TreeSet<>(idList(op, where)));
      case "duplicate" ->
          new DuplicateItems(new TreeSet<>(idList(op, where)), id(op, "ownerId", false, where));
      case "create_diagram" -> {
        DiagramTypeId type;
        try {
          type = DiagramTypeId.parse(op.string("diagramType", true, 300));
        } catch (IllegalArgumentException e) {
          throw ToolError.invalid(where + ".diagramType: " + e.getMessage());
        }
        if (env.diagramType(type).isEmpty())
          throw ToolError.invalid(where + ": " + type + " is not a diagram type of the profile");
        yield new CreateDiagram(
            alias(op, where, null),
            type,
            id(op, "ownerId", true, where),
            op.string("name", true, 400));
      }
      case "rename_diagram" ->
          new RenameDiagram(id(op, "id", true, where), op.string("name", true, 400));
      case "add_node" -> {
        var x = op.decimal("x", true);
        var y = op.decimal("y", true);
        var w = op.decimal("width", false);
        var h = op.decimal("height", false);
        if ((w == null) != (h == null))
          throw ToolError.invalid(where + ": give both width and height, or neither");
        yield new AddNode(
            alias(op, where, null),
            id(op, "diagramId", true, where),
            id(op, "itemId", true, where),
            op.string("presentation", false, 300),
            id(op, "parentId", false, where),
            w == null ? null : new Bounds(x, y, w, h),
            new Point(x, y));
      }
      case "show_with_contents" ->
          new ShowWithContents(
              id(op, "diagramId", true, where),
              id(op, "itemId", true, where),
              new Point(op.decimal("x", true), op.decimal("y", true)));
      case "add_edge" ->
          new AddEdge(
              alias(op, where, null),
              id(op, "diagramId", true, where),
              id(op, "itemId", true, where),
              op.string("presentation", false, 300));
      case "place_node" ->
          new PlaceNode(
              id(op, "id", true, where),
              id(op, "parentId", false, where),
              new Bounds(
                  op.decimal("x", true),
                  op.decimal("y", true),
                  op.decimal("width", true),
                  op.decimal("height", true)));
      case "set_route" -> {
        var points = new ArrayList<Point>();
        var list = op.list("points", false, 200);
        if (list != null)
          for (int i = 0; i < list.size(); i++)
            points.add(point(list.get(i), where + ".points[" + i + "]"));
        var hub = op.raw("hub") == null ? null : point(op.raw("hub"), where + ".hub");
        yield new SetRoute(id(op, "id", true, where), points, hub);
      }
      case "set_label" ->
          new SetLabelOffset(
              id(op, "id", true, where),
              op.string("label", true, 16),
              op.raw("offset") == null ? null : point(op.raw("offset"), where + ".offset"));
      default -> throw ToolError.invalid(where + ": unknown op '" + kind + "'");
    };
  }

  private static Point point(Object raw, String where) {
    var a = Args.of(raw, where, Set.of("x", "y"));
    return new Point(a.decimal("x", true), a.decimal("y", true));
  }

  private StereotypeId stereotype(Args op, String where) {
    var text = op.string("stereotype", true, 300);
    StereotypeId id;
    try {
      id = StereotypeId.parse(text);
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(where + ".stereotype: " + e.getMessage());
    }
    if (env.stereotype(id).isEmpty())
      throw ToolError.invalid(where + ": " + id + " is not a stereotype of the selected profile");
    return id;
  }

  /** A new ID for the operation's alias (or a fresh one), remembered for later operations. */
  private UUID alias(Args op, String where, StereotypeId stereotype) {
    var name = op.string("alias", false, 100);
    var id = ids.get();
    if (name != null) {
      if (!name.matches("[A-Za-z][A-Za-z0-9_-]{0,99}"))
        throw ToolError.invalid(where + ".alias must start with a letter: A-Z a-z 0-9 _ -");
      if (aliases.putIfAbsent(name, id) != null)
        throw ToolError.invalid(where + ": alias '" + name + "' is already used");
    }
    if (stereotype != null) created.put(id, stereotype);
    return id;
  }

  private UUID id(Args op, String key, boolean required, String where) {
    var raw = op.raw(key);
    if (raw == null) {
      if (required) throw ToolError.invalid(where + ": '" + key + "' is required");
      return null;
    }
    return resolve(raw, where + "." + key);
  }

  private List<UUID> idList(Args op, String where) {
    var list = op.list("ids", true, 500);
    var out = new ArrayList<UUID>();
    for (int i = 0; i < list.size(); i++) out.add(resolve(list.get(i), where + ".ids[" + i + "]"));
    return out;
  }

  private UUID resolve(Object raw, String where) {
    if (!(raw instanceof String text)) throw ToolError.invalid(where + " must be an ID string");
    if (text.startsWith("$")) {
      var id = aliases.get(text.substring(1));
      if (id == null) throw ToolError.invalid(where + ": unknown alias " + text);
      return id;
    }
    return Args.parseId(text, where);
  }

  private StereotypeId stereotypeOf(UUID item, String where) {
    var s = created.get(item);
    if (s != null) return s;
    var own = snapshot.item(item).map(Item::stereotype);
    if (own.isPresent()) return own.get();
    // Another model's item this model references: the edit is refused as read-only
    // (docs/projects.md).
    var foreign = dev.architect.profiles.model.ForeignRefs.of(snapshot).get(item);
    if (foreign != null) return foreign.stereotype();
    throw new ToolError("NOT_FOUND", where + ": no item " + item);
  }

  private SortedMap<String, Value> values(
      StereotypeId stereotype, Map<String, Object> given, String where) {
    var out = new TreeMap<String, Value>();
    if (given == null) return out;
    for (var e : given.entrySet()) {
      var p =
          env.property(stereotype, e.getKey())
              .orElseThrow(
                  () ->
                      ToolError.invalid(
                          where + ": " + stereotype + " has no property '" + e.getKey() + "'"));
      out.put(e.getKey(), decode(p, e.getValue(), where + "." + e.getKey()));
    }
    return out;
  }

  /** The value for {@code path}: a whole property, one list member, or a structure field. */
  private Value valueAt(StereotypeId stereotype, ValuePath path, Object raw, String where) {
    var p =
        env.property(stereotype, path.key())
            .orElseThrow(
                () ->
                    ToolError.invalid(
                        where + ": " + stereotype + " has no property '" + path.key() + "'"));
    var segments = path.segments();
    boolean member = false;
    for (var segment : segments.subList(1, segments.size())) {
      if (segment instanceof Integer) {
        member = true;
        continue;
      }
      if (!(p.type() instanceof ValueType.Structure s))
        throw ToolError.invalid(where + ": " + p.key() + " has no fields");
      var field = (String) segment;
      p = s.field(field).orElseThrow(() -> ToolError.invalid(where + ": no field '" + field + "'"));
      member = false;
    }
    try {
      var json = substitute(Json.nativeValue(raw));
      return member
          ? ValueCodec.decodeOne(p.type(), json, where)
          : ValueCodec.decode(p, json, where);
    } catch (ValueFormatException e) {
      throw ToolError.invalid(e.getMessage());
    }
  }

  private Value decode(PropertyDescriptor p, Object raw, String where) {
    try {
      return ValueCodec.decode(p, substitute(Json.nativeValue(raw)), where);
    } catch (ValueFormatException e) {
      throw ToolError.invalid(e.getMessage());
    }
  }

  /** Replaces {@code "$alias"} strings by the alias's ID, at any depth. */
  private JsonValue substitute(JsonValue json) {
    return switch (json) {
      case JsonValue.JsonString s
          when s.value().startsWith("$") && aliases.containsKey(s.value().substring(1)) ->
          new JsonValue.JsonString(aliases.get(s.value().substring(1)).toString());
      case JsonValue.JsonObject o -> {
        var members = new LinkedHashMap<String, JsonValue>();
        o.members().forEach((k, v) -> members.put(k, substitute(v)));
        yield new JsonValue.JsonObject(members);
      }
      case JsonValue.JsonArray a ->
          new JsonValue.JsonArray(a.elements().stream().map(this::substitute).toList());
      default -> json;
    };
  }
}
