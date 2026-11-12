package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Snapshot;
import dev.architect.profiles.views.MatrixSpec;
import dev.architect.profiles.views.ViewQuery;
import dev.architect.profiles.views.ViewSpecs;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Tables and matrices computed from the containment tree and its relationships. */
class ViewQueryTest {
  private static final String T = "com.example.views";

  private final ProfileEnvironment env =
      compileOk(
          new Pkg(T)
              .file(
                  "stereotypes/model.json",
                  "{'id':'Model','label':'Model','contains':[{'role':'elements','targets':['Pkg','Req','Part']}]}")
              .file(
                  "stereotypes/pkg.json",
                  "{'id':'Pkg','label':'Package','properties':[{'key':'name','label':'Name','type':'text'}],'contains':[{'role':'elements','targets':['Pkg','Req','Part']}]}")
              .file(
                  "stereotypes/thing.json",
                  "{'id':'Thing','label':'Thing','abstract':true,'properties':[{'key':'name','label':'Name','type':'text'}]}")
              .file(
                  "stereotypes/motor.json", "{'id':'Motor','label':'Motor','specializes':['Part']}")
              .file(
                  "stereotypes/req.json",
                  "{'id':'Req','label':'Req','properties':[{'key':'name','label':'Name','type':'text'},{'key':'text','label':'Text','type':'text'}],'contains':[{'role':'nested','targets':['Req']}]}")
              .file("stereotypes/part.json", "{'id':'Part','label':'Part','specializes':['Thing']}")
              .file(
                  "stereotypes/satisfies.json",
                  "{'id':'Satisfies','label':'Satisfies','properties':[{'key':'supplier','label':'Req','type':{'reference':['Req']},'multiplicity':'1'}],'roles':[{'id':'client','owner':['Part']},{'id':'supplier','property':'supplier'}]}")
              .file(
                  "diagrams/t.json",
                  "{'id':'T','label':'Requirements','kind':'table','owners':['Pkg'],'table':{'rowTypes':['Req'],'recursive':true,'columns':[{'id':'name','label':'Name','property':'name'},{'id':'by','label':'Satisfied by','related':'Satisfies','direction':'incoming'},{'id':'notes','label':'Notes','custom':true}]}}")
              .file(
                  "diagrams/m.json",
                  "{'id':'M','label':'Satisfy','kind':'matrix','owners':['Pkg'],'matrix':{'rowTypes':['Part'],'columnTypes':['Req'],'relationships':['Satisfies'],'recursive':true}}")
              .build());

  private static ProfileEnvironment compileOk(ProfilePackage p) {
    var loaded = compile(p);
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    return loaded.environment();
  }

  private Snapshot snapshot = Snapshot.create(UUID.randomUUID(), "m", env);
  private int next;

  private Item add(String stereotype, UUID owner, String name, Map<String, Value> more) {
    var values = new TreeMap<String, Value>(more);
    if (name != null) values.put("name", new Value.Text(name));
    var item =
        new Item(
            UUID.nameUUIDFromBytes(("v" + next++).getBytes()),
            owner,
            sid(T + ":" + stereotype),
            values);
    snapshot = snapshot.edit().put(item).build();
    return item;
  }

  @Test
  void tablesListTheChosenTypesUnderTheScopeWithTheirColumns() {
    var root = snapshot.modelId();
    var pkg = add("Pkg", root, "Requirements", Map.of());
    var b = add("Req", pkg.id(), "B", Map.of());
    var a = add("Req", pkg.id(), "A", Map.of());
    var nested = add("Req", a.id(), "A.1", Map.of());
    var sub = add("Pkg", pkg.id(), "Sub", Map.of());
    var deep = add("Req", sub.id(), "C", Map.of());
    var part = add("Part", root, "Engine", Map.of());
    add("Satisfies", part.id(), null, Map.of("supplier", new Value.Ref(a.id())));
    add("Part", pkg.id(), "Not a row", Map.of());

    var q = new ViewQuery(snapshot, Index.of(snapshot));
    var type = env.diagramType(DiagramTypeId.parse(T + ":T")).orElseThrow();
    var spec = ViewSpecs.preset(type.table());
    assertEquals(
        List.of(a, nested, b, deep),
        q.rows(pkg.id(), true, spec.rowTypes(), false),
        "depth first in tree order: A, its nested A.1, B, then the sub-package's C");
    assertEquals(
        List.of("A", "A.1", "B", "C"),
        q.rows(pkg.id(), true, spec.rowTypes(), false).stream().map(i -> label(i)).toList());
    assertEquals(
        List.of("A", "B"),
        q.rows(pkg.id(), false, spec.rowTypes(), false).stream().map(i -> label(i)).toList(),
        "without recursion only the scope's own children");
    assertEquals(List.of(deep), q.rows(sub.id(), false, spec.rowTypes(), false));

    var by = spec.column("by").orElseThrow();
    assertEquals("Engine", q.text(spec, a, by));
    assertEquals("", q.text(spec, b, by));
    assertEquals(List.of(a), q.related(part, sid(T + ":Satisfies"), true), "outgoing from Part");

    var withNote = spec.withCell(a.id(), "notes", "check with supplier");
    assertEquals(
        "check with supplier", q.text(withNote, a, withNote.column("notes").orElseThrow()));
    assertEquals("", q.text(withNote, b, withNote.column("notes").orElseThrow()));
  }

  @Test
  void tableSpecsRoundTripThroughTheDiagramExtension() {
    var type = env.diagramType(DiagramTypeId.parse(T + ":T")).orElseThrow();
    var row = UUID.randomUUID();
    var scope = UUID.randomUUID();
    var spec =
        ViewSpecs.preset(type.table()).withScope(scope, false).withCell(row, "notes", "a, \"b\"");
    var d = ViewSpecs.with(new Diagram(UUID.randomUUID(), scope, type.id(), "Reqs", null), spec);
    assertEquals(spec, ViewSpecs.table(d, type));
    assertFalse(spec.subtypes(), "subtypes are off by default");
    var withSubtypes = spec.withSubtypes(true);
    assertEquals(withSubtypes, ViewSpecs.table(ViewSpecs.with(d, withSubtypes), type));
    assertTrue(
        ViewSpecs.check(env, snapshot, d, type).stream()
            .anyMatch(p -> p.code().equals("VIEW_SCOPE_MISSING")));

    var copy = UUID.randomUUID();
    var remapped = ViewSpecs.remap(d.extensions(), id -> id.equals(row) ? copy : id);
    var moved = ViewSpecs.table(new Diagram(d.id(), scope, type.id(), "Reqs", remapped), type);
    assertEquals("a, \"b\"", moved.cell(copy, "notes"));
    assertEquals("", moved.cell(row, "notes"));

    var dropped = spec.withColumns(List.of(spec.columns().getFirst()));
    assertTrue(dropped.cells().isEmpty(), "cells of removed columns go with them");
    assertEquals(
        "Name,Notes\r\nA,\"a, \"\"b\"\"\"\r\n",
        ViewQuery.csv(List.of("Name", "Notes"), List.of(List.of("A", "a, \"b\""))));
  }

  @Test
  void rowsOfAConcreteTypeIncludeSubtypesOnlyWhenAsked() {
    var root = snapshot.modelId();
    var part = add("Part", root, "Wheel", Map.of());
    var motor = add("Motor", root, "Motor", Map.of());
    var q = new ViewQuery(snapshot, Index.of(snapshot));
    var parts = Set.of(sid(T + ":Part"));

    assertEquals(List.of(part), q.rows(root, false, parts, false), "a motor is a part, not listed");
    assertEquals(List.of(motor, part), q.rows(root, false, parts, true));
    assertEquals(
        List.of(motor, part),
        q.rows(root, false, Set.of(sid(T + ":Thing")), false),
        "an abstract type lists its concrete kinds either way");
  }

  @Test
  void matricesMarkTheRelationshipsFromRowsToColumns() {
    var root = snapshot.modelId();
    var pkg = add("Pkg", root, "System", Map.of());
    var r1 = add("Req", pkg.id(), "R1", Map.of());
    var r2 = add("Req", pkg.id(), "R2", Map.of());
    var engine = add("Part", pkg.id(), "Engine", Map.of());
    var wheel = add("Part", pkg.id(), "Wheel", Map.of());
    var s = add("Satisfies", engine.id(), null, Map.of("supplier", new Value.Ref(r2.id())));

    var type = env.diagramType(DiagramTypeId.parse(T + ":M")).orElseThrow();
    MatrixSpec spec = ViewSpecs.preset(type.matrix());
    var q = new ViewQuery(snapshot, Index.of(snapshot));
    var grid = q.matrix(spec, pkg.id());
    assertEquals(List.of(engine, wheel), grid.rows());
    assertEquals(List.of(r1, r2), grid.columns());
    assertEquals(List.of(s.id()), grid.at(engine.id(), r2.id()));
    assertEquals(List.of(), grid.at(engine.id(), r1.id()));
    assertEquals(List.of(), grid.at(wheel.id(), r2.id()));
    assertEquals(Optional.of(sid(T + ":Satisfies")), q.creatable(spec.relationships(), wheel, r1));
    assertEquals(Optional.empty(), q.creatable(spec.relationships(), r1, wheel));
  }

  private String label(Item i) {
    return ViewQuery.label(snapshot, i.id());
  }
}
