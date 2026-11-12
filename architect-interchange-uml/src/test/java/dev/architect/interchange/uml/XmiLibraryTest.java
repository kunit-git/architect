package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.testkit.Ids;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The UML standard libraries in XMI (milestone 4e): library items are the OMG's own documents,
 * referenced by href and never written, and an import that refers to them adds the bundled library
 * to the model instead of inventing local copies.
 */
class XmiLibraryTest {
  private static final UUID MODEL = Ids.of("model");

  @Test
  void libraryReferencesAreWrittenAsHrefsAndReadBackToTheLibrary() throws Exception {
    var editor =
        new Editor(
            XmiFixtureTest.empty(MODEL, "Shop"),
            Ids.seeded(3),
            10,
            UmlSamples.capabilities().checks());
    editor.execute(new AddLibrary(UmlLibraries.PRIMITIVES, MODEL));
    editor.execute(new AddLibrary(UmlLibraries.STANDARD, MODEL));
    var env = editor.state().snapshot().environment();
    var string = env.library(UmlLibraries.PRIMITIVES).orElseThrow().named("String").orElseThrow();
    var entity = env.library(UmlLibraries.STANDARD).orElseThrow().named("Entity").orElseThrow();
    var customer =
        editor
            .execute(
                new CreateItem(
                    dev.architect.profile.uml.Uml.id("Component"),
                    MODEL,
                    Map.of("name", new Text("Customer"))))
            .created()
            .getFirst();
    editor.execute(
        new CreateItem(
            dev.architect.profile.uml.Uml.id("Property"),
            customer,
            Map.of("name", new Text("email"), "type", new Ref(string.id()))));
    editor.execute(
        new CreateItem(
            dev.architect.profile.uml.Uml.id("StereotypeApplication"),
            customer,
            Map.of("stereotype", new Ref(entity.id()))));
    var model = editor.state().snapshot();

    var export = UmlXmi.INSTANCE.export(model);
    var xmi = export.text();
    assertEquals(List.of(), export.report(), xmi);
    assertTrue(
        xmi.contains(
            "<type xmi:type=\"uml:PrimitiveType\" href=\"http://www.omg.org/spec/UML/20161101/PrimitiveTypes.xmi#String\"/>"),
        xmi);
    assertTrue(
        xmi.contains(
            "xmlns:StandardProfile=\"http://www.omg.org/spec/UML/20161101/StandardProfile\""),
        xmi);
    assertTrue(xmi.contains("<StandardProfile:Entity "), xmi);
    assertTrue(
        xmi.contains(
            "<appliedProfile xmi:type=\"uml:Profile\" href=\"http://www.omg.org/spec/UML/20161101/StandardProfile.xmi#_0\"/>"),
        xmi);
    assertFalse(xmi.contains("name=\"PrimitiveTypes\""), "the library is not written");
    assertFalse(xmi.contains("name=\"StandardProfile\""), "the library is not written");
    assertFalse(
        java.util.regex.Pattern.compile("[\" ]_library_[0-9a-f-]{36}[\" ]").matcher(xmi).find(),
        "no reference to an unwritten element");

    // Into an empty model: the libraries are added, not copied as local elements.
    var empty = XmiFixtureTest.empty(Ids.of("other"), "Shop");
    var plan = XmiFixtureTest.plan(empty, empty.modelId(), xmi.getBytes(StandardCharsets.UTF_8), 5);
    assertEquals(List.of(), plan.report(), XmiFixtureTest.dump(plan));
    var imported = XmiFixtureTest.apply(empty, plan);
    var email =
        imported.items().stream()
            .filter(i -> i.values().get("name") instanceof Text t && t.value().equals("email"))
            .findFirst()
            .orElseThrow();
    assertEquals(new Ref(string.id()), email.values().get("type"));
    var application =
        imported.items().stream()
            .filter(i -> i.stereotype().name().equals("StereotypeApplication"))
            .findFirst()
            .orElseThrow();
    assertEquals(new Ref(entity.id()), application.values().get("stereotype"));
    assertEquals(
        env.library(UmlLibraries.STANDARD).orElseThrow().items().size()
            + env.library(UmlLibraries.PRIMITIVES).orElseThrow().items().size(),
        imported.items().stream().filter(i -> env.libraryOf(i.id()).isPresent()).count(),
        "both libraries, whole");
    // And the export of the import is the same document, apart from its own IDs.
    assertEquals(strip(xmi), strip(UmlXmi.INSTANCE.export(imported).text()), "a stable round trip");
  }

  private static String strip(String xmi) {
    return xmi.replaceAll("(xmi:id|xmi:uuid|base_Component|type|name)=\"_[^\"]*\"", "$1=\"\"")
        .replaceAll("\"_[0-9a-f-]{36}[^\"]*\"", "\"\"");
  }
}
