package dev.architect.interchange;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.ModelEditor;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The provenance-recorded fixture {@code fixtures/omg-library.xmi} (P7-59, P7-62): supported
 * constructs in common serializations are imported, everything else is reported with a stable code
 * and the XMI ID concerned, and importing the file again changes nothing.
 */
class XmiFixtureTest {
  private static final UUID MODEL = Ids.of("model");

  static byte[] fixture(String name) throws IOException {
    try (var in = XmiFixtureTest.class.getResourceAsStream("/fixtures/" + name)) {
      return Objects.requireNonNull(in, name).readAllBytes();
    }
  }

  static String dump(XmiImport.Plan plan) {
    return String.join("\n", plan.report().stream().map(Loss::toString).toList());
  }

  static ModelSnapshot apply(ModelSnapshot model, XmiImport.Plan plan) {
    var editor = new ModelEditor(model, Ids.seeded(99), 10);
    editor.execute("Import", List.of(plan.command("Import")));
    return editor.state().snapshot();
  }

  static Element byXmiId(ModelSnapshot model, String xmiId) {
    return model.elements().values().stream()
        .filter(e -> ExternalIds.of(e).map(ExternalIds.Identity::id).orElse("").equals(xmiId))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No element imported from " + xmiId));
  }

  @Test
  void libraryFixtureImportsTheSubsetAndReportsEverythingElse() throws Exception {
    var model = ModelSnapshot.create(MODEL, "Target");
    var plan =
        XmiImport.plan(model, MODEL, fixture("omg-library.xmi"), "test:library", Ids.seeded(7));
    var entries = plan.report().stream().map(l -> l.code() + " " + l.externalId()).toList();
    assertEquals(
        List.of(
            "DIAGRAM_NOT_IMPORTED diagram1",
            "ELEMENT_NOT_IMPORTED A3",
            "EXECUTION_NOT_IMPORTED I.exec",
            "METACLASS_CHANGED R1",
            "MULTIPLE_SUBJECTS UC2",
            "MULTIPLE_VALUES X1",
            "PROPERTY_NOT_IMPORTED Book.isbn",
            "PROPERTY_NOT_IMPORTED t2",
            "RELOCATED Edition",
            "TAG_NOT_IMPORTED app1",
            "TOOL_EXTENSION_NOT_IMPORTED null",
            "UNSUPPORTED_ELEMENT Lent.deferred",
            "UNSUPPORTED_MESSAGE m3",
            "UNSUPPORTED_METACLASS Act.check.copy",
            "UNSUPPORTED_METACLASS Overdue",
            "UNSUPPORTED_METACLASS SM.entry",
            "UNSUPPORTED_PROFILE app2",
            "UNSUPPORTED_VALUE A3"),
        entries,
        () -> dump(plan));
    assertEquals(List.of(), plan.diagnostics());
    var result = apply(model, plan);

    var book = (UmlClass) byXmiId(result, "Book");
    var lending = byXmiId(result, "lending");
    assertEquals(lending.id(), book.ownerId());
    assertEquals("A lendable title.", book.documentation());
    assertEquals(lending.id(), byXmiId(result, "Edition").ownerId(), "relocated");

    var strings =
        result.elements().values().stream()
            .filter(e -> e instanceof UmlPrimitiveType && e.label().equals("String"))
            .toList();
    assertEquals(1, strings.size(), "one String type for every href");
    assertEquals(MODEL, strings.getFirst().ownerId());
    var title = (UmlAttribute) byXmiId(result, "Book.title");
    assertEquals(strings.getFirst().id(), title.typeId());
    assertEquals(Visibility.PRIVATE, title.visibility());
    assertEquals("000", ((UmlAttribute) byXmiId(result, "Book.isbn")).defaultValue());
    var lend = (UmlOperation) byXmiId(result, "Book.lend");
    assertEquals("Boolean", result.element(lend.returnTypeId()).orElseThrow().label());
    assertEquals(
        byXmiId(result, "Member").id(),
        ((UmlParameter) byXmiId(result, "Book.lend.member")).typeId());

    var association = (Association) byXmiId(result, "A1");
    var copies = association.ends().get(0);
    var bookEnd = association.ends().get(1);
    assertEquals(byXmiId(result, "Copy").id(), copies.typeId());
    assertEquals("copies", copies.name());
    assertEquals(Multiplicity.MANY, copies.multiplicity());
    assertTrue(copies.navigable(), "an end owned by a class is navigable");
    assertFalse(bookEnd.navigable());
    assertEquals(Aggregation.COMPOSITE, bookEnd.aggregation(), "the whole's end");
    assertEquals(Aggregation.NONE, copies.aggregation());
    assertEquals(
        List.of("Book.copies", "A1.book"), ExternalIds.of(association).orElseThrow().ends());
    assertFalse(result.elements().values().stream().anyMatch(e -> e.label().equals("copies")));

    var member = byXmiId(result, "Member");
    assertEquals(member.id(), byXmiId(result, "U1").ownerId(), "a usage is owned by its client");
    var realization = (InterfaceRealization) byXmiId(result, "R1");
    assertEquals(book.id(), realization.ownerId());
    assertEquals(byXmiId(result, "Lendable").id(), realization.contractId());

    assertEquals(book.id(), byXmiId(result, "UC1").ownerId(), "the subject owns the use case");
    assertEquals(MODEL, byXmiId(result, "UC2").ownerId());
    var extend = (Extend) byXmiId(result, "X1");
    assertEquals(byXmiId(result, "UC1.noCopy").id(), extend.extensionPointId());

    var t2 = (Transition) byXmiId(result, "t2");
    assertEquals("lend", t2.trigger());
    assertEquals("copies > 0", t2.guard());
    assertEquals("stamp()", t2.effect());
    assertEquals("shelve()", ((UmlState) byXmiId(result, "Available")).entry());
    assertEquals(
        PseudostateKind.INITIAL, ((Pseudostate) byXmiId(result, "SM.initial")).pseudostateKind());

    var m1 = (Message) byXmiId(result, "m1");
    var m2 = (Message) byXmiId(result, "m2");
    assertEquals(byXmiId(result, "I").id(), m1.enclosingId());
    assertTrue(m1.order().compareTo(m2.order()) < 0);
    assertEquals(MessageSort.REPLY, m2.messageSort());
    assertEquals(byXmiId(result, "I.librarian").id(), m1.ownerId());
    assertEquals(
        byXmiId(result, "Librarian").id(), ((Lifeline) byXmiId(result, "I.librarian")).typeId());

    var check = (OpaqueAction) byXmiId(result, "Act.check");
    assertEquals(byXmiId(result, "Act.desk").id(), check.partitionId());
    assertEquals("", ((ActivityEdge) byXmiId(result, "Act.f2")).guard(), "the default guard");

    var stereotype = (UmlStereotype) byXmiId(result, "Catalogued");
    assertEquals(Set.of(ElementKind.CLASS), stereotype.metaclasses());
    assertEquals(
        "http://example.com/profiles/library",
        ExternalIds.of(byXmiId(result, "LibProfile")).orElseThrow().uri());
    var application = (StereotypeApplication) byXmiId(result, "app1");
    assertEquals(book.id(), application.ownerId());
    assertEquals(Map.of(byXmiId(result, "Catalogued.shelf").id(), "B-12"), application.values());
  }

  @Test
  void importingTheFixtureAgainChangesNothingAndAnEditedFileUpdatesInPlace() throws Exception {
    var model = ModelSnapshot.create(MODEL, "Target");
    var xmi = fixture("omg-library.xmi");
    var first = apply(model, XmiImport.plan(model, MODEL, xmi, "test:library", Ids.seeded(7)));

    var again = XmiImport.plan(first, MODEL, xmi, "test:library", Ids.seeded(8));
    assertEquals(List.of(), again.records());
    assertEquals(0, again.created());
    assertEquals(first.elements().size() - 1, again.unchanged());

    var edited =
        new String(xmi, StandardCharsets.UTF_8)
            .replace("name=\"Copy\"", "name=\"Item\"")
            .getBytes(StandardCharsets.UTF_8);
    var update = XmiImport.plan(first, MODEL, edited, "test:library", Ids.seeded(9));
    assertEquals(1, update.updated());
    assertEquals(0, update.created());
    var copy = byXmiId(first, "Copy");
    assertEquals(List.of(copy.id()), update.records().stream().map(Element::id).toList());
    assertEquals("Item", update.records().getFirst().label());
  }

  @Test
  void anImportIntoAPackageNestsTheRootContent() throws Exception {
    var target = Ids.of("package:Imports");
    var model =
        ModelSnapshot.create(MODEL, "Target")
            .edit()
            .put(new UmlPackage(target, MODEL, "Imports", Visibility.PUBLIC, "", Extensions.NONE))
            .build();
    var result =
        apply(
            model,
            XmiImport.plan(
                model, target, fixture("omg-library.xmi"), "test:library", Ids.seeded(7)));
    assertEquals(target, byXmiId(result, "lending").ownerId());
    assertEquals(target, byXmiId(result, "LibProfile").ownerId());
  }

  @Test
  void unreadableAndHostileInputIsRefusedWithoutReadingAnything() {
    var model = ModelSnapshot.create(MODEL, "Target");
    var xxe =
        """
        <?xml version="1.0"?>
        <!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]>
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001">&e;</xmi:XMI>
        """;
    for (var input : List.of(xxe, "not xml", "<a/>", "<xmi:XMI xmlns:xmi=\"" + Xmi.XMI_NS + "\"/>"))
      assertThrows(
          XmiException.class,
          () ->
              XmiImport.plan(
                  model,
                  MODEL,
                  input.getBytes(StandardCharsets.UTF_8),
                  "test:library",
                  Ids.seeded(1)),
          input);
  }

  @Test
  void theTargetMustBeAPackageOrTheModelRoot() {
    var shop = dev.architect.testkit.ShopModel.snapshot();
    var aClass =
        shop.elements().values().stream()
            .filter(e -> e instanceof UmlClass)
            .findFirst()
            .orElseThrow();
    assertThrows(
        IllegalArgumentException.class,
        () ->
            XmiImport.plan(
                shop, aClass.id(), fixture("omg-library.xmi"), "test:library", Ids.seeded(1)));
  }
}
