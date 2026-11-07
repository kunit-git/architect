package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The UML standard libraries (milestone 4e): the primitive types (clause 21) and the standard
 * profile (clause 22.3) are library content of the bundled package, which a model adds once and
 * then uses like its own elements but cannot edit.
 */
class UmlLibrariesTest {
  static final String PRIMITIVES = "org.architect.uml:PrimitiveTypes";
  static final String STANDARD = "org.architect.uml:StandardProfile";

  @Test
  void theBundledPackageShipsThePrimitiveTypesAndTheStandardProfile() {
    var env = UmlEnvironments.uml();
    var primitives = env.library(PRIMITIVES).orElseThrow();
    assertEquals(
        List.of("Boolean", "Integer", "Real", "String", "UnlimitedNatural"),
        primitives.items().stream()
            .filter(i -> i.stereotype().equals(Uml.id("PrimitiveType")))
            .map(UmlLibrariesTest::name)
            .toList());
    var standard = env.library(STANDARD).orElseThrow();
    var stereotypes =
        standard.items().stream().filter(i -> i.stereotype().equals(Uml.id("Stereotype"))).toList();
    assertEquals(33, stereotypes.size(), "every stereotype of UML 2.5.1 Table 22.1");
    var entity = standard.named("Entity").orElseThrow();
    assertEquals(
        List.of("Component"),
        standard.items().stream()
            .filter(
                i -> entity.id().equals(i.ownerId()) && i.stereotype().equals(Uml.id("Extension")))
            .map(i -> ((Literal) i.values().get("metaclass")).name())
            .toList());
  }

  @Test
  void aModelAddsALibraryOnceUsesItAndCannotEditIt() {
    var env = UmlEnvironments.uml();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    editor.execute(new AddLibrary(PRIMITIVES, root));
    editor.execute(new AddLibrary(STANDARD, root));
    var snapshot = editor.state().snapshot();
    assertEquals(List.of(), errors(snapshot), "a fresh model with both libraries has no errors");
    var again =
        assertThrows(
            CommandException.class, () -> editor.execute(new AddLibrary(PRIMITIVES, root)));
    assertEquals("DUPLICATE_ID", again.code());

    var string = env.library(PRIMITIVES).orElseThrow().named("String").orElseThrow().id();
    var customer =
        editor
            .execute(
                new CreateItem(Uml.id("Component"), root, Map.of("name", new Text("Customer"))))
            .created()
            .getFirst();
    editor.execute(
        new CreateItem(
            Uml.id("Property"),
            customer,
            Map.of("name", new Text("email"), "type", new Ref(string))));
    var entity = env.library(STANDARD).orElseThrow().named("Entity").orElseThrow().id();
    editor.execute(
        new CreateItem(
            Uml.id("StereotypeApplication"), customer, Map.of("stereotype", new Ref(entity))));
    snapshot = editor.state().snapshot();
    assertEquals(List.of(), errors(snapshot));
    var component = snapshot.item(customer).orElseThrow();
    assertEquals(new Text("«Entity»"), env.value(snapshot, component, "keywords").orElseThrow());

    var rename =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(string, "name", new Text("Text"))));
    assertTrue(
        rename.problems().stream().anyMatch(d -> d.code().equals("LIBRARY_ITEM_CHANGED")),
        rename.problems().toString());
    var profile = env.library(STANDARD).orElseThrow().roots().getFirst().id();
    var addStereotype =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new CreateItem(
                        Uml.id("Stereotype"), profile, Map.of("name", new Text("Mine")))));
    assertTrue(
        addStereotype.problems().stream().anyMatch(d -> d.code().equals("LIBRARY_ITEM_CHANGED")));

    // Removing the library is deleting its top-level item; what referred to it is cleared.
    editor.execute(new DeleteItems(Set.of(profile)));
    snapshot = editor.state().snapshot();
    assertTrue(snapshot.item(entity).isEmpty());
  }

  private static List<Diagnostic> errors(Snapshot snapshot) {
    return new Validation(snapshot.environment())
        .check(snapshot).stream()
            .map(f -> f.diagnostic())
            .filter(d -> d.severity() == dev.architect.model.Severity.ERROR)
            .toList();
  }

  private static String name(Item i) {
    return ((Text) i.values().get("name")).value();
  }
}
