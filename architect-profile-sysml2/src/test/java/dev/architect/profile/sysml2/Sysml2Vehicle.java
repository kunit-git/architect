package dev.architect.profile.sysml2;

import dev.architect.commands.generic.*;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;

/**
 * A deterministic SysML 2 vehicle model with one diagram of each view, built with the palette tools
 * from seeded IDs, as people draw it: part, attribute and port definitions and usages,
 * specialization, a requirement with its subject and constraint satisfied by a part, a use case
 * with an actor, subject and included use case, an overview, packages with an import, the vehicle's
 * interconnection of engine and transmission, its mass constraint, the provide-power action flow,
 * the vehicle states and the start-up sequence. Its diagrams are the visual baselines of {@code
 * Sysml2VehicleTest}.
 */
final class Sysml2Vehicle {
  final Editor editor;
  final UUID root;
  final Map<String, UUID> named = new LinkedHashMap<>();
  private UUID diagram;

  private Sysml2Vehicle() {
    var ids = Ids.seeded(20_25);
    editor =
        new Editor(
            Snapshot.create(ids.get(), "Vehicle model", Sysml2Environments.sysml()),
            ids,
            1000,
            Map.of());
    root = editor.state().snapshot().modelId();
  }

  static Sysml2Vehicle build() {
    var v = new Sysml2Vehicle();
    v.structure();
    v.requirements();
    v.useCases();
    v.overview();
    v.packages();
    v.textView();
    v.interconnection();
    v.parametrics();
    v.actionFlow();
    v.states();
    v.sequence();
    v.browserAndGrid();
    return v;
  }

  Snapshot snapshot() {
    return editor.state().snapshot();
  }

  UUID id(String name) {
    return Objects.requireNonNull(named.get(name), name);
  }

  // ---------------------------------------------------------------- views

  private void structure() {
    diagram("GeneralView", root, "Vehicle structure");
    var vehicle = tool("Vehicle", "partDefinition", Map.of("owner", root), null, 40, 40);
    var engine = tool("Engine", "partDefinition", Map.of("owner", root), null, 420, 40);
    var wheel = tool("Wheel", "partDefinition", Map.of("owner", root), null, 420, 240);
    var electric = tool("ElectricVehicle", "partDefinition", Map.of("owner", root), null, 40, 360);
    tool(null, "specialization", Map.of("specific", electric, "general", vehicle), null, 0, 0);
    var mass = tool("MassValue", "attributeDefinition", Map.of("owner", root), null, 780, 40);
    tool("fuelIn", "port", Map.of("owner", engine), null, 0, 0);
    item("engine", "PartUsage", vehicle, null, Map.of("types", refs(engine)));
    item(
        "wheels",
        "PartUsage",
        vehicle,
        null,
        Map.of("types", refs(wheel), "multiplicity", new Text("4")));
    item("mass", "AttributeUsage", vehicle, null, Map.of("types", refs(mass)));
    resize(vehicle, 40, 40, 220, 200);
    var vehicleB = tool("vehicleB", "part", Map.of("owner", root), null, 780, 240);
    set(vehicleB, "types", refs(vehicle));
  }

  private void requirements() {
    diagram("GeneralView", root, "Vehicle requirements");
    var requirement =
        tool("MassRequirement", "requirementDefinition", Map.of("owner", root), null, 40, 40);
    set(requirement, "shortName", new Text("R1"));
    // Documentation is owned elements (SV2-02).
    editor.execute(
        new CreateItem(
            null,
            new StereotypeId(dev.architect.profile.kerml.KermlProfile.NS, "Documentation"),
            requirement,
            null,
            Map.of("body", new Text("The total mass of the vehicle shall not exceed 2000 kg."))));
    item("vehicle", "ReferenceUsage", requirement, "subject", Map.of("types", refs(id("Vehicle"))));
    item(
        "massLimit",
        "ConstraintUsage",
        requirement,
        "requiredConstraints",
        Map.of("result", new Text("vehicle.mass <= 2000")));
    resize(requirement, 40, 40, 280, 220);
    var usage = tool("vehicleMass", "requirement", Map.of("owner", root), null, 420, 40);
    set(usage, "types", refs(requirement));
    shown(id("vehicleB"), 420, 300, 200, 90);
    tool(
        null,
        "satisfy",
        Map.of("owner", root, "by", id("vehicleB"), "requirement", usage),
        null,
        0,
        0);
  }

  private void useCases() {
    diagram("GeneralView", root, "Vehicle use cases");
    var drive = tool("Drive", "useCaseDefinition", Map.of("owner", root), null, 240, 40);
    tool("driver", "actor", Map.of("owner", drive), null, 40, 60);
    var subject = tool("vehicle", "subject", Map.of("owner", drive), null, 520, 60);
    set(subject, "types", refs(id("Vehicle")));
    var park = tool("park", "useCase", Map.of("owner", root), null, 240, 260);
    tool(null, "include", Map.of("includer", drive, "included", park), null, 0, 0);
  }

  private void overview() {
    diagram("GeneralView", root, "Vehicle overview");
    shown(id("Vehicle"), 40, 40, 220, 200);
    shown(id("MassRequirement"), 340, 40, 280, 220);
    shown(id("Drive"), 40, 300, 220, 120);
  }

  private void packages() {
    diagram("GeneralView", root, "Vehicle packages");
    var definitions = tool("Definitions", "package", Map.of("owner", root), null, 40, 40);
    var analysis = tool("Analysis", "package", Map.of("owner", root), null, 340, 40);
    tool(null, "import", Map.of("importer", analysis, "imported", definitions), null, 0, 0);
  }

  private void parametrics() {
    var vehicle = id("Vehicle");
    diagram("InterconnectionView", vehicle, "Vehicle mass");
    shown(vehicle, 0, 0, 640, 300);
    showIn(id("mass"), vehicle, 40, 200, 160, 60);
    var limit =
        tool("massLimit", "constraint", Map.of("owner", vehicle), viewOf(vehicle), 340, 100);
    set(limit, "result", new Text("total <= 2000"));
    var total = tool("total", "parameter", Map.of("owner", limit), viewOf(limit), 92, 90);
    tool(
        null,
        "binding",
        Map.of("owner", vehicle, "source", id("mass"), "target", total),
        null,
        0,
        0);
  }

  private void interconnection() {
    var vehicle = id("Vehicle");
    diagram("InterconnectionView", vehicle, "Vehicle interconnection");
    shown(vehicle, 0, 0, 640, 320);
    var torque = tool("Torque", "attributeDefinitionHidden", null, null, 0, 0);
    var engine = id("engine");
    showIn(engine, vehicle, 40, 80, 180, 120);
    var transmission =
        tool("transmission", "part", Map.of("owner", vehicle), viewOf(vehicle), 400, 80);
    var out = tool("torqueOut", "port", Map.of("owner", engine), viewOf(engine), 170, 50);
    var in = tool("torqueIn", "port", Map.of("owner", transmission), viewOf(transmission), 0, 50);
    var flow =
        tool(null, "flow", Map.of("owner", vehicle, "source", out, "target", in), null, 0, 0);
    set(flow, "payloadTypes", refs(torque));
  }

  private void actionFlow() {
    var power = tool("ProvidePower", "actionDefinitionHidden", null, null, 0, 0);
    diagram("ActionFlowView", power, "Provide power");
    shown(power, 0, 0, 760, 340);
    var fuel = tool("fuelCmd", "inParameter", Map.of("owner", power), viewOf(power), 0, 150);
    var generate = tool("generateTorque", "action", Map.of("owner", power), viewOf(power), 80, 120);
    var fork = tool("fork", "fork", Map.of("owner", power), viewOf(power), 300, 160);
    var amplify = tool("amplifyTorque", "action", Map.of("owner", power), viewOf(power), 420, 40);
    var distribute =
        tool("distributeTorque", "action", Map.of("owner", power), viewOf(power), 420, 220);
    var genIn = tool("fuelCmd", "inParameter", Map.of("owner", generate), viewOf(generate), 0, 25);
    tool(null, "flow", Map.of("owner", power, "source", fuel, "target", genIn), null, 0, 0);
    tool(null, "succession", Map.of("owner", power, "first", generate, "then", fork), null, 0, 0);
    tool(null, "succession", Map.of("owner", power, "first", fork, "then", amplify), null, 0, 0);
    tool(null, "succession", Map.of("owner", power, "first", fork, "then", distribute), null, 0, 0);
    // The start and done every action inherits (SysML 2.0 §8.2.2.15; SV2-13).
    var start = tool(null, "start", Map.of(), viewOf(power), 20, 60);
    var done = tool(null, "done", Map.of(), viewOf(power), 680, 160);
    tool(null, "succession", Map.of("owner", power, "first", start, "then", generate), null, 0, 0);
    tool(null, "succession", Map.of("owner", power, "first", amplify, "then", done), null, 0, 0);
    tool(null, "succession", Map.of("owner", power, "first", distribute, "then", done), null, 0, 0);
  }

  private void states() {
    var states = tool("VehicleStates", "stateDefinitionHidden", null, null, 0, 0);
    diagram("StateTransitionView", states, "Vehicle states");
    shown(states, 0, 0, 700, 300);
    var entry = tool(null, "entry", Map.of("owner", states), viewOf(states), 40, 110);
    var off = tool("off", "state", Map.of("owner", states), viewOf(states), 120, 80);
    var on = tool("on", "state", Map.of("owner", states), viewOf(states), 460, 80);
    tool(null, "transition", Map.of("owner", states, "source", entry, "target", off), null, 0, 0);
    // What the triggers and the guard name, declared in the package (SV2-06: names resolve).
    item("StartSignal", "ItemDefinition", root, null, Map.of());
    item("OffSignal", "ItemDefinition", root, null, Map.of());
    item("brakePedalDepressed", "AttributeUsage", root, null, Map.of());
    var start =
        tool(null, "transition", Map.of("owner", states, "source", off, "target", on), null, 0, 0);
    trigger(start, "StartSignal");
    item(
        null,
        "org.architect.kerml:BooleanExpression",
        start,
        "guard",
        Map.of("result", new Text("brakePedalDepressed")));
    var stop =
        tool(null, "transition", Map.of("owner", states, "source", on, "target", off), null, 0, 0);
    trigger(stop, "OffSignal");
    editor.execute(
        new SetRoute(edgeOf(stop), List.of(Point.of(550, 230), Point.of(210, 230)), null));
    var done = tool(null, "done", Map.of(), viewOf(states), 640, 30);
    tool(null, "transition", Map.of("owner", states, "source", on, "target", done), null, 0, 0);
  }

  private void sequence() {
    var startUp = tool("StartUp", "occurrenceDefinitionHidden", null, null, 0, 0);
    diagram("SequenceView", startUp, "Start up");
    var driver = tool("driver", "lifeline", Map.of("owner", startUp), null, 40, 40);
    var vehicle = tool("vehicle", "lifeline", Map.of("owner", startUp), null, 260, 40);
    var engine = tool("engine", "lifeline", Map.of("owner", startUp), null, 480, 40);
    // Messages between event occurrences on the lifelines (SV2-13).
    var pressed = tool("pressed", "event", Map.of("owner", driver), viewOf(driver), 0, 80);
    var requested =
        tool("startRequested", "event", Map.of("owner", vehicle), viewOf(vehicle), 0, 80);
    message("pressStart", startUp, pressed, requested);
    message("startEngine", startUp, vehicle, engine);
    message("running", startUp, engine, vehicle);
    message("ready", startUp, vehicle, driver);
  }

  private void message(String name, UUID owner, UUID from, UUID to) {
    var m = tool(null, "message", Map.of("owner", owner, "source", from, "target", to), null, 0, 0);
    set(m, "name", new Text(name));
  }

  // ---------------------------------------------------------------- helpers

  /** The trigger of a transition (SV2-10): an owned accept action. */
  private void trigger(UUID transition, String payload) {
    item(null, "AcceptActionUsage", transition, "trigger", Map.of("payload", new Text(payload)));
  }

  /** The model's members as SysML text (ADR 0018), the view the text editor opens. */
  /** The tabular views: the model as a browser, and its dependencies and satisfactions. */
  private void browserAndGrid() {
    for (var e : Map.of("BrowserView", "Vehicle browser", "GridView", "Vehicle grid").entrySet())
      editor.execute(
          new CreateDiagram(new DiagramTypeId(Sysml2Profile.NS, e.getKey()), root, e.getValue()));
  }

  private void textView() {
    editor.execute(
        new CreateDiagram(
            new DiagramTypeId(dev.architect.profile.kerml.KermlProfile.NS, "TextView"),
            root,
            "Vehicle model text"));
  }

  private void diagram(String type, UUID owner, String name) {
    diagram =
        editor
            .execute(new CreateDiagram(new DiagramTypeId(Sysml2Profile.NS, type), owner, name))
            .created()
            .getFirst();
  }

  /**
   * Runs a palette tool, or (for an id ending in {@code Hidden}) creates the item it names without
   * a view, as the model browser does; names the result {@code name} when given.
   */
  private UUID tool(
      String name, String recipe, Map<String, UUID> inputs, UUID parent, int x, int y) {
    UUID created;
    if (recipe.endsWith("Hidden")) {
      var kind = recipe.substring(0, recipe.length() - "Hidden".length());
      var stereotype =
          new StereotypeId(
              Sysml2Profile.NS, Character.toUpperCase(kind.charAt(0)) + kind.substring(1));
      created =
          editor
              .execute(new CreateItem(stereotype, root, Map.of("name", new Text(name))))
              .created()
              .getFirst();
    } else {
      var result = editor.execute(new RunRecipe(diagram, recipe, inputs, Point.of(x, y), parent));
      var snapshot = result.state().snapshot();
      created =
          result.created().stream()
              .filter(id -> snapshot.itemMap().containsKey(id))
              .findFirst()
              // A tool that shows a library item (start, done) creates only its view.
              .orElseGet(
                  () ->
                      result.created().stream()
                          .map(id -> snapshot.nodes().get(id))
                          .filter(java.util.Objects::nonNull)
                          .findFirst()
                          .orElseThrow()
                          .itemId());
      if (name != null) set(created, "name", new Text(name));
    }
    if (name != null) named.putIfAbsent(name, created);
    return created;
  }

  /** Creates an item without a view, as the model browser does. */
  private UUID item(String name, String kind, UUID owner, String role, Map<String, Value> values) {
    var all = new HashMap<String, Value>(values);
    if (name != null) all.put("name", new Text(name));
    var stereotype =
        kind.contains(":") ? StereotypeId.parse(kind) : new StereotypeId(Sysml2Profile.NS, kind);
    var created =
        editor.execute(new CreateItem(null, stereotype, owner, role, all)).created().getFirst();
    if (name != null) named.putIfAbsent(name, created);
    return created;
  }

  private void resize(UUID item, int x, int y, int width, int height) {
    editor.execute(new SetBounds(viewOf(item), null, Bounds.of(x, y, width, height)));
  }

  private UUID edgeOf(UUID item) {
    return snapshot().edges().values().stream()
        .filter(e -> e.diagramId().equals(diagram) && e.itemId().equals(item))
        .findFirst()
        .orElseThrow()
        .id();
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

  private static Many refs(UUID... ids) {
    return new Many(Arrays.stream(ids).map(id -> (Value) new Ref(id)).toList());
  }
}
