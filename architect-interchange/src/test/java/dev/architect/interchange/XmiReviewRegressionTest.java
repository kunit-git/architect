package dev.architect.interchange;

import static dev.architect.model.ElementKind.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.ModelEditor;
import dev.architect.model.*;
import dev.architect.testkit.Ids;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;
import org.junit.jupiter.api.Test;

class XmiReviewRegressionTest {
  private static final UUID ROOT = Ids.of("review:root");

  private static String xmi(String contents) {
    return "<xmi:XMI xmlns:xmi=\""
        + Xmi.XMI_NS
        + "\" xmlns:uml=\""
        + Xmi.UML_NS
        + "\"><uml:Model xmi:id=\"model\">"
        + contents
        + "</uml:Model></xmi:XMI>";
  }

  private static String clazz(String id, String name) {
    return "<packagedElement xmi:type=\"uml:Class\" xmi:id=\"" + id + "\" name=\"" + name + "\"/>";
  }

  private static XmiImport.Plan plan(ModelSnapshot model, UUID target, String xml, String source)
      throws Exception {
    return XmiImport.plan(
        model, target, xml.getBytes(StandardCharsets.UTF_8), source, UUID::randomUUID);
  }

  private static ModelSnapshot apply(ModelSnapshot model, XmiImport.Plan plan) {
    var editor = new ModelEditor(model);
    editor.execute("Import", List.of(plan.command("Import")));
    return editor.state().snapshot();
  }

  @Test
  void fileLocalIdsNeverOverwriteAnUnrelatedSourceEvenInsideTheSameTarget() throws Exception {
    var empty = ModelSnapshot.create(ROOT, "Target");
    var first = apply(empty, plan(empty, ROOT, xmi(clazz("c1", "Customer")), "file:/one.xmi"));
    var other = plan(first, ROOT, xmi(clazz("c1", "Invoice")), "file:/two.xmi");
    assertEquals(1, other.created());
    assertEquals(0, other.updated());
    var combined = apply(first, other);
    var update = plan(combined, ROOT, xmi(clazz("c1", "CustomerUpdated")), "file:/one.xmi");
    assertEquals(0, update.created());
    assertEquals(1, update.updated());
    assertEquals(
        "Customer", combined.element(update.records().getFirst().id()).orElseThrow().label());
    assertEquals(List.of(), update.report());
  }

  @Test
  void thirdPartyUuidShapedIdsAreStillScopedToTheirSource() throws Exception {
    var empty = ModelSnapshot.create(ROOT, "Target");
    var id = ExternalIds.nativeId(Ids.of("third-party:class"));
    var first = apply(empty, plan(empty, ROOT, xmi(clazz(id, "Customer")), "file:/one.xmi"));
    var other = plan(first, ROOT, xmi(clazz(id, "Invoice")), "file:/two.xmi");
    assertEquals(1, other.created());
    assertEquals(0, other.updated());
    assertFalse(plan(first, ROOT, xmi(clazz(id, "Customer")), "file:/one.xmi").changesModel());
    // A UUID-shaped input also cannot rename an existing, unimported native element.
    var nativeClass =
        new UmlClass(
            Ids.of("third-party:class"),
            ROOT,
            "Native",
            Visibility.PUBLIC,
            false,
            "",
            Extensions.NONE);
    var nativeModel = empty.edit().put(nativeClass).build();
    var incoming = plan(nativeModel, ROOT, xmi(clazz(id, "Other")), "file:/external.xmi");
    assertEquals(1, incoming.created());
    assertEquals(0, incoming.updated());
  }

  @Test
  void sourceIdentitySurvivesAnExportToAnotherPathAndAnImportIntoAnotherModel() throws Exception {
    var empty = ModelSnapshot.create(ROOT, "Target");
    var imported = apply(empty, plan(empty, ROOT, xmi(clazz("c", "C")), "file:/original.xmi"));
    var export = XmiExport.write(imported);
    assertFalse(plan(imported, ROOT, export.xmi(), "file:/export.xmi").changesModel());
    var otherRoot = Ids.of("review:other");
    var other = ModelSnapshot.create(otherRoot, "Target");
    var copy = apply(other, plan(other, otherRoot, export.xmi(), "file:/copy.xmi"));
    assertFalse(plan(copy, otherRoot, xmi(clazz("c", "C")), "file:/original.xmi").changesModel());
    assertEquals(
        export.xmi().replace(ExternalIds.nativeId(ROOT), ExternalIds.nativeId(otherRoot)),
        XmiExport.write(copy).xmi());
  }

  @Test
  void primitiveHrefsAreNotXmlIdsAndFixtureExportReimportsUnchanged() throws Exception {
    var empty = ModelSnapshot.create(ROOT, "Target");
    var imported =
        apply(
            empty,
            XmiImport.plan(
                empty,
                ROOT,
                XmiFixtureTest.fixture("omg-library.xmi"),
                "file:/library.xmi",
                Ids.seeded(7)));
    var export = XmiExport.write(imported);
    assertIdentifiers(export.xmi());
    assertEquals(List.of(), export.report());
    var again = plan(imported, ROOT, export.xmi(), "file:/export.xmi");
    assertEquals(List.of(), again.report());
    assertFalse(again.changesModel(), again.records().toString());
  }

  @Test
  void generatedIdsAndAssociationEndsShareOneRegistry() throws Exception {
    var xml =
        xmi(
            """
        <packagedElement xmi:type="uml:Class" xmi:id="c" name="C">
          <ownedComment xmi:id="comment"><body>Documentation</body></ownedComment>
          <ownedAttribute xmi:id="a" name="attribute"><lowerValue xmi:type="uml:LiteralInteger" value="0"/></ownedAttribute>
        </packagedElement>
        <packagedElement xmi:type="uml:Class" xmi:id="c-comment" name="Other"/>
        <packagedElement xmi:type="uml:Class" xmi:id="a-lower" name="Bound"/>
        <packagedElement xmi:type="uml:Association" xmi:id="rel" memberEnd="end1 end2">
          <ownedEnd xmi:id="end1" type="c"/>
          <ownedEnd xmi:id="end2" type="c-comment"/>
        </packagedElement>
        """);
    var empty = ModelSnapshot.create(ROOT, "Target");
    var first = apply(empty, plan(empty, ROOT, xml, "file:/one.xmi"));
    // Model the documented two-branch merge: the same file imported under fresh native IDs.
    var second = plan(empty, ROOT, xml, "file:/one.xmi");
    var merged = first.edit();
    for (var record : second.records()) merged.put(record);
    var export = XmiExport.write(merged.build());
    assertIdentifiers(export.xmi());
    assertTrue(export.report().stream().anyMatch(l -> l.code().equals("DUPLICATE_EXTERNAL_ID")));
    var onlyFirst = XmiExport.write(first);
    assertIdentifiers(onlyFirst.xmi());
    assertFalse(plan(first, ROOT, onlyFirst.xmi(), "file:/export.xmi").changesModel());
    assertEquals(onlyFirst.xmi(), XmiExport.write(first).xmi());
  }

  @Test
  void distinctStereotypeAndTagNamesRemainDistinctAfterXmlEncoding() throws Exception {
    var p = Ids.of("review:profile");
    var c = Ids.of("review:class");
    var first = Ids.of("review:first");
    var second = Ids.of("review:second");
    var tag1 = Ids.of("review:tag1");
    var tag2 = Ids.of("review:tag2");
    var app = Ids.of("review:application");
    var model =
        ModelSnapshot.create(ROOT, "Target")
            .edit()
            .put(new UmlProfile(p, ROOT, "Profile", Visibility.PUBLIC, "", Extensions.NONE))
            .put(new UmlClass(c, ROOT, "C", Visibility.PUBLIC, false, "", Extensions.NONE))
            .put(new UmlStereotype(first, p, "A B", Set.of(CLASS), "", Extensions.NONE))
            .put(new UmlStereotype(second, p, "A_B", Set.of(CLASS), "", Extensions.NONE))
            .put(
                new UmlAttribute(
                    tag1,
                    second,
                    new OrderKey("A"),
                    "tag name",
                    Visibility.PUBLIC,
                    null,
                    Multiplicity.ONE,
                    false,
                    null,
                    "",
                    Extensions.NONE))
            .put(
                new UmlAttribute(
                    tag2,
                    second,
                    new OrderKey("B"),
                    "tag_name",
                    Visibility.PUBLIC,
                    null,
                    Multiplicity.ONE,
                    false,
                    null,
                    "",
                    Extensions.NONE))
            .put(
                new StereotypeApplication(
                    app, c, second, Map.of(tag1, "one", tag2, "two"), "", Extensions.NONE))
            .build();
    var export = XmiExport.write(model);
    assertIdentifiers(export.xmi());
    assertFalse(plan(model, ROOT, export.xmi(), "file:/export.xmi").changesModel());
    var other = ModelSnapshot.create(Ids.of("other"), "Target");
    var copy = apply(other, plan(other, other.modelId(), export.xmi(), "file:/export.xmi"));
    var application =
        (StereotypeApplication)
            copy.elements().values().stream()
                .filter(e -> e instanceof StereotypeApplication)
                .findFirst()
                .orElseThrow();
    assertEquals("A_B", copy.element(application.stereotypeId()).orElseThrow().label());
    assertEquals(Set.of("one", "two"), new HashSet<>(application.values().values()));
    assertNotEquals(Xmi.ncName("A B"), Xmi.ncName("A_x20_B"), "escape syntax is escaped too");
  }

  @Test
  void thirdPartyProfileNamesAreReadLiterallyEvenWhenTheyLookLikeEscapes() throws Exception {
    var xml =
        """
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmlns:uml="http://www.omg.org/spec/UML/20161101" xmlns:p="urn:profile">
          <uml:Model xmi:id="model">
            <packagedElement xmi:type="uml:Profile" xmi:id="p" name="Profile" URI="urn:profile">
              <packagedElement xmi:type="uml:Stereotype" xmi:id="s" name="_x20_">
                <ownedAttribute xmi:id="base" name="base_Class"><type href="http://www.omg.org/spec/UML/20161101/UML.xmi#Class"/></ownedAttribute>
                <ownedAttribute xmi:id="tag" name="_x41_"/>
              </packagedElement>
            </packagedElement>
            <packagedElement xmi:type="uml:Class" xmi:id="c" name="C"/>
          </uml:Model>
          <p:_x20_ xmi:id="application" base_Class="c" _x41_="value"/>
        </xmi:XMI>
        """;
    var empty = ModelSnapshot.create(ROOT, "Target");
    var plan = plan(empty, ROOT, xml, "file:/external.xmi");
    assertEquals(List.of(), plan.report());
    var imported = apply(empty, plan);
    var application =
        (StereotypeApplication)
            imported.elements().values().stream()
                .filter(e -> e instanceof StereotypeApplication)
                .findFirst()
                .orElseThrow();
    assertEquals(List.of("value"), new ArrayList<>(application.values().values()));
    assertFalse(
        plan(imported, ROOT, XmiExport.write(imported).xmi(), "file:/export.xmi").changesModel());
  }

  @Test
  void rootStereotypesSurviveOwnExportAndMapToTheDestinationRoot() throws Exception {
    var p = Ids.of("root:profile");
    var s = Ids.of("root:stereotype");
    var a = Ids.of("root:application");
    var model =
        ModelSnapshot.create(ROOT, "Target")
            .edit()
            .put(new UmlProfile(p, ROOT, "Profile", Visibility.PUBLIC, "", Extensions.NONE))
            .put(new UmlStereotype(s, p, "Root", Set.of(MODEL), "", Extensions.NONE))
            .put(new StereotypeApplication(a, ROOT, s, Map.of(), "", Extensions.NONE))
            .build();
    var export = XmiExport.write(model);
    var same = plan(model, ROOT, export.xmi(), "file:/export.xmi");
    assertEquals(List.of(), same.report());
    assertFalse(same.changesModel());
    var empty = ModelSnapshot.create(Ids.of("other"), "Target");
    var copy = apply(empty, plan(empty, empty.modelId(), export.xmi(), "file:/export.xmi"));
    var application =
        copy.elements().values().stream()
            .filter(e -> e instanceof StereotypeApplication)
            .findFirst()
            .orElseThrow();
    assertEquals(empty.modelId(), application.ownerId());
    assertEquals(
        Set.of(MODEL),
        ((UmlStereotype)
                copy.element(((StereotypeApplication) application).stereotypeId()).orElseThrow())
            .metaclasses());
  }

  @Test
  void nonDefaultReentrancyIsReported() throws Exception {
    var model = ModelSnapshot.create(ROOT, "Target");
    var xml =
        xmi(
            "<packagedElement xmi:type=\"uml:Activity\" xmi:id=\"a\" name=\"Work\" isReentrant=\"false\"/>");
    var plan = plan(model, ROOT, xml, "file:/activity.xmi");
    assertEquals(List.of("PROPERTY_NOT_IMPORTED"), plan.report().stream().map(Loss::code).toList());
    assertTrue(plan.report().getFirst().message().contains("isReentrant"));
    assertEquals(
        List.of(), plan(model, ROOT, xml.replace("false", "true"), "file:/activity.xmi").report());
  }

  /** Independent of Architect's XML reader: XSD ID validity/uniqueness and local references. */
  static void assertIdentifiers(String xml) throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    var document =
        factory
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    var elements = document.getElementsByTagName("*");
    var identities = new HashSet<String>();
    var values = new StringBuilder("<ids>");
    for (int i = 0; i < elements.getLength(); i++) {
      var element = (org.w3c.dom.Element) elements.item(i);
      if (!element.hasAttributeNS(Xmi.XMI_NS, "id")) continue;
      var id = element.getAttributeNS(Xmi.XMI_NS, "id");
      assertTrue(identities.add(id), "Duplicate XML ID: " + id);
      values.append("<id>").append(id.replace("&", "&amp;").replace("<", "&lt;")).append("</id>");
    }
    values.append("</ids>");
    var schema =
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
            .newSchema(
                new StreamSource(
                    new StringReader(
                        """
        <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
          <xs:element name="ids"><xs:complexType><xs:sequence>
            <xs:element name="id" type="xs:ID" minOccurs="0" maxOccurs="unbounded"/>
          </xs:sequence></xs:complexType></xs:element>
        </xs:schema>
        """)));
    schema.newValidator().validate(new StreamSource(new StringReader(values.toString())));
    var references =
        Set.of(
            "type",
            "association",
            "memberEnd",
            "navigableOwnedEnd",
            "source",
            "target",
            "sendEvent",
            "receiveEvent",
            "covered",
            "message",
            "represents",
            "role",
            "partWithPort",
            "guard",
            "annotatedElement",
            "appliedProfile");
    for (int i = 0; i < elements.getLength(); i++) {
      var attrs = elements.item(i).getAttributes();
      for (int j = 0; j < attrs.getLength(); j++) {
        var attr = attrs.item(j);
        if (attr.getNamespaceURI() != null
            || !(references.contains(attr.getNodeName()) || attr.getNodeName().startsWith("base_")))
          continue;
        for (var ref : attr.getNodeValue().split("\\s+"))
          assertTrue(identities.contains(ref), "Unresolved " + attr.getNodeName() + "=" + ref);
      }
    }
  }
}
