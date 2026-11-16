package dev.architect.profiles.views;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Connections;
import dev.architect.profiles.DiagramType.Column;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.Stereotype;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * Computes what tables and matrices show from the model: their rows (the elements of the chosen
 * types under a scope, in tree order, or for a scope whose stereotype declares {@code viewContent}
 * the elements that property holds), the values of their columns, and the relationships between
 * matrix rows and columns. Nothing is cached; views are recomputed when the model changes.
 */
public final class ViewQuery {
  private final Snapshot snapshot;
  private final Index index;
  private final ProfileEnvironment env;

  public ViewQuery(Snapshot snapshot, Index index) {
    this.snapshot = snapshot;
    this.index = index;
    this.env = snapshot.environment();
  }

  /** Tree order: ordered items by key, then by label and ID. */
  public static Comparator<Item> treeOrder(Snapshot s) {
    return Comparator.comparing((Item i) -> i.order() == null ? "~" : i.order().toString())
        .thenComparing(i -> label(s, i.id()))
        .thenComparing(Item::id);
  }

  /** An item's name, else its stereotype's label; the ID if there is no such item. */
  public static String label(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) return id.toString();
    if (item.get("name").orElse(null) instanceof Value.Text t && !t.value().isBlank())
      return t.value();
    return s.environment()
        .stereotype(item.stereotype())
        .map(Stereotype::label)
        .orElse(item.stereotype().name());
  }

  /**
   * The elements of {@code types} under {@code scope}: its children, or with {@code recursive} all
   * its descendants, depth first in tree order. With {@code subtypes} an element is a row if its
   * type is or specializes one of {@code types}; without, only if its type is one of them or
   * specializes an abstract one of them (a table of UML classes does not list activities, though an
   * activity is a class). Relationships are rows only if one of {@code types} is a relationship
   * type.
   */
  public List<Item> rows(UUID scope, boolean recursive, Set<StereotypeId> types, boolean subtypes) {
    var result = new ArrayList<Item>();
    var scopeItem = scope == null ? null : snapshot.item(scope).orElse(null);
    if (scopeItem == null || types.isEmpty()) return result;
    var order = treeOrder(snapshot);
    // An association is a classifier, but a table of classifiers lists only relationships when a
    // relationship type is asked for.
    var relationships = types.stream().anyMatch(env::isConnection);
    var seen = new HashSet<UUID>();
    var stack = new ArrayDeque<Item>();
    var content = env.viewContent(scopeItem.stereotype()).orElse(null);
    if (content != null) {
      // A view's content: the elements its property holds, in that order (a SysML view's exposed
      // elements), rather than its children.
      var listed = new ArrayList<Item>();
      var value = env.value(snapshot, scopeItem, content).orElse(null);
      if (value instanceof Value.Many m)
        for (var v : m.values())
          if (v instanceof Value.Ref r) snapshot.item(r.target()).ifPresent(listed::add);
      for (int i = listed.size() - 1; i >= 0; i--) stack.push(listed.get(i));
    } else pushChildren(scope, order, stack);
    while (!stack.isEmpty()) {
      var item = stack.pop();
      if (!seen.add(item.id())) continue;
      if (isRowOf(item.stereotype(), types, subtypes)
          && (relationships || !env.isConnection(item.stereotype()))) result.add(item);
      if (recursive) pushChildren(item.id(), order, stack);
    }
    return result;
  }

  private boolean isRowOf(StereotypeId id, Set<StereotypeId> types, boolean subtypes) {
    if (subtypes) return env.isAnyOf(id, types);
    for (var t : types) {
      if (t.equals(id)) return true;
      var abstractType = env.stereotype(t).map(Stereotype::isAbstract).orElse(false);
      if (abstractType && env.isA(id, t)) return true;
    }
    return false;
  }

  private void pushChildren(UUID owner, Comparator<Item> order, Deque<Item> stack) {
    var children = new ArrayList<Item>();
    for (var id : index.children(owner)) snapshot.item(id).ifPresent(children::add);
    children.sort(order.reversed());
    for (var c : children) stack.push(c);
  }

  /** The value a property column shows for {@code row}: stored or derived; empty if none. */
  public Optional<Value> value(Item row, String key) {
    return env.value(snapshot, row, key);
  }

  /**
   * The elements at the other end of the {@code relationship} connections {@code row} takes part
   * in, as their source (first role) when {@code outgoing}, else as a target; in tree order.
   */
  public List<Item> related(Item row, StereotypeId relationship, boolean outgoing) {
    var result = new LinkedHashSet<UUID>();
    for (var use : index.ends(row.id())) {
      var connection = snapshot.item(use.connection()).orElse(null);
      if (connection == null || !env.isA(connection.stereotype(), relationship)) continue;
      var roles = env.roles(connection.stereotype());
      if (roles.isEmpty()) continue;
      var first = roles.getFirst().id();
      var rowIsSource = use.end().role().equals(first);
      if (rowIsSource != outgoing) continue;
      for (var end : Connections.ends(env, connection)) {
        var endIsSource = end.role().equals(first);
        if (endIsSource == rowIsSource) continue;
        result.add(end.target());
      }
    }
    var items = new ArrayList<Item>();
    for (var id : result) snapshot.item(id).ifPresent(items::add);
    items.sort(treeOrder(snapshot));
    return items;
  }

  /** The text a column shows for {@code row}: one line, values joined with ", ". */
  public String text(TableSpec table, Item row, Column column) {
    return switch (column) {
      case Column.Property p -> value(row, p.key()).map(this::text).orElse("");
      case Column.Related r ->
          String.join(
              ", ",
              related(row, r.relationship(), r.outgoing()).stream()
                  .map(i -> label(snapshot, i.id()))
                  .toList());
      case Column.Custom c -> table.cell(row.id(), c.id());
    };
  }

  /** A value as one line of text: references by their target's label. */
  public String text(Value v) {
    return switch (v) {
      case Value.Text t -> t.value();
      case Value.Bool b -> b.value() ? "true" : "false";
      case Value.Int i -> i.value().toString();
      case Value.Decimal d -> d.value().toPlainString();
      case Value.Literal l -> l.name();
      case Value.Ref r -> label(snapshot, r.target());
      case Value.Many m -> String.join(", ", m.values().stream().map(this::text).toList());
      case Value.Struct s ->
          String.join(" ", s.fields().values().stream().map(this::text).toList());
    };
  }

  /** A matrix's rows, columns and the relationships in each cell. */
  public record Grid(List<Item> rows, List<Item> columns, Map<Cell, List<UUID>> cells) {
    public Grid {
      rows = List.copyOf(rows);
      columns = List.copyOf(columns);
      cells = Map.copyOf(cells);
    }

    /** The relationships from {@code row} to {@code column}; empty if none. */
    public List<UUID> at(UUID row, UUID column) {
      return cells.getOrDefault(new Cell(row, column), List.of());
    }
  }

  public record Cell(UUID row, UUID column) {}

  /** What {@code matrix} shows; scopes left out are {@code owner}. */
  public Grid matrix(MatrixSpec matrix, UUID owner) {
    var rows =
        rows(matrix.rows().scopeOr(owner), matrix.rows().recursive(), matrix.rows().types(), true);
    var columns =
        rows(
            matrix.columns().scopeOr(owner),
            matrix.columns().recursive(),
            matrix.columns().types(),
            true);
    var columnIds = new HashSet<UUID>();
    for (var c : columns) columnIds.add(c.id());
    var cells = new HashMap<Cell, List<UUID>>();
    for (var row : rows)
      for (var use : index.ends(row.id())) {
        var connection = snapshot.item(use.connection()).orElse(null);
        if (connection == null) continue;
        if (matrix.relationships().stream().noneMatch(r -> env.isA(connection.stereotype(), r)))
          continue;
        var roles = env.roles(connection.stereotype());
        var first = roles.getFirst().id();
        if (!use.end().role().equals(first)) continue;
        for (var end : Connections.ends(env, connection)) {
          if (end.role().equals(first) || !columnIds.contains(end.target())) continue;
          var list =
              cells.computeIfAbsent(new Cell(row.id(), end.target()), k -> new ArrayList<>());
          if (!list.contains(connection.id())) list.add(connection.id());
        }
      }
    return new Grid(rows, columns, cells);
  }

  /**
   * The relationship a new cell from {@code row} to {@code column} creates: the first of {@code
   * relationships} that is concrete and accepts both, or empty.
   */
  public Optional<StereotypeId> creatable(List<StereotypeId> relationships, Item row, Item column) {
    for (var general : relationships) {
      var candidates = new ArrayList<StereotypeId>();
      if (env.stereotype(general).filter(st -> !st.isAbstract()).isPresent())
        candidates.add(general);
      for (var r : env.concrete(Set.of(general))) if (!r.equals(general)) candidates.add(r);
      for (var r : candidates) {
        var roles = env.roles(r);
        if (roles.size() < 2) continue;
        if (Connections.eligible(env, r, roles.get(0).id(), row.stereotype())
            && Connections.eligible(env, r, roles.get(1).id(), column.stereotype()))
          return Optional.of(r);
      }
    }
    return Optional.empty();
  }

  /**
   * The contents of table or matrix {@code d} as CSV: a table's columns with one line per row
   * element; a matrix's column elements with one line per row element and the number of
   * relationships in each cell (empty for none).
   */
  public String csv(
      dev.architect.model.generic.Diagram d, dev.architect.profiles.DiagramType type) {
    if (!type.isTable() && !type.isMatrix())
      throw new IllegalArgumentException(d.name() + " is a " + type.kind() + ", not a table");
    if (type.isTable()) {
      var t = ViewSpecs.table(d, type);
      var header = new ArrayList<String>();
      for (var c : t.columns()) header.add(c.label());
      var lines = new ArrayList<List<String>>();
      for (var row : rows(t.scopeOr(d.ownerId()), t.recursive(), t.rowTypes(), t.subtypes())) {
        var line = new ArrayList<String>();
        for (var c : t.columns()) line.add(text(t, row, c));
        lines.add(line);
      }
      return csv(header, lines);
    }
    var grid = matrix(ViewSpecs.matrix(d, type), d.ownerId());
    var header = new ArrayList<String>();
    header.add("");
    for (var c : grid.columns()) header.add(label(snapshot, c.id()));
    var lines = new ArrayList<List<String>>();
    for (var r : grid.rows()) {
      var line = new ArrayList<String>();
      line.add(label(snapshot, r.id()));
      for (var c : grid.columns()) {
        var n = grid.at(r.id(), c.id()).size();
        line.add(n == 0 ? "" : String.valueOf(n));
      }
      lines.add(line);
    }
    return csv(header, lines);
  }

  /** Rows and columns as CSV (RFC 4180), with a header row. */
  public static String csv(List<String> header, List<List<String>> rows) {
    var out = new StringBuilder();
    line(out, header);
    for (var r : rows) line(out, r);
    return out.toString();
  }

  private static void line(StringBuilder out, List<String> cells) {
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) out.append(',');
      var c = cells.get(i) == null ? "" : cells.get(i);
      if (c.contains(",") || c.contains("\"") || c.contains("\n") || c.contains("\r"))
        out.append('"').append(c.replace("\"", "\"\"")).append('"');
      else out.append(c);
    }
    out.append("\r\n");
  }
}
