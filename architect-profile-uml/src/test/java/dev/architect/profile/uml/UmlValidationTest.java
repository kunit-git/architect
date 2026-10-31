package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Snapshot;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * The generic checks and the UML rules on the Orders sample (ported from the format-1 {@code
 * ModelValidatorTest}): ownership, roots, references, cycles, sibling names and keys, views, IDs,
 * and the split into blocking and semantic findings. Each test asserts the codes an edit
 * introduces; the format-1 codes map to these as recorded in docs/profile-milestone-4.md.
 */
class UmlValidationTest {
  static SnapshotValidator validator() {
    return new SnapshotValidator(UmlSamples.capabilities().checks());
  }

  static List<Finding> findings(Snapshot s) {
    return validator().all(s);
  }

  /** The codes of the findings an edit of {@code base} adds, sorted. */
  static List<String> introduced(Snapshot base, UnaryOperator<UmlModels> edit) {
    var before = new HashSet<List<Object>>();
    for (var f : findings(base)) before.add(identity(f));
    return findings(edit.apply(UmlModels.edit(base)).build()).stream()
        .filter(f -> !before.contains(identity(f)))
        .map(Finding::code)
        .sorted()
        .toList();
  }

  static List<Object> identity(Finding f) {
    var d = f.diagnostic();
    return List.of(d.code(), String.valueOf(d.path()), d.ids());
  }

  static List<String> codes(UnaryOperator<UmlModels> edit) {
    return introduced(UmlSamples.orders(), edit);
  }

  static UnaryOperator<UmlModels> moved(UUID id, UUID owner) {
    return b -> b.put(UmlSamples.orders().item(id).orElseThrow().withOwner(owner, null));
  }

  @Test
  void aBareStarIsAMultiplicityOfZeroOrMore() {
    for (var valid : List.of("*", "1", "0..1", "1..*", "0..*"))
      assertNull(UmlChecks.multiplicityProblem(valid), valid);
    for (var invalid :
        List.of("**", "*..1", "1..", "n", "01", "0..01", "1000000000", "0..1000000000"))
      assertNotNull(UmlChecks.multiplicityProblem(invalid), invalid);
    assertArrayEquals(new int[] {0, -1}, UmlClassification.bounds("*"));
  }

  @Test
  void everyMultiplicityXmiExportReadsIsChecked() {
    var activity = UUID.randomUUID();
    assertEquals(
        List.of("INVALID_MULTIPLICITY"),
        codes(
            b ->
                b.add(activity, ORDER, "Activity", "name", "Place")
                    .add(UUID.randomUUID(), activity, "Variable", "multiplicity", "bogus")));
  }

  @Test
  void theSampleHasNoBlockingFindings() {
    assertEquals(
        List.of(), findings(UmlSamples.orders()).stream().filter(Finding::blocking).toList());
  }

  @Test
  void ownershipMustExistBeAllowedAndBeAcyclic() {
    assertEquals(List.of("DANGLING_OWNER"), codes(moved(ORDER, UUID.randomUUID())));
    assertEquals(List.of("OWNER_NOT_ALLOWED"), codes(moved(TYPES, ORDER)));
    var cycle = codes(moved(SALES, ORDERING));
    // Reported for every item whose owner chain loops: the cycle and everything beneath it, so
    // each affected item is navigable (format 1: once per cycle).
    assertTrue(cycle.size() > 2, cycle.toString());
    assertTrue(cycle.stream().allMatch("OWNERSHIP_CYCLE"::equals), cycle.toString());
  }

  @Test
  void theRootIsTheManifestsModel() {
    assertTrue(
        findings(UmlSamples.orders().edit().removeItem(MODEL).build()).stream()
            .anyMatch(f -> f.code().equals("MISSING_ROOT")));
    // Only the manifest's model may be a root; another model must be owned (and may not be).
    assertEquals(
        List.of("MULTIPLE_ROOTS"),
        codes(b -> b.add(UUID.randomUUID(), null, "Model", "name", "Second")));
    assertEquals(
        List.of("ROOT_OWNED"),
        codes(b -> b.add(UUID.randomUUID(), SALES, "Model", "name", "Nested")));
  }

  @Test
  void referencesMustResolveToAllowedTargets() {
    assertEquals(
        List.of("DANGLING_REFERENCE"),
        codes(b -> b.add(UUID.randomUUID(), ORDER, "Dependency", "supplier", UUID.randomUUID())));
    assertEquals(
        List.of("REFERENCE_TARGET"),
        codes(b -> b.add(UUID.randomUUID(), LINE_ITEM, "InterfaceRealization", "contract", ORDER)));
    // UML maySpecializeType: a class does not specialize an interface (format 1: same kind only).
    assertEquals(
        List.of("INVALID_GENERALIZATION"),
        codes(b -> b.add(UUID.randomUUID(), LINE_ITEM, "Generalization", "general", PRICED)));
    assertEquals(
        List.of("REFERENCE_TARGET"),
        codes(
            b ->
                b.add(
                    UUID.randomUUID(),
                    ORDER,
                    "Property",
                    new OrderKey("z"),
                    "name",
                    "pkg",
                    "type",
                    SALES)));
  }

  @Test
  void repeatedRealizationsAndGeneralizationsAreBlocking() {
    // The sample's Order already realizes Priced and PriorityOrder generalizes Order. Each
    // repeated relationship is reported, so either can be navigated to and deleted.
    UnaryOperator<UmlModels> realization =
        b -> b.add(UUID.randomUUID(), ORDER, "InterfaceRealization", "contract", PRICED);
    assertEquals(
        List.of("DUPLICATE_INTERFACE_REALIZATION", "DUPLICATE_INTERFACE_REALIZATION"),
        codes(realization));
    assertTrue(
        findings(realization.apply(UmlModels.edit(UmlSamples.orders())).build()).stream()
            .filter(f -> f.code().equals("DUPLICATE_INTERFACE_REALIZATION"))
            .allMatch(Finding::blocking));
    assertEquals(
        List.of("DUPLICATE_GENERALIZATION", "DUPLICATE_GENERALIZATION"),
        codes(b -> b.add(UUID.randomUUID(), PRIORITY_ORDER, "Generalization", "general", ORDER)));
    // Other classifiers may realize the same interface.
    assertEquals(
        List.of(),
        codes(
            b ->
                b.add(UUID.randomUUID(), LINE_ITEM, "InterfaceRealization", "contract", PRICED)
                    .add(UUID.randomUUID(), CUSTOMER, "InterfaceRealization", "contract", PRICED)));
  }

  @Test
  void generalizationCyclesAreErrors() {
    var cycle =
        codes(b -> b.add(UUID.randomUUID(), ORDER, "Generalization", "general", PRIORITY_ORDER));
    assertFalse(cycle.isEmpty());
    assertTrue(cycle.stream().allMatch(c -> c.equals("GENERALIZATION_CYCLE")), cycle.toString());
    assertTrue(
        codes(b -> b.add(UUID.randomUUID(), ORDER, "Generalization", "general", ORDER))
            .contains("GENERALIZATION_CYCLE"));
  }

  @Test
  void siblingOrderKeysAndNamesAreChecked() {
    var first = UmlSamples.orders().item(ORDER_NUMBER).orElseThrow().order();
    assertTrue(
        codes(
                b ->
                    b.add(
                        UUID.randomUUID(),
                        ORDER,
                        "Property",
                        first,
                        "name",
                        "other",
                        "type",
                        STRING))
            .contains("DUPLICATE_ORDER_KEY"));
    assertTrue(
        codes(b -> b.add(UUID.randomUUID(), ORDERING, "Class", "name", "Order"))
            .contains("DUPLICATE_NAME"));
    var params =
        codes(
            b ->
                b.add(
                    UUID.randomUUID(),
                    ADD_LINE,
                    "Parameter",
                    new OrderKey("z"),
                    "name",
                    "product",
                    "type",
                    STRING));
    assertTrue(params.contains("DUPLICATE_PARAMETER_NAME"), params.toString());
  }

  @Test
  void viewsMustShowExistingItemsWithAllowedPresentations() {
    var m = UmlSamples.orders();
    var node = m.nodes().get(ORDER_NODE);
    assertTrue(
        codes(
                b ->
                    b.put(
                        new dev.architect.model.generic.NodeView(
                            UUID.randomUUID(),
                            OVERVIEW,
                            UUID.randomUUID(),
                            node.presentation(),
                            null,
                            node.bounds(),
                            null,
                            null)))
            .contains("VIEW_ITEM_MISSING"));
    assertTrue(
        codes(
                b ->
                    b.put(
                        new dev.architect.model.generic.NodeView(
                            UUID.randomUUID(),
                            OVERVIEW,
                            ORDER_NUMBER,
                            node.presentation(),
                            null,
                            node.bounds(),
                            null,
                            null)))
            .contains("PRESENTATION_MISMATCH"));
    var edge =
        m.edges().values().stream()
            .filter(e -> e.diagramId().equals(OVERVIEW))
            .findFirst()
            .orElseThrow();
    var other =
        m.nodes().values().stream()
            .filter(n -> !n.diagramId().equals(OVERVIEW))
            .findFirst()
            .orElseThrow();
    var ends = new ArrayList<>(edge.ends());
    ends.set(1, ends.get(1).withView(other.id()));
    assertTrue(
        codes(b -> b.put(edge.withEnds(ends))).contains("EDGE_ENDPOINT_MISSING"),
        "an edge end on another diagram");
    var diagram = m.diagrams().get(OVERVIEW);
    assertFalse(
        codes(b -> b.put(diagram.withOwner(ORDER_NUMBER))).isEmpty(), "a property owns no diagram");
  }

  @Test
  void findingsAreDeterministicAndBlockingOnesAreSeparated() {
    var m = UmlSamples.orders();
    var broken =
        UmlModels.edit(m)
            .put(m.item(SALES).orElseThrow().withOwner(ORDERING, null))
            .add(UUID.randomUUID(), ORDER, "Generalization", "general", PRIORITY_ORDER)
            .put(m.item(LINE_ITEM).orElseThrow().with("name", new Value.Text("Order")))
            .build();
    assertEquals(findings(broken), findings(broken));
    var structural = validator().structural(broken);
    assertTrue(structural.stream().anyMatch(f -> f.code().equals("OWNERSHIP_CYCLE")));
    assertTrue(structural.stream().allMatch(f -> f.category().blocksEdits()));
    var semantic =
        findings(broken).stream()
            .filter(f -> !f.category().blocksEdits())
            .map(Finding::code)
            .toList();
    assertTrue(semantic.contains("GENERALIZATION_CYCLE"), semantic.toString());
    assertTrue(semantic.contains("DUPLICATE_NAME"), semantic.toString());
  }
}
