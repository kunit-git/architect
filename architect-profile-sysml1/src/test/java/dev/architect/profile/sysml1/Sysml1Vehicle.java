package dev.architect.profile.sysml1;

import dev.architect.commands.generic.*;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;

/**
 * A deterministic SysML v1 vehicle model with one diagram of each of the nine SysML diagrams, built
 * with the palette tools from seeded IDs, as people draw it: blocks with part, value and constraint
 * properties and ports, generalization and composition, the vehicle's internal structure, its mass
 * constraint, a requirement satisfied by the vehicle and a derived one, packages, a use case, an
 * activity, a sequence and a state machine. Its diagrams are the visual baselines of {@code
 * Sysml1VehicleTest}.
 */
final class Sysml1Vehicle {
  private static final String UML = "org.architect.uml";
  final Editor editor;
  final UUID root;
  final Map<String, UUID> named = new LinkedHashMap<>();
  private UUID diagram;

  private Sysml1Vehicle() {
    var ids = Ids.seeded(17_17);
    editor =
        new Editor(
            Snapshot.create(ids.get(), "Vehicle model", Sysml1Environments.sysml()),
            ids,
            1000,
            Map.of());
    root = editor.state().snapshot().modelId();
  }

  static Sysml1Vehicle build() {
    var v = new Sysml1Vehicle();
    v.blocks();
    v.internalStructure();
    v.parametrics();
    v.requirements();
    v.packages();
    v.useCases();
    v.activity();
    v.sequence();
    v.states();
    return v;
  }

  Snapshot snapshot() {
    return editor.state().snapshot();
  }

  UUID id(String name) {
    return Objects.requireNonNull(named.get(name), name);
  }

  // ---------------------------------------------------------------- diagrams

  private void blocks() {
    diagram(Sysml1Profile.NS, "BlockDefinitionDiagram", root, "Vehicle structure");
    var vehicle = tool("Vehicle", "block", Map.of("owner", root), null, 40, 40);
    var engine = tool("Engine", "block", Map.of("owner", root), null, 420, 40);
    var transmission = tool("Transmission", "block", Map.of("owner", root), null, 420, 260);
    var wheel = tool("Wheel", "block", Map.of("owner", root), null, 760, 260);
    var electric = tool("ElectricVehicle", "block", Map.of("owner", root), null, 40, 420);
    var mass = tool("Mass", "valueType", Map.of("owner", root), null, 760, 40);
    set(mass, "unit", new Text("kg"));
    tool(null, "generalization", Map.of("source", electric, "target", vehicle), null, 0, 0);
    tool(null, "composition", Map.of("source", vehicle, "target", wheel), null, 0, 0);
    var e = tool("engine", "partProperty", Map.of("owner", vehicle), null, 0, 0);
    set(e, "type", new Ref(engine));
    var t = tool("transmission", "partProperty", Map.of("owner", vehicle), null, 0, 0);
    set(t, "type", new Ref(transmission));
    var m = tool("mass", "valueProperty", Map.of("owner", vehicle), null, 0, 0);
    set(m, "type", new Ref(mass));
    tool("torqueOut", "proxyPort", Map.of("owner", engine), null, 0, 0);
    tool("torqueIn", "proxyPort", Map.of("owner", transmission), null, 0, 0);
    tool("start", "operation", Map.of("owner", engine), null, 0, 0);
    resize(vehicle, 40, 40, 240, 200);
  }

  private void internalStructure() {
    var vehicle = id("Vehicle");
    diagram(Sysml1Profile.NS, "InternalBlockDiagram", vehicle, "Vehicle internal structure");
    shown(vehicle, 0, 0, 640, 300);
    showIn(id("engine"), vehicle, 40, 90, 180, 110);
    showIn(id("transmission"), vehicle, 400, 90, 180, 110);
    showIn(id("torqueOut"), id("engine"), 170, 40, 14, 14);
    showIn(id("torqueIn"), id("transmission"), 0, 40, 14, 14);
    tool(
        null,
        "connector",
        Map.of("owner", vehicle, "source", id("torqueOut"), "target", id("torqueIn")),
        null,
        0,
        0);
  }

  private void parametrics() {
    var vehicle = id("Vehicle");
    diagram(Sysml1Profile.NS, "BlockDefinitionDiagram", root, "Vehicle constraints");
    var limit = tool("MassLimit", "constraintBlock", Map.of("owner", root), null, 40, 40);
    set(limit, "constraints", new Many(List.of(new Text("total <= max"))));
    var total = tool("total", "parameter", Map.of("owner", limit), null, 0, 0);
    tool("max", "parameter", Map.of("owner", limit), null, 0, 0);
    resize(limit, 40, 40, 220, 160);
    diagram(Sysml1Profile.NS, "ParametricDiagram", vehicle, "Vehicle mass");
    shown(vehicle, 0, 0, 640, 300);
    showIn(id("mass"), vehicle, 40, 200, 160, 60);
    var usage = tool("massLimit", "constraint", Map.of("owner", vehicle), viewOf(vehicle), 340, 80);
    set(usage, "type", new Ref(limit));
    editor.execute(
        new AddNode(
            null,
            diagram,
            total,
            Sysml1Profile.NS + ":ValueProperty.pin",
            viewOf(usage),
            Bounds.of(92, 82, 16, 16)));
    tool(
        null,
        "binding",
        Map.of("owner", vehicle, "source", id("mass"), "target", total),
        null,
        0,
        0);
  }

  private void requirements() {
    diagram(Sysml1Profile.NS, "RequirementsDiagram", root, "Vehicle requirements");
    var mass = tool("MassRequirement", "requirement", Map.of("owner", root), null, 40, 40);
    set(mass, "requirementId", new Text("R1"));
    set(mass, "text", new Text("The total mass of the vehicle shall not exceed 2000 kg."));
    var axle = tool("AxleLoad", "requirement", Map.of("owner", root), null, 40, 300);
    set(axle, "requirementId", new Text("R1.1"));
    set(axle, "text", new Text("Each axle shall carry at most 1100 kg."));
    shown(id("Vehicle"), 460, 40, 240, 180);
    tool(null, "satisfy", Map.of("source", id("Vehicle"), "target", mass), null, 0, 0);
    tool(null, "deriveReqt", Map.of("source", axle, "target", mass), null, 0, 0);
  }

  private void packages() {
    diagram(UML, "PackageDiagram", root, "Vehicle packages");
    var structure = tool("Structure", "package", Map.of("owner", root), null, 40, 40);
    var analysis = tool("Analysis", "package", Map.of("owner", root), null, 340, 40);
    tool(null, "packageImport", Map.of("source", analysis, "target", structure), null, 0, 0);
  }

  private void useCases() {
    diagram(UML, "UseCaseDiagram", root, "Vehicle use cases");
    var driver = tool("Driver", "actor", Map.of("owner", root), null, 40, 60);
    var drive = tool("Drive", "useCase", Map.of("owner", root), null, 260, 60);
    tool(null, "association", Map.of("source", driver, "target", drive), null, 0, 0);
  }

  private void activity() {
    diagram(UML, "ActivityDiagram", id("Vehicle"), "Provide power");
    var power = tool("ProvidePower", "activity", Map.of("owner", id("Vehicle")), null, 0, 0);
    resize(power, 0, 0, 640, 200);
    var start = tool(null, "initialNode", Map.of("owner", power), viewOf(power), 40, 90);
    var generate =
        tool("generate torque", "action", Map.of("owner", power), viewOf(power), 120, 70);
    var amplify = tool("amplify torque", "action", Map.of("owner", power), viewOf(power), 340, 70);
    var end = tool(null, "activityFinalNode", Map.of("owner", power), viewOf(power), 560, 90);
    flow(start, generate);
    flow(generate, amplify);
    flow(amplify, end);
  }

  private void sequence() {
    diagram(UML, "SequenceDiagram", id("Vehicle"), "Start up");
    var startUp = snapshot().diagrams().get(diagram).ownerId();
    editor.execute(SetValue.of(startUp, "name", new Text("StartUp")));
    named.put("StartUp", startUp);
    var driver = tool("driver", "lifeline", Map.of("owner", startUp), viewOf(startUp), 40, 40);
    var vehicle = tool("vehicle", "lifeline", Map.of("owner", startUp), viewOf(startUp), 260, 40);
    var call =
        tool(
            "start",
            "synchMessage",
            Map.of("sender", driver, "receiver", vehicle, "enclosing", startUp),
            null,
            0,
            0);
    tool(
        null,
        "replyMessage",
        Map.of("sender", vehicle, "receiver", driver, "enclosing", startUp),
        null,
        0,
        0);
    named.putIfAbsent("startCall", call);
  }

  private void states() {
    diagram(UML, "StateMachineDiagram", id("Vehicle"), "Vehicle states");
    var machine = tool("VehicleStates", "stateMachine", Map.of("owner", id("Vehicle")), null, 0, 0);
    resize(machine, 0, 0, 560, 220);
    var region = snapshot().children(machine).getFirst().id();
    var initial = tool(null, "pseudostateInitial", Map.of("owner", region), null, 40, 100);
    var off = tool("off", "state", Map.of("owner", region), null, 120, 80);
    var on = tool("on", "state", Map.of("owner", region), null, 360, 80);
    tool(null, "transition", Map.of("source", initial, "target", off), null, 0, 0);
    tool(null, "transition", Map.of("source", off, "target", on), null, 0, 0);
  }

  // ---------------------------------------------------------------- helpers

  private void flow(UUID from, UUID to) {
    tool(null, "controlFlow", Map.of("source", from, "target", to), null, 0, 0);
  }

  private void diagram(String ns, String type, UUID owner, String name) {
    diagram =
        editor
            .execute(new CreateDiagram(new DiagramTypeId(ns, type), owner, name))
            .created()
            .getFirst();
  }

  /** Runs a palette tool; names the result {@code name} when given. */
  private UUID tool(
      String name, String recipe, Map<String, UUID> inputs, UUID parent, int x, int y) {
    var result = editor.execute(new RunRecipe(diagram, recipe, inputs, Point.of(x, y), parent));
    var snapshot = result.state().snapshot();
    var created =
        result.created().stream()
            .filter(id -> snapshot.item(id).isPresent())
            .findFirst()
            .orElseThrow();
    if (name != null) {
      set(created, "name", new Text(name));
      named.putIfAbsent(name, created);
    }
    return created;
  }

  private void resize(UUID item, int x, int y, int width, int height) {
    editor.execute(new SetBounds(viewOf(item), null, Bounds.of(x, y, width, height)));
  }

  private void shown(UUID item, int x, int y, int width, int height) {
    editor.execute(new AddNode(diagram, item, Bounds.of(x, y, width, height)));
  }

  private void showIn(UUID item, UUID parent, int x, int y, int width, int height) {
    editor.execute(
        new AddNode(null, diagram, item, null, viewOf(parent), Bounds.of(x, y, width, height)));
  }

  private UUID viewOf(UUID item) {
    return snapshot().nodes().values().stream()
        .filter(v -> v.diagramId().equals(diagram) && v.itemId().equals(item))
        .min(Comparator.comparing(NodeView::id))
        .orElseThrow()
        .id();
  }

  private void set(UUID item, String key, Value value) {
    editor.execute(SetValue.of(item, key, value));
  }
}
