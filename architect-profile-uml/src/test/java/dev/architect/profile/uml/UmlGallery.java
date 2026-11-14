package dev.architect.profile.uml;

import dev.architect.commands.generic.*;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;

/**
 * A deterministic UML model with a diagram for each family the shop sample does not show (composite
 * structure, profile, communication, timing, interaction overview) and for the notation milestone
 * 4d added to the others: association classes, n-ary associations, templates and bindings, balls
 * and sockets, swimlanes and action shapes, regions and pseudostates, interaction uses, gates, lost
 * and found messages. Built with the palette tools, as people draw it, from seeded IDs, so its
 * diagrams are the visual baselines of {@code UmlVisualBaselineTest} together with the shop's.
 */
public final class UmlGallery {
  private final Editor editor;
  private final UUID root;
  private UUID diagram;

  private UmlGallery() {
    var ids = Ids.seeded(4_10);
    editor =
        new Editor(
            Snapshot.create(ids.get(), "Gallery", UmlEnvironments.uml()), ids, 1000, Map.of());
    root = editor.state().snapshot().modelId();
  }

  public static Snapshot build() {
    var g = new UmlGallery();
    g.classes();
    g.components();
    g.compositeStructure();
    g.profiles();
    g.activity();
    g.stateMachine();
    g.interactions();
    return g.editor.state().snapshot();
  }

  // ---------------------------------------------------------------- families

  private void classes() {
    diagram("ClassDiagram", root, "Structure notation");
    var student = shown(item("Class", root, "Student"), 0, 0, 160, 80);
    var course = shown(item("Class", root, "Course"), 460, 0, 160, 80);
    var enrolment =
        tool("associationClass", Map.of("source", student, "target", course), null, 230, 150);
    set(enrolment, "name", new Text("Enrolment"));
    var player = shown(item("Class", root, "Player"), 0, 300, 160, 80);
    var team = shown(item("Class", root, "Team"), 460, 300, 160, 80);
    var year = shown(item("Class", root, "Year"), 230, 500, 160, 80);
    editor.execute(
        new RunRecipe(
            diagram,
            "naryAssociation",
            Map.of("first", List.of(player), "others", List.of(team, year)),
            Point.of(0, 0),
            null,
            Map.of()));
    var list = tool("templateClass", Map.of("owner", root), null, 760, 20);
    set(list, "name", new Text("List"));
    var signature = owned(list, "RedefinableTemplateSignature");
    var parameter = owned(signature, "ClassifierTemplateParameter");
    var integer = item("PrimitiveType", root, "Integer");
    var bound = shown(item("Class", root, "IntList"), 760, 300, 160, 80);
    var binding =
        editor
            .execute(
                new CreateItem(
                    Uml.id("TemplateBinding"), bound, Map.of("signature", new Ref(signature))))
            .created()
            .getFirst();
    editor.execute(
        new CreateItem(
            Uml.id("TemplateParameterSubstitution"),
            binding,
            Map.of("formal", new Ref(parameter), "actual", new Ref(integer))));
  }

  private void components() {
    diagram("ComponentDiagram", root, "Wiring");
    var store = shown(item("Component", root, "Store"), 0, 0, 200, 120);
    var checkout = shown(item("Component", root, "Checkout"), 480, 0, 200, 120);
    var payments =
        tool("providedInterface", Map.of("source", store, "owner", root), viewOf(store), 195, 60);
    set(payments, "name", new Text("Payments"));
    tool("requiredInterface", Map.of("source", checkout, "owner", root), viewOf(checkout), 5, 60);
    // Checkout requires what Store provides: its socket joins Store's ball by a use.
    var socket = owned(checkout, "Usage");
    var orphan = editor.state().snapshot().item(socket).orElseThrow().values().get("supplier");
    set(socket, "supplier", new Ref(payments));
    editor.execute(new DeleteItems(Set.of(((Ref) orphan).target())));
    tool(
        "usage",
        Map.of("source", socket, "target", owned(store, "InterfaceRealization")),
        null,
        0,
        0);
    var gateway = shown(item("Component", root, "Gateway"), 0, 260, 200, 120);
    var port =
        editor
            .execute(
                new CreateItem(
                    Uml.id("Port"),
                    gateway,
                    Map.of("name", new Text("pay"), "type", new Ref(payments))))
            .created()
            .getFirst();
    editor.execute(
        new AddNode(null, diagram, port, null, viewOf(gateway), Bounds.of(193, 50, 14, 14)));
  }

  private void compositeStructure() {
    var sale = item("Collaboration", root, "Sale");
    var buyer = item("Property", sale, "buyer");
    var seller = item("Property", sale, "seller");
    var shop = item("Class", root, "Shop");
    diagram("CompositeStructureDiagram", shop, "Shop structure");
    var frame = shown(shop, 0, 0, 600, 400);
    var customer = tool("part", Map.of("owner", shop), viewOf(frame), 40, 60);
    var clerk = tool("part", Map.of("owner", shop), viewOf(frame), 380, 60);
    shown(sale, 700, 0, 160, 70);
    var use =
        tool(
            "collaborationUse",
            Map.of("owner", shop, "collaboration", sale),
            viewOf(frame),
            220,
            260);
    tool("connector", Map.of("owner", shop, "source", customer, "target", clerk), null, 0, 0);
    set(use, "roleBindings", new Many(List.of(binding(buyer, customer), binding(seller, clerk))));
  }

  private void profiles() {
    diagram("ProfileDiagram", root, "Profiles");
    var profile = tool("profile", Map.of("owner", root), null, 0, 0);
    var folder = viewOf(profile);
    editor.execute(new SetBounds(folder, null, Bounds.of(0, 0, 640, 420)));
    var entity = tool("stereotype", Map.of("owner", profile), folder, 40, 220);
    set(entity, "name", new Text("Entity"));
    var extension = tool("metaclass", Map.of("stereotype", entity), folder, 40, 60);
    set(extension, "isRequired", new Bool(true));
    var domain = shown(item("Package", root, "Domain"), 720, 0, 200, 140);
    tool("profileApplication", Map.of("source", domain, "target", profile), null, 0, 0);
  }

  private void activity() {
    var ship = item("Activity", root, "Ship");
    diagram("ActivityDiagram", ship, "Ship");
    var warehouse = tool("partition", Map.of("owner", ship), null, 0, 0);
    set(warehouse, "name", new Text("Warehouse"));
    var carrier = tool("partition", Map.of("owner", ship), null, 260, 0);
    set(carrier, "name", new Text("Carrier"));
    var lane = viewOf(warehouse);
    editor.execute(new SetBounds(lane, null, Bounds.of(0, 0, 260, 520)));
    tool("initialNode", Map.of("owner", ship), lane, 110, 50);
    var accept = tool("acceptEventAction", Map.of("owner", ship), lane, 50, 100);
    set(accept, "name", new Text("Order paid"));
    var pack = tool("action", Map.of("owner", ship), lane, 50, 190);
    set(pack, "name", new Text("Pack"));
    var send = tool("sendSignalAction", Map.of("owner", ship), viewOf(carrier), 40, 190);
    set(send, "name", new Text("Notify carrier"));
    var region = tool("expansionRegion", Map.of("owner", ship), lane, 10, 290);
    var node = tool("expansionNode", Map.of("owner", ship), viewOf(region), -24, 40);
    set(node, "name", new Text("items"));
    tool("controlFlow", Map.of("source", accept, "target", pack), null, 0, 0);
    tool("controlFlow", Map.of("source", pack, "target", send), null, 0, 0);
  }

  private void stateMachine() {
    var pay = item("StateMachine", root, "Pay");
    var start = pseudostate(pay, "start", "entryPoint");
    var failed = pseudostate(pay, "failed", "exitPoint");
    var machine = item("StateMachine", root, "Order");
    diagram("StateMachineDiagram", machine, "Order");
    var frame = shown(machine, 0, 0, 820, 520);
    var top = tool("region", Map.of("owner", machine), viewOf(frame), 10, 40);
    var topView = viewOf(top);
    tool("pseudostateInitial", Map.of("owner", top), topView, 20, 30);
    var active = tool("state", Map.of("owner", top), topView, 80, 20);
    set(active, "name", new Text("Active"));
    editor.execute(new SetBounds(viewOf(active), topView, Bounds.of(80, 20, 380, 260)));
    var upper = tool("region", Map.of("owner", active), viewOf(active), 0, 40);
    var lower = tool("region", Map.of("owner", active), viewOf(active), 0, 160);
    set(tool("state", Map.of("owner", upper), viewOf(upper), 30, 20), "name", new Text("Picking"));
    tool("pseudostateShallowHistory", Map.of("owner", upper), viewOf(upper), 220, 30);
    set(tool("state", Map.of("owner", lower), viewOf(lower), 30, 20), "name", new Text("Billing"));
    tool("pseudostateFork", Map.of("owner", top), topView, 520, 40);
    tool("pseudostateJoin", Map.of("owner", top), topView, 520, 120);
    var checkout = tool("state", Map.of("owner", top), topView, 520, 220);
    set(checkout, "name", new Text("Checkout"));
    set(checkout, "submachine", new Ref(pay));
    var checkoutView = viewOf(checkout);
    for (var entry : List.of(Map.entry("entry", start), Map.entry("exit", failed))) {
      var ref =
          editor
              .execute(
                  new CreateItem(
                      Uml.id("ConnectionPointReference"),
                      checkout,
                      Map.of(entry.getKey(), new Many(List.of(new Ref(entry.getValue()))))))
              .created()
              .getFirst();
      editor.execute(
          new AddNode(
              null,
              diagram,
              ref,
              null,
              checkoutView,
              Bounds.of(entry.getKey().equals("entry") ? -8 : 132, 20, 16, 16)));
    }
    tool("pseudostateExitPoint", Map.of("owner", machine), viewOf(frame), 812, 200);
    tool("pseudostateTerminate", Map.of("owner", top), topView, 700, 40);
  }

  private void interactions() {
    var login = item("Interaction", root, "Login");
    var interaction = item("Interaction", root, "Checkout");
    diagram("SequenceDiagram", interaction, "Checkout");
    var lifelines = new ArrayList<UUID>();
    var names = List.of("shop", "cart", "bank");
    for (int i = 0; i < 3; i++) {
      var l = tool("lifeline", Map.of("owner", interaction), null, 40 + 200 * i, 40);
      set(l, "name", new Text(names.get(i)));
      lifelines.add(l);
    }
    var gate = tool("gate", Map.of("owner", interaction), null, 0, 60);
    var fromGate =
        tool(
            "gateMessage",
            Map.of("sender", gate, "receiver", lifelines.get(0), "enclosing", interaction),
            null,
            0,
            0);
    set(fromGate, "name", new Text("start"));
    tool(
        "foundMessage", Map.of("receiver", lifelines.get(1), "enclosing", interaction), null, 0, 0);
    var place = message(interaction, "synchMessage", lifelines, 0, 1, "place");
    var use = tool("interactionUse", Map.of("enclosing", interaction), null, 0, 0);
    set(use, "refersTo", new Ref(login));
    tool(
        "stateInvariant",
        Map.of("lifeline", lifelines.get(1), "enclosing", interaction),
        null,
        0,
        0);
    var charge = message(interaction, "asynchMessage", lifelines, 1, 2, "charge");
    var charged = message(interaction, "replyMessage", lifelines, 2, 1, "charged");
    var execution =
        tool(
            "executionSpecification",
            Map.of("lifeline", lifelines.get(2), "enclosing", interaction),
            null,
            0,
            0);
    set(execution, "start", new Ref(charge));
    set(execution, "finish", new Ref(charged));
    tool("continuation", Map.of("enclosing", interaction), null, 0, 0);
    tool("lostMessage", Map.of("sender", lifelines.get(2), "enclosing", interaction), null, 0, 0);
    editor.execute(
        new CreateItem(
            Uml.id("GeneralOrdering"),
            interaction,
            Map.of(
                "before", new Ref(place),
                "beforeEnd", new Literal("send"),
                "after", new Ref(charge),
                "afterEnd", new Literal("receive"))));

    diagram("CommunicationDiagram", interaction, "Checkout links");
    shown(lifelines.get(0), 0, 0, 120, 40);
    shown(lifelines.get(1), 300, 0, 120, 40);
    shown(lifelines.get(2), 300, 220, 120, 40);
    for (var m : List.of(place, charge, charged)) editor.execute(new AddEdge(diagram, m));

    diagram("TimingDiagram", interaction, "Checkout timing");
    shown(lifelines.get(1), 0, 0, 400, 90);
    shown(lifelines.get(2), 0, 120, 400, 90);
    for (var m : List.of(charge, charged)) editor.execute(new AddEdge(diagram, m));

    var shopping = item("Activity", root, "Shopping");
    diagram("InteractionOverviewDiagram", shopping, "Shopping");
    var initial = tool("initialNode", Map.of("owner", shopping), null, 100, 0);
    var first = tool("interactionReference", Map.of("owner", shopping), null, 30, 60);
    set(first, "behavior", new Ref(login));
    var decision = tool("decisionNode", Map.of("owner", shopping), null, 100, 160);
    set(decision, "name", new Text("Logged in?"));
    var second = tool("interactionReference", Map.of("owner", shopping), null, 30, 240);
    set(second, "behavior", new Ref(interaction));
    var end = tool("activityFinalNode", Map.of("owner", shopping), null, 100, 340);
    tool("controlFlow", Map.of("source", initial, "target", first), null, 0, 0);
    tool("controlFlow", Map.of("source", first, "target", decision), null, 0, 0);
    tool("controlFlow", Map.of("source", decision, "target", second), null, 0, 0);
    tool("controlFlow", Map.of("source", second, "target", end), null, 0, 0);
  }

  // ---------------------------------------------------------------- helpers

  private void diagram(String type, UUID owner, String name) {
    diagram =
        editor
            .execute(new CreateDiagram(new DiagramTypeId("org.architect.uml", type), owner, name))
            .created()
            .getFirst();
  }

  private UUID item(String kind, UUID owner, String name) {
    return editor
        .execute(new CreateItem(Uml.id(kind), owner, Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  private UUID pseudostate(UUID owner, String name, String kind) {
    return editor
        .execute(
            new CreateItem(
                Uml.id("Pseudostate"),
                owner,
                Map.of("name", new Text(name), "kind", new Literal(kind))))
        .created()
        .getFirst();
  }

  private UUID message(
      UUID interaction, String recipe, List<UUID> lifelines, int from, int to, String name) {
    var m =
        tool(
            recipe,
            Map.of(
                "sender", lifelines.get(from),
                "receiver", lifelines.get(to),
                "enclosing", interaction),
            null,
            0,
            0);
    set(m, "name", new Text(name));
    return m;
  }

  /** Runs a palette tool on the current diagram and returns the first item it created. */
  private UUID tool(String recipe, Map<String, UUID> inputs, UUID parent, int x, int y) {
    var result = editor.execute(new RunRecipe(diagram, recipe, inputs, Point.of(x, y), parent));
    var snapshot = result.state().snapshot();
    return result.created().stream()
        .filter(id -> snapshot.item(id).isPresent())
        .findFirst()
        .orElseThrow();
  }

  /** Shows {@code item} on the current diagram and returns it. */
  private UUID shown(UUID item, int x, int y, int width, int height) {
    editor.execute(new AddNode(diagram, item, Bounds.of(x, y, width, height)));
    return item;
  }

  /** The view of {@code item} on the current diagram. */
  private UUID viewOf(UUID item) {
    return editor.state().snapshot().nodes().values().stream()
        .filter(v -> v.diagramId().equals(diagram) && v.itemId().equals(item))
        .min(Comparator.comparing(dev.architect.model.generic.NodeView::id))
        .orElseThrow()
        .id();
  }

  private UUID owned(UUID owner, String kind) {
    return editor.state().snapshot().items().stream()
        .filter(i -> owner.equals(i.ownerId()) && i.stereotype().equals(Uml.id(kind)))
        .findFirst()
        .orElseThrow()
        .id();
  }

  private void set(UUID item, String key, dev.architect.model.generic.Value value) {
    editor.execute(SetValue.of(item, key, value));
  }

  private Struct binding(UUID role, UUID element) {
    return new Struct(
        UUID.nameUUIDFromBytes(
            (role + "/" + element).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
        new TreeMap<>(Map.of("role", new Ref(role), "element", new Ref(element))));
  }
}
