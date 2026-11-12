package dev.architect.profiles.views;

import dev.architect.model.Diagnostic;
import dev.architect.model.Extensions;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.DiagramType.Column;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;
import java.util.function.Function;

/**
 * Reads and writes the configuration of tables and matrices, which their diagrams keep as the
 * extensions {@value #TABLE} and {@value #MATRIX} (docs/format-v2.md). A diagram without the
 * extension shows its type's presets, scoped to its owner.
 */
public final class ViewSpecs {
  public static final String TABLE = "architect:table";
  public static final String MATRIX = "architect:matrix";

  private ViewSpecs() {}

  // ---------------------------------------------------------------- presets

  /** The table a new diagram of {@code type} starts with: its presets, scoped to its owner. */
  public static TableSpec preset(DiagramType.Table t) {
    return new TableSpec(null, t.recursive(), t.rowTypes(), false, t.columns(), null);
  }

  public static MatrixSpec preset(DiagramType.Matrix m) {
    return new MatrixSpec(
        new MatrixSpec.Axis(null, m.recursive(), m.rowTypes()),
        new MatrixSpec.Axis(null, m.recursive(), m.columnTypes()),
        m.relationships());
  }

  /** The table {@code d} shows: its stored configuration, else its type's presets. */
  public static TableSpec table(Diagram d, DiagramType type) {
    var json = d.extensions().values().get(TABLE);
    if (json != null)
      try {
        return decodeTable(json);
      } catch (IllegalArgumentException e) {
        // Reported by check(); shown with the presets meanwhile.
      }
    return type.table() == null
        ? new TableSpec(null, false, Set.of(), false, List.of(), null)
        : preset(type.table());
  }

  /** The matrix {@code d} shows: its stored configuration, else its type's presets. */
  public static MatrixSpec matrix(Diagram d, DiagramType type) {
    var json = d.extensions().values().get(MATRIX);
    if (json != null)
      try {
        return decodeMatrix(json);
      } catch (IllegalArgumentException e) {
        // Reported by check().
      }
    return type.matrix() == null
        ? new MatrixSpec(
            new MatrixSpec.Axis(null, false, Set.of()),
            new MatrixSpec.Axis(null, false, Set.of()),
            List.of())
        : preset(type.matrix());
  }

  /** A copy of {@code d} keeping {@code spec}. */
  public static Diagram with(Diagram d, TableSpec spec) {
    return withExtension(d, TABLE, encode(spec));
  }

  public static Diagram with(Diagram d, MatrixSpec spec) {
    return withExtension(d, MATRIX, encode(spec));
  }

  private static Diagram withExtension(Diagram d, String key, JsonValue value) {
    var values = new TreeMap<>(d.extensions().values());
    values.put(key, value);
    return new Diagram(d.id(), d.ownerId(), d.type(), d.name(), Extensions.of(values));
  }

  // ---------------------------------------------------------------- JSON

  public static JsonValue encode(TableSpec t) {
    var o = new LinkedHashMap<String, JsonValue>();
    if (t.scope() != null) o.put("scope", new JsonString(t.scope().toString()));
    o.put("recursive", new JsonBoolean(t.recursive()));
    o.put("rowTypes", ids(t.rowTypes()));
    if (t.subtypes()) o.put("subtypes", new JsonBoolean(true));
    o.put("columns", new JsonArray(t.columns().stream().map(ViewSpecs::encode).toList()));
    if (!t.cells().isEmpty()) {
      var cells = new LinkedHashMap<String, JsonValue>();
      t.cells()
          .forEach(
              (row, values) -> {
                var v = new LinkedHashMap<String, JsonValue>();
                values.forEach((k, text) -> v.put(k, new JsonString(text)));
                cells.put(row.toString(), new JsonObject(v));
              });
      o.put("cells", new JsonObject(cells));
    }
    return JsonValue.sorted(new JsonObject(o));
  }

  public static JsonValue encode(Column c) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", new JsonString(c.id()));
    o.put("label", new JsonString(c.label()));
    switch (c) {
      case Column.Property p -> o.put("property", new JsonString(p.key()));
      case Column.Related r -> {
        o.put("related", new JsonString(r.relationship().toString()));
        o.put("direction", new JsonString(r.outgoing() ? "outgoing" : "incoming"));
      }
      case Column.Custom ignored -> o.put("custom", new JsonBoolean(true));
    }
    return new JsonObject(o);
  }

  public static JsonValue encode(MatrixSpec m) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("rows", encode(m.rows()));
    o.put("columns", encode(m.columns()));
    o.put(
        "relationships",
        new JsonArray(
            m.relationships().stream()
                .map(r -> (JsonValue) new JsonString(r.toString()))
                .toList()));
    return JsonValue.sorted(new JsonObject(o));
  }

  private static JsonValue encode(MatrixSpec.Axis a) {
    var o = new LinkedHashMap<String, JsonValue>();
    if (a.scope() != null) o.put("scope", new JsonString(a.scope().toString()));
    o.put("recursive", new JsonBoolean(a.recursive()));
    o.put("types", ids(a.types()));
    return new JsonObject(o);
  }

  private static JsonArray ids(Collection<StereotypeId> ids) {
    return new JsonArray(ids.stream().map(i -> (JsonValue) new JsonString(i.toString())).toList());
  }

  /** Decodes a table configuration; throws {@link IllegalArgumentException} if malformed. */
  public static TableSpec decodeTable(JsonValue json) {
    var o = object(json, "table");
    var cells = new TreeMap<UUID, SortedMap<String, String>>();
    if (o.get("cells") != null)
      object(o.get("cells"), "cells")
          .forEach(
              (row, values) -> {
                var v = new TreeMap<String, String>();
                object(values, "cells." + row).forEach((k, text) -> v.put(k, string(text, k)));
                cells.put(uuid(row), v);
              });
    var columns = new ArrayList<Column>();
    for (var c : array(o.get("columns"), "columns")) columns.add(decodeColumn(c));
    var ids = new HashSet<String>();
    for (var c : columns)
      if (!ids.add(c.id())) throw new IllegalArgumentException("column " + c.id() + " repeated");
    return new TableSpec(
        optionalUuid(o.get("scope")),
        bool(o.get("recursive")),
        types(o.get("rowTypes"), "rowTypes"),
        bool(o.get("subtypes"), "subtypes"),
        columns,
        cells);
  }

  public static Column decodeColumn(JsonValue json) {
    var o = object(json, "column");
    var id = string(o.get("id"), "id");
    var label = string(o.get("label"), "label");
    if (o.get("property") != null)
      return new Column.Property(id, label, string(o.get("property"), "property"));
    if (o.get("related") != null) {
      var direction = o.get("direction") == null ? "outgoing" : string(o.get("direction"), "dir");
      if (!direction.equals("outgoing") && !direction.equals("incoming"))
        throw new IllegalArgumentException("direction is outgoing or incoming");
      return new Column.Related(
          id,
          label,
          StereotypeId.parse(string(o.get("related"), "related")),
          direction.equals("outgoing"));
    }
    if (o.get("custom") != null) return new Column.Custom(id, label);
    throw new IllegalArgumentException("column " + id + " has no property, related or custom");
  }

  /** Decodes a matrix configuration; throws {@link IllegalArgumentException} if malformed. */
  public static MatrixSpec decodeMatrix(JsonValue json) {
    var o = object(json, "matrix");
    var relationships = new ArrayList<StereotypeId>();
    for (var r : array(o.get("relationships"), "relationships"))
      relationships.add(StereotypeId.parse(string(r, "relationship")));
    return new MatrixSpec(
        axis(o.get("rows"), "rows"), axis(o.get("columns"), "columns"), relationships);
  }

  private static MatrixSpec.Axis axis(JsonValue json, String what) {
    var o = object(json, what);
    return new MatrixSpec.Axis(
        optionalUuid(o.get("scope")), bool(o.get("recursive")), types(o.get("types"), what));
  }

  private static Map<String, JsonValue> object(JsonValue json, String what) {
    if (json instanceof JsonObject o) return o.members();
    throw new IllegalArgumentException(what + " is not an object");
  }

  private static List<JsonValue> array(JsonValue json, String what) {
    if (json == null) return List.of();
    if (json instanceof JsonArray a) return a.elements();
    throw new IllegalArgumentException(what + " is not an array");
  }

  private static String string(JsonValue json, String what) {
    if (json instanceof JsonString s) return s.value();
    throw new IllegalArgumentException(what + " is not a string");
  }

  private static boolean bool(JsonValue json) {
    return bool(json, "recursive");
  }

  private static boolean bool(JsonValue json, String what) {
    if (json == null) return false;
    if (json instanceof JsonBoolean b) return b.value();
    throw new IllegalArgumentException(what + " is not a boolean");
  }

  private static UUID optionalUuid(JsonValue json) {
    return json == null ? null : uuid(string(json, "scope"));
  }

  private static UUID uuid(String text) {
    try {
      return UUID.fromString(text);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("not an ID: " + text);
    }
  }

  private static Set<StereotypeId> types(JsonValue json, String what) {
    var result = new TreeSet<StereotypeId>();
    for (var t : array(json, what)) result.add(StereotypeId.parse(string(t, what)));
    return result;
  }

  // ---------------------------------------------------------------- remapping

  /**
   * A copy of {@code d}'s view configuration with element IDs mapped by {@code map} (identity for
   * IDs it does not know), for copies of diagrams whose elements were copied too.
   */
  public static Extensions remap(Extensions extensions, Function<UUID, UUID> map) {
    var values = new TreeMap<>(extensions.values());
    var changed = false;
    if (values.get(TABLE) != null) {
      try {
        var t = decodeTable(values.get(TABLE));
        var cells = new TreeMap<UUID, SortedMap<String, String>>();
        t.cells().forEach((row, v) -> cells.put(map.apply(row), v));
        values.put(
            TABLE,
            encode(
                new TableSpec(
                    t.scope() == null ? null : map.apply(t.scope()),
                    t.recursive(),
                    t.rowTypes(),
                    t.subtypes(),
                    t.columns(),
                    cells)));
        changed = true;
      } catch (IllegalArgumentException e) {
        // Left as is; check() reports it.
      }
    }
    if (values.get(MATRIX) != null) {
      try {
        var m = decodeMatrix(values.get(MATRIX));
        values.put(
            MATRIX,
            encode(
                new MatrixSpec(remap(m.rows(), map), remap(m.columns(), map), m.relationships())));
        changed = true;
      } catch (IllegalArgumentException e) {
        // Left as is.
      }
    }
    return changed ? Extensions.of(values) : extensions;
  }

  private static MatrixSpec.Axis remap(MatrixSpec.Axis a, Function<UUID, UUID> map) {
    return a.scope() == null ? a : a.withScope(map.apply(a.scope()), a.recursive());
  }

  // ---------------------------------------------------------------- checks

  /**
   * Problems with the configuration of table or matrix {@code d}: a malformed extension, a scope
   * that is not an element of the model, element types or relationships not in the profile, and
   * columns that no longer fit. They are warnings: the view shows what it can.
   */
  public static List<Diagnostic> check(
      ProfileEnvironment env, ItemLookup model, Diagram d, DiagramType type) {
    var problems = new ArrayList<Diagnostic>();
    var path = "diagrams/" + d.id() + "/diagram.json";
    if (type.isTable()) {
      TableSpec t;
      try {
        var json = d.extensions().values().get(TABLE);
        t = json == null ? table(d, type) : decodeTable(json);
      } catch (IllegalArgumentException e) {
        problems.add(
            Diagnostic.warning(
                "VIEW_INVALID", path, "the table is malformed: " + e.getMessage(), d.id()));
        return problems;
      }
      scope(model, t.scope(), d, path, problems);
      types(env, t.rowTypes(), d, path, problems);
      for (var c : t.columns()) {
        var problem = columnProblem(env, t.rowTypes(), c);
        if (problem != null)
          problems.add(
              Diagnostic.warning(
                  "VIEW_COLUMN_INVALID", path, "column " + c.label() + ": " + problem, d.id()));
      }
    } else if (type.isMatrix()) {
      MatrixSpec m;
      try {
        var json = d.extensions().values().get(MATRIX);
        m = json == null ? matrix(d, type) : decodeMatrix(json);
      } catch (IllegalArgumentException e) {
        problems.add(
            Diagnostic.warning(
                "VIEW_INVALID", path, "the matrix is malformed: " + e.getMessage(), d.id()));
        return problems;
      }
      scope(model, m.rows().scope(), d, path, problems);
      scope(model, m.columns().scope(), d, path, problems);
      types(env, m.rows().types(), d, path, problems);
      types(env, m.columns().types(), d, path, problems);
      for (var r : m.relationships()) {
        if (env.stereotype(r).isEmpty() || env.roles(r).size() < 2)
          problems.add(
              Diagnostic.warning(
                  "VIEW_TYPE_UNKNOWN", path, r + " is not a relationship of the profile", d.id()));
      }
      if (m.relationships().isEmpty())
        problems.add(
            Diagnostic.warning("VIEW_INVALID", path, "the matrix shows no relationship", d.id()));
    }
    return problems;
  }

  /** Why column {@code c} does not fit rows of {@code rowTypes}, or null if it does. */
  public static String columnProblem(ProfileEnvironment env, Set<StereotypeId> rowTypes, Column c) {
    return switch (c) {
      case Column.Property p -> {
        for (var r : rowTypes)
          if (env.stereotype(r).isPresent() && env.property(r, p.key()).isEmpty())
            yield r.name() + " has no property " + p.key();
        yield null;
      }
      case Column.Related r ->
          env.stereotype(r.relationship()).isEmpty() || env.roles(r.relationship()).size() < 2
              ? r.relationship() + " is not a relationship of the profile"
              : null;
      case Column.Custom ignored -> null;
    };
  }

  private static void scope(
      ItemLookup model, UUID scope, Diagram d, String path, List<Diagnostic> problems) {
    if (scope != null && model.item(scope).isEmpty())
      problems.add(
          Diagnostic.warning(
              "VIEW_SCOPE_MISSING", path, "the scope " + scope + " is not in the model", d.id()));
  }

  private static void types(
      ProfileEnvironment env,
      Set<StereotypeId> types,
      Diagram d,
      String path,
      List<Diagnostic> problems) {
    for (var t : types)
      if (env.stereotype(t).isEmpty())
        problems.add(
            Diagnostic.warning("VIEW_TYPE_UNKNOWN", path, t + " is not in the profile", d.id()));
  }
}
