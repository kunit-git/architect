package dev.architect.interchange;

import static dev.architect.model.ElementKind.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.ModelEditor;
import dev.architect.model.*;
import dev.architect.model.json.JsonValue.*;
import dev.architect.testkit.Ids;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Kinds and values the shipped sample does not contain survive export and import into another model
 * (P7-60), and content that would be structurally invalid in the target is left out and reported
 * instead of failing the import (P7-62).
 */
class XmiCoverageTest {
  private static final UUID MODEL = Ids.of("cov:model");
  private static final UUID OTHER = Ids.of("cov:other");

  private static UUID id(String label) {
    return Ids.of("cov:" + label);
  }

  static ModelSnapshot model() {
    var x = Extensions.NONE;
    var p = Visibility.PUBLIC;
    var b = ModelSnapshot.create(MODEL, "Coverage").edit();
    b.put(new UmlPackage(id("pkg"), MODEL, "Core", Visibility.PROTECTED, "", x));
    b.put(new UmlPackage(id("base"), MODEL, "Base", p, "", x));
    b.put(new PackageMerge(id("merge"), id("pkg"), id("base"), "", x));
    b.put(new UmlPrimitiveType(id("int"), id("base"), "Integer", p, "", x));
    b.put(
        new UmlClass(
            id("shape"),
            id("pkg"),
            "Shape",
            p,
            true,
            "Line one\nline \"two\" & <three>\ttabbed — ünïcødé 🙂",
            Extensions.of(
                Map.of(
                    "com.example:meta",
                    new JsonObject(
                        Map.of(
                            "n",
                            new JsonNumber("1.50"),
                            "list",
                            new JsonArray(List.of(JsonNull.INSTANCE))))))));
    b.put(new UmlClass(id("circle"), id("pkg"), "Circle", p, false, "", x));
    b.put(new Generalization(id("gen"), id("circle"), id("shape"), "Circles are shapes.", x));
    b.put(new UmlInterface(id("drawable"), id("pkg"), "Drawable", Visibility.PACKAGE, "", x));
    b.put(
        new UmlAttribute(
            id("size"),
            id("drawable"),
            new OrderKey("8"),
            "size",
            Visibility.PROTECTED,
            id("int"),
            new Multiplicity(2, 5),
            true,
            "1 + 1",
            "",
            x));
    b.put(
        new UmlOperation(
            id("draw"), id("drawable"), new OrderKey("4"), "draw", p, null, true, true, "", x));
    b.put(
        new UmlParameter(
            id("scale"),
            id("draw"),
            new OrderKey("2"),
            "scale",
            ParameterDirection.INOUT,
            id("int"),
            Multiplicity.OPTIONAL,
            "",
            x));
    b.put(new Dependency(id("dep"), id("pkg"), "uses", id("circle"), id("drawable"), "", x));
    b.put(new UmlComponent(id("comp"), id("pkg"), "Renderer", p, true, "", x));
    b.put(
        new UmlPort(
            id("port"),
            id("comp"),
            "out",
            Visibility.PRIVATE,
            id("drawable"),
            new Multiplicity(0, 3),
            "",
            x));
    b.put(new UmlActor(id("actor"), id("pkg"), "Painter", p, true, "", x));
    b.put(new UmlUseCase(id("uc"), id("pkg"), "Paint", p, false, "", x));
    b.put(new UmlUseCase(id("uc2"), id("pkg"), "Sketch", p, false, "", x));
    b.put(new Extend(id("ext"), id("uc2"), id("uc"), null, "", "", x));
    b.put(new Include(id("inc"), id("uc"), id("uc2"), "", x));
    b.put(new UmlNode(id("node"), id("pkg"), "Server", p, false, "", x));
    b.put(new UmlExecutionEnvironment(id("env"), id("node"), "JVM", p, false, "", x));
    b.put(new UmlArtifact(id("jar"), id("pkg"), "app.jar", p, "app-1.0.jar", "", x));
    b.put(new Deployment(id("deploy"), id("env"), id("jar"), "", x));
    b.put(new UmlActivity(id("act"), id("pkg"), "Draw", p, "", x));
    b.put(new ControlNode(id("start"), INITIAL_NODE, id("act"), "", null, "", x));
    b.put(
        new ObjectNode(
            id("store"), DATA_STORE_NODE, id("act"), "Canvas", id("shape"), null, "", x));
    b.put(new ControlNode(id("stop"), FLOW_FINAL_NODE, id("act"), "done", null, "", x));
    b.put(
        new ActivityEdge(
            id("f1"), OBJECT_FLOW, id("act"), "", id("start"), id("store"), "ready", "", x));
    b.put(
        new ActivityEdge(
            id("f2"), CONTROL_FLOW, id("act"), "next", id("store"), id("stop"), "", "", x));
    b.put(new UmlProfile(id("profile"), id("pkg"), "Paint & Co", p, "", x));
    b.put(
        new UmlStereotype(
            id("st"), id("profile"), "Color tag", EnumSet.of(CLASS, ATTRIBUTE), "", x));
    b.put(
        new UmlAttribute(
            id("hue"),
            id("st"),
            new OrderKey("V"),
            "hue value",
            p,
            id("int"),
            Multiplicity.ONE,
            false,
            "0",
            "",
            x));
    b.put(
        new StereotypeApplication(
            id("app"), id("size"), id("st"), Map.of(id("hue"), "12\nthirteen"), "", x));
    return b.build();
  }

  @Test
  void everyKindAndValueSurvivesAnImportIntoAnotherModel() throws Exception {
    var original = model();
    var export = XmiExport.write(original);
    assertTrue(
        export.report().stream().allMatch(l -> l.code().equals("NAME_CHANGED")),
        export.report().toString());
    assertTrue(export.xmi().contains("xmlns:Paint_x20__x26__x20_Co="));
    var empty = ModelSnapshot.create(OTHER, "Coverage");
    var plan = XmiImport.plan(empty, OTHER, export.bytes(), "test:library", Ids.seeded(3));
    assertEquals(List.of(), plan.report(), plan.report()::toString);
    var editor = new ModelEditor(empty, Ids.seeded(4), 10);
    editor.execute("Import", List.of(plan.command("Import")));
    var imported = editor.state().snapshot();

    var map = new HashMap<UUID, UUID>();
    map.put(MODEL, OTHER);
    for (var e : imported.elements().values())
      ExternalIds.of(e)
          .flatMap(i -> ExternalIds.parseNativeId(i.id()))
          .ifPresent(source -> map.put(source, e.id()));
    assertEquals(original.elements().size(), map.size());
    for (var e : original.elements().values()) {
      if (e instanceof UmlModel) continue;
      var copy = imported.element(map.get(e.id())).orElseThrow();
      var expected = ElementProperties.withId(e, copy.id());
      expected = ElementProperties.withOwner(expected, map.get(e.ownerId()));
      for (var ref : e.references())
        expected = ElementProperties.withReference(expected, ref.field(), map.get(ref.targetId()));
      if (expected instanceof Element.Ordered)
        expected = ElementProperties.withOrder(expected, ((Element.Ordered) copy).order());
      var withoutIdentity = ExternalIds.with(copy.extensions(), null);
      assertEquals(expected, ElementProperties.withExtensions(copy, withoutIdentity), e.label());
    }
    assertEquals(
        export.xmi().replace(ExternalIds.nativeId(MODEL), ExternalIds.nativeId(OTHER)),
        XmiExport.write(imported).xmi());
  }

  @Test
  void contentInvalidInTheTargetIsLeftOutAndReported() throws Exception {
    var xmi =
        """
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmlns:uml="http://www.omg.org/spec/UML/20161101">
          <uml:Model xmi:id="m" name="M">
            <packagedElement xmi:type="uml:StateMachine" xmi:id="sm1" name="One">
              <region xmi:id="r1">
                <subvertex xmi:type="uml:State" xmi:id="a" name="A"/>
                <transition xmi:id="cross" source="a" target="b"/>
              </region>
            </packagedElement>
            <packagedElement xmi:type="uml:StateMachine" xmi:id="sm2" name="Two">
              <region xmi:id="r2">
                <subvertex xmi:type="uml:State" xmi:id="b" name="B"/>
              </region>
            </packagedElement>
            <packagedElement xmi:type="uml:Class" xmi:id="c" name="C">
              <generalization xmi:id="g" general="i"/>
            </packagedElement>
            <packagedElement xmi:type="uml:Interface" xmi:id="i" name="I"/>
          </uml:Model>
        </xmi:XMI>
        """;
    var empty = ModelSnapshot.create(OTHER, "Target");
    var plan =
        XmiImport.plan(
            empty, OTHER, xmi.getBytes(StandardCharsets.UTF_8), "test:library", Ids.seeded(5));
    assertEquals(
        List.of("INVALID_IN_TARGET cross", "INVALID_REFERENCE g", "ELEMENT_NOT_IMPORTED g").stream()
            .sorted()
            .toList(),
        plan.report().stream().map(l -> l.code() + " " + l.externalId()).sorted().toList(),
        plan.report()::toString);
    assertEquals(8, plan.created());
    var editor = new ModelEditor(empty, Ids.seeded(6), 10);
    editor.execute("Import", List.of(plan.command("Import")));
  }
}
