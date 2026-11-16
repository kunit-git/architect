package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.AddEdge;
import dev.architect.commands.generic.AddNode;
import dev.architect.commands.generic.CreateConnection;
import dev.architect.commands.generic.CreateDiagram;
import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.MigrateRecords;
import dev.architect.commands.generic.ProfileMigration;
import dev.architect.model.Bounds;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * A SysML v2 1.x model upgrades to 2.0.0, the profile rebuilt on KerML (ADR 0018), without a
 * mapping file: every record is valid under 2.0.0, values 2.0.0 keeps as items become items, and
 * diagrams keep their lines.
 */
class Sysml2FoundationMigrationTest {
  static final String NS = Sysml2Profile.NS;
  static final String KERML = "org.architect.kerml";

  final ProfileEnvironment old = Sysml2ReferenceTest.released("1.3.1");
  final Editor editor =
      new Editor(Snapshot.create(Ids.seeded(5).get(), "Legacy", old), Ids.seeded(6), 100, Map.of());

  UUID create(String kind, UUID owner, String role, Map<String, Value> values) {
    return editor
        .execute(
            new CreateItem(null, new StereotypeId(NS, kind), owner, role, new TreeMap<>(values)))
        .created()
        .getFirst();
  }

  UUID connect(String kind, Map<String, List<UUID>> ends, UUID owner, Map<String, Value> values) {
    return editor
        .execute(new CreateConnection(null, new StereotypeId(NS, kind), ends, owner, values))
        .created()
        .getFirst();
  }

  Item item(UUID id) {
    return editor.state().snapshot().item(id).orElseThrow();
  }

  List<Item> children(UUID owner) {
    return editor.state().snapshot().children(owner);
  }

  static Text t(String s) {
    return new Text(s);
  }

  @Test
  void aModelOfVersion131UpgradesTo200WithoutAMapping() {
    var root = editor.state().snapshot().modelId();
    var pkg =
        create(
            "Package",
            root,
            null,
            Map.of("name", t("Vehicles"), "documentation", t("All vehicles.")));
    var vehicle = create("PartDefinition", pkg, null, Map.of("name", t("Vehicle")));
    var car =
        create("PartDefinition", pkg, null, Map.of("name", t("Car"), "documentation", t("A car.")));
    var sub =
        connect(
            "Subclassification",
            Map.of("subclassifier", List.of(car), "superclassifier", List.of(vehicle)),
            null,
            Map.of());
    var note = create("Comment", car, "comments", Map.of("body", t("Check the mass.")));
    var fuelPort = create("PortDefinition", pkg, null, Map.of("name", t("FuelPort")));
    // What the transition's texts name, so that they resolve after the upgrade (SV2-06).
    create("ItemDefinition", pkg, null, Map.of("name", t("StartSignal")));
    create("ItemDefinition", pkg, null, Map.of("name", t("Started")));
    create("AttributeUsage", pkg, null, Map.of("name", t("brakePressed")));
    var system = create("PartUsage", car, null, Map.of("name", t("system")));
    var engine = create("PartUsage", system, null, Map.of("name", t("engine")));
    var tank = create("PartUsage", system, null, Map.of("name", t("tank")));
    var in =
        create(
            "PortUsage",
            engine,
            null,
            Map.of("name", t("fuelIn"), "definition", new Many(List.of(new Ref(fuelPort)))));
    var out = create("PortUsage", tank, null, Map.of("name", t("fuelOut")));
    var line =
        create(
            "ConnectionUsage",
            system,
            null,
            Map.of(
                "ends",
                new Many(
                    List.of(
                        new Struct(
                            null,
                            new TreeMap<>(
                                Map.of("feature", new Ref(out), "context", new Ref(tank)))),
                        new Struct(
                            null,
                            new TreeMap<>(
                                Map.of("feature", new Ref(in), "context", new Ref(engine))))))));
    var states = create("StateUsage", system, null, Map.of("name", t("modes")));
    var off = create("StateUsage", states, null, Map.of("name", t("off")));
    var on = create("StateUsage", states, null, Map.of("name", t("on")));
    var start =
        connect(
            "TransitionUsage",
            Map.of("source", List.of(off), "target", List.of(on)),
            states,
            Map.of(
                "trigger", t("accept StartSignal"),
                "guard", t("brakePressed"),
                "effect", t("send Started")));
    var speed = create("AttributeUsage", system, null, Map.of("name", t("speed")));
    var assign =
        create(
            "AssignmentActionUsage",
            system,
            null,
            Map.of("target", t("speed"), "assignedValue", t("0")));
    var unknown =
        create(
            "AssignmentActionUsage",
            system,
            null,
            Map.of("target", t("nowhere.at.all"), "assignedValue", t("1")));
    var view =
        create(
            "ViewUsage",
            pkg,
            null,
            Map.of("name", t("overview"), "exposes", new Many(List.of(new Ref(car)))));
    var calc =
        create(
            "CalculationUsage", system, null, Map.of("name", t("total"), "expression", t("1 + 2")));
    var flow =
        create(
            "FlowUsage",
            system,
            null,
            Map.of(
                "payloadType",
                new Many(List.of(new Ref(fuelPort))),
                "ends",
                new Many(
                    List.of(
                        new Struct(null, new TreeMap<>(Map.of("feature", new Ref(out)))),
                        new Struct(null, new TreeMap<>(Map.of("feature", new Ref(in))))))));
    var alias =
        create("Membership", pkg, null, Map.of("name", t("Auto"), "memberElement", new Ref(car)));
    var imported =
        create("MembershipImport", pkg, null, Map.of("importedMember", new Ref(vehicle)));
    var diagram =
        editor
            .execute(new CreateDiagram(DiagramTypeId.parse(NS + ":GeneralView"), pkg, "Taxonomy"))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, car, Bounds.of(0, 0, 120, 60)));
    editor.execute(new AddNode(diagram, vehicle, Bounds.of(0, 200, 120, 60)));
    editor.execute(new AddEdge(diagram, sub));
    assertEquals(
        List.of(), new SnapshotValidator().all(editor.state().snapshot()), "valid in 1.3.1");
    var before = editor.state();

    var plan =
        ProfileMigration.plan(
            editor,
            Sysml2Environments.sysml(),
            MigrateRecords.Mapping.NONE,
            Sysml2ReferenceTest.INSTALLED);
    assertTrue(plan.ok(), plan.blocking().toString());
    assertEquals(Sysml2Migrations.KERML_FOUNDATION, plan.migration());
    ProfileMigration.apply(editor, plan);

    var snapshot = editor.state().snapshot();
    assertEquals(Sysml2Profile.VERSION, snapshot.manifest().version());
    // The assignment whose target named nothing keeps it as a note, and is reported as having no
    // referent (sysml:AssignmentActionUsage::[validateAssignmentActionUsageReferent]).
    var findings = new SnapshotValidator().all(snapshot);
    assertEquals(
        List.of("ASSIGNMENT_REFERENT " + unknown),
        findings.stream()
            .map(f -> f.diagnostic().code() + " " + f.diagnostic().ids().getFirst())
            .toList(),
        "valid in 2.0.0 but for the unresolved assignment");

    // The foundation is KerML's.
    assertEquals(new StereotypeId(KERML, "Package"), item(pkg).stereotype());
    var s = item(sub);
    assertEquals(new StereotypeId(KERML, "Subclassification"), s.stereotype());
    assertEquals(new Ref(car), s.values().get("specific"));
    assertEquals(new Ref(vehicle), s.values().get("general"));
    var edge =
        snapshot.edges().values().stream()
            .filter(e -> e.itemId().equals(sub))
            .findFirst()
            .orElseThrow();
    assertEquals(
        Set.of("specific", "general"),
        new HashSet<>(edge.ends().stream().map(e -> e.role()).toList()),
        "the line keeps its ends");
    assertEquals(
        "annotations", snapshot.environment().ownerRole(item(car), item(note)), "1.x comments");
    assertEquals(new Ref(vehicle), item(imported).values().get("importedMembership"));
    assertEquals(new Ref(car), item(alias).values().get("memberElement"));

    // Documentation is an annotation of its element.
    var docs =
        children(car).stream().filter(i -> i.stereotype().name().equals("Documentation")).toList();
    assertEquals(1, docs.size());
    assertEquals(t("A car."), docs.getFirst().values().get("body"));
    assertFalse(item(car).values().containsKey("documentation"));
    assertEquals(
        t("A car."),
        snapshot.environment().value(snapshot, item(car), "documentation").orElseThrow());

    // Values that 2.0.0 keeps as items, and renamed properties.
    assertEquals(new Many(List.of(new Ref(fuelPort))), item(in).values().get("types"));
    var ends = (Many) item(line).values().get("ends");
    assertEquals(
        new Many(List.of(new Ref(tank), new Ref(out))),
        ((Struct) ends.values().get(0)).fields().get("chain"));
    var parts = children(start);
    var trigger =
        parts.stream().filter(i -> "trigger".equals(i.ownerRole())).findFirst().orElseThrow();
    assertEquals(t("StartSignal"), trigger.values().get("payload"));
    var guard = parts.stream().filter(i -> "guard".equals(i.ownerRole())).findFirst().orElseThrow();
    assertEquals(t("brakePressed"), guard.values().get("result"));
    var effect =
        parts.stream().filter(i -> "effect".equals(i.ownerRole())).findFirst().orElseThrow();
    assertEquals("SendActionUsage", effect.stereotype().name());
    assertEquals(t("Started"), effect.values().get("payload"));
    assertEquals(new Ref(speed), item(assign).values().get("target"));
    assertFalse(item(unknown).values().containsKey("target"));
    assertEquals(
        List.of(t("Assignment target: nowhere.at.all")),
        children(unknown).stream().map(i -> i.values().get("body")).toList(),
        "a target naming nothing is kept as a comment");
    var exposes =
        children(view).stream()
            .filter(i -> i.stereotype().name().equals("MembershipExpose"))
            .toList();
    assertEquals(
        List.of(new Ref(car)),
        exposes.stream().map(i -> i.values().get("importedMembership")).toList());
    assertEquals(t("1 + 2"), item(calc).values().get("result"));
    assertEquals(new Many(List.of(new Ref(fuelPort))), item(flow).values().get("payloadTypes"));
    assertFalse(item(speed).values().containsKey("isReference"));

    // Deterministic, and one undo step.
    var migrated = snapshot.items();
    editor.undo();
    assertEquals(before.snapshot().items(), editor.state().snapshot().items(), "one undo step");
    var again =
        ProfileMigration.plan(
            editor,
            Sysml2Environments.sysml(),
            MigrateRecords.Mapping.NONE,
            Sysml2ReferenceTest.INSTALLED);
    ProfileMigration.apply(editor, again);
    assertEquals(migrated, editor.state().snapshot().items(), "the same model migrates alike");
  }

  @Test
  void aModelOfVersion110UpgradesTo200InOneStep() {
    var early = Sysml2ReferenceTest.editor(Sysml2ReferenceTest.released("1.1.0"));
    var mass =
        Sysml2ReferenceTest.create(
            early,
            "AttributeUsage",
            Map.of("name", t("mass"), "isReference", new Bool(false), "documentation", t("kg")));
    var plan =
        ProfileMigration.plan(
            early,
            Sysml2Environments.sysml(),
            MigrateRecords.Mapping.NONE,
            Sysml2ReferenceTest.INSTALLED);
    assertTrue(plan.ok(), plan.blocking().toString());
    assertEquals(Sysml2Migrations.KERML_FOUNDATION, plan.migration());
    ProfileMigration.apply(early, plan);
    var snapshot = early.state().snapshot();
    assertEquals(List.of(), new SnapshotValidator().all(snapshot));
    var item = snapshot.item(mass).orElseThrow();
    assertFalse(item.values().containsKey("isReference"));
    assertEquals(
        t("kg"), snapshot.environment().value(snapshot, item, "documentation").orElseThrow());
  }

  @Test
  void aModelOf200UpgradesToTheCurrentVersionWithoutAMigration() {
    var released = Sysml2ReferenceTest.released("2.0.0");
    var model = Sysml2ReferenceTest.editor(released);
    Sysml2ReferenceTest.create(model, "PartDefinition", Map.of("name", t("Vehicle")));
    var plan =
        ProfileMigration.plan(
            model,
            Sysml2Environments.sysml(),
            MigrateRecords.Mapping.NONE,
            Sysml2ReferenceTest.INSTALLED);
    assertTrue(plan.ok(), plan.blocking().toString());
    assertNull(plan.migration(), "an additive version needs no migration");
    ProfileMigration.apply(model, plan);
    var snapshot = model.state().snapshot();
    assertEquals(Sysml2Profile.VERSION, snapshot.manifest().version());
    assertEquals(List.of(), new SnapshotValidator().all(snapshot));
  }
}
