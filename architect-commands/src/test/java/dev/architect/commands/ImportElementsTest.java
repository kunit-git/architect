package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

/** The transaction that applies a reviewed import (ADR 0008 §6, P7-61). */
class ImportElementsTest {
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(21), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Element... records) {
    var before = editor.state();
    var e =
        assertThrows(
            CommandException.class,
            () -> editor.execute("test", List.of(new ImportElements("Import", List.of(records)))));
    assertSame(before, editor.state(), "a rejected import must not change the state");
    return e.code();
  }

  static Extensions identity(String xmiId) {
    return Extensions.of(
        Map.of("architect:interchange", new JsonObject(Map.of("id", new JsonString(xmiId)))));
  }

  @Test
  void createsAndReplacesRecordsInOneUndoStep() {
    var created = Ids.of("import:class");
    var order = (UmlClass) snapshot().elements().get(ORDER);
    var renamed =
        new UmlClass(
            ORDER, order.ownerId(), "Purchase", order.visibility(), true, "", order.extensions());
    var imported =
        new UmlClass(created, DOMAIN, "Imported", Visibility.PUBLIC, false, "", identity("c1"));
    var result =
        editor.execute(
            "Import file.xmi",
            List.of(new ImportElements("Import file.xmi", List.of(imported, renamed))));
    assertEquals(List.of(created), result.created());
    assertEquals(imported, snapshot().elements().get(created));
    assertEquals(renamed, snapshot().elements().get(ORDER));
    assertEquals("Import file.xmi", editor.nextUndo().orElseThrow().label());
    editor.undo();
    assertEquals(order, snapshot().elements().get(ORDER));
    assertFalse(snapshot().elements().containsKey(created));
  }

  @Test
  void refusesRecordsThatDoNotFit() {
    var root = snapshot().elements().get(MODEL);
    assertEquals("ROOT_IMMUTABLE", rejection(root));
    var order = snapshot().elements().get(ORDER);
    assertEquals(
        "INVALID_VALUE",
        rejection(
            new UmlInterface(
                ORDER, order.ownerId(), "Order", Visibility.PUBLIC, "", Extensions.NONE)));
    var twice =
        new UmlClass(
            Ids.of("import:twice"), DOMAIN, "Twice", Visibility.PUBLIC, false, "", Extensions.NONE);
    assertEquals("DUPLICATE_ID", rejection(twice, twice));
    assertEquals(
        "DUPLICATE_ID",
        rejection(
            new UmlClass(
                anyDiagramId(), DOMAIN, "Clash", Visibility.PUBLIC, false, "", Extensions.NONE)));
    var orphan =
        new UmlClass(
            Ids.of("import:orphan"),
            Ids.of("import:missing"),
            "Orphan",
            Visibility.PUBLIC,
            false,
            "",
            Extensions.NONE);
    assertEquals("MISSING_OWNER", rejection(orphan));
  }

  private UUID anyDiagramId() {
    return snapshot().diagrams().keySet().iterator().next();
  }

  @Test
  void aDuplicateIsANewElementWithoutTheOriginalsXmiIdentity() {
    var tagged = Ids.of("import:tagged");
    var extensions =
        Extensions.of(
            Map.of(
                "architect:interchange",
                new JsonObject(Map.of("id", new JsonString("EAID_1"))),
                "com.example:keep",
                new JsonBoolean(true)));
    editor.execute(
        "Import",
        List.of(
            new ImportElements(
                "Import",
                List.of(
                    new UmlClass(
                        tagged, DOMAIN, "Tagged", Visibility.PUBLIC, false, "", extensions)))));
    var copy = editor.execute(new Duplicate(tagged, null, null)).created().getFirst();
    assertEquals(
        Set.of("com.example:keep"), snapshot().elements().get(copy).extensions().values().keySet());
  }
}
