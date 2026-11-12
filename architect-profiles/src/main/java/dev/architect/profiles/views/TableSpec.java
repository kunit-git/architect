package dev.architect.profiles.views;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.DiagramType.Column;
import java.util.*;

/**
 * The configuration of one table, kept with its diagram as the extension {@value ViewSpecs#TABLE}:
 * the scope whose elements are rows (null: the diagram's owner), whether nested elements are
 * included, the row element types, whether elements of their subtypes are rows too (otherwise a
 * concrete row type takes only its own elements), the columns, and the text of custom cells by row
 * element and column ID.
 */
public record TableSpec(
    UUID scope,
    boolean recursive,
    Set<StereotypeId> rowTypes,
    boolean subtypes,
    List<Column> columns,
    SortedMap<UUID, SortedMap<String, String>> cells) {
  public TableSpec {
    rowTypes = Collections.unmodifiableSortedSet(new TreeSet<>(rowTypes));
    columns = List.copyOf(columns);
    var copy = new TreeMap<UUID, SortedMap<String, String>>();
    if (cells != null)
      cells.forEach(
          (row, values) -> {
            var v = new TreeMap<String, String>();
            values.forEach(
                (k, t) -> {
                  if (t != null && !t.isEmpty()) v.put(k, t);
                });
            if (!v.isEmpty()) copy.put(row, Collections.unmodifiableSortedMap(v));
          });
    cells = Collections.unmodifiableSortedMap(copy);
  }

  /** The scope rows are taken from: the stored one, else {@code owner}. */
  public UUID scopeOr(UUID owner) {
    return scope == null ? owner : scope;
  }

  /** The text of custom column {@code column} for {@code row}, empty if none. */
  public String cell(UUID row, String column) {
    var values = cells.get(row);
    return values == null ? "" : values.getOrDefault(column, "");
  }

  public TableSpec withScope(UUID newScope, boolean newRecursive) {
    return new TableSpec(newScope, newRecursive, rowTypes, subtypes, columns, cells);
  }

  public TableSpec withRowTypes(Set<StereotypeId> types) {
    return new TableSpec(scope, recursive, types, subtypes, columns, cells);
  }

  /** A copy with {@code newColumns}; cells of columns no longer present are dropped. */
  public TableSpec withColumns(List<Column> newColumns) {
    var ids = new HashSet<String>();
    for (var c : newColumns) ids.add(c.id());
    var kept = new TreeMap<UUID, SortedMap<String, String>>();
    cells.forEach(
        (row, values) -> {
          var v = new TreeMap<>(values);
          v.keySet().retainAll(ids);
          kept.put(row, v);
        });
    return new TableSpec(scope, recursive, rowTypes, subtypes, newColumns, kept);
  }

  public TableSpec withSubtypes(boolean newSubtypes) {
    return new TableSpec(scope, recursive, rowTypes, newSubtypes, columns, cells);
  }

  /** A copy with the cell set, or removed when {@code text} is empty. */
  public TableSpec withCell(UUID row, String column, String text) {
    var copy = new TreeMap<UUID, SortedMap<String, String>>(cells);
    var values = new TreeMap<>(copy.getOrDefault(row, new TreeMap<>()));
    if (text == null || text.isEmpty()) values.remove(column);
    else values.put(column, text);
    copy.put(row, values);
    return new TableSpec(scope, recursive, rowTypes, subtypes, columns, copy);
  }

  /** A copy keeping only the cells of rows {@code keep} accepts. */
  public TableSpec retainRows(java.util.function.Predicate<UUID> keep) {
    var copy = new TreeMap<UUID, SortedMap<String, String>>(cells);
    copy.keySet().removeIf(keep.negate());
    return new TableSpec(scope, recursive, rowTypes, subtypes, columns, copy);
  }

  public Optional<Column> column(String id) {
    return columns.stream().filter(c -> c.id().equals(id)).findFirst();
  }
}
