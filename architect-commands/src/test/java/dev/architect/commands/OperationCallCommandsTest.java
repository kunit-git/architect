package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Data types and call operation actions (ADR 0008 §12). */
class OperationCallCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(29), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  UUID create(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return editor
        .execute(new CreateElement(null, kind, owner, properties, null))
        .created()
        .getFirst();
  }

  CreateElement creation(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return new CreateElement(null, kind, owner, properties, null);
  }

  @Test
  void dataTypesOwnMembersAndTypeAttributesParametersAndResults() {
    var money = create(ElementKind.DATA_TYPE, DOMAIN, Map.of("name", "Money"));
    assertEquals(
        new UmlDataType(money, DOMAIN, "Money", Visibility.PUBLIC, "", Extensions.NONE),
        snapshot().elements().get(money));
    var amount = create(ElementKind.ATTRIBUTE, money, Map.of("name", "amount", "typeId", DECIMAL));
    var add = create(ElementKind.OPERATION, money, Map.of("name", "plus", "returnTypeId", money));
    create(ElementKind.PARAMETER, add, Map.of("name", "other", "typeId", money));
    create(ElementKind.ATTRIBUTE, ORDER, Map.of("name", "price", "typeId", money));
    assertEquals(money, ((UmlAttribute) snapshot().elements().get(amount)).ownerId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());

    // Data types belong to packages; a tag definition is typed by primitive types only.
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.DATA_TYPE, ORDER, Map.of("name", "Nested"))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new SetProperty(TABLE_TAG, "typeId", money)),
        "tag definitions stay primitive-typed");

    // Deleting the data type clears the types that named it and deletes its members.
    var impact = editor.previewDelete(List.of(money));
    assertTrue(impact.elements().contains(amount));
    editor.execute(Delete.of(money));
    assertFalse(snapshot().elements().containsKey(add));
    assertTrue(
        snapshot().elements().values().stream()
            .noneMatch(e -> e.references().stream().anyMatch(r -> r.targetId().equals(money))));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void callOperationActionsCallOperationsOfClassesInterfacesAndDataTypes() {
    var call =
        create(
            ElementKind.CALL_OPERATION_ACTION,
            PLACE_ORDER_ACTIVITY,
            Map.of("name", "Place", "operationId", of("shop:operation:IOrders.place")));
    assertEquals(
        new CallOperationAction(
            call,
            PLACE_ORDER_ACTIVITY,
            "Place",
            of("shop:operation:IOrders.place"),
            null,
            null,
            "",
            Extensions.NONE),
        snapshot().elements().get(call));
    editor.execute(new SetProperty(call, "operationId", of("shop:operation:Address.format")));
    editor.execute(new SetProperty(call, "responsibleId", SHOP));
    var unbound =
        create(ElementKind.CALL_OPERATION_ACTION, PLACE_ORDER_ACTIVITY, Map.of("name", "Later"));
    assertNull(((CallOperationAction) snapshot().elements().get(unbound)).operationId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());

    // Only operations may be called, and the action belongs where activities may be.
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(call, "operationId", PAY_ACTIVITY)));
    assertEquals("INVALID_REFERENCE_KIND", rejection(new SetProperty(call, "operationId", ORDER)));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.CALL_OPERATION_ACTION, I_ORDERS, Map.of("name", "X"))));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(creation(ElementKind.CALL_OPERATION_ACTION, PLACE_ORDER_ACTIVITY, Map.of())));
  }

  @Test
  void deletingACalledOperationClearsTheCallAndUndoRestoresIt() {
    var impact = editor.previewDelete(List.of(RESERVE_OPERATION));
    assertFalse(impact.elements().contains(RESERVE_STOCK), "the action is referenced, not owned");
    editor.execute(Delete.of(RESERVE_OPERATION));
    var action = (CallOperationAction) snapshot().elements().get(RESERVE_STOCK);
    assertNull(action.operationId());
    assertEquals(SHOP, action.responsibleId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    assertEquals(
        RESERVE_OPERATION,
        ((CallOperationAction) snapshot().elements().get(RESERVE_STOCK)).operationId());

    // Deleting the interface that owns the operation clears the call the same way.
    editor.execute(Delete.of(I_INVENTORY));
    assertNull(((CallOperationAction) snapshot().elements().get(RESERVE_STOCK)).operationId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingAnActivityKeepsCallsToOperationsOutsideTheCopy() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(PLACE_ORDER_ACTIVITY, REQUIREMENTS, copyId));
    var call =
        snapshot().elements().values().stream()
            .filter(e -> copyId.equals(e.ownerId()) && e instanceof CallOperationAction)
            .map(CallOperationAction.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(RESERVE_OPERATION, call.operationId());
    assertNotEquals(RESERVE_STOCK, call.id());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void aCallOperationActionSavesAsOneFileAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    UUID created;
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      created =
          session
              .execute(
                  new CreateElement(
                      null,
                      ElementKind.CALL_OPERATION_ACTION,
                      PLACE_ORDER_ACTIVITY,
                      Map.of(
                          "name",
                          "Authorize",
                          "operationId",
                          of("shop:operation:IPayments.authorize"),
                          "responsibleId",
                          SHOP),
                      null))
              .created()
              .getFirst();
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(1, changed.size(), changed.toString());
    }
    var reloaded = ModelReader.load(dir);
    assertEquals(List.of(), reloaded.diagnostics());
    assertEquals(
        new CallOperationAction(
            created,
            PLACE_ORDER_ACTIVITY,
            "Authorize",
            of("shop:operation:IPayments.authorize"),
            null,
            SHOP,
            "",
            Extensions.NONE),
        reloaded.snapshot().elements().get(created));
  }

  private static UUID of(String name) {
    return Ids.of(name);
  }
}
