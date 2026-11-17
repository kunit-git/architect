package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The format-1 UML behaviours of docs/standards/uml-baseline.md on the bundled UML profile, through
 * the generic command engine every client uses: one test per baseline row (UB-E, UB-R, UB-P), named
 * after it.
 */
class UmlBehaviorTest {
  private final ProfileEnvironment env = UmlEnvironments.uml();
  private final Editor editor =
      new Editor(
          Snapshot.create(Ids.of("uml:model"), "Model", env, Ids.seeded(7)),
          Ids.seeded(11),
          Editor.DEFAULT_HISTORY_LIMIT);
  private final UUID model = editor.state().snapshot().modelId();

  private static StereotypeId s(String name) {
    return new StereotypeId("org.architect.uml", name);
  }

  private UUID create(String stereotype, UUID owner, Map<String, Value> values) {
    return editor.execute(new CreateItem(s(stereotype), owner, values)).created().getFirst();
  }

  private UUID named(String stereotype, UUID owner, String name) {
    return create(stereotype, owner, Map.of("name", new Text(name)));
  }

  private UUID connect(String stereotype, UUID source, UUID target) {
    return editor
        .execute(CreateConnection.between(env, s(stereotype), source, target))
        .created()
        .getFirst();
  }

  private Item item(UUID id) {
    return editor.state().snapshot().item(id).orElseThrow();
  }

  private Optional<Item> find(UUID id) {
    return editor.state().snapshot().item(id);
  }

  private List<String> codes(UUID id) {
    return editor.state().findings().stream()
        .filter(f -> f.diagnostic().ids().contains(id))
        .map(Finding::code)
        .toList();
  }

  private static Set<String> codes(CommandException e) {
    var out = new TreeSet<String>();
    e.problems().forEach(d -> out.add(d.code()));
    return out;
  }

  private Value derived(UUID id, String key) {
    var i = item(id);
    return env.value(editor.state().snapshot(), i, key).orElse(null);
  }

  // ---------------------------------------------------------------- extensions (UB-E)

  @Test
  void ubE1_anActivityIsAFlowEndAndFlowsStayWithinOneActivity() {
    var checkout = named("Activity", model, "Checkout");
    var pay = named("Activity", model, "Pay");
    // Two activities outside activities are joined by a flow: a step running each workflow.
    var flow = connect("ControlFlow", checkout, pay);
    assertEquals(checkout, item(flow).ownerId());
    var inner = create("InitialNode", checkout, Map.of());
    var e = assertThrows(CommandException.class, () -> connect("ControlFlow", inner, pay));
    assertTrue(codes(e).contains("ACTIVITY_EDGE_OUT_OF_SCOPE"), e.problems().toString());
  }

  @Test
  void ubE2_anActionInALaneShouldBeAFunctionOfWhatExecutesIt() {
    var shop = named("Class", model, "Shop");
    var place =
        create(
            "Operation",
            shop,
            Map.of("name", new Text("place"), "visibility", new Literal("public")));
    var activity = named("Activity", model, "Flow");
    var opaque =
        create(
            "OpaqueAction",
            activity,
            Map.of("name", new Text("Pack"), "responsible", new Ref(shop)));
    assertTrue(codes(opaque).contains("ACTION_NOT_A_FUNCTION"));
    var call =
        create(
            "CallOperationAction",
            activity,
            Map.of(
                "name", new Text("Place"),
                "responsible", new Ref(shop),
                "operation", new Ref(place)));
    assertFalse(codes(call).contains("ACTION_NOT_A_FUNCTION"));
    assertEquals(new Text("(Shop::place)"), derived(call, "called"));
  }

  @Test
  void ubE3_activityContentMayLiveInAPackageOutsideActivities() {
    var pkg = named("Package", model, "Flows");
    var action = named("OpaqueAction", pkg, "Fill cart");
    var initial = create("InitialNode", pkg, Map.of());
    connect("ControlFlow", initial, action);
    assertEquals(List.of(), editor.state().structuralFindings());
  }

  // ---------------------------------------------------------------- mappings (UB-R)

  @Test
  void ubR1_relationshipsAreOwnedByTheirSourceAndRetargetingMovesThem() {
    var a = named("Class", model, "A");
    var b = named("Class", model, "B");
    var c = named("Class", model, "C");
    var g = connect("Generalization", a, b);
    assertEquals(a, item(g).ownerId());
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ClassDiagram"), model, "D"))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, a, Bounds.of(0, 0, 100, 60)));
    editor.execute(new AddNode(diagram, b, Bounds.of(200, 0, 100, 60)));
    var edge = editor.execute(new AddEdge(diagram, g)).created().getFirst();
    // Changing the source is a move; the line has no view of C to attach to and is removed.
    editor.execute(new MoveItem(g, c));
    assertEquals(c, item(g).ownerId());
    assertFalse(editor.state().snapshot().edges().containsKey(edge));
    editor.undo();
    assertEquals(a, item(g).ownerId());
    assertTrue(editor.state().snapshot().edges().containsKey(edge));
  }

  @Test
  void ubR2_associationEndZeroFollowsTheOwner() {
    var order = named("Class", model, "Order");
    var line = named("Class", model, "Line");
    var other = named("Class", model, "Other");
    var association = connect("Association", order, line);
    var ends = Connections.ends(env, item(association));
    assertEquals(List.of(order, line), ends.stream().map(Connections.End::target).toList());
    editor.execute(new MoveItem(association, other));
    ends = Connections.ends(env, item(association));
    assertEquals(List.of(other, line), ends.stream().map(Connections.End::target).toList());
  }

  @Test
  void ubR3_messagesAreOwnedByTheSenderOrderedAndDeletedWithTheirEnclosingFragment() {
    var interaction = named("Interaction", model, "Checkout");
    var a = create("Lifeline", interaction, Map.of("name", new Text("a")));
    var b = create("Lifeline", interaction, Map.of("name", new Text("b")));
    var first = message(a, b, interaction, "first");
    var fragment =
        create("CombinedFragment", interaction, Map.of("interactionOperator", new Literal("opt")));
    var operand = create("InteractionOperand", fragment, Map.of());
    var inner = message(a, b, operand, "inner");
    var last = message(b, a, interaction, "last");
    var uml = Uml.of(env, editor.state().snapshot());
    assertEquals(
        List.of(first, fragment, last), uml.fragments(interaction).stream().map(Item::id).toList());
    assertEquals(a, item(inner).ownerId());
    editor.execute(new DeleteItems(Set.of(operand)));
    assertTrue(find(inner).isEmpty(), "the enclosed message is deleted with its operand");
    assertTrue(find(first).isPresent());
  }

  private UUID message(UUID sender, UUID receiver, UUID enclosing, String name) {
    var values = new HashMap<String, Value>();
    values.put("name", new Text(name));
    values.put("receiver", new Ref(receiver));
    values.put("enclosing", new Ref(enclosing));
    return create("Message", sender, values);
  }

  @Test
  void ubR4_aDeploymentIsOwnedByTheArtifactAndDeletedWithItsTarget() {
    var jar = named("Artifact", model, "shop.jar");
    var server = named("Device", model, "Server");
    var deployment = connect("Deployment", jar, server);
    assertEquals(jar, item(deployment).ownerId());
    editor.execute(new DeleteItems(Set.of(server)));
    assertTrue(find(deployment).isEmpty());
  }

  @Test
  void ubR5_lanesAssignResponsibilityWithoutReowningNodes() {
    var activity = named("Activity", model, "Flow");
    var customer = named("Actor", model, "Customer");
    var shop = named("Class", model, "Shop");
    var action = named("OpaqueAction", activity, "Pay");
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ActivityDiagram"), activity, "Flow"))
            .created()
            .getFirst();
    var customerLane =
        editor
            .execute(new AddNode(diagram, customer, Bounds.of(0, 0, 200, 300)))
            .created()
            .getFirst();
    var shopLane =
        editor
            .execute(new AddNode(diagram, shop, Bounds.of(200, 0, 200, 300)))
            .created()
            .getFirst();
    var view =
        editor
            .execute(new AddNode(diagram, action, Bounds.of(20, 40, 100, 40)))
            .created()
            .getFirst();
    assertTrue(
        editor.state().snapshot().nodes().get(customerLane).presentation().endsWith("Actor.lane"));
    editor.execute(new PlaceNode(view, customerLane, Bounds.of(20, 40, 100, 40)));
    assertEquals(new Ref(customer), item(action).values().get("responsible"));
    assertEquals(activity, item(action).ownerId(), "a lane never re-owns its nodes");
    editor.execute(new PlaceNode(view, shopLane, Bounds.of(20, 40, 100, 40)));
    assertEquals(new Ref(shop), item(action).values().get("responsible"));
    editor.execute(new PlaceNode(view, null, Bounds.of(500, 40, 100, 40)));
    assertNull(item(action).values().get("responsible"), "leaving the lane clears it");
    editor.execute(new PlaceNode(view, shopLane, Bounds.of(20, 40, 100, 40)));
    editor.execute(new DeleteItems(Set.of(shop)));
    assertTrue(find(action).isPresent(), "deleting the executing element keeps the node");
    assertNull(item(action).values().get("responsible"));
  }

  /** UB-S6: a node is in several partitions; a partition lane adds itself and removes itself. */
  @Test
  void ubS6_partitionLanesAddAndRemoveThemselves() {
    var activity = named("Activity", model, "Flow");
    var front = named("ActivityPartition", activity, "front");
    var back = named("ActivityPartition", activity, "back");
    var action = named("OpaqueAction", activity, "Pay");
    var other = named("OpaqueAction", activity, "Ship");
    editor.execute(
        new SetValue(other, ValuePath.of("partition"), new Many(List.of(new Ref(front)))));
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ActivityDiagram"), activity, "Flow"))
            .created()
            .getFirst();
    var frontLane =
        editor.execute(new AddNode(diagram, front, Bounds.of(0, 0, 200, 300))).created().getFirst();
    var backLane =
        editor
            .execute(new AddNode(diagram, back, Bounds.of(200, 0, 200, 300)))
            .created()
            .getFirst();
    var view =
        editor
            .execute(new AddNode(diagram, action, Bounds.of(20, 40, 100, 40)))
            .created()
            .getFirst();
    editor.execute(new PlaceNode(view, frontLane, Bounds.of(20, 40, 100, 40)));
    assertEquals(new Many(List.of(new Ref(front))), item(action).values().get("partition"));
    editor.execute(new PlaceNode(view, backLane, Bounds.of(20, 40, 100, 40)));
    assertEquals(new Many(List.of(new Ref(back))), item(action).values().get("partition"));
    editor.execute(
        new SetValue(
            action, ValuePath.of("partition"), new Many(List.of(new Ref(front), new Ref(back)))));
    editor.execute(new PlaceNode(view, null, Bounds.of(500, 40, 100, 40)));
    assertEquals(
        new Many(List.of(new Ref(front))),
        item(action).values().get("partition"),
        "leaving the back lane keeps the node's other partition");
    var created =
        editor
            .execute(
                new RunRecipe(
                    diagram, "action", Map.of("owner", activity), Point.of(10, 10), backLane))
            .created();
    var placed =
        created.stream()
            .filter(id -> editor.state().snapshot().item(id).isPresent())
            .findFirst()
            .orElseThrow();
    assertEquals(new Many(List.of(new Ref(back))), item(placed).values().get("partition"));
  }

  @Test
  void ubR6_transitionsAreOwnedByTheirSourceWithinOneStateMachine() {
    var machine = named("StateMachine", model, "Lifecycle");
    var region = create("Region", machine, Map.of());
    var created = named("State", region, "Created");
    var paid = named("State", region, "Paid");
    var t = connect("Transition", created, paid);
    assertEquals(created, item(t).ownerId());
    var other = named("StateMachine", model, "Other");
    var otherRegion = create("Region", other, Map.of());
    var elsewhere = named("State", otherRegion, "Elsewhere");
    var e = assertThrows(CommandException.class, () -> connect("Transition", created, elsewhere));
    assertTrue(codes(e).contains("TRANSITION_OUT_OF_SCOPE"));
  }

  @Test
  void ubR7_aLinkIsOwnedByItsSourceObjectAndConformsToItsAssociation() {
    var order = named("Class", model, "Order");
    var line = named("Class", model, "Line");
    var customer = named("Class", model, "Customer");
    var association = connect("Association", order, line);
    var o = create("InstanceSpecification", model, Map.of("classifier", Uml.refs(List.of(order))));
    var c =
        create("InstanceSpecification", model, Map.of("classifier", Uml.refs(List.of(customer))));
    var link = connect("Link", o, c);
    assertEquals(o, item(link).ownerId());
    editor.execute(SetValue.of(link, "association", new Ref(association)));
    assertTrue(codes(link).contains("LINK_NOT_CONFORMING"));
  }

  @Test
  void ubR8_aUseCasesSubjectIsItsOwner() {
    var shop = named("Component", model, "Shop");
    var useCase = named("UseCase", shop, "Place order");
    assertEquals(shop, item(useCase).ownerId());
    assertEquals(List.of(), editor.state().structuralFindings());
  }

  @Test
  void ubR9_guardsTriggersAndEffectsAreItemsOfTheTransition() {
    var machine = named("StateMachine", model, "M");
    var region = create("Region", machine, Map.of());
    var a = named("State", region, "A");
    var b = named("State", region, "B");
    var t = connect("Transition", a, b);
    // 4c: a trigger names an event, the effect is a behavior, the guard a constraint (role guard).
    var pay = named("Signal", model, "pay");
    var event = create("SignalEvent", model, Map.of("signal", new Ref(pay)));
    create("Trigger", t, Map.of("event", new Ref(event)));
    var guard =
        editor
            .execute(new CreateItem(null, s("Constraint"), t, "guard", Map.of()))
            .created()
            .getFirst();
    create("OpaqueExpression", guard, Map.of("body", new Many(List.of(new Text("total > 0")))));
    create("OpaqueBehavior", t, Map.of("body", new Many(List.of(new Text("send receipt")))));
    assertEquals(new Text("pay [total > 0] / send receipt"), derived(t, "label"));
    assertEquals(new Text("{total > 0}"), derived(guard, "label"));
  }

  @Test
  void ubR10_providedAndRequiredInterfacesAreDerived() {
    var shop = named("Component", model, "Shop");
    var orders = named("Interface", model, "IOrders");
    var payments = named("Interface", model, "IPayments");
    connect("InterfaceRealization", shop, orders);
    connect("Usage", shop, payments);
    assertEquals(new Many(List.of(new Ref(orders))), derived(shop, "provided"));
    assertEquals(new Many(List.of(new Ref(payments))), derived(shop, "required"));
    var port = create("Port", shop, Map.of("name", new Text("p"), "type", new Ref(orders)));
    assertEquals(new Many(List.of(new Ref(orders))), derived(port, "provided"));
  }

  @Test
  void ubR11_stereotypeApplicationsAreItemsOfTheStereotypedElement() {
    var profile = named("Profile", model, "Persistence");
    var entity = create("Stereotype", profile, Map.of("name", new Text("Entity")));
    create("Extension", entity, Map.of("metaclass", new Literal("Class")));
    assertEquals(new Many(List.of(new Text("Class"))), derived(entity, "metaclasses"));
    var string = named("PrimitiveType", model, "String");
    var table =
        create("Property", entity, Map.of("name", new Text("table"), "type", new Ref(string)));
    var order = named("Class", model, "Order");
    var tagged = new TreeMap<String, Value>();
    tagged.put("tag", new Ref(table));
    tagged.put("value", new Text("orders"));
    var application =
        create(
            "StereotypeApplication",
            order,
            Map.of(
                "stereotype", new Ref(entity),
                "values", new Many(List.of(new Struct(null, tagged)))));
    assertEquals(order, item(application).ownerId());
    assertEquals(new Text("«Entity»"), derived(order, "keywords"));
    assertEquals(new Many(List.of(new Text("{table=orders}"))), derived(order, "taggedValues"));
    var pkg = named("Package", model, "P");
    var misapplied = create("StereotypeApplication", pkg, Map.of("stereotype", new Ref(entity)));
    assertTrue(codes(misapplied).contains("STEREOTYPE_NOT_APPLICABLE"));
    editor.execute(new DeleteItems(Set.of(table)));
    assertNull(item(application).values().get("values"), "deleting a tag removes its values");
    editor.execute(new DeleteItems(Set.of(entity)));
    assertTrue(find(application).isEmpty(), "deleting a stereotype deletes its applications");
  }

  @Test
  void ubR12_aLifelineIsTypedOrRepresentsAnObject() {
    var interaction = named("Interaction", model, "I");
    var order = named("Class", model, "Order");
    var o42 =
        create(
            "InstanceSpecification",
            model,
            Map.of("name", new Text("o42"), "classifier", Uml.refs(List.of(order))));
    var typed = create("Lifeline", interaction, Map.of("type", new Ref(order)));
    var object = create("Lifeline", interaction, Map.of("instance", new Ref(o42)));
    assertEquals(new Text(":Order"), derived(typed, "label"));
    assertEquals(new Text("o42 : Order"), derived(object, "label"));
  }

  @Test
  void ubR13_theSequenceLayoutIsDerivedFromMessageOrder() {
    var interaction = named("Interaction", model, "I");
    var a = create("Lifeline", interaction, Map.of("name", new Text("a")));
    var b = create("Lifeline", interaction, Map.of("name", new Text("b")));
    var first = message(a, b, interaction, "first");
    var second = message(b, a, interaction, "second");
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "SequenceDiagram"), interaction, "I"))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, a, Bounds.of(0, 0, 100, 40)));
    editor.execute(new AddNode(diagram, b, Bounds.of(200, 0, 100, 40)));
    var e1 = editor.execute(new AddEdge(diagram, first)).created().getFirst();
    var e2 = editor.execute(new AddEdge(diagram, second)).created().getFirst();
    var layouts =
        dev.architect.diagrams.profile.Layouts.of(
            dev.architect.profile.uml.UmlProfile.install(
                dev.architect.profiles.Capabilities.none()));
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, layouts);
    assertEquals(List.of(), scene.problems());
    double y1 = scene.edge(e1).orElseThrow().path().getFirst().y();
    double y2 = scene.edge(e2).orElseThrow().path().getFirst().y();
    assertTrue(y1 < y2, "rows follow message order");
    // Reordering the messages swaps the rows without touching any view.
    var views = editor.state().snapshot().nodes();
    editor.execute(new Reorder(second, null));
    assertEquals(views, editor.state().snapshot().nodes());
    scene = ProfileScene.of(editor.state().snapshot(), diagram, layouts);
    assertTrue(
        scene.edge(e2).orElseThrow().path().getFirst().y()
            < scene.edge(e1).orElseThrow().path().getFirst().y());
  }

  // ---------------------------------------------------------------- provisional choice (UB-P)

  @Test
  void ubP1_theDiamondIsDrawnAtTheWholeOppositeThePartsAggregation() {
    var order = named("Class", model, "Order");
    var line = named("Class", model, "Line");
    var association = connect("Association", order, line);
    var ends = (Many) item(association).values().get("ends");
    var part = (Struct) ends.values().get(1);
    var fields = new TreeMap<>(part.fields());
    fields.put("aggregation", new Literal("composite"));
    editor.execute(SetValue.of(association, "ends[1]", new Struct(part.memberId(), fields)));
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ClassDiagram"), model, "D"))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, order, Bounds.of(0, 0, 100, 60)));
    editor.execute(new AddNode(diagram, line, Bounds.of(300, 0, 100, 60)));
    var edge = editor.execute(new AddEdge(diagram, association)).created().getFirst();
    var shape = ProfileScene.of(editor.state().snapshot(), diagram).edge(edge).orElseThrow();
    // A filled diamond (a closed outline filled with the line colour) at the Order end, x near 100.
    var diamonds =
        shape.marks().stream()
            .filter(
                m -> m instanceof Mark.Outline o && o.fill() != null && o.fill().equals(o.stroke()))
            .map(m -> (Mark.Outline) m)
            .toList();
    assertEquals(1, diamonds.size());
    var tip = diamonds.getFirst().path().getFirst();
    assertTrue(
        tip instanceof VectorSymbol.Segment.MoveTo mt && Math.abs(mt.x() - 100) < 1,
        "the diamond touches the whole (Order) end: " + tip);
  }
}
