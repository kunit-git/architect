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
 * reference properties). Aliases are resolved to fresh server-generated IDs each time the batch is
 * built, so a preview's IDs are illustrative and the applied IDs are returned in {@code ids}.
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
          given.forEach((name, value) -> properties.put(name, value(kind, name, value)));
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
              where + ": " + e.getMessage() + "; use ClassDiagram or ComponentDiagram");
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
            (name, value) ->
                commands.add(
                    new SetProperty(id, name, kind == null ? value : value(kind, name, value))));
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
      default ->
          throw ToolError.invalid(
              where
                  + ": unknown op '"
                  + op
                  + "'; use create, create_diagram, update, rename, move, change_end, duplicate,"
                  + " delete, set_extension or rebalance_order");
    }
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
        case REFERENCE, REFERENCE_OR_NULL ->
            resolve(string(value, what), "property '" + name + "'");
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
