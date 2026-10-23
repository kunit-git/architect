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

/** Activities, partitions, actions, control and object nodes and flows (ADR 0008 §9). */
class ActivityCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(23), 100);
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
  void activityContentIsOwnedByItsActivity() {
    var refund = create(ElementKind.ACTIVITY, REQUIREMENTS, Map.of("name", "Refund"));
    var lane = create(ElementKind.ACTIVITY_PARTITION, refund, Map.of("name", "Clerk"));
    var sublane = create(ElementKind.ACTIVITY_PARTITION, lane, Map.of("name", "Desk"));
    var action =
        create(
            ElementKind.OPAQUE_ACTION,
            refund,
            Map.of("name", "Check receipt", "partitionId", sublane));
    assertEquals(
        new OpaqueAction(action, refund, "Check receipt", sublane, "", Extensions.NONE),
        snapshot().elements().get(action));
    // Control nodes need no name and label themselves by kind.
    var decision = create(ElementKind.DECISION_NODE, refund, Map.of());
    assertEquals("Decision node", snapshot().elements().get(decision).label());
    var store =
        create(ElementKind.DATA_STORE_NODE, refund, Map.of("name", "receipts", "typeId", ORDER));
    assertEquals(
        new ObjectNode(
            store,
            ElementKind.DATA_STORE_NODE,
            refund,
            "receipts",
            ORDER,
            null,
            "",
            Extensions.NONE),
        snapshot().elements().get(store));
    var flow =
        create(
            ElementKind.CONTROL_FLOW,
            refund,
            Map.of("sourceId", action, "targetId", decision, "guard", "valid"));
    assertEquals(
        new ActivityEdge(
            flow,
            ElementKind.CONTROL_FLOW,
            refund,
            "",
            action,
            decision,
            "valid",
            "",
            Extensions.NONE),
        snapshot().elements().get(flow));

    // Nodes and flows belong to activities, not packages; actions need a name; behaviors and
    // partitions have the right kinds; object nodes are typed by types.
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.OPAQUE_ACTION, REQUIREMENTS, Map.of("name", "A"))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            creation(
                ElementKind.CONTROL_FLOW,
                REQUIREMENTS,
                Map.of("sourceId", action, "targetId", decision))));
    assertEquals(
        "MISSING_PROPERTY", rejection(creation(ElementKind.OPAQUE_ACTION, refund, Map.of())));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            creation(
                ElementKind.CALL_BEHAVIOR_ACTION, refund, Map.of("name", "X", "behaviorId", PAY))));
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(action, "partitionId", refund)));
    assertEquals("INVALID_REFERENCE_KIND", rejection(new SetProperty(store, "typeId", CUSTOMER)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            creation(
                ElementKind.OBJECT_FLOW, refund, Map.of("sourceId", action, "targetId", refund))));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void flowsAndPartitionsStayWithinTheirActivity() {
    var refund = create(ElementKind.ACTIVITY, REQUIREMENTS, Map.of("name", "Refund"));
    var elsewhere = create(ElementKind.OPAQUE_ACTION, refund, Map.of("name", "Elsewhere"));
    var lane = create(ElementKind.ACTIVITY_PARTITION, refund, Map.of("name", "Clerk"));
    // A flow between two activities' nodes, and a node in another activity's partition, are
    // structural errors the engine refuses.
    assertEquals(
        "ACTIVITY_EDGE_OUT_OF_SCOPE",
        rejection(
            creation(
                ElementKind.CONTROL_FLOW,
                PLACE_ORDER_ACTIVITY,
                Map.of("sourceId", CHECK_OUT, "targetId", elsewhere))));
    assertEquals(
        "PARTITION_OUT_OF_SCOPE", rejection(new SetProperty(CHECK_OUT, "partitionId", lane)));
    // Moving a connected node, or a partition that nodes are in, to another activity is refused.
    assertEquals("ACTIVITY_EDGE_OUT_OF_SCOPE", rejection(Move.to(CHECK_OUT, refund)));
    assertEquals("PARTITION_OUT_OF_SCOPE", rejection(Move.to(SHOP_LANE, refund)));
    // Nesting a partition in another partition of the same activity keeps its nodes in scope.
    editor.execute(Move.to(SHOP_LANE, CUSTOMER_LANE));
    assertEquals(CUSTOMER_LANE, snapshot().elements().get(SHOP_LANE).ownerId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void changingAFlowsEndsReconnectsIt() {
    editor.execute(new ChangeEnd(of("shop:flow:fork-pay"), ChangeEnd.End.TARGET, CONFIRM_ORDER));
    var flow = (ActivityEdge) snapshot().elements().get(of("shop:flow:fork-pay"));
    assertEquals(CONFIRM_ORDER, flow.targetId());
    assertEquals(PLACE_ORDER_ACTIVITY, flow.ownerId(), "the activity still owns the flow");
    assertTrue(
        snapshot().edges().values().stream().noneMatch(e -> e.elementId().equals(flow.id())),
        "the edge to Pay no longer shows the flow");
    editor.execute(new ChangeEnd(flow.id(), ChangeEnd.End.SOURCE, START));
    assertEquals(START, ((ActivityEdge) snapshot().elements().get(flow.id())).sourceId());
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new ChangeEnd(flow.id(), ChangeEnd.End.TARGET, CUSTOMER_LANE)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void deletingNodesDeletesTheirFlowsAndDeletingPartitionsOrBehaviorsClearsReferences() {
    var impact = editor.previewDelete(List.of(FULFIL_FORK));
    assertTrue(
        impact
            .elements()
            .containsAll(
                Set.of(
                    of("shop:flow:merge-fork"),
                    of("shop:flow:fork-pay"),
                    of("shop:flow:fork-reserve"))));
    assertFalse(impact.elements().contains(PAY_CALL));
    editor.execute(Delete.of(FULFIL_FORK));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();

    // A partition and a called activity are referenced, not owned: deleting them clears the
    // references and keeps the nodes.
    editor.execute(Delete.of(SHOP_LANE));
    assertNull(((OpaqueAction) snapshot().elements().get(CONFIRM_ORDER)).partitionId());
    editor.execute(Delete.of(PAY_ACTIVITY));
    assertNull(((CallBehaviorAction) snapshot().elements().get(PAY_CALL)).behaviorId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    editor.undo();

    // Deleting the use case deletes its activity with all of its content and diagram.
    editor.execute(Delete.of(PLACE_ORDER));
    assertFalse(snapshot().elements().containsKey(PLACE_ORDER_ACTIVITY));
    assertFalse(snapshot().elements().containsKey(of("shop:flow:order-done")));
    assertFalse(snapshot().diagrams().containsKey(ACTIVITY_DIAGRAM));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingAnActivityCopiesItsGraphAndRemapsPartitionsAndFlows() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(PLACE_ORDER_ACTIVITY, REQUIREMENTS, copyId));
    var copied =
        snapshot().elements().values().stream().filter(e -> copyId.equals(e.ownerId())).toList();
    var copiedLanes =
        copied.stream()
            .filter(ActivityPartition.class::isInstance)
            .map(Element::id)
            .collect(java.util.stream.Collectors.toSet());
    assertEquals(2, copiedLanes.size());
    for (var e : copied) {
      var partition = Activities.partition(e);
      if (partition != null) assertTrue(copiedLanes.contains(partition), e.label());
      if (e instanceof ActivityEdge f) {
        assertEquals(copyId, snapshot().elements().get(f.sourceId()).ownerId());
        assertEquals(copyId, snapshot().elements().get(f.targetId()).ownerId());
      }
    }
    var call =
        copied.stream()
            .filter(CallBehaviorAction.class::isInstance)
            .map(CallBehaviorAction.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(PAY_ACTIVITY, call.behaviorId(), "the called activity is outside the copy");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void aFlowSavesAsOneFileAndReloadsUnchanged() throws Exception {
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
                      ElementKind.CONTROL_FLOW,
                      PLACE_ORDER_ACTIVITY,
                      Map.of("sourceId", CHECK_OUT, "targetId", DONE, "guard", "cancelled"),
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
        new ActivityEdge(
            created,
            ElementKind.CONTROL_FLOW,
            PLACE_ORDER_ACTIVITY,
            "",
            CHECK_OUT,
            DONE,
            "cancelled",
            "",
            Extensions.NONE),
        reloaded.snapshot().elements().get(created));
  }

  private static UUID of(String name) {
    return Ids.of(name);
  }
}
