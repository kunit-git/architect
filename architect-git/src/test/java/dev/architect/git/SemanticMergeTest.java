package dev.architect.git;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.git.MergeResult.ResolutionException;
import dev.architect.model.*;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.testkit.*;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Headless three-way merge of snapshots: P6-02, P6-03. */
class SemanticMergeTest {
  static final Extensions NONE = Extensions.NONE;
  final ModelSnapshot base = SampleModels.orders();

  ModelSnapshot edit(UnaryOperator<ModelSnapshot.Builder> edit) {
    return edit.apply(base.edit()).build();
  }

  Element element(UUID id) {
    return base.elements().get(id);
  }

  @Test
  void disjointFieldChangesOfOneElementMerge() {
    // Line-based Git conflicts here: name and visibility are adjacent lines.
    var ours = edit(b -> b.put(ElementEdits.renamed(element(LINE_ITEM), "Line")));
    var theirs =
        edit(
            b ->
                b.put(
                    ElementProperties.with(element(LINE_ITEM), "visibility", Visibility.PACKAGE)));
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts());
    var merged = merge.merged();
    var line = (UmlClass) merged.snapshot().elements().get(LINE_ITEM);
    assertEquals("Line", line.name());
    assertEquals(Visibility.PACKAGE, line.visibility());
    assertTrue(merged.valid(), merged.diagnostics().toString());
    assertEquals(List.of(), merged.introduced());
  }

  @Test
  void independentAdditionsAndOneSidedChangesArePreserved() {
    var invoice = Ids.of("class:Invoice");
    var refund = Ids.of("class:Refund");
    var refundNode = Ids.of("node:overview/Refund");
    var ours =
        edit(
            b ->
                b.put(new UmlClass(invoice, SALES, "Invoice", Visibility.PUBLIC, false, "", NONE))
                    .put(ElementEdits.documented(element(ORDER), "Ours")));
    var theirs =
        edit(
            b ->
                b.put(new UmlClass(refund, ORDERING, "Refund", Visibility.PUBLIC, false, "", NONE))
                    .put(node(refundNode, OVERVIEW, refund, 600, 40, 120, 60, Style.DEFAULT))
                    .put(base.nodes().get(ORDER_NODE).movedTo(5, 5)));
    var merged = SemanticMerge.merge(base, ours, theirs).merged().snapshot();
    assertTrue(merged.elements().containsKey(invoice));
    assertTrue(merged.elements().containsKey(refund));
    assertTrue(merged.nodes().containsKey(refundNode));
    assertEquals("Ours", merged.elements().get(ORDER).documentation());
    assertEquals(Geometry.of("5"), merged.nodes().get(ORDER_NODE).x());
  }

  @Test
  void sameFieldChangedDifferentlyIsAConflictWithAllThreeValues() throws Exception {
    var ours = edit(b -> b.put(ElementEdits.renamed(element(ORDER), "Ours")));
    var theirs =
        edit(
            b ->
                b.put(ElementEdits.renamed(element(ORDER), "Theirs"))
                    .put(ElementEdits.documented(element(CUSTOMER), "Doc")));
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertEquals(1, merge.conflicts().size());
    var c = merge.conflicts().getFirst();
    assertEquals(Conflict.Kind.PROPERTY, c.kind());
    assertEquals("name", c.field());
    assertEquals("Class Sales::Ordering::Order", c.label());
    assertEquals(new JsonString("Order"), c.base());
    assertEquals("\"Ours\"", c.oursText());
    assertEquals("\"Theirs\"", c.theirsText());
    assertTrue(c.affected().contains(ORDER));
    assertThrows(IllegalStateException.class, merge::merged, "never picks a winner silently");
    var resolved = merge.resolve(Map.of(c.id(), Resolution.theirs()));
    assertEquals("Theirs", resolved.snapshot().elements().get(ORDER).label());
    assertEquals("Doc", resolved.snapshot().elements().get(CUSTOMER).documentation());
    var custom = merge.resolve(Map.of(c.id(), Resolution.value(new JsonString("Both"))));
    assertEquals("Both", custom.snapshot().elements().get(ORDER).label());
    assertEquals("Order", base.elements().get(ORDER).label(), "inputs are unchanged");
  }

  @Test
  void resolutionsMustBeCompleteKnownAndValid() {
    var ours = edit(b -> b.put(ElementEdits.renamed(element(ORDER), "Ours")));
    var theirs = edit(b -> b.put(ElementEdits.renamed(element(ORDER), "Theirs")));
    var merge = SemanticMerge.merge(base, ours, theirs);
    var id = merge.conflicts().getFirst().id();
    var missing = assertThrows(ResolutionException.class, () -> merge.resolve(Map.of()));
    assertEquals(List.of(id), missing.conflictIds());
    assertThrows(
        ResolutionException.class,
        () -> merge.resolve(Map.of(id, Resolution.ours(), "nope", Resolution.ours())));
    var invalid =
        assertThrows(
            ResolutionException.class,
            () -> merge.resolve(Map.of(id, Resolution.value(new JsonString(" ")))));
    assertTrue(invalid.getMessage().contains("valid record"), invalid.getMessage());
  }

  @Test
  void competingMovesAndOrderChangesAreTypedConflicts() throws Exception {
    var number = (UmlAttribute) element(ORDER_NUMBER);
    var ours =
        edit(
            b ->
                b.put(ElementEdits.moved(element(CUSTOMER), PAYMENTS))
                    .put(ElementProperties.withOrder(number, new OrderKey("x"))));
    var theirs =
        edit(
            b ->
                b.put(ElementEdits.moved(element(CUSTOMER), TYPES))
                    .put(ElementProperties.withOrder(number, new OrderKey("y"))));
    var merge = SemanticMerge.merge(base, ours, theirs);
    var kinds = merge.conflicts().stream().map(Conflict::kind).sorted().toList();
    assertEquals(List.of(Conflict.Kind.OWNER, Conflict.Kind.ORDER), kinds);
    var owner =
        merge.conflicts().stream().filter(c -> c.kind() == Conflict.Kind.OWNER).findFirst().get();
    assertEquals("Zahlungen 💳", owner.oursText());
    assertEquals("Types", owner.theirsText());
    assertTrue(owner.affected().containsAll(List.of(CUSTOMER, PAYMENTS, TYPES)));
    var choices = new HashMap<String, Resolution>();
    for (var c : merge.conflicts()) choices.put(c.id(), Resolution.ours());
    var resolved = merge.resolve(choices).snapshot();
    assertEquals(PAYMENTS, resolved.elements().get(CUSTOMER).ownerId());
  }

  @Test
  void deleteVersusEditIsAConflictAndBothChoicesWork() throws Exception {
    var ours =
        edit(
            b ->
                b.removeElement(CUSTOMER)
                    .removeElement(Ids.of("dependency:Order->Customer"))
                    .removeView(Ids.of("node:customer/Customer"))
                    .removeView(Ids.of("edge:customer/dependency")));
    var theirs = edit(b -> b.put(ElementEdits.renamed(element(CUSTOMER), "Kunde")));
    var withViews = SemanticMerge.merge(base, ours, theirs);
    var c = withViews.conflicts().getFirst();
    assertEquals(Conflict.Kind.DELETE_EDIT, c.kind());
    assertEquals("(deleted)", c.oursText());
    assertEquals("changed name \"Kunde\"", c.theirsText());
    assertNull(c.ours());
    assertFalse(c.acceptsValue());
    assertThrows(
        ResolutionException.class,
        () -> withViews.resolve(Map.of(c.id(), Resolution.value(new JsonString("x")))));
    var deleted = withViews.resolve(Map.of(c.id(), Resolution.ours()));
    assertFalse(deleted.snapshot().elements().containsKey(CUSTOMER));
    assertTrue(deleted.valid(), deleted.diagnostics().toString());
    var kept = withViews.resolve(Map.of(c.id(), Resolution.theirs()));
    assertEquals("Kunde", kept.snapshot().elements().get(CUSTOMER).label());
    // The deletion of the dependency to it merged cleanly, so keeping the class is valid too.
    assertTrue(kept.valid(), kept.diagnostics().toString());
  }

  @Test
  void deletingADiagramWhileTheOtherSideEditsItsViewsIsOneConflict() throws Exception {
    var ours = edit(b -> b.removeDiagram(OVERVIEW));
    var newNode = Ids.of("node:overview/Customer");
    var theirs =
        edit(
            b ->
                b.put(base.nodes().get(ORDER_NODE).movedTo(1, 1))
                    .put(node(newNode, OVERVIEW, CUSTOMER, 300, 300, 100, 50, Style.DEFAULT)));
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertEquals(1, merge.conflicts().size());
    var c = merge.conflicts().getFirst();
    assertEquals(Conflict.Kind.DIAGRAM_DELETE_EDIT, c.kind());
    assertEquals("(deleted)", c.oursText());
    assertEquals("1 record(s) added, 1 changed, 0 removed", c.theirsText());
    var deleted = merge.resolve(Map.of(c.id(), Resolution.ours())).snapshot();
    assertFalse(deleted.diagrams().containsKey(OVERVIEW));
    assertTrue(deleted.nodes().values().stream().noneMatch(n -> n.diagramId().equals(OVERVIEW)));
    var kept = merge.resolve(Map.of(c.id(), Resolution.theirs())).snapshot();
    assertEquals(theirs.diagrams().get(OVERVIEW), kept.diagrams().get(OVERVIEW));
    assertEquals(Geometry.of("1"), kept.nodes().get(ORDER_NODE).x());
    assertTrue(kept.nodes().containsKey(newNode));
    assertEquals(
        theirs.nodes().values().stream().filter(n -> n.diagramId().equals(OVERVIEW)).count(),
        kept.nodes().values().stream().filter(n -> n.diagramId().equals(OVERVIEW)).count());
  }

  @Test
  void deletingAnUnchangedDiagramOnOneSideApplies() {
    var ours = edit(b -> b.removeDiagram(OVERVIEW));
    var theirs = edit(b -> b.put(ElementEdits.renamed(element(ORDER), "Bestellung")));
    var merged = SemanticMerge.merge(base, ours, theirs).merged().snapshot();
    assertFalse(merged.diagrams().containsKey(OVERVIEW));
    assertEquals("Bestellung", merged.elements().get(ORDER).label());
  }

  @Test
  void cleanRecordMergesThatBreakTheModelAreReportedAsIntroduced() {
    var ours = edit(b -> b.put(ElementEdits.moved(element(SALES), PAYMENTS)));
    var theirs = edit(b -> b.put(ElementEdits.moved(element(PAYMENTS), ORDERING)));
    var merge = SemanticMerge.merge(base, ours, theirs);
    assertFalse(merge.hasConflicts());
    var merged = merge.merged();
    assertFalse(merged.valid());
    assertEquals(
        List.of("OWNERSHIP_CYCLE"),
        merged.introduced().stream().filter(Diagnostic::isError).map(Diagnostic::code).toList());
  }

  @Test
  void bothSidesMakingTheSameChangeIsNoConflict() {
    var renamed = edit(b -> b.put(ElementEdits.renamed(element(ORDER), "Same")));
    var merge = SemanticMerge.merge(base, renamed, renamed);
    assertFalse(merge.hasConflicts());
    assertEquals("Same", merge.merged().snapshot().elements().get(ORDER).label());
  }

  @Test
  void extensionsMergePerKey() {
    var key = "vendor.tool:color";
    var other = "vendor.tool:size";
    var tagged =
        ElementProperties.withExtensions(
            element(ORDER),
            Extensions.of(Map.of(key, new JsonString("red"), other, new JsonString("big"))));
    var start = edit(b -> b.put(tagged));
    var ours =
        start
            .edit()
            .put(
                ElementProperties.withExtensions(
                    tagged,
                    Extensions.of(
                        Map.of(key, new JsonString("blue"), other, new JsonString("big")))))
            .build();
    var theirs =
        start
            .edit()
            .put(
                ElementProperties.withExtensions(
                    tagged, Extensions.of(Map.of(key, new JsonString("red")))))
            .build();
    var merged = SemanticMerge.merge(start, ours, theirs).merged().snapshot();
    assertEquals(
        Map.of(key, new JsonString("blue")), merged.elements().get(ORDER).extensions().values());
  }

  @Test
  void addingTheSameIdWithDifferentContentIsAConflict() {
    var id = Ids.of("class:New");
    var ours = edit(b -> b.put(new UmlClass(id, SALES, "A", Visibility.PUBLIC, false, "", NONE)));
    var theirs = edit(b -> b.put(new UmlClass(id, SALES, "B", Visibility.PUBLIC, false, "", NONE)));
    var c = SemanticMerge.merge(base, ours, theirs).conflicts().getFirst();
    assertEquals(Conflict.Kind.ADD_ADD, c.kind());
    assertEquals("(absent)", c.baseText());
  }

  @Test
  void differentModelsAreRefused() {
    assertThrows(
        IllegalArgumentException.class,
        () -> SemanticMerge.merge(base, base, ModelSnapshot.create(Ids.of("other"), "Other")));
  }

  @Test
  void diffListsAddedDeletedAndChangedFieldsByName() {
    var invoice = Ids.of("class:Invoice");
    var after =
        edit(
            b ->
                b.put(new UmlClass(invoice, SALES, "Invoice", Visibility.PUBLIC, false, "", NONE))
                    .removeElement(Ids.of("dependency:Order->Customer"))
                    .put(
                        ElementEdits.moved(
                            ElementEdits.renamed(element(ORDER), "Bestellung"), SALES))
                    .put(base.nodes().get(ORDER_NODE).movedTo(7, 8)));
    var diff = SemanticDiff.between(base, after);
    assertEquals(1, diff.count(SemanticDiff.Kind.ADDED));
    assertEquals(1, diff.count(SemanticDiff.Kind.DELETED));
    assertEquals(2, diff.count(SemanticDiff.Kind.MODIFIED));
    assertEquals(1, diff.presentation().size());
    var order =
        diff.changes().stream().filter(c -> c.ref().id().equals(ORDER)).findFirst().orElseThrow();
    assertTrue(order.moved() && order.renamed() && !order.reordered());
    assertEquals("Sales::Bestellung", order.label());
    var owner = order.fields().stream().filter(f -> f.field().equals("ownerId")).findFirst().get();
    assertEquals("Sales::Ordering", owner.beforeText());
    assertEquals("Sales", owner.afterText());
    var node = diff.presentation().getFirst();
    assertEquals(OVERVIEW, node.navigationTarget());
    assertEquals(ORDER, node.elementId());
    assertEquals(List.of("x", "y"), node.fields().stream().map(f -> f.field()).toList());
    var lines = diff.lines();
    assertEquals("1 added, 1 deleted, 2 modified (3 model, 1 presentation)", lines.getFirst());
    assertTrue(lines.contains("    name: \"Order\" -> \"Bestellung\""), lines.toString());
    assertTrue(SemanticDiff.between(base, base).isEmpty());
  }
}
