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

/**
 * Actors, use cases, extension points, include and extend through the command engine (ADR 0008).
 */
class UseCaseCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(11), 100);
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

  @Test
  void actorsUseCasesAndExtensionPointsAreCreatedWithDefaultsUnderValidOwners() {
    var actorId = create(ElementKind.ACTOR, REQUIREMENTS, Map.of("name", "Clerk"));
    var actor = (UmlActor) snapshot().elements().get(actorId);
    assertEquals(
        new UmlActor(
            actor.id(), REQUIREMENTS, "Clerk", Visibility.PUBLIC, false, "", Extensions.NONE),
        actor);
    var inPackage = create(ElementKind.USE_CASE, REQUIREMENTS, Map.of("name", "Report"));
    var inSubject = create(ElementKind.USE_CASE, ORDER_SERVICE, Map.of("name", "Cancel order"));
    var inClass = create(ElementKind.USE_CASE, ORDER, Map.of("name", "Archive"));
    for (var id : List.of(inPackage, inSubject, inClass))
      assertInstanceOf(UmlUseCase.class, snapshot().elements().get(id));
    var pointId = create(ElementKind.EXTENSION_POINT, inSubject, Map.of("name", "refund"));
    var point = (ExtensionPoint) snapshot().elements().get(pointId);
    assertEquals(inSubject, point.ownerId());

    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(CreateElement.named(ElementKind.ACTOR, SHOP, "Inside a component")));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(CreateElement.named(ElementKind.USE_CASE, I_ORDERS, "On an interface")));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(CreateElement.named(ElementKind.EXTENSION_POINT, CUSTOMER, "On an actor")));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(new CreateElement(null, ElementKind.ACTOR, REQUIREMENTS, Map.of(), null)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void includeAndExtendAreOwnedByTheirSourceAndTargetUseCases() {
    var include = create(ElementKind.INCLUDE, BROWSE, Map.of("additionId", PAY));
    assertEquals(BROWSE, snapshot().elements().get(include).ownerId());
    var extendId =
        create(
            ElementKind.EXTEND,
            BROWSE,
            Map.of(
                "extendedCaseId",
                PLACE_ORDER,
                "extensionPointId",
                PAYMENT_POINT,
                "condition",
                "logged in"));
    var extend = (Extend) snapshot().elements().get(extendId);
    assertEquals(
        new Extend(
            extend.id(), BROWSE, PLACE_ORDER, PAYMENT_POINT, "logged in", "", Extensions.NONE),
        extend);
    var bareId = create(ElementKind.EXTEND, PAY, Map.of("extendedCaseId", BROWSE));
    var bare = (Extend) snapshot().elements().get(bareId);
    assertNull(bare.extensionPointId(), "an extend without an extension point is legal");
    assertEquals("", bare.condition());

    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.INCLUDE, BROWSE, Map.of("additionId", CUSTOMER), null)));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.INCLUDE, CUSTOMER, Map.of("additionId", PAY), null)));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(new CreateElement(null, ElementKind.EXTEND, BROWSE, Map.of(), null)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null,
                ElementKind.EXTEND,
                BROWSE,
                Map.of("extendedCaseId", PLACE_ORDER, "extensionPointId", PAY),
                null)));
    // Include and extend have no name.
    assertEquals(
        "UNKNOWN_PROPERTY",
        rejection(
            new CreateElement(
                null, ElementKind.INCLUDE, BROWSE, Map.of("additionId", PAY, "name", "x"), null)));
  }

  @Test
  void anExtensionPointMustBelongToTheExtendedCase() {
    // Naming another use case's extension point is a structural error the engine refuses.
    var other = create(ElementKind.EXTENSION_POINT, PAY, Map.of("name", "confirm"));
    assertEquals(
        "EXTENSION_POINT_OUT_OF_SCOPE",
        rejection(new SetProperty(VOUCHER_EXTEND, "extensionPointId", other)));
    // Moving the named point away from the extended case is refused too.
    assertEquals("EXTENSION_POINT_OUT_OF_SCOPE", rejection(Move.to(PAYMENT_POINT, PAY)));
    // Retargeting the extend forgets the previous case's point in the same transaction.
    editor.execute(new ChangeEnd(VOUCHER_EXTEND, ChangeEnd.End.TARGET, PAY));
    var extend = (Extend) snapshot().elements().get(VOUCHER_EXTEND);
    assertEquals(PAY, extend.extendedCaseId());
    assertNull(extend.extensionPointId());
    editor.execute(new SetProperty(VOUCHER_EXTEND, "extensionPointId", other));
    editor.undo();
    editor.undo();
    assertEquals(
        ShopModel.snapshot().elements().get(VOUCHER_EXTEND),
        snapshot().elements().get(VOUCHER_EXTEND));
    // Changing the source moves the extend to the new extension use case.
    editor.execute(new ChangeEnd(VOUCHER_EXTEND, ChangeEnd.End.SOURCE, BROWSE));
    assertEquals(BROWSE, snapshot().elements().get(VOUCHER_EXTEND).ownerId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void deletingAnExtensionPointClearsItButDeletingAUseCaseDeletesItsRelationships() {
    var impact = editor.previewDelete(List.of(PAYMENT_POINT));
    assertEquals(Set.of(PAYMENT_POINT), impact.elements(), "the extend survives");
    assertEquals(1, impact.clearedReferences().size());
    editor.execute(Delete.of(PAYMENT_POINT));
    assertNull(((Extend) snapshot().elements().get(VOUCHER_EXTEND)).extensionPointId());
    editor.undo();

    // Deleting the extended case deletes the extend, the include it owns, its extension point and
    // its association with the customer, with every edge showing them.
    impact = editor.previewDelete(List.of(PLACE_ORDER));
    assertTrue(
        impact
            .elements()
            .containsAll(
                Set.of(
                    PLACE_ORDER,
                    PAYMENT_POINT,
                    PAY_INCLUDE,
                    VOUCHER_EXTEND,
                    Ids.of("shop:association:Customer-PlaceOrder"))));
    assertFalse(impact.elements().contains(PAY), "the addition survives");
    editor.execute(Delete.of(PLACE_ORDER));
    assertTrue(
        snapshot().edges().values().stream()
            .noneMatch(
                e -> e.elementId().equals(PAY_INCLUDE) || e.elementId().equals(VOUCHER_EXTEND)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void actorsAndUseCasesTakePartInAssociationsAndGeneralizations() {
    var association =
        create(
            ElementKind.ASSOCIATION,
            REQUIREMENTS,
            Map.of("ends[0].typeId", PAYMENT_PROVIDER, "ends[1].typeId", PLACE_ORDER));
    assertEquals(
        List.of(PAYMENT_PROVIDER, PLACE_ORDER),
        UmlRules.relationshipEnds(snapshot().elements().get(association)));
    var clerk = create(ElementKind.ACTOR, REQUIREMENTS, Map.of("name", "Clerk"));
    create(ElementKind.GENERALIZATION, clerk, Map.of("generalId", CUSTOMER));
    create(ElementKind.GENERALIZATION, APPLY_VOUCHER, Map.of("generalId", PAY));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.GENERALIZATION, clerk, Map.of("generalId", PAY), null)));
    create(
        ElementKind.DEPENDENCY, REQUIREMENTS, Map.of("clientId", BROWSE, "supplierId", I_ORDERS));
    // Ports are still typed by structured classifiers only.
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(API_PORT, "typeId", CUSTOMER)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void movingAUseCaseToAnotherSubjectRewritesOnlyItsOwner() {
    editor.execute(Move.to(PAY, ORDER_SERVICE));
    assertEquals(ORDER_SERVICE, snapshot().elements().get(PAY).ownerId());
    assertEquals(
        Set.of(PAY), editor.pendingChanges().elements().keySet(), "only the use case changes");
  }

  @Test
  void duplicatingASubjectCopiesItsUseCasesAndRemapsTheirInternalRelationships() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(SHOP, COMPONENTS, copyId));
    var copies =
        snapshot().elements().values().stream()
            .filter(e -> e instanceof UmlUseCase && e.ownerId().equals(copyId))
            .collect(HashMap<String, Element>::new, (m, e) -> m.put(e.label(), e), Map::putAll);
    assertEquals(Set.of("Browse catalog", "Place order", "Pay", "Apply voucher"), copies.keySet());
    var copiedExtend =
        snapshot().elements().values().stream()
            .filter(
                e -> e instanceof Extend && e.ownerId().equals(copies.get("Apply voucher").id()))
            .map(Extend.class::cast)
            .findFirst()
            .orElseThrow();
    var placeCopy = copies.get("Place order").id();
    assertEquals(placeCopy, copiedExtend.extendedCaseId());
    assertEquals(
        placeCopy,
        snapshot().elements().get(copiedExtend.extensionPointId()).ownerId(),
        "the copy names the copied extension point");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void anExtendSavesAsOneFileAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    UUID extend;
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      extend =
          session
              .execute(
                  new CreateElement(
                      null,
                      ElementKind.EXTEND,
                      BROWSE,
                      Map.of("extendedCaseId", PLACE_ORDER, "condition", "line 1\nline 2"),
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
        "line 1\nline 2", ((Extend) reloaded.snapshot().elements().get(extend)).condition());
  }
}
