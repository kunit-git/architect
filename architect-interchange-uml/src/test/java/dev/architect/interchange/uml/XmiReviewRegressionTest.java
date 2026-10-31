package dev.architect.interchange.uml;

import static dev.architect.profile.uml.UmlModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.interchange.ImportPlan;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;
import org.junit.jupiter.api.Test;

/** Regressions found in reviews of the XMI adapter, on UML-profile models. */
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

  private static ImportPlan plan(Snapshot model, UUID target, String xml, String source)
      throws Exception {
    return UmlXmi.INSTANCE.plan(
        model, target, xml.getBytes(StandardCharsets.UTF_8), source, UUID::randomUUID);
  }

  private static Snapshot apply(Snapshot model, ImportPlan plan) {
    return XmiFixtureTest.apply(model, plan);
  }

  private static Snapshot empty(UUID root) {
    return UmlModels.create(root, "Target").build();
  }

  private static String export(Snapshot model) {
    return UmlXmi.INSTANCE.export(model).text();
  }

  private static Item first(Snapshot model, String kind) {
    return model.items().stream()
        .filter(e -> e.stereotype().name().equals(kind))
        .findFirst()
        .orElseThrow();
  }

  private static Collection<String> values(Item application) {
    var out = new ArrayList<String>();
    for (var v : ((Many) application.values().get("values")).values())
      out.add(((Text) ((Struct) v).fields().get("value")).value());
    return out;
  }

  @Test
  void newlyInheritedOptionalNamesSurviveXmiRoundTrips() throws Exception {
    var a = Ids.of("names:a");
    var b = Ids.of("names:b");
    var c = Ids.of("names:class");
    var i = Ids.of("names:interface");
    var interaction = Ids.of("names:interaction");
    var fragment = Ids.of("names:fragment");
    var operand = Ids.of("names:operand");
    var include = Ids.of("names:include");
    var extend = Ids.of("names:extend");
    var usage = Ids.of("names:usage");
    var base =
        UmlModels.create(ROOT, "Names")
            .add(a, ROOT, "UseCase", "name", "A")
            .add(b, ROOT, "UseCase", "name", "B")
            .add(c, ROOT, "Class", "name", "C")
            .add(i, ROOT, "Interface", "name", "I")
            .add(include, a, "Include", "addition", b)
            .add(extend, a, "Extend", "extendedCase", b)
            .add(usage, c, "Usage", "supplier", i)
            .add(interaction, ROOT, "Interaction", "name", "Flow")
            .add(
                fragment,
                interaction,
                "CombinedFragment",
                "interactionOperator",
                "opt",
                new OrderKey("V"))
            .add(operand, fragment, "InteractionOperand", new OrderKey("V"))
            .build();
    for (boolean named : List.of(false, true)) {
      var edit = base.edit();
      for (var id : List.of(include, extend, usage, fragment, operand)) {
        var item = base.item(id).orElseThrow();
        if (named) edit.put(item.with("name", new Text("Named " + item.stereotype().name())));
      }
      var model = edit.build();
      assertEquals(List.of(), XmiRoundTripTest.codes(model));
      var exported = UmlXmi.INSTANCE.export(model);
      assertEquals(List.of(), exported.report());
      var imported = plan(model, ROOT, exported.text(), "review:names");
      assertEquals(List.of(), imported.report());
      assertEquals(List.of(), imported.records(), "optional names survive, including absence");
    }
  }

  @Test
  void aUseFromASocketToABallSurvivesXmiRoundTrips() throws Exception {
    var store = Ids.of("use:store");
    var shop = Ids.of("use:shop");
    var payments = Ids.of("use:payments");
    var ball = Ids.of("use:ball");
    var socket = Ids.of("use:socket");
    var use = Ids.of("use:use");
    var model =
        UmlModels.create(ROOT, "Wiring")
            .add(store, ROOT, "Component", "name", "Store")
            .add(shop, ROOT, "Component", "name", "Shop")
            .add(payments, ROOT, "Interface", "name", "Payments")
            .add(ball, store, "InterfaceRealization", "contract", payments)
            .add(socket, shop, "Usage", "supplier", payments)
            .add(use, socket, "Usage", "supplier", ball)
            .build();
    assertEquals(List.of(), XmiRoundTripTest.codes(model));
    var exported = UmlXmi.INSTANCE.export(model);
    assertEquals(List.of(), exported.report());
    assertTrue(exported.text().contains("client=\"_" + socket + "\""), exported.text());
    var imported = plan(model, ROOT, exported.text(), "review:use");
    assertEquals(List.of(), imported.report());
    assertEquals(List.of(), imported.records(), "the use stays owned by the socket");
  }

  @Test
  void behaviorsInProfilesUsePackageContainment() throws Exception {
    var profile = Ids.of("profile:container");
    var b = UmlModels.create(ROOT, "Profile contents").add(profile, ROOT, "Profile", "name", "P");
    for (var kind : List.of("Activity", "StateMachine", "Interaction")) {
      var id = Ids.of("profile:" + kind);
      b.add(id, profile, kind, "name", kind);
      if (kind.equals("StateMachine")) b.add(Ids.of("profile:region"), id, "Region");
    }
    var model = b.build();
    assertEquals(List.of(), XmiRoundTripTest.codes(model));
    var exported = UmlXmi.INSTANCE.export(model);
    assertEquals(List.of(), exported.report());
    // Check the actual XML containment, not just the permissive reader's round trip.
    var xml =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(exported.bytes()));
    var packages = xml.getElementsByTagName("packagedElement");
    int behaviors = 0;
    for (int n = 0; n < packages.getLength(); n++) {
      var node = (org.w3c.dom.Element) packages.item(n);
      if (Set.of("uml:Activity", "uml:StateMachine", "uml:Interaction")
          .contains(node.getAttribute("xmi:type"))) {
        assertEquals(
            "uml:Profile", ((org.w3c.dom.Element) node.getParentNode()).getAttribute("xmi:type"));
        behaviors++;
      }
    }
    assertEquals(3, behaviors);
    assertEquals(0, xml.getElementsByTagName("ownedBehavior").getLength());
    var imported = plan(model, ROOT, exported.text(), "review:profile");
    assertEquals(List.of(), imported.report());
    assertEquals(List.of(), imported.records());
  }

  @Test
  void fileLocalIdsNeverOverwriteAnUnrelatedSourceEvenInsideTheSameTarget() throws Exception {
    var empty = empty(ROOT);
    var first = apply(empty, plan(empty, ROOT, xmi(clazz("c1", "Customer")), "file:/one.xmi"));
    var other = plan(first, ROOT, xmi(clazz("c1", "Invoice")), "file:/two.xmi");
    assertEquals(1, other.created());
    assertEquals(0, other.updated());
    var combined = apply(first, other);
    var update = plan(combined, ROOT, xmi(clazz("c1", "CustomerUpdated")), "file:/one.xmi");
    assertEquals(0, update.created());
    assertEquals(1, update.updated());
    assertEquals(
        "Customer", text(combined.item(update.records().getFirst().id()).orElseThrow(), "name"));
    assertEquals(List.of(), update.report());
  }

  @Test
  void thirdPartyUuidShapedIdsAreStillScopedToTheirSource() throws Exception {
    var empty = empty(ROOT);
    var id = ExternalIds.nativeId(Ids.of("third-party:class"));
    var first = apply(empty, plan(empty, ROOT, xmi(clazz(id, "Customer")), "file:/one.xmi"));
    var other = plan(first, ROOT, xmi(clazz(id, "Invoice")), "file:/two.xmi");
    assertEquals(1, other.created());
    assertEquals(0, other.updated());
    assertFalse(plan(first, ROOT, xmi(clazz(id, "Customer")), "file:/one.xmi").changesModel());
    // A UUID-shaped input also cannot rename an existing, unimported native element.
    var nativeModel =
        UmlModels.edit(empty)
            .add(Ids.of("third-party:class"), ROOT, "Class", "name", "Native")
            .build();
    var incoming = plan(nativeModel, ROOT, xmi(clazz(id, "Other")), "file:/external.xmi");
    assertEquals(1, incoming.created());
    assertEquals(0, incoming.updated());
  }

  @Test
  void sourceIdentitySurvivesAnExportToAnotherPathAndAnImportIntoAnotherModel() throws Exception {
    var empty = empty(ROOT);
    var imported = apply(empty, plan(empty, ROOT, xmi(clazz("c", "C")), "file:/original.xmi"));
    var export = export(imported);
    assertFalse(plan(imported, ROOT, export, "file:/export.xmi").changesModel());
    var otherRoot = Ids.of("review:other");
    var other = empty(otherRoot);
    var copy = apply(other, plan(other, otherRoot, export, "file:/copy.xmi"));
    assertFalse(plan(copy, otherRoot, xmi(clazz("c", "C")), "file:/original.xmi").changesModel());
    assertEquals(
        export.replace(ExternalIds.nativeId(ROOT), ExternalIds.nativeId(otherRoot)), export(copy));
  }

  @Test
  void primitiveHrefsAreNotXmlIdsAndFixtureExportReimportsUnchanged() throws Exception {
    var empty = empty(ROOT);
    var imported =
        apply(
            empty,
            UmlXmi.INSTANCE.plan(
                empty,
                ROOT,
                XmiFixtureTest.fixture("omg-library.xmi"),
                "file:/library.xmi",
                Ids.seeded(7)));
    var export = UmlXmi.INSTANCE.export(imported);
    assertIdentifiers(export.text());
    assertEquals(List.of(), export.report());
    var again = plan(imported, ROOT, export.text(), "file:/export.xmi");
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
    var empty = empty(ROOT);
    var first = apply(empty, plan(empty, ROOT, xml, "file:/one.xmi"));
    // Model the documented two-branch merge: the same file imported under fresh native IDs.
    var second = plan(empty, ROOT, xml, "file:/one.xmi");
    var merged = first.edit();
    for (var record : second.records()) merged.put(record);
    var export = UmlXmi.INSTANCE.export(merged.build());
    assertIdentifiers(export.text());
    assertTrue(export.report().stream().anyMatch(l -> l.code().equals("DUPLICATE_EXTERNAL_ID")));
    var onlyFirst = export(first);
    assertIdentifiers(onlyFirst);
    assertFalse(plan(first, ROOT, onlyFirst, "file:/export.xmi").changesModel());
    assertEquals(onlyFirst, export(first));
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
        UmlModels.create(ROOT, "Target")
            .add(p, ROOT, "Profile", "name", "Profile")
            .add(c, ROOT, "Class", "name", "C")
            .stereotype(first, p, "A B", "Class")
            .stereotype(second, p, "A_B", "Class")
            .add(tag1, second, "Property", new OrderKey("A"), "name", "tag name")
            .add(tag2, second, "Property", new OrderKey("B"), "name", "tag_name")
            .add(
                app,
                c,
                "StereotypeApplication",
                "stereotype",
                second,
                "values",
                taggedValues(app, Map.of(tag1, "one", tag2, "two")))
            .build();
    var export = export(model);
    assertIdentifiers(export);
    assertFalse(plan(model, ROOT, export, "file:/export.xmi").changesModel());
    var other = empty(Ids.of("other"));
    var copy = apply(other, plan(other, other.modelId(), export, "file:/export.xmi"));
    var application = first(copy, "StereotypeApplication");
    assertEquals("A_B", text(copy.item(ref(application, "stereotype")).orElseThrow(), "name"));
    assertEquals(Set.of("one", "two"), new HashSet<>(values(application)));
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
    var empty = empty(ROOT);
    var plan = plan(empty, ROOT, xml, "file:/external.xmi");
    assertEquals(List.of(), plan.report());
    var imported = apply(empty, plan);
    var application = first(imported, "StereotypeApplication");
    assertEquals(List.of("value"), values(application));
    assertFalse(plan(imported, ROOT, export(imported), "file:/export.xmi").changesModel());
  }

  @Test
  void rootStereotypesSurviveOwnExportAndMapToTheDestinationRoot() throws Exception {
    var p = Ids.of("root:profile");
    var s = Ids.of("root:stereotype");
    var a = Ids.of("root:application");
    var model =
        UmlModels.create(ROOT, "Target")
            .add(p, ROOT, "Profile", "name", "Profile")
            .stereotype(s, p, "Root", "Model")
            .add(a, ROOT, "StereotypeApplication", "stereotype", s)
            .build();
    var export = export(model);
    var same = plan(model, ROOT, export, "file:/export.xmi");
    assertEquals(List.of(), same.report());
    assertFalse(same.changesModel());
    var empty = empty(Ids.of("other"));
    var copy = apply(empty, plan(empty, empty.modelId(), export, "file:/export.xmi"));
    var application = first(copy, "StereotypeApplication");
    assertEquals(empty.modelId(), application.ownerId());
    var extension = first(copy, "Extension");
    assertEquals(ref(application, "stereotype"), extension.ownerId());
    assertEquals("Model", literal(extension, "metaclass"));
  }

  @Test
  void reentrancyIsImported() throws Exception {
    // 4c step 8: behaviors are reentrant or not (Behavior::isReentrant), no longer reported.
    var model = empty(ROOT);
    var xml =
        xmi(
            "<packagedElement xmi:type=\"uml:Activity\" xmi:id=\"a\" name=\"Work\" isReentrant=\"false\"/>");
    var plan = plan(model, ROOT, xml, "file:/activity.xmi");
    assertEquals(List.of(), plan.report());
    assertEquals(new Bool(false), plan.records().getFirst().values().get("isReentrant"));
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
