package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.interchange.Loss;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Round trips of the shipped sample, which holds every supported kind (P7-58, P7-60, P7-61): export
 * is deterministic, importing the export into the same model changes nothing, and importing it into
 * an empty model reproduces the content, which then exports to the same XMI.
 */
class XmiRoundTripTest {
  private static final UUID OTHER = Ids.of("model:other");

  static List<String> codes(Snapshot model) {
    return new SnapshotValidator(UmlSamples.capabilities().checks())
        .all(model).stream().map(Finding::code).sorted().toList();
  }

  @Test
  void exportIsDeterministicAndWellFormed() throws Exception {
    var first = UmlXmi.INSTANCE.export(UmlSamples.shop());
    var second = UmlXmi.INSTANCE.export(UmlSamples.shop());
    assertEquals(first.text(), second.text());
    assertTrue(first.text().startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<xmi:XMI"));
    XmiDocument.parse(first.bytes());
    XmiReviewRegressionTest.assertIdentifiers(first.text());
    assertEquals(List.of(), first.report().stream().map(Loss::code).toList());
  }

  @Test
  void reimportingTheExportIntoTheSameModelChangesNothing() throws Exception {
    var shop = UmlSamples.shop();
    var xmi = UmlXmi.INSTANCE.export(shop).bytes();
    var plan = UmlXmi.INSTANCE.plan(shop, shop.modelId(), xmi, "test:library", Ids.seeded(1));
    assertEquals(
        List.of(),
        plan.report(),
        () -> String.join("\n", plan.report().stream().map(Loss::toString).toList()));
    assertEquals(List.of(), plan.records());
    assertEquals(shop.items().size() - 1, plan.unchanged());
  }

  @Test
  void importingIntoAnEmptyModelReproducesTheContentAndItsExport() throws Exception {
    var shop = UmlSamples.shop();
    var export = UmlXmi.INSTANCE.export(shop);
    var rootDocumentation =
        UmlModels.text(shop.item(shop.modelId()).orElseThrow(), "documentation");
    var empty =
        UmlModels.create(OTHER, "Other")
            .add(OTHER, null, "Model", "name", "Other", "documentation", rootDocumentation)
            .build();
    var plan = UmlXmi.INSTANCE.plan(empty, OTHER, export.bytes(), "test:library", Ids.seeded(2));
    assertEquals(
        List.of(),
        plan.report(),
        () -> String.join("\n", plan.report().stream().map(Loss::toString).toList()));
    assertEquals(shop.items().size() - 1, plan.created());
    var imported = XmiFixtureTest.apply(empty, plan);
    assertEquals(shop.items().size(), imported.items().size());
    assertEquals(codes(shop), codes(imported), "same validation findings");

    var again = UmlXmi.INSTANCE.export(imported).text();
    var expected =
        export
            .text()
            .replace(ExternalIds.nativeId(shop.modelId()), ExternalIds.nativeId(OTHER))
            .replace("name=\"Shop\">", "name=\"Other\">");
    assertEquals(unordered(expected), unordered(again));

    var reimport =
        UmlXmi.INSTANCE.plan(imported, OTHER, export.bytes(), "test:library", Ids.seeded(4));
    assertEquals(List.of(), reimport.records());
  }

  /**
   * The export with each compartment's members in a canonical order: members of an unordered
   * property (an object's slots) are drawn by ID, and an import gives its items new IDs.
   */
  static String unordered(String xmi) {
    var out = new StringBuilder();
    var m =
        java.util.regex.Pattern.compile("(?s)(<compartment [^>]*>)(.*?)(</compartment>)")
            .matcher(xmi);
    int last = 0;
    while (m.find()) {
      out.append(xmi, last, m.start());
      var members = new ArrayList<String>();
      var e =
          java.util.regex.Pattern.compile("(?s)<elementInCompartment .*?</elementInCompartment>")
              .matcher(m.group(2));
      while (e.find())
        members.add(
            e.group().replaceAll("xmi:id=\"[^\"]*\"", "").replaceAll("<bounds [^>]*/>", ""));
      Collections.sort(members);
      out.append(m.group(1)).append(String.join("", members)).append(m.group(3));
      last = m.end();
    }
    return out.append(xmi.substring(last)).toString();
  }

  @Test
  void flowsBetweenActivitiesAreReportedAndRoundTrip() throws Exception {
    var shop = UmlSamples.shop();
    var activity =
        shop.items().stream()
            .filter(e -> e.stereotype().name().equals("Activity"))
            .filter(e -> UmlModels.text(e, "name").equals("Place order"))
            .findFirst()
            .orElseThrow()
            .id();
    var check = Ids.of("rt:check");
    var ship = Ids.of("rt:ship");
    // Steps of Place order; top-level flows go to a generated activity (ACTIVITY_GENERATED).
    var model =
        UmlModels.edit(shop)
            .add(check, activity, "Activity", "name", "Check")
            .add(ship, activity, "Activity", "name", "Ship")
            .add(Ids.of("rt:flow"), check, "ControlFlow", "target", ship)
            .build();
    assertEquals(
        List.of(),
        new SnapshotValidator(UmlSamples.capabilities().checks())
            .structural(model).stream().filter(Finding::blocking).toList());
    var export = UmlXmi.INSTANCE.export(model);
    assertTrue(
        export.report().stream()
            .anyMatch(
                l -> l.code().equals("FLOW_END_NOT_A_NODE") && l.message().contains("'Ship'")),
        export.report()::toString);
    var plan =
        UmlXmi.INSTANCE.plan(model, model.modelId(), export.bytes(), "test:library", Ids.seeded(6));
    assertEquals(List.of(), plan.records(), "the flow imports back unchanged");
  }
}
