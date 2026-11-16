package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.interchange.Loss;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.Text;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * UML XMI of a model of a profile that extends UML (FIX_ARCH.md PX3, first cut): the base content
 * is written and read back as UML, and what the extension adds is reported as losses.
 */
class XmiExtensionTest {
  static final String NS = "com.example.umlservices";
  private static final UUID OTHER = Ids.of("model:other");

  @TempDir Path temp;

  ProfileEnvironment services() throws Exception {
    var dir = temp.resolve("uml-services");
    DirectoryContents.copy(
        Path.of("..", "samples", "profiles", "uml-services").toAbsolutePath().normalize(), dir);
    var manifest = dir.resolve(ProfileManifest.FILE);
    Files.writeString(
        manifest,
        Files.readString(manifest)
            .replaceFirst(
                "(\"id\": \"org.architect.uml\",\\s*\"version\": )\"[0-9.]+\"",
                "$1\"" + UmlProfile.VERSION + "\""));
    var loaded = Profiles.load(dir, List.of(), UmlSamples.capabilities());
    assertTrue(loaded.ok(), loaded.problems().toString());
    return loaded.environment();
  }

  Snapshot extended() throws Exception {
    var editor = new Editor(Snapshot.create(Ids.of("model:services"), "Shop", services()));
    var root = editor.state().snapshot().modelId();
    var map = diagram(editor, NS, "ServiceArchitecture", root);
    var orders = recipe(editor, map, "microservice", Map.of("owner", root), 40);
    var api = recipe(editor, map, "interface", Map.of("owner", root), 400);
    recipe(editor, map, "calls", Map.of("source", orders, "target", api), 0);
    editor.execute(SetValue.of(orders, "name", new Text("Orders")));
    editor.execute(SetValue.of(orders, "team", new Text("core")));
    editor.execute(SetValue.of(api, "name", new Text("OrderApi")));
    var components = diagram(editor, "org.architect.uml", "ComponentDiagram", root);
    var billing = recipe(editor, components, "component", Map.of("owner", root), 40);
    editor.execute(SetValue.of(billing, "name", new Text("Billing")));
    editor.execute(
        new AddNode(components, orders, dev.architect.model.Bounds.of(300, 40, 160, 90)));
    return editor.state().snapshot();
  }

  @Test
  void anExtendedModelIsWrittenAsUmlWithItsExtensionReportedAsLosses() throws Exception {
    var model = extended();
    assertTrue(UmlXmi.INSTANCE.supports(model.environment()));
    var export = UmlXmi.INSTANCE.export(model);
    XmiDocument.parse(export.bytes());
    var codes = export.report().stream().map(Loss::code).toList();
    assertEquals(
        2,
        codes.stream().filter("EXTENSION_STEREOTYPE_NOT_EXPORTED"::equals).count(),
        export.report().toString());
    assertTrue(codes.contains("EXTENSION_VALUE_NOT_EXPORTED"), codes.toString());
    assertTrue(codes.contains("DIAGRAM_NOT_EXPORTED"), codes.toString());
    assertTrue(
        export.report().stream()
            .anyMatch(l -> l.message().contains("team") && l.message().contains("Orders")),
        export.report().toString());
    assertTrue(export.text().contains("name=\"Orders\""), "the microservice is a component");
    assertEquals(export.text(), UmlXmi.INSTANCE.export(model).text(), "deterministic");

    // The base content reads back into a plain UML model.
    var empty = UmlModels.create(OTHER, "Other").add(OTHER, null, "Model", "name", "Other").build();
    var plan = UmlXmi.INSTANCE.plan(empty, OTHER, export.bytes(), "test:ext", Ids.seeded(3));
    var imported = XmiFixtureTest.apply(empty, plan);
    var orders = named(imported, "Orders");
    assertEquals("org.architect.uml:Component", orders.stereotype().toString());
    assertEquals("org.architect.uml:Component", named(imported, "Billing").stereotype().toString());
    assertEquals(
        "org.architect.uml:Interface", named(imported, "OrderApi").stereotype().toString());
    assertEquals(1, imported.diagrams().size(), "the UML component diagram");
  }

  static Item named(Snapshot s, String name) {
    return s.items().stream()
        .filter(i -> i.get("name").orElse(null) instanceof Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + name));
  }

  private static UUID diagram(Editor editor, String ns, String type, UUID owner) {
    return editor
        .execute(new CreateDiagram(new DiagramTypeId(ns, type), owner, type))
        .created()
        .getFirst();
  }

  private static UUID recipe(
      Editor editor, UUID diagram, String recipe, Map<String, UUID> inputs, int x) {
    var result = editor.execute(new RunRecipe(diagram, recipe, inputs, Point.of(x, 40)));
    var snapshot = result.state().snapshot();
    return result.created().stream()
        .filter(id -> snapshot.item(id).isPresent())
        .findFirst()
        .orElseThrow();
  }
}
