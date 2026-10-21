package dev.architect.validation;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.SampleModels;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class ModelValidatorTest {
  private static final Extensions NONE = Extensions.NONE;

  private static List<String> codes(UnaryOperator<ModelSnapshot.Builder> edit) {
    return ModelValidator.validate(edit.apply(SampleModels.orders().edit()).build()).stream()
        .map(Diagnostic::code)
        .toList();
  }

  @Test
  void sampleModelIsValid() {
    assertEquals(List.of(), ModelValidator.validate(SampleModels.orders()));
  }

  @Test
  void ownershipMustExistBeOfAnAllowedKindAndBeAcyclic() {
    var m = SampleModels.orders();
    assertEquals(
        List.of("MISSING_OWNER"),
        codes(b -> b.put(ElementEdits.moved(m.elements().get(ORDER), UUID.randomUUID()))));
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(b -> b.put(ElementEdits.moved(m.elements().get(TYPES), ORDER))));
    assertEquals(
        List.of("OWNERSHIP_CYCLE"),
        codes(b -> b.put(ElementEdits.moved(m.elements().get(SALES), ORDERING))));
    var cycle =
        ModelValidator.validate(
            m.edit().put(ElementEdits.moved(m.elements().get(SALES), ORDERING)).build());
    assertEquals(List.of(ORDERING, SALES).stream().sorted().toList(), cycle.getFirst().ids());
  }

  @Test
  void rootMustBeTheManifestModel() {
    assertTrue(codes(b -> b.removeElement(MODEL)).contains("MISSING_ROOT"));
    assertEquals(
        List.of("MULTIPLE_ROOTS"),
        codes(b -> b.put(new UmlModel(UUID.randomUUID(), "Second", "", NONE))));
  }

  @Test
  void referencesMustResolveToAllowedKinds() {
    assertEquals(
        List.of("DANGLING_REFERENCE"),
        codes(
            b ->
                b.put(
                    new Dependency(
                        UUID.randomUUID(), SALES, "", ORDER, UUID.randomUUID(), "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(new InterfaceRealization(UUID.randomUUID(), LINE_ITEM, ORDER, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(b -> b.put(new Generalization(UUID.randomUUID(), LINE_ITEM, PRICED, "", NONE))));
    assertEquals(
        List.of("INVALID_REFERENCE_KIND"),
        codes(
            b ->
                b.put(
                    new UmlAttribute(
                        UUID.randomUUID(),
                        ORDER,
                        new OrderKey("z"),
                        "pkg",
                        Visibility.PUBLIC,
                        SALES,
                        Multiplicity.ONE,
                        false,
                        null,
                        "",
                        NONE))));
  }

  @Test
  void generalizationCyclesAreErrors() {
    var codes =
        codes(b -> b.put(new Generalization(UUID.randomUUID(), ORDER, PRIORITY_ORDER, "", NONE)));
    assertEquals(List.of("GENERALIZATION_CYCLE"), codes);
    assertEquals(
        List.of("GENERALIZATION_CYCLE"),
        codes(b -> b.put(new Generalization(UUID.randomUUID(), ORDER, ORDER, "", NONE))));
  }

  @Test
  void siblingOrderKeysAndNamesAreChecked() {
    var duplicateKey =
        codes(
            b ->
                b.put(
                    new UmlAttribute(
                        UUID.randomUUID(),
                        ORDER,
                        OrderKey.between(null, null),
                        "other",
                        Visibility.PUBLIC,
                        STRING,
                        Multiplicity.ONE,
                        false,
                        null,
                        "",
                        NONE)));
    assertEquals(List.of("DUPLICATE_ORDER_KEY"), duplicateKey);
    assertEquals(
        List.of("DUPLICATE_NAME"),
        codes(
            b ->
                b.put(
                    new UmlClass(
                        UUID.randomUUID(),
                        ORDERING,
                        "Order",
                        Visibility.PUBLIC,
                        false,
                        "",
                        NONE))));
    var params =
        ModelValidator.validate(
            SampleModels.orders()
                .edit()
                .put(
                    new UmlParameter(
                        UUID.randomUUID(),
                        ADD_LINE,
                        new OrderKey("z"),
                        "product",
                        ParameterDirection.IN,
                        STRING,
                        Multiplicity.ONE,
                        "",
                        NONE))
                .build());
    assertEquals(
        List.of("DUPLICATE_PARAMETER_NAME"), params.stream().map(Diagnostic::code).toList());
    assertTrue(params.getFirst().isError());
  }

  @Test
  void viewsMustShowExistingElementsOfSuitableKinds() {
    var m = SampleModels.orders();
    assertEquals(
        List.of("VIEW_OF_MISSING_ELEMENT"),
        codes(
            b ->
                b.put(
                    SampleModels.node(
                        UUID.randomUUID(),
                        OVERVIEW,
                        UUID.randomUUID(),
                        0,
                        0,
                        10,
                        10,
                        Style.DEFAULT))));
    assertEquals(
        List.of("INVALID_VIEW_KIND"),
        codes(
            b ->
                b.put(
                    SampleModels.node(
                        UUID.randomUUID(), OVERVIEW, ORDER_NUMBER, 0, 0, 10, 10, Style.DEFAULT))));
    var edge =
        m.edges().values().stream()
            .filter(e -> e.diagramId().equals(OVERVIEW))
            .findFirst()
            .orElseThrow();
    var swapped =
        new DiagramEdge(
            edge.id(),
            edge.diagramId(),
            edge.elementId(),
            edge.targetId(),
            edge.sourceId(),
            edge.points(),
            edge.style(),
            edge.extensions());
    var swappedCodes = codes(b -> b.put(swapped));
    assertTrue(
        swappedCodes.isEmpty() || swappedCodes.equals(List.of("EDGE_ENDPOINT_MISMATCH")),
        swappedCodes.toString());
    var foreign =
        new DiagramEdge(
            edge.id(),
            edge.diagramId(),
            edge.elementId(),
            edge.sourceId(),
            m.nodes().values().stream()
                .filter(n -> !n.diagramId().equals(OVERVIEW))
                .findFirst()
                .orElseThrow()
                .id(),
            edge.points(),
            edge.style(),
            edge.extensions());
    assertEquals(List.of("EDGE_ENDPOINT_MISSING"), codes(b -> b.put(foreign)));
    var diagram = m.diagrams().get(OVERVIEW);
    assertEquals(
        List.of("INVALID_OWNER_KIND"),
        codes(
            b ->
                b.put(
                    new Diagram(
                        diagram.id(), ORDER_NUMBER, diagram.kind(), diagram.name(), "", NONE))));
  }

  @Test
  void idsMustBeUniqueAcrossRecordKinds() {
    var m = SampleModels.orders();
    var diagram = m.diagrams().get(OVERVIEW);
    var codes =
        codes(b -> b.put(new Diagram(ORDER, diagram.ownerId(), diagram.kind(), "Clash", "", NONE)));
    assertEquals(List.of("DUPLICATE_ID"), codes);
  }

  @Test
  void diagnosticsAreDeterministicallyOrdered() {
    var m = SampleModels.orders();
    var broken =
        m.edit()
            .put(ElementEdits.moved(m.elements().get(SALES), ORDERING))
            .put(
                new UmlClass(
                    UUID.randomUUID(), ORDERING, "Order", Visibility.PUBLIC, false, "", NONE))
            .removeElement(STRING)
            .build();
    var first = ModelValidator.validate(broken);
    assertEquals(first, ModelValidator.validate(broken));
    assertTrue(first.getFirst().isError());
    assertFalse(first.getLast().isError());
  }

  @Test
  void structuralAndSemanticFindingsAreSeparated() {
    var m = SampleModels.orders();
    var cyclic =
        m.edit()
            .put(ElementEdits.moved(m.elements().get(SALES), ORDERING))
            .put(new Generalization(UUID.randomUUID(), ORDER, PRIORITY_ORDER, "", NONE))
            .put(ElementEdits.renamed(m.elements().get(LINE_ITEM), "Order"))
            .build();
    var structural = ModelValidator.validateStructure(cyclic);
    var semantic = ModelValidator.validateSemantics(cyclic);
    assertEquals(List.of("OWNERSHIP_CYCLE"), structural.stream().map(Diagnostic::code).toList());
    assertEquals(
        Set.of("GENERALIZATION_CYCLE", "DUPLICATE_NAME"),
        new HashSet<>(semantic.stream().map(Diagnostic::code).toList()));
    assertTrue(structural.stream().allMatch(ModelValidator::isStructural));
    assertTrue(semantic.stream().noneMatch(ModelValidator::isStructural));
    var all = new ArrayList<>(structural);
    all.addAll(semantic);
    all.sort(Diagnostic.ORDER);
    assertEquals(all, ModelValidator.validate(cyclic));
  }
}
