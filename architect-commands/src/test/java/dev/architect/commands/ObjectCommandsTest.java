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

/** Objects, slots, links and lifelines representing objects (ADR 0008 §13). */
class ObjectCommandsTest {
  static final UUID NUMBER = Ids.of("shop:attribute:Order.number");
  static final UUID QUANTITY = Ids.of("shop:attribute:OrderLine.quantity");

  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(31), 100);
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
  void objectsAreAnonymousAndUnclassifiedByDefaultAndOwnSlots() {
    var object = create(ElementKind.INSTANCE_SPECIFICATION, DOMAIN, Map.of());
    assertEquals(
        new InstanceSpecification(object, DOMAIN, "", null, "", Extensions.NONE),
        snapshot().elements().get(object));
    editor.execute(new SetProperty(object, "classifierId", ORDER));
    var slot = create(ElementKind.SLOT, object, Map.of("definingFeatureId", NUMBER));
    assertEquals(
        new Slot(slot, object, NUMBER, "", "", Extensions.NONE), snapshot().elements().get(slot));
    editor.execute(new SetProperty(slot, "value", "7"));
    assertEquals(List.of(), editor.state().structuralDiagnostics());

    // Objects belong to packages and are instances of classifiers with identity; slots belong to
    // objects and give values to attributes.
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.INSTANCE_SPECIFICATION, ORDER, Map.of())));
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(object, "classifierId", DECIMAL)));
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(object, "classifierId", ADDRESS)));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.SLOT, ORDER, Map.of("definingFeatureId", NUMBER))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(creation(ElementKind.SLOT, object, Map.of("definingFeatureId", ORDER))));
    assertEquals("MISSING_PROPERTY", rejection(creation(ElementKind.SLOT, object, Map.of())));
    assertEquals(
        "INVALID_VALUE",
        rejection(new SetProperty(slot, "value", "a\rb")),
        "values are text with LF line endings");
  }

  @Test
  void linksJoinObjectsAndMayBeInstancesOfAnAssociation() {
    var link =
        create(
            ElementKind.LINK, ORDER_42, Map.of("targetId", LINE_1, "associationId", ORDER_LINES));
    assertEquals(
        new Link(link, ORDER_42, "", ORDER_LINES, LINE_1, "", Extensions.NONE),
        snapshot().elements().get(link));
    var other = create(ElementKind.INSTANCE_SPECIFICATION, DOMAIN, Map.of("name", "line2"));
    editor.execute(new ChangeEnd(link, ChangeEnd.End.TARGET, other));
    assertEquals(other, ((Link) snapshot().elements().get(link)).targetId());
    editor.undo();
    assertEquals(LINE_1, ((Link) snapshot().elements().get(link)).targetId());
    editor.redo();
    assertEquals(other, ((Link) snapshot().elements().get(link)).targetId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());

    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(creation(ElementKind.LINK, ORDER_42, Map.of("targetId", ORDER))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new SetProperty(link, "associationId", ORDER_42_LINE_1)));
    assertEquals("MISSING_PROPERTY", rejection(creation(ElementKind.LINK, ORDER_42, Map.of())));
    // A link is owned by its source object (ADR 0009), not by a package or a class.
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.LINK, DOMAIN, Map.of("targetId", LINE_1))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.LINK, ORDER, Map.of("targetId", LINE_1))));
  }

  @Test
  void deletionRemovesSlotsWithTheirAttributeAndLinksWithTheirObjects() {
    var lifeline = create(ElementKind.LIFELINE, CHECKOUT, Map.of("instanceId", ORDER_42));
    var impact = editor.previewDelete(List.of(ORDER_42));
    assertTrue(impact.elements().contains(ORDER_42_NUMBER), "slots are owned by the object");
    assertTrue(impact.elements().contains(ORDER_42_LINE_1), "links are deleted with an end");
    assertFalse(impact.elements().contains(lifeline), "a lifeline only refers to the object");
    editor.execute(Delete.of(ORDER_42));
    assertFalse(snapshot().elements().containsKey(ORDER_42_LINE_1));
    assertNull(((Lifeline) snapshot().elements().get(lifeline)).instanceId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    assertEquals(ORDER_42, ((Lifeline) snapshot().elements().get(lifeline)).instanceId());

    // Deleting an attribute deletes the slots giving it a value; deleting the association or the
    // classifier only clears the references to it.
    editor.execute(Delete.of(NUMBER));
    assertFalse(snapshot().elements().containsKey(ORDER_42_NUMBER));
    editor.execute(Delete.of(ORDER_LINES));
    assertNull(((Link) snapshot().elements().get(ORDER_42_LINE_1)).associationId());
    editor.execute(Delete.of(ORDER_LINE));
    assertNull(((InstanceSpecification) snapshot().elements().get(LINE_1)).classifierId());
    assertFalse(
        snapshot().elements().values().stream()
            .anyMatch(e -> e instanceof Slot s && s.ownerId().equals(LINE_1)),
        "the quantity slot went with the class's attribute");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void lifelinesMayRepresentObjects() {
    var lifeline = create(ElementKind.LIFELINE, CHECKOUT, Map.of("instanceId", ORDER_42));
    var created = (Lifeline) snapshot().elements().get(lifeline);
    assertEquals(ORDER_42, created.instanceId());
    assertNull(created.typeId());
    assertEquals("", created.name());
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(lifeline, "instanceId", ORDER)));
    editor.execute(new SetProperty(lifeline, "instanceId", null));
    assertNull(((Lifeline) snapshot().elements().get(lifeline)).instanceId());
  }

  @Test
  void duplicatingAnObjectCopiesItsSlotsAndOutgoingLinks() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(ORDER_42, DOMAIN, copyId));
    var copy = (InstanceSpecification) snapshot().elements().get(copyId);
    assertEquals(ORDER, copy.classifierId());
    var slots =
        snapshot().elements().values().stream()
            .filter(e -> e instanceof Slot s && s.ownerId().equals(copyId))
            .map(Slot.class::cast)
            .map(Slot::definingFeatureId)
            .sorted()
            .toList();
    assertEquals(
        List.of(NUMBER, Ids.of("shop:attribute:Order.total")).stream().sorted().toList(), slots);
    assertTrue(
        snapshot().elements().values().stream()
            .anyMatch(
                e ->
                    e instanceof Link l
                        && copyId.equals(l.ownerId())
                        && l.targetId().equals(LINE_1)),
        "a link is owned by its source object and copied with it");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void aSlotValueEditRewritesOneFileAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    var slot = Ids.of("shop:slot:line1.quantity");
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      session.execute(new SetProperty(slot, "value", "3"));
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(1, changed.size(), changed.toString());
    }
    var reloaded = ModelReader.load(dir);
    assertEquals(List.of(), reloaded.diagnostics());
    assertEquals(
        new Slot(slot, LINE_1, QUANTITY, "3", "", Extensions.NONE),
        reloaded.snapshot().elements().get(slot));
  }
}
