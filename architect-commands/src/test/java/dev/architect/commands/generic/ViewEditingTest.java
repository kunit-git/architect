package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.model.Bounds;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.profiles.views.ViewQuery;
import dev.architect.profiles.views.ViewSpecs;
import dev.architect.testkit.Ids;
import dev.architect.testkit.TestProfiles;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Tables and matrices are diagrams of a non-graphical kind: created with their type's presets,
 * configured with {@link SetViewSpec}, holding custom cells, toggling relationships from matrix
 * cells, copied with their elements, and never given shapes.
 */
class ViewEditingTest {
  static final String S = TestProfiles.SERVICES;
  static final ProfileEnvironment ENV =
      TestProfiles.services(
          files -> {
            var manifest = files.get("profile.json");
            files.put(
                "profile.json",
                manifest.replace(
                    "\"diagrams/service-map.json\"",
                    "\"diagrams/service-map.json\", \"diagrams/service-table.json\","
                        + " \"diagrams/dependency-matrix.json\""));
            files.put(
                "diagrams/service-table.json",
                """
                {"id": "ServiceTable", "label": "Service table", "kind": "table",
                 "owners": ["Landscape", "Team"],
                 "table": {"rowTypes": ["Service"], "recursive": true, "columns": [
                   {"id": "name", "label": "Name", "property": "name"},
                   {"id": "tier", "label": "Tier", "property": "tier"},
                   {"id": "dependsOn", "label": "Depends on", "related": "DependsOn"},
                   {"id": "usedBy", "label": "Used by", "related": "DependsOn",
                    "direction": "incoming"},
                   {"id": "remarks", "label": "Remarks", "custom": true}]}}
                """);
            files.put(
                "diagrams/dependency-matrix.json",
                """
                {"id": "DependencyMatrix", "label": "Dependency matrix", "kind": "matrix",
                 "owners": ["Landscape", "Team"],
                 "matrix": {"rowTypes": ["Service"], "columnTypes": ["Service"],
                   "relationships": ["DependsOn"], "recursive": true}}
                """);
            return files;
          },
          Capabilities.none());
  static final UUID MODEL = Ids.of("views-model");

  final Editor editor =
      new Editor(Snapshot.create(MODEL, "Landscape", ENV), Ids.seeded(7), 100, Map.of());

  static StereotypeId s(String name) {
    return new StereotypeId(S, name);
  }

  UUID create(String stereotype, UUID owner, String name) {
    return editor
        .execute(new CreateItem(s(stereotype), owner, Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  UUID view(String type, UUID owner, String name) {
    return editor
        .execute(new CreateDiagram(new DiagramTypeId(S, type), owner, name))
        .created()
        .getFirst();
  }

  Snapshot snapshot() {
    return editor.state().snapshot();
  }

  ViewQuery query() {
    return new ViewQuery(snapshot(), editor.state().index());
  }

  @Test
  void aNewTableKeepsItsPresetsAndShowsTheServicesUnderItsOwner() {
    var team = create("Team", MODEL, "Payments");
    var api = create("Service", team, "api");
    var db = create("Service", team, "db");
    editor.execute(CreateConnection.between(ENV, s("DependsOn"), api, db));
    var table = view("ServiceTable", MODEL, "Services");
    var d = snapshot().diagrams().get(table);
    var type = ENV.diagramType(d.type()).orElseThrow();
    assertTrue(d.extensions().values().containsKey(ViewSpecs.TABLE), "the presets are copied");
    var spec = ViewSpecs.table(d, type);
    assertEquals(ViewSpecs.preset(type.table()), spec);

    var q = query();
    var rows =
        q.rows(spec.scopeOr(d.ownerId()), spec.recursive(), spec.rowTypes(), spec.subtypes());
    assertEquals(List.of(api, db), rows.stream().map(i -> i.id()).toList());
    var apiRow = rows.getFirst();
    assertEquals("db", q.text(spec, apiRow, spec.column("dependsOn").orElseThrow()));
    assertEquals("core", q.text(spec, apiRow, spec.column("tier").orElseThrow()));
    assertEquals("api", q.text(spec, rows.get(1), spec.column("usedBy").orElseThrow()));
  }

  @Test
  void customCellsAreKeptWithTheTableAndUndone() {
    var api = create("Service", create("Team", MODEL, "T"), "api");
    var table = view("ServiceTable", MODEL, "Services");
    var before = snapshot().item(api).orElseThrow();
    editor.execute(new SetCustomCell(table, api, "remarks", "owned by platform"));
    var type = ENV.diagramType(snapshot().diagrams().get(table).type()).orElseThrow();
    assertEquals(
        "owned by platform",
        ViewSpecs.table(snapshot().diagrams().get(table), type).cell(api, "remarks"));
    assertEquals(before, snapshot().item(api).orElseThrow(), "the element is untouched");
    editor.undo();
    assertEquals("", ViewSpecs.table(snapshot().diagrams().get(table), type).cell(api, "remarks"));
    editor.redo();
    assertEquals(
        "owned by platform",
        ViewSpecs.table(snapshot().diagrams().get(table), type).cell(api, "remarks"));

    var notCustom =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new SetCustomCell(table, api, "name", "x")));
    assertEquals("INVALID_VALUE", notCustom.code());
  }

  @Test
  void theSpecIsCheckedAndColumnsCanBeChanged() {
    var team = create("Team", MODEL, "T");
    create("Service", team, "api");
    var table = view("ServiceTable", MODEL, "Services");
    var type = ENV.diagramType(snapshot().diagrams().get(table).type()).orElseThrow();
    var spec = ViewSpecs.table(snapshot().diagrams().get(table), type);

    var narrowed =
        spec.withScope(team, false)
            .withColumns(
                List.of(
                    spec.columns().getFirst(),
                    new DiagramType.Column.Property("onCall", "On call", "onCall")));
    editor.execute(SetViewSpec.of(table, narrowed));
    assertEquals(narrowed, ViewSpecs.table(snapshot().diagrams().get(table), type));

    var unknownProperty =
        spec.withColumns(List.of(new DiagramType.Column.Property("x", "X", "nothing")));
    var e =
        assertThrows(
            CommandException.class, () -> editor.execute(SetViewSpec.of(table, unknownProperty)));
    assertEquals("INVALID_VALUE", e.code());
    var missingScope = spec.withScope(UUID.randomUUID(), true);
    assertEquals(
        "NOT_FOUND",
        assertThrows(
                CommandException.class, () -> editor.execute(SetViewSpec.of(table, missingScope)))
            .code());
  }

  @Test
  void matrixCellsCreateAndDeleteRelationships() {
    var team = create("Team", MODEL, "T");
    var api = create("Service", team, "api");
    var db = create("Service", team, "db");
    var matrix = view("DependencyMatrix", MODEL, "Dependencies");
    var d = snapshot().diagrams().get(matrix);
    var spec = ViewSpecs.matrix(d, ENV.diagramType(d.type()).orElseThrow());

    var q = query();
    var apiItem = snapshot().item(api).orElseThrow();
    var dbItem = snapshot().item(db).orElseThrow();
    var relationship = q.creatable(spec.relationships(), apiItem, dbItem).orElseThrow();
    editor.execute(CreateConnection.between(ENV, relationship, api, db));
    var grid = query().matrix(spec, d.ownerId());
    assertEquals(List.of(apiItem, dbItem), grid.rows());
    var cell = grid.at(api, db);
    assertEquals(1, cell.size());
    assertEquals(List.of(), grid.at(db, api), "rows are sources, columns targets");

    editor.execute(new DeleteItems(Set.copyOf(cell)));
    assertEquals(List.of(), query().matrix(spec, d.ownerId()).at(api, db));
    editor.undo();
    assertEquals(cell, query().matrix(spec, d.ownerId()).at(api, db));
  }

  @Test
  void viewsHaveNoShapesAndAreCopiedWithTheirElements() {
    var team = create("Team", MODEL, "T");
    var api = create("Service", team, "api");
    var table = view("ServiceTable", team, "Services");
    var type = ENV.diagramType(snapshot().diagrams().get(table).type()).orElseThrow();
    var e =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new AddNode(table, api, Bounds.of(0, 0, 100, 50))));
    assertEquals("NOT_GRAPHICAL", e.code());

    var spec = ViewSpecs.table(snapshot().diagrams().get(table), type).withScope(team, true);
    editor.execute(SetViewSpec.of(table, spec));
    editor.execute(new SetCustomCell(table, api, "remarks", "note"));
    var copy = editor.execute(new DuplicateItems(Set.of(team), null));
    var teamCopy =
        snapshot().items().stream()
            .filter(i -> i.stereotype().equals(s("Team")) && !i.id().equals(team))
            .findFirst()
            .orElseThrow();
    var apiCopy = snapshot().children(teamCopy.id()).getFirst();
    var tableCopy =
        snapshot().diagrams().values().stream()
            .filter(x -> x.ownerId().equals(teamCopy.id()))
            .findFirst()
            .orElseThrow();
    var copied = ViewSpecs.table(tableCopy, type);
    assertEquals(teamCopy.id(), copied.scope(), "the scope follows the copy");
    assertEquals("note", copied.cell(apiCopy.id(), "remarks"), "so do the cells' rows");
    assertNotNull(copy);
  }
}
