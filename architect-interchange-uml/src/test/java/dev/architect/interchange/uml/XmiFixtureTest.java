package dev.architect.interchange.uml;

import static dev.architect.profile.uml.UmlModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.Loss;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The provenance-recorded fixture {@code fixtures/omg-library.xmi} (P7-59, P7-62) imported into a
 * UML-profile model: supported constructs in common serializations are imported, everything else is
 * reported with a stable code and the XMI ID concerned, and importing the file again changes
 * nothing.
 */
class XmiFixtureTest {
  private static final UUID MODEL = Ids.of("model");

  static byte[] fixture(String name) throws IOException {
    try (var in = XmiFixtureTest.class.getResourceAsStream("/fixtures/" + name)) {
      return Objects.requireNonNull(in, name).readAllBytes();
    }
  }

  static String dump(ImportPlan plan) {
    return String.join("\n", plan.report().stream().map(Loss::toString).toList());
  }

  static Snapshot empty(UUID id, String name) {
    return UmlModels.create(id, name).build();
  }

  static Snapshot apply(Snapshot model, ImportPlan plan) {
    var editor = new Editor(model, Ids.seeded(99), 10, UmlSamples.capabilities().checks());
    editor.execute(plan.edit("Import"));
    return editor.state().snapshot();
  }

  static ImportPlan plan(Snapshot model, UUID target, byte[] xmi, long seed) throws Exception {
    return UmlXmi.INSTANCE.plan(model, target, xmi, "test:library", Ids.seeded(seed));
  }

  static Item byXmiId(Snapshot model, String xmiId) {
    return model.items().stream()
        .filter(e -> ExternalIds.of(e).map(ExternalIds.Identity::id).orElse("").equals(xmiId))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No item imported from " + xmiId));
  }

  @Test
  void libraryFixtureImportsTheSubsetAndReportsEverythingElse() throws Exception {
    var model = empty(MODEL, "Target");
    var plan = plan(model, MODEL, fixture("omg-library.xmi"), 7);
    var entries = plan.report().stream().map(l -> l.code() + " " + l.externalId()).toList();
    assertEquals(
        List.of(
            "DIAGRAM_NOT_IMPORTED diagram1",
            "METACLASS_CHANGED R1",
            "MULTIPLE_VALUES X1",
            "TAG_NOT_IMPORTED app1",
            "TOOL_EXTENSION_NOT_IMPORTED null",
            "UNSUPPORTED_ELEMENT Lent.deferred"),
        entries,
        () -> dump(plan));
    assertEquals(List.of(), plan.findings().stream().filter(f -> f.blocking()).toList());
    var result = apply(model, plan);

    var exec = byXmiId(result, "I.exec");
    assertEquals(
        byXmiId(result, "m1").id(), ref(exec, "start"), "executions are imported (4c step 9)");
    assertEquals(byXmiId(result, "I.book").id(), ref(exec, "covered"));
    var lost = byXmiId(result, "m3");
    assertNull(ref(lost, "receiver"), "a lost message has no receiver");
    assertEquals(byXmiId(result, "I.book").id(), lost.ownerId());

    var copy = byXmiId(result, "Act.check.copy");
    assertEquals("InputPin", copy.stereotype().name(), "pins are imported (4c step 9)");
    assertEquals(byXmiId(result, "Act.check").id(), copy.ownerId());

    var book = byXmiId(result, "Book");
    var lending = byXmiId(result, "lending");
    assertEquals(lending.id(), book.ownerId());
    assertEquals("A lendable title.", text(book, "documentation"));
    var edition = byXmiId(result, "Edition");
    assertEquals(book.id(), edition.ownerId(), "a nested classifier (4c step 6)");
    assertNull(edition.ownerRole(), "nestedClassifiers, the default role of a class in a class");
    assertEquals("Signal", byXmiId(result, "Overdue").stereotype().name());
    var reserve = byXmiId(result, "UC2");
    assertEquals(
        new Many(List.of(new Ref(book.id()), new Ref(byXmiId(result, "Member").id()))),
        reserve.values().get("subject"),
        "a use case names all its subjects (4c step 9)");
    var loan = byXmiId(result, "A3");
    assertEquals(book.id(), loan.ownerId(), "an n-ary association is owned by end 0's type");
    assertEquals(new Ref(byXmiId(result, "Member").id()), endField(loan, 2, "type"));

    var strings =
        result.items().stream()
            .filter(e -> e.stereotype().name().equals("PrimitiveType"))
            .filter(e -> text(e, "name").equals("String"))
            .toList();
    assertEquals(1, strings.size(), "one String type for every href");
    var primitives = result.environment().library(UmlLibraries.PRIMITIVES).orElseThrow();
    assertEquals(
        primitives.named("String").orElseThrow().id(),
        strings.getFirst().id(),
        "the String of the bundled library, added with the import");
    assertEquals(primitives.roots().getFirst().id(), strings.getFirst().ownerId());
    assertEquals(MODEL, result.item(strings.getFirst().ownerId()).orElseThrow().ownerId());
    var title = byXmiId(result, "Book.title");
    assertEquals(strings.getFirst().id(), ref(title, "type"));
    assertEquals("private", literal(title, "visibility"));
    var isbnDefault = byXmiId(result, "Book.isbn.default");
    assertEquals("LiteralString", isbnDefault.stereotype().name());
    assertEquals(byXmiId(result, "Book.isbn").id(), isbnDefault.ownerId());
    assertEquals("000", text(isbnDefault, "value"));
    assertEquals(new Bool(true), byXmiId(result, "Book.isbn").values().get("isReadOnly"));
    var lend = byXmiId(result, "Book.lend");
    var returned = byXmiId(result, "Book.lend.result");
    assertEquals(lend.id(), returned.ownerId(), "the return parameter is a parameter");
    assertEquals("return", literal(returned, "direction"));
    assertEquals("", text(returned, "name"));
    assertEquals("Boolean", text(result.item(ref(returned, "type")).orElseThrow(), "name"));
    assertEquals(byXmiId(result, "Member").id(), ref(byXmiId(result, "Book.lend.member"), "type"));

    var association = byXmiId(result, "A1");
    assertEquals(byXmiId(result, "Copy").id(), association.ownerId(), "owned by end 0's type");
    assertEquals(new Text("copies"), endField(association, 0, "name"));
    assertEquals(new Text("0..*"), endField(association, 0, "multiplicity"));
    assertEquals(new Bool(true), endField(association, 0, "navigable"), "owned by a class");
    assertEquals(new Bool(false), endField(association, 1, "navigable"));
    assertEquals(new Ref(book.id()), endField(association, 1, "type"));
    // UML 2.5.1 §11.5.4 (UB-P1 corrected): the part's end carries the composition.
    assertEquals(new Literal("composite"), endField(association, 0, "aggregation"));
    assertEquals(new Literal("none"), endField(association, 1, "aggregation"));
    assertEquals(
        List.of("Book.copies", "A1.book"), ExternalIds.of(association).orElseThrow().ends());
    assertFalse(result.items().stream().anyMatch(e -> text(e, "name").equals("copies")));

    var member = byXmiId(result, "Member");
    assertEquals(member.id(), byXmiId(result, "U1").ownerId(), "a usage is owned by its client");
    var realization = byXmiId(result, "R1");
    assertEquals(book.id(), realization.ownerId());
    assertEquals(byXmiId(result, "Lendable").id(), ref(realization, "contract"));

    var lendBook = byXmiId(result, "UC1");
    assertEquals(MODEL, lendBook.ownerId(), "a use case stays where UML packages it");
    assertEquals(new Many(List.of(new Ref(book.id()))), lendBook.values().get("subject"));
    assertEquals(MODEL, byXmiId(result, "UC2").ownerId());
    var extend = byXmiId(result, "X1");
    assertEquals(byXmiId(result, "UC1.noCopy").id(), ref(extend, "extensionLocation"));

    var t2 = byXmiId(result, "t2");
    // 4c step 8: the trigger names a call event of Book.lend; effect and entry are behaviors.
    var trigger = byXmiId(result, "t2.trigger");
    assertEquals(t2.id(), trigger.ownerId());
    var lendEvent = byXmiId(result, "lendEvent");
    assertEquals(lendEvent.id(), ref(trigger, "event"));
    assertEquals(byXmiId(result, "Book.lend").id(), ref(lendEvent, "operation"));
    var guard = byXmiId(result, "t2.guard");
    assertEquals(t2.id(), guard.ownerId());
    assertEquals("guard", guard.ownerRole(), "UML's guard is one of the transition's owned rules");
    var spec = byXmiId(result, "t2.guard.spec");
    assertEquals(guard.id(), spec.ownerId());
    assertEquals(new Many(List.of(new Text("copies > 0"))), spec.values().get("body"));
    var effect = byXmiId(result, "t2.effect");
    assertEquals(t2.id(), effect.ownerId());
    assertEquals(new Many(List.of(new Text("stamp()"))), effect.values().get("body"));
    var entry = byXmiId(result, "Available.entry");
    assertEquals(byXmiId(result, "Available").id(), entry.ownerId());
    assertEquals("entry", entry.ownerRole());
    assertEquals(new Many(List.of(new Text("shelve()"))), entry.values().get("body"));
    assertEquals("initial", literal(byXmiId(result, "SM.initial"), "kind"));
    // 4c step 9: transition kinds and connection points are imported.
    assertEquals("local", literal(t2, "kind"));
    var entryPoint = byXmiId(result, "SM.entry");
    assertEquals(byXmiId(result, "SM").id(), entryPoint.ownerId());
    assertEquals("entryPoint", literal(entryPoint, "kind"));

    var m1 = byXmiId(result, "m1");
    var m2 = byXmiId(result, "m2");
    assertEquals(byXmiId(result, "I").id(), ref(m1, "enclosing"));
    assertTrue(m1.order().compareTo(m2.order()) < 0);
    assertEquals("reply", literal(m2, "messageSort"));
    assertEquals(byXmiId(result, "I.librarian").id(), m1.ownerId());
    assertEquals(byXmiId(result, "Librarian").id(), ref(byXmiId(result, "I.librarian"), "type"));

    var check = byXmiId(result, "Act.check");
    assertEquals(
        new Many(List.of(new Ref(byXmiId(result, "Act.desk").id()))),
        check.values().get("partition"));
    assertEquals("", text(byXmiId(result, "Act.f2"), "guard"), "the default guard");

    var stereotype = byXmiId(result, "Catalogued");
    assertEquals(
        List.of("Class"),
        result.children(stereotype.id()).stream()
            .filter(c -> c.stereotype().name().equals("Extension"))
            .map(c -> literal(c, "metaclass"))
            .toList());
    assertEquals(
        "http://example.com/profiles/library",
        ExternalIds.of(byXmiId(result, "LibProfile")).orElseThrow().uri());
    var standard = result.environment().library(UmlLibraries.STANDARD).orElseThrow();
    var entity = byXmiId(result, "app2");
    assertEquals(book.id(), entity.ownerId(), "a standard stereotype applies the library's (4e)");
    assertEquals(standard.named("Entity").orElseThrow().id(), ref(entity, "stereotype"));
    var application = byXmiId(result, "app1");
    assertEquals(book.id(), application.ownerId());
    assertEquals(
        taggedValues(application.id(), Map.of(byXmiId(result, "Catalogued.shelf").id(), "B-12")),
        application.values().get("values"));
  }

  @Test
  void importingTheFixtureAgainChangesNothingAndAnEditedFileUpdatesInPlace() throws Exception {
    var model = empty(MODEL, "Target");
    var xmi = fixture("omg-library.xmi");
    var first = apply(model, plan(model, MODEL, xmi, 7));

    var again = plan(first, MODEL, xmi, 8);
    assertEquals(List.of(), again.records());
    assertEquals(0, again.created());
    var library =
        first.items().stream()
            .filter(i -> first.environment().libraryOf(i.id()).isPresent())
            .count();
    assertEquals(first.items().size() - 1 - library, again.unchanged(), "the file's items");

    var edited =
        new String(xmi, StandardCharsets.UTF_8)
            .replace("name=\"Copy\"", "name=\"Item\"")
            .getBytes(StandardCharsets.UTF_8);
    var update = plan(first, MODEL, edited, 9);
    assertEquals(1, update.updated());
    assertEquals(0, update.created());
    var copy = byXmiId(first, "Copy");
    assertEquals(List.of(copy.id()), update.records().stream().map(Item::id).toList());
    assertEquals("Item", text(update.records().getFirst(), "name"));
  }

  @Test
  void anImportIntoAPackageNestsTheRootContent() throws Exception {
    var target = Ids.of("package:Imports");
    var model =
        UmlModels.create(MODEL, "Target").add(target, MODEL, "Package", "name", "Imports").build();
    var result = apply(model, plan(model, target, fixture("omg-library.xmi"), 7));
    assertEquals(target, byXmiId(result, "lending").ownerId());
    assertEquals(target, byXmiId(result, "LibProfile").ownerId());
  }

  @Test
  void unreadableAndHostileInputIsRefusedWithoutReadingAnything() {
    var model = empty(MODEL, "Target");
    var xxe =
        """
        <?xml version="1.0"?>
        <!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001">&e;</xmi:XMI>
        """;
    for (var input : List.of(xxe, "not xml", "<a/>", "<xmi:XMI xmlns:xmi=\"" + Xmi.XMI_NS + "\"/>"))
      assertThrows(
          XmiException.class,
          () -> plan(model, MODEL, input.getBytes(StandardCharsets.UTF_8), 1),
          input);
  }

  @Test
  void theTargetMustBeAPackageOrTheModelRoot() {
    var shop = UmlSamples.shop();
    var aClass =
        shop.items().stream()
            .filter(e -> e.stereotype().name().equals("Class"))
            .findFirst()
            .orElseThrow();
    assertThrows(
        IllegalArgumentException.class,
        () -> plan(shop, aClass.id(), fixture("omg-library.xmi"), 1));
  }

  @Test
  void onlyModelsOfTheUmlProfileAreSupported() {
    var services = dev.architect.testkit.ServicesModel.build();
    assertFalse(UmlXmi.INSTANCE.supports(services.environment()));
    assertTrue(UmlXmi.INSTANCE.supports(UmlSamples.environment()));
    assertThrows(IllegalArgumentException.class, () -> UmlXmi.INSTANCE.export(services));
  }
}
