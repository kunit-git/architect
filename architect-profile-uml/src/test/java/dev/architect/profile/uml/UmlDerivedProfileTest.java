package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ProfilePreview;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.Snapshot;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The derived example profile {@code samples/profiles/uml-services} (docs/profile-definition.md,
 * milestone 4e): a package depending on the bundled UML profile specializes its component and
 * usage, adds a diagram type mixing them with UML's own presentations, and keeps UML's rules,
 * derived values, notation and libraries, without recompiling Architect.
 */
class UmlDerivedProfileTest {
  static final Path DIR = Path.of("..", "samples", "profiles", "uml-services");
  static final String NS = "com.example.umlservices";
  static final Layouts LAYOUTS =
      dev.architect.diagrams.profile.Layouts.of(
          dev.architect.profile.uml.UmlProfile.install(dev.architect.profiles.Capabilities.none()));

  static dev.architect.profiles.ProfileEnvironment env() {
    var loaded = Profiles.load(DIR, List.of(), UmlSamples.capabilities());
    assertEquals(List.of(), loaded.problems(), "the derived profile compiles cleanly");
    return loaded.environment();
  }

  @Test
  void theDerivedProfileExtendsBundledUml() {
    var env = env();
    assertEquals(NS, env.root().id().value());
    var microservice = new StereotypeId(NS, "Microservice");
    assertTrue(env.isA(microservice, Uml.id("Component")), "a microservice is a UML component");
    assertTrue(env.isA(new StereotypeId(NS, "Calls"), Uml.id("Usage")));
    assertEquals(
        NS + ":Microservice.box",
        env.presentations(microservice).getFirst().id(),
        "its own presentation is the most specific");
    assertTrue(env.library("org.architect.uml:PrimitiveTypes").isPresent(), "UML's libraries too");
    assertTrue(
        env.diagramType(new DiagramTypeId("org.architect.uml", "ComponentDiagram")).isPresent());
  }

  /** PX5: the extension adds microservices to UML's own component diagram (ADR 0019 §2). */
  @Test
  void umlsComponentDiagramOffersMicroservicesInModelsOfTheExtension() {
    var env = env();
    var component = new DiagramTypeId("org.architect.uml", "ComponentDiagram");
    var type = env.diagramType(component).orElseThrow();
    var services =
        type.palette().stream().filter(g -> g.label().equals("Services")).findFirst().orElseThrow();
    assertEquals(
        List.of("microservice", "calls"),
        services.tools().stream().map(dev.architect.profiles.DiagramType.Tool::id).toList());
    assertTrue(
        dev.architect.profiles.Catalog.text(env).contains("Microservice"),
        "the catalog lists contributed tools");

    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Shop", env));
    var root = editor.state().snapshot().modelId();
    var diagram =
        editor.execute(new CreateDiagram(component, root, "Components")).created().getFirst();
    var orders = recipe(editor, diagram, "microservice", Map.of("owner", root), 40);
    var view =
        editor.state().snapshot().nodes().values().stream()
            .filter(v -> v.itemId().equals(orders))
            .findFirst()
            .orElseThrow();
    assertEquals(NS + ":Microservice.box", view.presentation());
    // A plain component tool still draws UML's box; the base recipes are untouched.
    var billing = recipe(editor, diagram, "component", Map.of("owner", root), 400);
    assertEquals(
        "org.architect.uml:Component.box",
        editor.state().snapshot().nodes().values().stream()
            .filter(v -> v.itemId().equals(billing))
            .findFirst()
            .orElseThrow()
            .presentation());

    var plain =
        Profiles.compile(
            UmlProfile.bundledPackage(),
            dev.architect.profiles.Repository.of(List.of()),
            UmlSamples.capabilities());
    assertTrue(
        plain.environment().diagramType(component).orElseThrow().palette().stream()
            .noneMatch(g -> g.label().equals("Services")),
        "plain UML models do not see the contribution");
  }

  @Test
  void everyToolOfTheServiceArchitectureDiagramRuns() {
    var result = ProfilePreview.run(env(), UUID::randomUUID, LAYOUTS);
    assertTrue(
        result.complete(),
        () -> String.join("\n", result.steps().stream().map(String::valueOf).toList()));
  }

  @Test
  void umlRulesDerivedValuesAndOwnRulesApplyToTheSpecializations() {
    var env = env();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Shop", env));
    var root = editor.state().snapshot().modelId();
    editor.execute(new AddLibrary("org.architect.uml:PrimitiveTypes", root));
    var diagram =
        editor
            .execute(new CreateDiagram(new DiagramTypeId(NS, "ServiceArchitecture"), root, "Shop"))
            .created()
            .getFirst();
    var orders = recipe(editor, diagram, "microservice", Map.of("owner", root), 40);
    var payments = recipe(editor, diagram, "microservice", Map.of("owner", root), 400);
    var api = recipe(editor, diagram, "interface", Map.of("owner", root), 760);
    editor.execute(SetValue.of(orders, "name", new Text("Orders")));
    editor.execute(SetValue.of(payments, "name", new Text("Payments")));
    editor.execute(SetValue.of(api, "name", new Text("PaymentApi")));
    editor.execute(
        new RunRecipe(diagram, "realization", Map.of("source", payments, "target", api), null));
    var call =
        editor
            .execute(
                new RunRecipe(diagram, "calls", Map.of("source", orders, "target", payments), null))
            .created();
    var snapshot = editor.state().snapshot();
    var codes =
        new Validation(env)
            .check(snapshot).stream().map(f -> f.diagnostic().code()).sorted().toList();
    assertFalse(codes.contains("CALLS_TARGET_NOT_A_SERVICE"), codes.toString());

    // UML's derived values: a microservice provides what it realizes, like any component.
    var paymentsItem = snapshot.item(payments).orElseThrow();
    assertEquals(
        new Many(List.of(new Ref(api))),
        env.value(snapshot, paymentsItem, "provided").orElseThrow());
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    var box = scene.node(scene.viewsOf(payments).getFirst()).orElseThrow();
    var texts =
        box.marks().stream()
            .filter(Mark.Label.class::isInstance)
            .map(m -> ((Mark.Label) m).text())
            .toList();
    assertTrue(
        texts.containsAll(List.of("«microservice»", "Payments", "Team · core", "PaymentApi")),
        texts.toString());
    var callId =
        call.stream().filter(id -> snapshot.item(id).isPresent()).findFirst().orElseThrow();
    var line = scene.edge(scene.viewsOf(callId).getFirst()).orElseThrow();
    assertTrue(
        line.marks().stream()
            .anyMatch(m -> m instanceof Mark.Label l && l.text().equals("«calls» http")));

    // Its own rules: a call to a plain class is an error, a service without team a warning.
    var plain =
        editor
            .execute(new CreateItem(Uml.id("Class"), root, Map.of("name", new Text("Ledger"))))
            .created()
            .getFirst();
    editor.execute(SetValue.of(callId, "supplier", new Ref(plain)));
    editor.execute(SetValue.of(orders, "team", null));
    var after = editor.state().snapshot();
    var findings =
        new Validation(env).check(after).stream().map(f -> f.diagnostic().code()).sorted().toList();
    assertTrue(findings.contains("CALLS_TARGET_NOT_A_SERVICE"), findings.toString());
    assertTrue(findings.contains("MICROSERVICE_WITHOUT_TEAM"), findings.toString());
  }

  private static UUID recipe(
      Editor editor, UUID diagram, String recipe, Map<String, UUID> inputs, int x) {
    var result =
        editor.execute(new RunRecipe(diagram, recipe, inputs, dev.architect.model.Point.of(x, 40)));
    var snapshot = result.state().snapshot();
    return result.created().stream()
        .filter(id -> snapshot.item(id).isPresent())
        .findFirst()
        .orElseThrow();
  }
}
