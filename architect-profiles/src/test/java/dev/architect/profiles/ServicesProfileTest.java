package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.StrictJson;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Profile milestone 1 exit (docs/architecture.md): the file-defined services profile (new node and
 * connection stereotypes, a structured property, reference constraints, a custom visual and a
 * diagram palette) loads offline without any Java change and is inspected through the headless
 * catalog; its recipes, rules and notation work on generic items.
 */
class ServicesProfileTest {
  private final ProfileEnvironment env = services();

  @Test
  void theSampleCompilesOfflineIntoAPinnedEnvironment() {
    assertEquals(sid(SERVICES + ":Landscape"), env.rootStereotype());
    assertEquals(1, env.lock().packages().size());
    var locked = env.lock().rootPackage();
    assertEquals(env.packages().getLast().digest(), locked.digest());
    assertTrue(locked.digest().matches("sha256:[0-9a-f]{64}"));
    assertEquals(env.digest(), services().digest(), "compilation is deterministic");
    assertEquals(List.of(DiagramTypeId.parse(SERVICES + ":ServiceMap")), env.entryDiagrams());

    assertTrue(env.isConnection(sid(SERVICES + ":DependsOn")));
    assertTrue(env.isConnection(sid(SERVICES + ":Bus")));
    assertFalse(env.isConnection(sid(SERVICES + ":Service")));
    assertTrue(env.isA(sid(SERVICES + ":ExternalService"), sid(SERVICES + ":Element")));
    assertEquals(
        List.of("name", "notes", "tier", "onCall", "consumes", "endpoints", "vendor"),
        env.properties(sid(SERVICES + ":ExternalService")).stream()
            .map(PropertyDescriptor::key)
            .toList(),
        "inherited properties first, a redeclaration keeps its place");
    var tier = env.property(sid(SERVICES + ":ExternalService"), "tier").orElseThrow();
    assertEquals(new ValueType.Enumeration(List.of("edge")), tier.type(), "narrowed enumeration");
    assertEquals(
        List.of(SERVICES + ":ExternalService.box", SERVICES + ":Service.box"),
        env.presentations(sid(SERVICES + ":ExternalService")).stream().map(Notation::id).toList());
    assertTrue(
        env.asset(env.notation(SERVICES + ":ExternalService.box").orElseThrow(), "assets/cloud.svg")
            .isPresent());
  }

  @Test
  void theHeadlessCatalogDescribesEveryStereotypeDiagramTypeAndConstraint() throws Exception {
    var json =
        new String(
            StrictJson.write(Catalog.describe(env)), java.nio.charset.StandardCharsets.UTF_8);
    for (var name :
        List.of("Landscape", "Team", "Service", "ExternalService", "Topic", "DependsOn", "Bus"))
      assertTrue(json.contains("\"" + SERVICES + ":" + name + "\""), name);
    assertTrue(json.contains("\"" + SERVICES + ":ServiceMap\""));
    assertTrue(json.contains("\"SERVICE_WITHOUT_ON_CALL\""));
    assertTrue(json.contains(env.digest()));
    var text = Catalog.text(env);
    assertTrue(text.contains("com.example.services:DependsOn (connection)"), text);
    assertTrue(text.contains("role client -> com.example.services:Service"), text);
    assertTrue(text.contains("Connections: Depends on, Event bus"), text);
    assertTrue(text.contains("port: integer [1] = 8080"), text);
  }

  @Test
  void paletteRecipesCreateValidItemsWithDefaultsInOneOutcome() {
    var m = new Model(env);
    var landscape = m.add("Landscape", null, Map.of("name", text("Shop")));
    var map = env.diagramType(DiagramTypeId.parse(SERVICES + ":ServiceMap")).orElseThrow();
    var validation = new Validation(env);

    var team = run(m, validation, map, "newTeam", Map.of("owner", landscape.id()));
    var teamItem = team.created().getFirst();
    assertEquals(
        List.of(new Recipes.Placement(teamItem.id(), SERVICES + ":Team.frame", false)),
        team.placements());

    var billing =
        run(m, validation, map, "newService", Map.of("owner", teamItem.id())).created().getFirst();
    assertEquals(new Literal("core"), billing.values().get("tier"), "profile default");
    assertEquals(new Ref(teamItem.id()), billing.values().get("onCall"), "set from the input");
    var endpoint = (Struct) ((Many) billing.values().get("endpoints")).values().getFirst();
    assertNotNull(endpoint.memberId(), "identified members get IDs");
    assertEquals(Map.of("port", Int.of(8080), "protocol", literal("http")), endpoint.fields());
    var stripe =
        run(m, validation, map, "newExternalService", Map.of("owner", teamItem.id()))
            .created()
            .getFirst();
    assertEquals(literal("edge"), stripe.values().get("tier"), "the narrowed default");

    var uses =
        run(
            m,
            validation,
            map,
            "dependsOn",
            Map.of("client", billing.id(), "supplier", stripe.id()));
    var dependency = uses.created().getFirst();
    assertEquals(billing.id(), dependency.ownerId(), "the client owns the connection (ADR 0009)");
    assertEquals(
        List.of(new Recipes.Placement(dependency.id(), SERVICES + ":DependsOn.line", true)),
        uses.placements());
    var edge =
        assertInstanceOf(Connections.Projection.Edge.class, Connections.project(env, dependency));
    assertEquals(
        List.of(billing.id(), stripe.id()),
        List.of(edge.source().target(), edge.target().target()));

    var bus =
        run(
                m,
                validation,
                map,
                "newBus",
                Map.of(
                    "owner", landscape.id(), "publisher", billing.id(), "subscriber", stripe.id()))
            .created()
            .getFirst();
    var members = ((Many) bus.values().get("members")).values();
    assertEquals(
        literal("subscriber"), ((Struct) members.get(1)).fields().get("role"), "field default");
    assertInstanceOf(Connections.Projection.Edge.class, Connections.project(env, bus));
    assertEquals(List.of(), m.checkAll());
  }

  private static Recipes.Outcome run(
      Model m, Validation v, DiagramType d, String recipe, Map<String, UUID> inputs) {
    var outcome = Recipes.run(m.env, v, d, recipe, inputs, m.lookup(), m::newId);
    assertTrue(outcome.accepted(), () -> outcome.introduced().toString());
    outcome.created().forEach(m::put);
    return outcome;
  }

  @Test
  void recipeInputsAndIntroducedProblemsRejectTheWholeRun() {
    var m = new Model(env);
    var landscape = m.add("Landscape", null, Map.of("name", text("Shop")));
    var topic = m.add("Topic", landscape, Map.of("name", text("orders")));
    var map = env.diagramType(DiagramTypeId.parse(SERVICES + ":ServiceMap")).orElseThrow();
    var v = new Validation(env);
    var wrong =
        Recipes.run(env, v, map, "dependsOn", Map.of("client", topic.id()), m.lookup(), m::newId);
    assertFalse(wrong.accepted());
    assertEquals(
        List.of("RECIPE_INPUT client", "RECIPE_INPUT supplier"), findings(wrong.introduced()));
    assertEquals(List.of(), wrong.created());
    assertTrue(
        Connections.eligible(
            env, sid(SERVICES + ":DependsOn"), "supplier", sid(SERVICES + ":ExternalService")));
    assertFalse(
        Connections.eligible(
            env, sid(SERVICES + ":DependsOn"), "supplier", sid(SERVICES + ":Topic")));
  }

  @Test
  void declarativeRulesReportStructuralAndSemanticProblems() {
    var m = new Model(env);
    var landscape = m.add("Landscape", null, Map.of("name", text("Shop")));
    var team = m.add("Team", landscape, Map.of("name", text("Payments")));
    var a =
        m.add(
            "Service",
            team,
            Map.of("name", text("A"), "tier", literal("edge"), "onCall", ref(team)));
    var b = m.add("Service", team, Map.of("name", text("B"), "tier", literal("data")));
    assertEquals(List.of("SERVICE_WITHOUT_ON_CALL onCall"), findings(m.check(b)));
    var warning = m.check(b).getFirst();
    assertEquals(Category.SEMANTIC, warning.category());
    assertEquals("B has no on-call team", warning.diagnostic().message());

    var ab = m.add("DependsOn", a, Map.of("supplier", ref(b), "critical", new Bool(false)));
    assertEquals(List.of("EDGE_CALLS_DATA supplier"), findings(m.check(ab)));
    m.add("DependsOn", b, Map.of("supplier", ref(a), "critical", new Bool(false)));
    assertTrue(findings(m.check(a)).contains("SERVICE_DEPENDENCY_CYCLE "));

    var ports =
        a.with(
            "endpoints",
            many(
                m.member(Map.of("protocol", literal("http"), "port", Int.of(80))),
                m.member(
                    Map.of(
                        "protocol",
                        literal("grpc"),
                        "port",
                        Int.of(80),
                        "timeout",
                        new Decimal(new BigDecimal("1.50"))))));
    m.put(ports);
    var duplicate =
        m.check(ports).stream()
            .filter(f -> f.code().equals("DUPLICATE_PORT"))
            .findFirst()
            .orElseThrow();
    assertTrue(duplicate.blocking(), "a structural error blocks the edit that introduces it");
  }

  @Test
  void notationTextIsBoundToTypedProperties() {
    var m = new Model(env);
    var landscape = m.add("Landscape", null, Map.of("name", text("Shop")));
    var team = m.add("Team", landscape, Map.of("name", text("Payments")));
    var billing =
        m.add(
            "Service",
            team,
            Map.of(
                "name", text("Billing"),
                "tier", literal("core"),
                "endpoints",
                    many(
                        m.member(
                            Map.of(
                                "protocol",
                                literal("http"),
                                "port",
                                Int.of(443),
                                "path",
                                text("/pay"))),
                        m.member(Map.of("protocol", literal("grpc"), "port", Int.of(9090))))));
    var box = env.notation(SERVICES + ":Service.box").orElseThrow();
    var rendered = Labels.render(env, m.lookup(), box, billing);
    assertEquals(List.of("«core»", "Billing"), rendered.lines());
    assertEquals(
        List.of(
            new Labels.Section("endpoints", "Endpoints", List.of("http :443/pay", "grpc :9090"))),
        rendered.sections());
    assertEquals("Service Billing, tier core", rendered.accessibility());
    var node = (Notation.Node) box;
    assertEquals(Notation.Shape.ROUNDED_RECTANGLE, node.shape());
    assertEquals(new BigDecimal("160"), node.defaultSize().width());
    var line = (Notation.Edge) env.notation(SERVICES + ":DependsOn.line").orElseThrow();
    assertEquals(Notation.Decoration.OPEN_ARROW, line.targetEnd());
    assertEquals(Notation.LineStyle.DASHED, line.line());
  }
}
