package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.interchange.Loss;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.profile.uml.UmlGallery;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * UMLDI diagram interchange (milestone 4e, UB-S12): every diagram of the shop and of the gallery
 * (all fourteen families) is written as UMLDI and read back into another model exactly; importing
 * the same file again plans nothing; a file of another tool, without Architect's records, is read
 * from the interchange alone, and what it cannot keep is reported.
 */
class XmiDiagramTest {
  private static final UUID OTHER = Ids.of("diagram:other");

  /** Imports {@code model}'s export into an empty model and returns it. */
  static Snapshot roundTrip(Snapshot model) throws Exception {
    var export = UmlXmi.INSTANCE.export(model);
    assertEquals(List.of(), export.report(), () -> export.report().toString());
    // The file's root documentation goes into a root that has it already.
    var documentation = UmlModels.text(model.item(model.modelId()).orElseThrow(), "documentation");
    var empty =
        UmlModels.create(OTHER, "Other")
            .add(OTHER, null, "Model", "name", "Other", "documentation", documentation)
            .build();
    var plan = UmlXmi.INSTANCE.plan(empty, OTHER, export.bytes(), "test:diagrams", Ids.seeded(5));
    assertEquals(
        List.of(),
        plan.report(),
        () -> String.join("\n", plan.report().stream().map(Loss::toString).toList()));
    assertEquals(model.diagrams().size(), plan.diagrams().size());
    assertEquals(model.nodes().size(), plan.nodes().size());
    assertEquals(model.edges().size(), plan.edges().size());
    var imported = XmiFixtureTest.apply(empty, plan);
    var again =
        UmlXmi.INSTANCE.plan(imported, OTHER, export.bytes(), "test:diagrams", Ids.seeded(6));
    assertEquals(List.of(), again.diagrams(), "importing the file again changes no diagram");
    assertEquals(List.of(), again.nodes());
    assertEquals(List.of(), again.edges());
    return imported;
  }

  /** Every view of {@code original} has a view of the corresponding item in {@code imported}. */
  static void assertSameDiagrams(Snapshot original, Snapshot imported) {
    var items = new HashMap<UUID, UUID>();
    items.put(original.modelId(), imported.modelId());
    for (var e : imported.items())
      ExternalIds.of(e)
          .flatMap(i -> ExternalIds.parseNativeId(i.id()))
          .ifPresent(source -> items.put(source, e.id()));
    var views = new HashMap<UUID, UUID>();
    for (var d : imported.diagrams().values()) views.put(source(d.extensions()), d.id());
    for (var n : imported.nodes().values()) views.put(source(n.extensions()), n.id());
    for (var e : imported.edges().values()) views.put(source(e.extensions()), e.id());
    for (var d : original.diagrams().values()) {
      var copy = imported.diagrams().get(views.get(d.id()));
      assertNotNull(copy, d.name());
      assertEquals(d.type(), copy.type(), d.name());
      assertEquals(d.name(), copy.name());
      assertEquals(items.get(d.ownerId()), copy.ownerId(), d.name());
    }
    for (var n : original.nodes().values()) {
      var copy = imported.nodes().get(views.get(n.id()));
      assertNotNull(copy, n.presentation());
      assertEquals(
          new NodeView(
              copy.id(),
              views.get(n.diagramId()),
              items.get(n.itemId()),
              n.presentation(),
              n.parentId() == null ? null : views.get(n.parentId()),
              n.bounds(),
              n.style(),
              copy.extensions()),
          copy,
          n.presentation());
    }
    for (var e : original.edges().values()) {
      var copy = imported.edges().get(views.get(e.id()));
      assertNotNull(copy, e.presentation());
      assertEquals(e.presentation(), copy.presentation());
      assertEquals(items.get(e.itemId()), copy.itemId());
      assertEquals(
          e.ends().stream().map(end -> views.get(end.viewId())).toList(),
          copy.ends().stream().map(EdgeView.End::viewId).toList(),
          e.presentation());
      assertEquals(
          e.ends().stream().map(EdgeView.End::role).toList(),
          copy.ends().stream().map(EdgeView.End::role).toList());
      assertEquals(e.points(), copy.points());
      assertEquals(e.hub(), copy.hub());
      assertEquals(e.labels(), copy.labels());
      assertEquals(e.style(), copy.style());
    }
  }

  private static UUID source(dev.architect.model.Extensions extensions) {
    return ExternalIds.fromJson(extensions.values().get(ExternalIds.KEY))
        .flatMap(i -> ExternalIds.parseNativeId(i.id()))
        .orElse(null);
  }

  @Test
  void theShopsDiagramsRoundTrip() throws Exception {
    var shop = UmlSamples.shop();
    assertSameDiagrams(shop, roundTrip(shop));
  }

  @Test
  void everyDiagramFamilyRoundTrips() throws Exception {
    var gallery = UmlGallery.build();
    var shop = UmlSamples.shop();
    var families = new TreeSet<String>();
    for (var m : List.of(gallery, shop))
      for (var d : m.diagrams().values()) families.add(d.type().name());
    assertEquals(14, families.size(), "the shop and the gallery have every family: " + families);
    assertSameDiagrams(gallery, roundTrip(gallery));
  }

  @Test
  void theExportIsValidUmldi() throws Exception {
    var xmi = new StringBuilder();
    for (var m : List.of(UmlGallery.build(), UmlSamples.shop())) {
      var text = UmlXmi.INSTANCE.export(m).text();
      XmiSchemaTest.assertValid("export", text);
      xmi.append(text);
    }
    for (var umldi :
        List.of(
            "UMLClassDiagram",
            "UMLPackageDiagram",
            "UMLComponentDiagram",
            "UMLCompositeStructureDiagram",
            "UMLDeploymentDiagram",
            "UMLObjectDiagram",
            "UMLProfileDiagram",
            "UMLUseCaseDiagram",
            "UMLActivityDiagram",
            "UMLStateMachineDiagram",
            "UMLInteractionDiagram"))
      assertTrue(xmi.toString().contains("xmi:type=\"umldi:" + umldi + "\""), umldi);
    for (var kind : List.of("communication", "timing"))
      assertTrue(xmi.toString().contains("kind=\"" + kind + "\""), kind);
  }

  /** A UMLDI file as another tool writes it: no Architect records, absolute geometry. */
  static final String FOREIGN =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmlns:uml="http://www.omg.org/spec/UML/20161101" xmlns:umldi="http://www.omg.org/spec/UML/20161101/UMLDI" xmlns:dc="http://www.omg.org/spec/DD/20131001/DC">
        <uml:Model xmi:id="m" name="Library">
          <packagedElement xmi:type="uml:Package" xmi:id="p" name="Lending">
            <packagedElement xmi:type="uml:Class" xmi:id="Book" name="Book"/>
            <packagedElement xmi:type="uml:Class" xmi:id="Novel" name="Novel">
              <generalization xmi:type="uml:Generalization" xmi:id="g" general="Book"/>
            </packagedElement>
            <packagedElement xmi:type="uml:Class" xmi:id="Member" name="Member"/>
            <packagedElement xmi:type="uml:Class" xmi:id="Branch" name="Branch"/>
            <packagedElement xmi:type="uml:Association" xmi:id="A" name="Loan" memberEnd="A.b A.m A.r">
              <ownedEnd xmi:type="uml:Property" xmi:id="A.b" type="Book" association="A"/>
              <ownedEnd xmi:type="uml:Property" xmi:id="A.m" type="Member" association="A"/>
              <ownedEnd xmi:type="uml:Property" xmi:id="A.r" type="Branch" association="A"/>
            </packagedElement>
            <packagedElement xmi:type="umldi:UMLClassDiagram" xmi:id="D" name="Books" isIso="false">
              <ownedElement xmi:type="umldi:UMLClassifierShape" xmi:id="S.book" modelElement="Book">
                <bounds x="100" y="40" width="120" height="60"/>
                <ownedElement xmi:type="umldi:UMLNameLabel" xmi:id="S.book.name" modelElement="Book" text="Book">
                  <bounds x="140" y="45" width="40" height="16"/>
                </ownedElement>
                <localStyle xmi:type="umldi:UMLStyle" xmi:id="st" fontName="Helvetica" fontSize="12"/>
              </ownedElement>
              <ownedElement xmi:type="umldi:UMLClassifierShape" xmi:id="S.novel" modelElement="Novel">
                <bounds x="100" y="200" width="120" height="60"/>
              </ownedElement>
              <ownedElement xmi:type="umldi:UMLClassifierShape" xmi:id="S.member" modelElement="Member">
                <bounds x="400" y="40" width="120" height="60"/>
              </ownedElement>
              <ownedElement xmi:type="umldi:UMLClassifierShape" xmi:id="S.branch" modelElement="Branch">
                <bounds x="400" y="200" width="120" height="60"/>
              </ownedElement>
              <ownedElement xmi:type="umldi:UMLEdge" xmi:id="E.g" modelElement="g" source="S.novel" target="S.book">
                <waypoint x="160" y="200"/>
                <waypoint x="160" y="150"/>
                <waypoint x="160" y="100"/>
                <ownedElement xmi:type="umldi:UMLLabel" xmi:id="E.g.l" text="">
                  <bounds x="165" y="150" width="10" height="10"/>
                </ownedElement>
              </ownedElement>
              <ownedElement xmi:type="umldi:UMLAssociationOrConnectorOrLinkShape" xmi:id="H" modelElement="A" kind="diamond">
                <bounds x="300" y="130" width="20" height="20"/>
              </ownedElement>
              <ownedElement xmi:type="umldi:UMLEdge" xmi:id="H.0" modelElement="A.b" source="H" target="S.book"/>
              <ownedElement xmi:type="umldi:UMLEdge" xmi:id="H.1" modelElement="A.m" source="H" target="S.member"/>
              <ownedElement xmi:type="umldi:UMLEdge" xmi:id="H.2" modelElement="A.r" source="H" target="S.branch"/>
            </packagedElement>
          </packagedElement>
        </uml:Model>
      </xmi:XMI>
      """;

  @Test
  void aDiagramOfAnotherToolIsReadFromTheInterchange() throws Exception {
    var empty = UmlModels.create(OTHER, "Other").build();
    var plan =
        UmlXmi.INSTANCE.plan(
            empty, OTHER, FOREIGN.getBytes(StandardCharsets.UTF_8), "test:foreign", Ids.seeded(7));
    assertEquals(
        List.of(
            "LABEL_POSITIONS_NOT_IMPORTED D",
            "NOTATION_OPTION_NOT_IMPORTED D",
            "STYLE_NOT_IMPORTED D"),
        plan.report().stream().map(l -> l.code() + " " + l.externalId()).toList(),
        () -> plan.report().toString());
    var model = XmiFixtureTest.apply(empty, plan);
    var diagram = model.diagrams().values().iterator().next();
    assertEquals("ClassDiagram", diagram.type().name());
    assertEquals("Books", diagram.name());
    assertEquals("Lending", UmlModels.text(model.item(diagram.ownerId()).orElseThrow(), "name"));
    var book = named(model, "Book");
    var bookView = view(model, book);
    assertEquals("org.architect.uml:Class.box", bookView.presentation());
    assertEquals(Bounds.of(100, 40, 120, 60), bookView.bounds());
    var generalization =
        model.edges().values().stream()
            .filter(
                e ->
                    model
                        .item(e.itemId())
                        .orElseThrow()
                        .stereotype()
                        .name()
                        .equals("Generalization"))
            .findFirst()
            .orElseThrow();
    assertEquals(List.of(Point.of(160, 150)), generalization.points(), "the bend between the ends");
    assertEquals(
        view(model, named(model, "Novel")).id(), generalization.ends().getFirst().viewId());
    var loan =
        model.edges().values().stream().filter(e -> e.hub() != null).findFirst().orElseThrow();
    assertEquals(Point.of(310, 140), loan.hub(), "the diamond's centre");
    assertEquals(3, loan.ends().size());
    assertEquals(
        List.of(
            bookView.id(),
            view(model, named(model, "Member")).id(),
            view(model, named(model, "Branch")).id()),
        loan.ends().stream().map(EdgeView.End::viewId).toList());
    assertEquals(
        List.of(),
        new dev.architect.profiles.Validation(model.environment())
            .check(model).stream().filter(f -> f.blocking()).toList());
  }

  private static Item named(Snapshot model, String name) {
    return model.items().stream()
        .filter(i -> UmlModels.text(i, "name").equals(name))
        .findFirst()
        .orElseThrow();
  }

  private static NodeView view(Snapshot model, Item item) {
    return model.nodes().values().stream()
        .filter(n -> n.itemId().equals(item.id()))
        .findFirst()
        .orElseThrow();
  }
}
