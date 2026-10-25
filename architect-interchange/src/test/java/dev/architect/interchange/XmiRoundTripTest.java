package dev.architect.interchange;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CreateElement;
import dev.architect.commands.ModelEditor;
import dev.architect.model.*;
import dev.architect.testkit.*;
import dev.architect.validation.ModelValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Round trips of the shipped sample, which holds every supported kind (P7-58, P7-60, P7-61): export
 * is deterministic, importing the export into the same model changes nothing, and importing it into
 * an empty model reproduces the content, which then exports to the same XMI.
 */
class XmiRoundTripTest {
  private static final UUID OTHER = Ids.of("model:other");

  static List<String> codes(ModelSnapshot model) {
    return ModelValidator.validate(model).stream().map(Diagnostic::code).sorted().toList();
  }

  @Test
  void exportIsDeterministicAndWellFormed() throws Exception {
    var first = XmiExport.write(ShopModel.snapshot());
    var second = XmiExport.write(ShopModel.snapshot());
    assertEquals(first.xmi(), second.xmi());
    assertTrue(first.xmi().startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<xmi:XMI"));
    XmiDocument.parse(first.bytes());
    XmiReviewRegressionTest.assertIdentifiers(first.xmi());
    assertEquals(
        List.of("DIAGRAMS_NOT_EXPORTED"), first.report().stream().map(Loss::code).toList());
  }

  @Test
  void reimportingTheExportIntoTheSameModelChangesNothing() throws Exception {
    var shop = ShopModel.snapshot();
    var xmi = XmiExport.write(shop).bytes();
    var plan = XmiImport.plan(shop, shop.modelId(), xmi, "test:library", Ids.seeded(1));
    assertEquals(
        List.of(),
        plan.report(),
        () -> String.join("\n", plan.report().stream().map(Loss::toString).toList()));
    assertEquals(List.of(), plan.records());
    assertEquals(shop.elements().size() - 1, plan.unchanged());
  }

  @Test
  void importingIntoAnEmptyModelReproducesTheContentAndItsExport() throws Exception {
    var shop = ShopModel.snapshot();
    var export = XmiExport.write(shop);
    var rootDocumentation = shop.element(shop.modelId()).orElseThrow().documentation();
    var empty =
        ModelSnapshot.create(OTHER, "Other")
            .edit()
            .put(new UmlModel(OTHER, "Other", rootDocumentation, Extensions.NONE))
            .build();
    var plan = XmiImport.plan(empty, OTHER, export.bytes(), "test:library", Ids.seeded(2));
    assertEquals(
        List.of(),
        plan.report(),
        () -> String.join("\n", plan.report().stream().map(Loss::toString).toList()));
    assertEquals(shop.elements().size() - 1, plan.created());
    var editor = new ModelEditor(empty, Ids.seeded(3), 10);
    editor.execute("Import", List.of(plan.command("Import")));
    var imported = editor.state().snapshot();
    assertEquals(shop.elements().size(), imported.elements().size());
    assertEquals(codes(shop), codes(imported), "same validation findings");

    var again = XmiExport.write(imported).xmi();
    var expected =
        export
            .xmi()
            .replace(ExternalIds.nativeId(shop.modelId()), ExternalIds.nativeId(OTHER))
            .replace("name=\"Shop\">", "name=\"Other\">");
    assertEquals(expected, again);

    var reimport = XmiImport.plan(imported, OTHER, export.bytes(), "test:library", Ids.seeded(4));
    assertEquals(List.of(), reimport.records());
  }

  @Test
  void flowsBetweenActivitiesAreReportedAndRoundTrip() throws Exception {
    var editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(5), 10);
    // Steps of Place order; top-level flows go to a generated activity (ACTIVITY_GENERATED).
    var activity = ShopModel.PLACE_ORDER_ACTIVITY;
    var check = UUID.randomUUID();
    var ship = UUID.randomUUID();
    var flow = UUID.randomUUID();
    editor.execute(
        "Steps",
        List.of(
            new CreateElement(check, ElementKind.ACTIVITY, activity, Map.of("name", "Check"), null),
            new CreateElement(ship, ElementKind.ACTIVITY, activity, Map.of("name", "Ship"), null),
            new CreateElement(
                flow, ElementKind.CONTROL_FLOW, check, Map.of("targetId", ship), null)));
    var model = editor.state().snapshot();
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    var export = XmiExport.write(model);
    assertTrue(
        export.report().stream()
            .anyMatch(
                l -> l.code().equals("FLOW_END_NOT_A_NODE") && l.message().contains("'Ship'")),
        export.report()::toString);
    var plan =
        XmiImport.plan(model, model.modelId(), export.bytes(), "test:library", Ids.seeded(6));
    assertEquals(List.of(), plan.records(), "the flow imports back unchanged");
  }
}
