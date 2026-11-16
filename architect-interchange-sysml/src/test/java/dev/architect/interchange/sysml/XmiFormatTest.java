package dev.architect.interchange.sysml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.interchange.InterchangeException;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profiles.ValueCodec;
import dev.architect.profiles.model.Snapshot;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

/**
 * XMI of the SysML and KerML abstract syntax (ADR 0018, phase 7): what Architect folds is written
 * out as the standard elements, an export reads back as the same items, and XMI without Architect's
 * extension is read through the standard elements.
 */
class XmiFormatTest {
  static final String CARS =
      """
      package Cars {
          private import ScalarValues::*;
          doc /* Cars and their parts. */
          enum def Colour { enum red; enum blue; }
          part def Vehicle {
              attribute mass : Real = 1500.0;
              attribute wheels : Integer = 4;
          }
          port def Plug;
          part def Engine { port plug : Plug; }
          part def Car specializes Vehicle {
              part engine : Engine [1];
              part wheel [4..*];
              attribute colour : Colour;
              attribute label : String = "car";
              attribute ratio : Real = mass / 2;
          }
          part car : Car {
              part battery { port plug : Plug; }
              connect battery.plug to engine.plug;
          }
          requirement def Fast {
              subject vehicle : Vehicle;
          }
      }
      """;

  static Snapshot load(Snapshot empty, String text) throws Exception {
    return load(empty, text, true);
  }

  static Snapshot load(Snapshot empty, String text, boolean valid) throws Exception {
    var plan =
        TextFormat.SYSML.plan(
            empty, empty.modelId(), text.getBytes(StandardCharsets.UTF_8), "t", UUID::randomUUID);
    if (valid) assertEquals(List.of(), plan.findings(), "the seed is valid");
    var editor = new Editor(empty, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Seed"));
    return editor.state().snapshot();
  }

  static Snapshot cars() throws Exception {
    return load(Snapshot.create(UUID.randomUUID(), "Cars", TextFormatTest.sysml()), CARS);
  }

  static String xmi(Snapshot model) {
    return XmiFormat.SYSML.export(model).text();
  }

  /** The items of {@code model} as canonical JSON, by ID. */
  static Map<UUID, String> canonical(Snapshot model) {
    var out = new TreeMap<UUID, String>();
    for (var i : model.items())
      if (!i.id().equals(model.modelId()))
        out.put(i.id(), ValueCodec.encode(model.environment(), i).toString());
    return out;
  }

  @Test
  void sysmlXmiIsForSysmlModelsAndKermlXmiForKermlOnes() {
    assertTrue(XmiFormat.SYSML.supports(TextFormatTest.sysml()));
    assertFalse(XmiFormat.KERML.supports(TextFormatTest.sysml()));
    assertTrue(XmiFormat.KERML.supports(TextFormatTest.kerml()));
    assertFalse(XmiFormat.SYSML.supports(TextFormatTest.kerml()));
  }

  @Test
  void whatArchitectFoldsIsWrittenAsTheStandardElements() throws Exception {
    var model = cars();
    var text = xmi(model);
    assertEquals(text, xmi(model), "the export is deterministic");
    for (var expected :
        List.of(
            "xmlns:sysml=\"https://www.omg.org/spec/SysML/20250201\"",
            "<sysml:Namespace",
            "xmi:type=\"sysml:OwningMembership\"",
            "xmi:type=\"sysml:FeatureMembership\"",
            "xmi:type=\"sysml:PartDefinition\"",
            "declaredName=\"Vehicle\"",
            "xmi:type=\"sysml:Subclassification\"",
            "xmi:type=\"sysml:FeatureTyping\"",
            "xmi:type=\"sysml:FeatureValue\"",
            "xmi:type=\"sysml:LiteralRational\" ",
            "value=\"1500.0\"",
            "xmi:type=\"sysml:LiteralString\"",
            "xmi:type=\"sysml:MultiplicityRange\"",
            "xmi:type=\"sysml:LiteralInfinity\"",
            "xmi:type=\"sysml:VariantMembership\"",
            "xmi:type=\"sysml:SubjectMembership\"",
            "xmi:type=\"sysml:NamespaceImport\"",
            "visibility=\"private\"",
            "xmi:type=\"sysml:EndFeatureMembership\"",
            "xmi:type=\"sysml:FeatureChaining\"",
            "xmi:type=\"sysml:Documentation\"",
            "<xmi:Extension extender=\"Architect\">",
            // A library type is referenced by href to its published archive.
            "Data-Type-Library.kpar#"))
      assertTrue(text.contains(expected), expected + " in\n" + text);

    // The expression that is not a literal stays in the extension, and is reported.
    var report = XmiFormat.SYSML.export(model).report();
    assertTrue(
        report.stream()
            .anyMatch(l -> l.code().equals("EXTENSION_ONLY") && l.message().startsWith("value ")),
        report.toString());
  }

  @Test
  void everyWrittenElementIsAMetaclassWithItsAttributes() throws Exception {
    conforms(xmi(cars()));
  }

  /** Every model element is a concrete metaclass and every attribute one of its attributes. */
  static void conforms(String text) throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    var doc =
        factory
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    var mm = Metamodel.INSTANCE;
    var problems = new TreeSet<String>();
    var all = doc.getElementsByTagName("*");
    for (int k = 0; k < all.getLength(); k++) {
      var e = (Element) all.item(k);
      var type = e.getAttributeNS(SysmlXmi.XMI_NS, "type");
      if (e.hasAttribute("href")) continue;
      if (type.isEmpty()) {
        if (e.getLocalName().equals("Namespace")) type = "sysml:Namespace";
        else continue;
      }
      var mc = type.substring(type.indexOf(':') + 1);
      if (!mm.isConcrete(mc)) problems.add("not a concrete metaclass: " + mc);
      var attrs = e.getAttributes();
      for (int a = 0; a < attrs.getLength(); a++) {
        var attr = attrs.item(a);
        if (attr.getNamespaceURI() != null || attr.getNodeName().startsWith("xmlns")) continue;
        if (mm.attribute(mc, attr.getNodeName()).isEmpty())
          problems.add(mc + " has no attribute " + attr.getNodeName());
      }
      // A reference to another document is a child named after the attribute.
      for (var c = e.getFirstChild(); c != null; c = c.getNextSibling())
        if (c instanceof Element r
            && r.hasAttribute("href")
            && mm.attribute(mc, r.getLocalName()).isEmpty())
          problems.add(mc + " has no reference " + r.getLocalName());
    }
    assertEquals(Set.of(), problems);
  }

  @Test
  void anExportReadsBackAsTheSameItems() throws Exception {
    var model = cars();
    var bytes = XmiFormat.SYSML.export(model).bytes();

    // Into the model it came from: nothing changes.
    var again = XmiFormat.SYSML.plan(model, model.modelId(), bytes, "x", UUID::randomUUID);
    assertEquals(List.of(), again.records(), again.report().toString());
    assertEquals(List.of(), again.report());

    // Into an empty model: the same items under the same IDs.
    var empty = Snapshot.create(UUID.randomUUID(), "Copy", model.environment());
    var plan = XmiFormat.SYSML.plan(empty, empty.modelId(), bytes, "x", UUID::randomUUID);
    assertEquals(List.of(), plan.findings());
    var editor = new Editor(empty, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Import"));
    var copy = editor.state().snapshot();
    assertEquals(
        canonical(model).values().stream()
            .map(s -> s.replace(model.modelId().toString(), "ROOT"))
            .toList(),
        canonical(copy).values().stream()
            .map(s -> s.replace(copy.modelId().toString(), "ROOT"))
            .toList());
    assertEquals(TextFormat.SYSML.export(model).text(), TextFormat.SYSML.export(copy).text());
  }

  @Test
  void aReplaceDeletesWhatTheFileNoLongerHolds() throws Exception {
    var model = cars();
    var other =
        load(Snapshot.create(UUID.randomUUID(), "O", model.environment()), "package Other;");
    var bytes = XmiFormat.SYSML.export(other).bytes();
    var additive = XmiFormat.SYSML.plan(model, model.modelId(), bytes, "o", UUID::randomUUID);
    assertEquals(1, additive.created());
    assertEquals(Set.of(), additive.deletions());
    var replace = XmiFormat.SYSML.plan(model, model.modelId(), bytes, "o", UUID::randomUUID, true);
    assertEquals(1, replace.deletions().size(), "the Cars package goes, with its content");
  }

  @Test
  void xmiOfAnotherToolIsReadThroughTheStandardElements() throws Exception {
    var empty = Snapshot.create(UUID.randomUUID(), "M", TextFormatTest.sysml());
    var real =
        empty.environment().residentLookup().items().stream()
            .filter(
                i ->
                    i.values().get("name") instanceof Value.Text t
                        && t.value().equals("Real")
                        && i.stereotype().name().equals("DataType"))
            .findFirst()
            .orElseThrow();
    var xml =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001"
                 xmlns:sysml="https://www.omg.org/spec/SysML/20250201">
          <sysml:Namespace xmi:id="root">
            <ownedRelationship xmi:type="sysml:OwningMembership" xmi:id="m1">
              <ownedRelatedElement xmi:type="sysml:Package" xmi:id="p" declaredName="P">
                <ownedRelationship xmi:type="sysml:OwningMembership" xmi:id="m2">
                  <ownedRelatedElement xmi:type="sysml:PartDefinition" xmi:id="a" declaredName="A">
                    <ownedRelationship xmi:type="sysml:FeatureMembership" xmi:id="m3">
                      <ownedRelatedElement xmi:type="sysml:AttributeUsage" xmi:id="x" declaredName="x">
                        <ownedRelationship xmi:type="sysml:FeatureTyping" xmi:id="t1" typedFeature="x">
                          <type xmi:type="sysml:DataType" href="lib#REAL"/>
                        </ownedRelationship>
                        <ownedRelationship xmi:type="sysml:OwningMembership" xmi:id="m4">
                          <ownedRelatedElement xmi:type="sysml:MultiplicityRange" xmi:id="r">
                            <ownedRelationship xmi:type="sysml:OwningMembership" xmi:id="m5">
                              <ownedRelatedElement xmi:type="sysml:LiteralInteger" xmi:id="l" value="2"/>
                            </ownedRelationship>
                          </ownedRelatedElement>
                        </ownedRelationship>
                        <ownedRelationship xmi:type="sysml:FeatureValue" xmi:id="v">
                          <ownedRelatedElement xmi:type="sysml:LiteralRational" xmi:id="vl" value="2.5"/>
                        </ownedRelationship>
                      </ownedRelatedElement>
                    </ownedRelationship>
                  </ownedRelatedElement>
                </ownedRelationship>
                <ownedRelationship xmi:type="sysml:OwningMembership" xmi:id="m6">
                  <ownedRelatedElement xmi:type="sysml:PartDefinition" xmi:id="b" declaredName="B">
                    <ownedRelationship xmi:type="sysml:Subclassification" xmi:id="s" subclassifier="b" superclassifier="a"/>
                    <ownedRelationship xmi:type="sysml:FeatureMembership" xmi:id="m7">
                      <ownedRelatedElement xmi:type="sysml:Usage" xmi:id="odd" declaredName="odd"/>
                    </ownedRelationship>
                  </ownedRelatedElement>
                </ownedRelationship>
                <ownedRelationship xmi:type="sysml:Dependency" xmi:id="bad" client="a" supplier="b"/>
              </ownedRelatedElement>
            </ownedRelationship>
          </sysml:Namespace>
        </xmi:XMI>
        """
            .replace("REAL", real.id().toString());
    var plan =
        XmiFormat.SYSML.plan(
            empty,
            empty.modelId(),
            xml.getBytes(StandardCharsets.UTF_8),
            "file:///other.xmi",
            UUID::randomUUID);
    var editor = new Editor(empty, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Import"));
    var text = TextFormat.SYSML.export(editor.state().snapshot()).text();
    assertTrue(
        text.contains("attribute x : ScalarValues::Real [2] = 2.5;")
            || text.contains("attribute x : Real [2] = 2.5;"),
        text);
    assertTrue(text.contains("part def B specializes A"), text);
    // An abstract metaclass is not imported; it is reported.
    var codes = plan.report().stream().map(l -> l.code()).toList();
    assertTrue(
        codes.contains("UNSUPPORTED_METACLASS") || codes.contains("METACLASS_GENERALIZED"),
        plan.report().toString());

    // A re-import finds the same items: the IDs derive from the source.
    var again =
        XmiFormat.SYSML.plan(
            editor.state().snapshot(),
            empty.modelId(),
            xml.getBytes(StandardCharsets.UTF_8),
            "file:///other.xmi",
            UUID::randomUUID);
    assertEquals(0, again.created());
  }

  @Test
  void aBrokenFileIsRefused() {
    var empty = Snapshot.create(UUID.randomUUID(), "M", TextFormatTest.sysml());
    for (var bad :
        List.of(
            "not xml",
            "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>",
            "<root/>"))
      assertThrows(
          InterchangeException.class,
          () ->
              XmiFormat.SYSML.plan(
                  empty,
                  empty.modelId(),
                  bad.getBytes(StandardCharsets.UTF_8),
                  "b",
                  UUID::randomUUID));
  }

  @Test
  void theOmgVehicleExampleRoundTrips() throws Exception {
    var path = Path.of("..", "target", "standards", "SysML-2.0", "ptc-25-04-31.sysml");
    Assumptions.assumeTrue(Files.isRegularFile(path), "no standards cache");
    var model =
        load(
            Snapshot.create(UUID.randomUUID(), "Vehicle", TextFormatTest.sysml()),
            Files.readString(path),
            false);
    var export = XmiFormat.SYSML.export(model);
    conforms(export.text());
    var again = XmiFormat.SYSML.plan(model, model.modelId(), export.bytes(), "v", UUID::randomUUID);
    assertEquals(
        List.of(),
        again.records().stream()
            .map(i -> i + "\n  was " + model.item(i.id()).map(Item::toString).orElse("-"))
            .toList(),
        again.report().toString());

    var empty = Snapshot.create(UUID.randomUUID(), "Copy", model.environment());
    var plan = XmiFormat.SYSML.plan(empty, empty.modelId(), export.bytes(), "v", UUID::randomUUID);
    var editor = new Editor(empty, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Import"));
    assertEquals(
        TextFormat.SYSML.export(model).text(),
        TextFormat.SYSML.export(editor.state().snapshot()).text());
  }
}
