package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Changing an item's type along its hierarchy (PX2 of FIX_ARCH.md): a UML component becomes a
 * microservice of the derived {@code uml-services} profile and back, keeping its ID, references,
 * views and connection ends.
 */
class RetypeTest {
  static final String NS = UmlDerivedProfileTest.NS;
  static final StereotypeId MICROSERVICE = new StereotypeId(NS, "Microservice");
  static final StereotypeId CALLS = new StereotypeId(NS, "Calls");

  final ProfileEnvironment env = UmlDerivedProfileTest.env();
  final Editor editor = new Editor(Snapshot.create(UUID.randomUUID(), "Shop", env));
  final UUID root = editor.state().snapshot().modelId();

  @Test
  void aComponentBecomesAMicroserviceAndBackKeepingItsIdentityReferencesAndViews() {
    var diagram = diagram("org.architect.uml", "ComponentDiagram");
    var orders = recipe(diagram, "component", Map.of("owner", root), 40);
    var api = recipe(diagram, "interface", Map.of("owner", root), 400);
    var usage = recipe(diagram, "usage", Map.of("source", orders, "target", api), 0);
    editor.execute(SetValue.of(orders, "name", new Text("Orders")));
    var viewsBefore = views(orders);

    editor.execute(new Retype(orders, MICROSERVICE));
    var s = editor.state().snapshot();
    var microservice = s.item(orders).orElseThrow();
    assertEquals(MICROSERVICE, microservice.stereotype());
    assertEquals(root, microservice.ownerId());
    assertEquals(new Text("Orders"), microservice.get("name").orElseThrow());
    assertEquals(
        new Literal("core"), microservice.get("tier").orElseThrow(), "the target's default");
    assertEquals(viewsBefore, views(orders), "views are kept: Component.box shows a microservice");
    assertEquals(orders, s.item(usage).orElseThrow().ownerId(), "it still owns its usage");
    assertEquals(
        new Ref(api), s.item(usage).orElseThrow().get("supplier").orElseThrow(), "and its end");
    assertEquals(1, views(usage).size(), "the usage's line is still attached");
    assertEquals(List.of(), editor.state().structuralFindings());

    editor.execute(SetValue.of(orders, "team", new Text("core")));
    var item = editor.state().snapshot().item(orders).orElseThrow();
    assertEquals(
        new TreeSet<>(Set.of("team", "tier")),
        Retype.dropped(env, editor.state().snapshot(), item, Uml.id("Component")));
    editor.execute(new Retype(orders, Uml.id("Component")));
    var back = editor.state().snapshot().item(orders).orElseThrow();
    assertEquals(Uml.id("Component"), back.stereotype());
    assertTrue(back.get("team").isEmpty() && back.get("tier").isEmpty(), back.toString());
    assertEquals(new Text("Orders"), back.get("name").orElseThrow());

    editor.undo();
    editor.undo();
    editor.undo();
    assertEquals(
        Uml.id("Component"), editor.state().snapshot().item(orders).orElseThrow().stereotype());
  }

  @Test
  void aViewSwitchesToAPresentationThatShowsTheNewType() {
    var diagram = diagram(NS, "ServiceArchitecture");
    var payments = recipe(diagram, "microservice", Map.of("owner", root), 40);
    var api = recipe(diagram, "interface", Map.of("owner", root), 400);
    var call = recipe(diagram, "calls", Map.of("source", payments, "target", api), 0);
    assertEquals(List.of(NS + ":Microservice.box"), presentations(payments));
    assertEquals(List.of(NS + ":Calls.line"), presentations(call));

    editor.execute(new Retype(payments, Uml.id("Component")));
    editor.execute(new Retype(call, Uml.id("Usage")));
    assertEquals(List.of("org.architect.uml:Component.box"), presentations(payments));
    assertEquals(List.of("org.architect.uml:Usage.line"), presentations(call));
    assertEquals(List.of(), editor.state().structuralFindings());
    var codes =
        new Validation(env)
            .check(editor.state().snapshot()).stream().map(f -> f.diagnostic().code()).toList();
    assertFalse(codes.contains("PRESENTATION_MISMATCH"), codes.toString());

    // A specialization keeps a presentation that still shows it.
    editor.execute(new Retype(call, CALLS));
    assertEquals(List.of("org.architect.uml:Usage.line"), presentations(call));
    assertEquals(
        new Literal("http"),
        editor.state().snapshot().item(call).orElseThrow().get("protocol").get());
  }

  @Test
  void aTypeOutsideTheHierarchyOrAbstractIsRejectedAndChangesNothing() {
    var diagram = diagram("org.architect.uml", "ComponentDiagram");
    var orders = recipe(diagram, "component", Map.of("owner", root), 40);
    var before = editor.state();
    var unrelated =
        assertThrows(
            CommandException.class, () -> editor.execute(new Retype(orders, Uml.id("Interface"))));
    assertEquals("INVALID_VALUE", unrelated.code());
    var abstractType =
        assertThrows(
            CommandException.class, () -> editor.execute(new Retype(orders, Uml.id("Classifier"))));
    assertEquals("ABSTRACT_STEREOTYPE", abstractType.code());
    assertSame(before, editor.state());
    assertTrue(Retype.candidates(env, Uml.id("Component")).contains(MICROSERVICE));
    assertFalse(Retype.candidates(env, Uml.id("Component")).contains(Uml.id("Interface")));
  }

  private UUID diagram(String namespace, String type) {
    return editor
        .execute(new CreateDiagram(new DiagramTypeId(namespace, type), root, type))
        .created()
        .getFirst();
  }

  private UUID recipe(UUID diagram, String recipe, Map<String, UUID> inputs, int x) {
    var result =
        editor.execute(new RunRecipe(diagram, recipe, inputs, dev.architect.model.Point.of(x, 40)));
    var snapshot = result.state().snapshot();
    return result.created().stream()
        .filter(id -> snapshot.item(id).isPresent())
        .findFirst()
        .orElseThrow();
  }

  private List<UUID> views(UUID item) {
    var s = editor.state().snapshot();
    var out = new ArrayList<UUID>();
    s.nodes().values().stream().filter(n -> n.itemId().equals(item)).forEach(n -> out.add(n.id()));
    s.edges().values().stream().filter(e -> e.itemId().equals(item)).forEach(e -> out.add(e.id()));
    Collections.sort(out);
    return out;
  }

  private List<String> presentations(UUID item) {
    var s = editor.state().snapshot();
    var out = new ArrayList<String>();
    s.nodes().values().stream()
        .filter(n -> n.itemId().equals(item))
        .forEach(n -> out.add(n.presentation()));
    s.edges().values().stream()
        .filter(e -> e.itemId().equals(item))
        .forEach(e -> out.add(e.presentation()));
    return out;
  }
}
