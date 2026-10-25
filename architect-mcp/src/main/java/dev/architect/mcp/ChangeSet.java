package dev.architect.mcp;

import dev.architect.commands.*;
import dev.architect.model.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Translates the typed operations of {@code preview_change_set} and {@code apply_change_set} into
 * engine commands. Every operation goes through the same commands as desktop edits.
 *
 * <p>An operation that creates something may declare an {@code alias}; later operations of the same
 * batch refer to it as {@code "$alias"} wherever an ID is expected (owners, targets, siblings and
 * reference properties, and the tag of a tagged value property, {@code values[$alias]}). Aliases
 * are resolved to fresh server-generated IDs each time the batch is built, so a preview's IDs are
 * illustrative and the applied IDs are returned in {@code ids}.
 */
final class ChangeSet {
  static final int MAX_OPERATIONS = 200;
  private static final Pattern ALIAS = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");

  /**
   * @param commands the commands, in operation order
   * @param aliases alias to generated ID, in declaration order
   * @param deletes true if any operation deletes something (apply then requires a preview token)
   */
  record Built(List<Command> commands, Map<String, UUID> aliases, boolean deletes) {}

  private final ModelState state;
  private final Supplier<UUID> ids;
  private final Map<String, UUID> aliases = new LinkedHashMap<>();
  private final Map<UUID, ElementKind> createdKinds = new HashMap<>();
  private final Set<UUID> createdDiagrams = new HashSet<>();
  private final List<Command> commands = new ArrayList<>();
  private boolean deletes;
  private String where;

  private ChangeSet(ModelState state, Supplier<UUID> ids) {
    this.state = state;
    this.ids = ids;
  }

  /**
   * @throws ToolError {@code INVALID_ARGUMENT} for malformed operations; model rules are checked
   *     later by the command engine
   */
  static Built build(List<?> operations, ModelState state, Supplier<UUID> ids) {
    if (operations.isEmpty()) throw ToolError.invalid("'operations' must not be empty");
    if (operations.size() > MAX_OPERATIONS)
      throw ToolError.invalid("At most " + MAX_OPERATIONS + " operations per change set");
    var set = new ChangeSet(state, ids);
    for (int i = 0; i < operations.size(); i++) {
      set.where = "operations[" + i + "]";
      set.add(operations.get(i));
    }
    return new Built(List.copyOf(set.commands), Map.copyOf(set.aliases), set.deletes);
  }

  private void add(Object operation) {
    if (!(operation instanceof Map<?, ?> map) || !(map.get("op") instanceof String op))
      throw ToolError.invalid(where + " must be an object with a string 'op'");
    switch (op) {
      case "create" -> {
        var a = args(operation, "alias", "kind", "ownerId", "properties", "placement");
        var kind = kind(a.string("kind", true, 64));
        var owner = ref(a, "ownerId", true);
        var id = declare(a);
        createdKinds.put(id, kind);
        var properties = new LinkedHashMap<String, Object>();
        var given = a.object("properties", false);
        if (given != null)
          given.forEach(
              (name, value) -> {
                var resolved = propertyName(name);
                properties.put(resolved, value(kind, resolved, value));
              });
        commands.add(new CreateElement(id, kind, owner, properties, placement(a)));
      }
      case "create_diagram" -> {
        var a = args(operation, "alias", "ownerId", "diagramKind", "name");
        var owner = ref(a, "ownerId", true);
        DiagramKind kind;
        try {
          kind = DiagramKind.fromJson(a.string("diagramKind", true, 64));
        } catch (IllegalArgumentException e) {
          throw ToolError.invalid(
              where
                  + ": "
                  + e.getMessage()
                  + "; use "
                  + String.join(
                      ", ",
                      Arrays.stream(DiagramKind.values()).map(DiagramKind::jsonName).toList()));
        }
        var id = declare(a);
        createdDiagrams.add(id);
        commands.add(new CreateDiagram(id, owner, kind, a.string("name", true, 1000)));
      }
      case "update" -> {
        var a = args(operation, "id", "properties");
        var id = ref(a, "id", true);
        var properties = a.object("properties", true);
        if (properties.isEmpty())
          throw ToolError.invalid(where + ": 'properties' must not be empty");
        var kind = kindOf(id);
        properties.forEach(
            (name, value) -> {
              var resolved = propertyName(name);
              commands.add(
                  new SetProperty(
                      id, resolved, kind == null ? value : value(kind, resolved, value)));
            });
      }
      case "rename" -> {
        var a = args(operation, "id", "name");
        commands.add(new Rename(ref(a, "id", true), a.string("name", true, 1000)));
      }
      case "move" -> {
        var a = args(operation, "id", "ownerId", "placement");
        if (!a.has("ownerId") && !a.has("placement"))
          throw ToolError.invalid(where + ": 'move' needs 'ownerId', 'placement' or both");
        commands.add(new Move(ref(a, "id", true), ref(a, "ownerId", false), placement(a)));
      }
      case "change_end" -> {
        var a = args(operation, "id", "end", "targetId");
        var end =
            switch (a.string("end", true, 16)) {
              case "source" -> ChangeEnd.End.SOURCE;
              case "target" -> ChangeEnd.End.TARGET;
              default -> throw ToolError.invalid(where + ": 'end' must be source or target");
            };
        commands.add(new ChangeEnd(ref(a, "id", true), end, ref(a, "targetId", true)));
      }
      case "duplicate" -> {
        var a = args(operation, "id", "ownerId");
        commands.add(new Duplicate(ref(a, "id", true), ref(a, "ownerId", false)));
      }
      case "delete" -> {
        var a = args(operation, "ids");
        var targets = new TreeSet<UUID>();
        for (var item : a.list("ids", true, 1000)) {
          if (!(item instanceof String s))
            throw ToolError.invalid(where + ": 'ids' must be strings");
          targets.add(resolve(s, "'ids'"));
        }
        deletes = true;
        commands.add(new Delete(targets));
      }
      case "set_extension" -> {
        var a = args(operation, "id", "key", "value");
        var key = a.string("key", true, 200);
        var value = a.raw("value");
        commands.add(
            new SetExtension(
                ref(a, "id", true), key, value == null ? null : Json.nativeValue(value)));
      }
      case "rebalance_order" -> {
        var a = args(operation, "ownerId", "kind");
        commands.add(new RebalanceOrder(ref(a, "ownerId", true), kind(a.string("kind", true, 64))));
      }
      case "add_node" -> {
        var a =
            args(
                operation,
                "alias",
                "diagramId",
                "elementId",
                "parentId",
                "x",
                "y",
                "width",
                "height");
        var diagram = ref(a, "diagramId", true);
        var element = ref(a, "elementId", true);
        var parent = ref(a, "parentId", false);
        var position = new Point(a.decimal("x", true), a.decimal("y", true));
        var width = a.decimal("width", false);
        var height = a.decimal("height", false);
        if ((width == null) != (height == null))
          throw ToolError.invalid(where + ": give both 'width' and 'height', or neither");
        commands.add(new AddNode(declare(a), diagram, element, parent, position, width, height));
      }
      case "add_edge" -> {
        var a =
            args(
                operation,
                "alias",
                "diagramId",
                "relationshipId",
                "sourceId",
                "targetId",
                "points");
        var diagram = ref(a, "diagramId", true);
        var relationship = ref(a, "relationshipId", true);
        var source = ref(a, "sourceId", true);
        var target = ref(a, "targetId", true);
        var points = points(a, false);
        commands.add(new AddEdge(declare(a), diagram, relationship, source, target, points));
      }
      case "move_views" -> {
        var a = args(operation, "ids", "dx", "dy");
        var targets = new TreeSet<UUID>();
        for (var item : a.list("ids", true, 1000)) {
          if (!(item instanceof String s))
            throw ToolError.invalid(where + ": 'ids' must be strings");
          targets.add(resolve(s, "'ids'"));
        }
        commands.add(new MoveViews(targets, a.decimal("dx", true), a.decimal("dy", true)));
      }
      case "set_bounds" -> {
        var a = args(operation, "id", "x", "y", "width", "height");
        var id = ref(a, "id", true);
        try {
          commands.add(
              new SetBounds(
                  id,
                  new Bounds(
                      a.decimal("x", true),
                      a.decimal("y", true),
                      a.decimal("width", true),
                      a.decimal("height", true))));
        } catch (IllegalArgumentException e) {
          throw ToolError.invalid(where + ": " + e.getMessage());
        }
      }
      case "set_parent" -> {
        var a = args(operation, "id", "parentId");
        if (!a.has("parentId"))
          throw ToolError.invalid(where + ": 'set_parent' needs 'parentId' (null: top level)");
        commands.add(new SetParent(ref(a, "id", true), ref(a, "parentId", false)));
      }
      case "set_route" -> {
        var a = args(operation, "id", "points");
        commands.add(new SetRoute(ref(a, "id", true), points(a, true)));
      }
      case "set_style" -> {
        var a = args(operation, "id", "fillColor", "lineColor", "textColor");
        var id = ref(a, "id", true);
        try {
          commands.add(
              new SetStyle(
                  id,
                  new Style(
                      a.string("fillColor", false, 7),
                      a.string("lineColor", false, 7),
                      a.string("textColor", false, 7))));
        } catch (IllegalArgumentException e) {
          throw ToolError.invalid(where + ": " + e.getMessage());
        }
      }
      default ->
          throw ToolError.invalid(
              where
                  + ": unknown op '"
                  + op
                  + "'; use create, create_diagram, update, rename, move, change_end, duplicate,"
                  + " delete, set_extension, rebalance_order, add_node, add_edge, move_views,"
                  + " set_bounds, set_parent, set_route or set_style");
    }
  }

  /** Bend points: an array of at most 100 {@code {x, y}} objects; absent means none. */
  private List<Point> points(Args a, boolean required) {
    var items = a.list("points", false, 100);
    if (items == null) {
      if (required) throw ToolError.invalid(where + ": 'points' is required (use [] for none)");
      return List.of();
    }
    var out = new ArrayList<Point>();
    for (int i = 0; i < items.size(); i++) {
      var p = Args.of(items.get(i), where + ".points[" + i + "]", Set.of("x", "y"));
      out.add(new Point(p.decimal("x", true), p.decimal("y", true)));
    }
    return out;
  }

  private Args args(Object operation, String... allowed) {
    var keys = new HashSet<>(List.of(allowed));
    keys.add("op");
    return Args.of(operation, where, keys);
  }

  private UUID declare(Args a) {
    var alias = a.string("alias", false, 64);
    var id = freshId();
    if (alias == null) return id;
    if (!ALIAS.matcher(alias).matches())
      throw ToolError.invalid(where + ": alias must match " + ALIAS.pattern());
    if (aliases.putIfAbsent(alias, id) != null)
      throw ToolError.invalid(where + ": alias '" + alias + "' is already declared");
    return id;
  }

  private UUID freshId() {
    for (int attempt = 0; attempt < 100; attempt++) {
      var id = ids.get();
      var snapshot = state.snapshot();
      if (!snapshot.elements().containsKey(id)
          && !snapshot.diagrams().containsKey(id)
          && !snapshot.nodes().containsKey(id)
          && !snapshot.edges().containsKey(id)
          && state.index().associationOfEnd(id).isEmpty()
          && !aliases.containsValue(id)) return id;
    }
    throw new IllegalStateException("The ID generator keeps returning IDs that are in use");
  }

  private UUID ref(Args a, String key, boolean required) {
    var text = a.string(key, required, 65);
    return text == null ? null : resolve(text, "'" + key + "'");
  }

  /** A UUID, or {@code $alias} of an earlier operation. */
  /** A property name with an alias in a tagged value's key, {@code values[$t]}, resolved. */
  private String propertyName(String name) {
    if (!name.startsWith("values[$") || !name.endsWith("]")) return name;
    return ElementProperties.tagValueProperty(
        resolve(name.substring(7, name.length() - 1), "property '" + name + "'"));
  }

  private UUID resolve(String text, String what) {
    if (text.startsWith("$")) {
      var id = aliases.get(text.substring(1));
      if (id == null)
        throw ToolError.invalid(
            where
                + ": "
                + what
                + " refers to undeclared alias '"
                + text
                + "' (declare it earlier)");
      return id;
    }
    return Args.parseId(text, where + ": " + what);
  }

  private ElementKind kind(String text) {
    try {
      var kind = ElementKind.fromJson(text);
      if (kind == ElementKind.MODEL)
        throw new IllegalArgumentException("A model cannot be created");
      return kind;
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(where + ": " + e.getMessage());
    }
  }

  /** The kind of an existing or earlier-created element; null for diagrams and unknown IDs. */
  private ElementKind kindOf(UUID id) {
    if (createdDiagrams.contains(id)) return null;
    var created = createdKinds.get(id);
    if (created != null) return created;
    return state.snapshot().element(id).map(Element::kind).orElse(null);
  }

  private Placement placement(Args a) {
    var p = a.object("placement", false);
    if (p == null) return null;
    var args = new Args(p, where + ".placement", Set.of("anchor", "siblingId"));
    var anchor = args.string("anchor", true, 16);
    var sibling =
        args.has("siblingId") ? resolve(args.string("siblingId", true, 65), "'siblingId'") : null;
    try {
      return new Placement(Placement.Anchor.valueOf(anchor.toUpperCase(Locale.ROOT)), sibling);
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(
          where + ".placement: use anchor start or end, or before/after with a siblingId");
    }
  }

  /**
   * A JSON argument as the property's value type. Unknown properties are passed through so the
   * engine reports them with its own code.
   */
  private Object value(ElementKind kind, String name, Object value) {
    var property = ElementProperties.find(kind, name);
    if (property.isEmpty()) return value;
    var type = property.get().type();
    var what = where + ": property '" + name + "'";
    if (value == null) {
      if (!type.nullable()) throw ToolError.invalid(what + " must not be null");
      return null;
    }
    try {
      return switch (type) {
        case NAME, OPTIONAL_NAME, TEXT, TEXT_OR_NULL -> string(value, what);
        case BOOLEAN -> {
          if (!(value instanceof Boolean b))
            throw ToolError.invalid(what + " must be true or false");
          yield b;
        }
        case VISIBILITY -> Visibility.fromJson(string(value, what));
        case MULTIPLICITY -> Multiplicity.parse(string(value, what));
        case DIRECTION -> ParameterDirection.fromJson(string(value, what));
        case AGGREGATION -> Aggregation.fromJson(string(value, what));
        case PSEUDOSTATE_KIND -> PseudostateKind.fromJson(string(value, what));
        case MESSAGE_SORT -> MessageSort.fromJson(string(value, what));
        case INTERACTION_OPERATOR -> InteractionOperator.fromJson(string(value, what));
        case REFERENCE, REFERENCE_OR_NULL ->
            resolve(string(value, what), "property '" + name + "'");
        case METACLASSES -> {
          if (!(value instanceof List<?> list))
            throw ToolError.invalid(what + " must be an array of element kind names");
          var kinds = new LinkedHashSet<ElementKind>();
          for (var item : list) kinds.add(ElementKind.fromJson(string(item, what + " item")));
          yield kinds;
        }
      };
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(what + ": " + e.getMessage());
    }
  }

  private static String string(Object value, String what) {
    if (value instanceof String s) return s;
    throw ToolError.invalid(what + " must be a string");
  }
}
