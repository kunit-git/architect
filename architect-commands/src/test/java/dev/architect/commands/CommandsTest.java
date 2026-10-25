package dev.architect.commands;

import static dev.architect.commands.IndexAndDeltaTest.sameContent;
import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

class CommandsTest {
  static final UUID GENERALIZATION_ID = Ids.of("generalization:PriorityOrder->Order");
  static final UUID REALIZATION_ID = Ids.of("realization:Order->Priced");
  static final UUID ASSOCIATION_ID = Ids.of("association:Order-LineItem");
  static final UUID DEPENDENCY_ID = Ids.of("dependency:Order->Customer");
  static final UUID PORT_ID = Ids.of("port:OrderService.api");
  static final UUID ORDER_STATUS = Ids.of("attribute:Order.status");
  static final UUID GENERALIZATION_EDGE = Ids.of("edge:overview/generalization");
  static final UUID LINES_EDGE = Ids.of("edge:overview/lines");

  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(SampleModels.orders(), Ids.seeded(1), 100);
  }

  Element element(UUID id) {
    return editor.state().snapshot().elements().get(id);
  }

  UUID create(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return editor
        .execute(new CreateElement(null, kind, owner, properties, null))
        .created()
        .getFirst();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  @Test
  void everySupportedKindCanBeCreatedWithDefaults() {
    var pkg = create(ElementKind.PACKAGE, MODEL, Map.of("name", "Billing"));
    var invoice = create(ElementKind.CLASS, pkg, Map.of("name", "Invoice", "isAbstract", true));
    var payable = create(ElementKind.INTERFACE, pkg, Map.of("name", "Payable"));
    var money = create(ElementKind.PRIMITIVE_TYPE, pkg, Map.of("name", "Money"));
    var service = create(ElementKind.COMPONENT, pkg, Map.of("name", "BillingService"));
    var amount =
        create(
            ElementKind.ATTRIBUTE,
            invoice,
            Map.of("name", "amount", "typeId", money, "multiplicity", Multiplicity.OPTIONAL));
    var pay = create(ElementKind.OPERATION, invoice, Map.of("name", "pay", "returnTypeId", money));
    var parameter =
        create(
            ElementKind.PARAMETER,
            pay,
            Map.of("name", "by", "typeId", payable, "direction", ParameterDirection.INOUT));
    var port = create(ElementKind.PORT, service, Map.of("name", "in", "typeId", payable));
    var generalization = create(ElementKind.GENERALIZATION, invoice, Map.of("generalId", ORDER));
    var realization =
        create(ElementKind.INTERFACE_REALIZATION, invoice, Map.of("contractId", payable));
    var dependency = create(ElementKind.DEPENDENCY, service, Map.of("supplierId", ORDER_SERVICE));
    var association =
        create(
            ElementKind.ASSOCIATION,
            invoice,
            Map.of("ends[1].typeId", ORDER, "ends[1].navigable", true));

    var a = (UmlAttribute) element(amount);
    assertEquals(
        List.of(Visibility.PUBLIC, Multiplicity.OPTIONAL, false, "", money),
        Arrays.asList(
            a.visibility(), a.multiplicity(), a.isStatic(), a.documentation(), a.typeId()));
    assertNull(a.defaultValue());
    assertTrue(((UmlClass) element(invoice)).isAbstract());
    assertEquals(ParameterDirection.INOUT, ((UmlParameter) element(parameter)).direction());
    assertEquals(payable, ((UmlPort) element(port)).typeId());
    assertEquals(ORDER, ((Generalization) element(generalization)).generalId());
    assertEquals(payable, ((InterfaceRealization) element(realization)).contractId());
    assertEquals("", ((Dependency) element(dependency)).name());
    var assoc = (Association) element(association);
    assertEquals(List.of(invoice, ORDER), UmlRules.relationshipEnds(assoc));
    assertNotEquals(assoc.ends().get(0).id(), assoc.ends().get(1).id());
    assertEquals(
        List.of(false, true), assoc.ends().stream().map(AssociationEnd::navigable).toList());
    assertEquals(List.of(), editor.state().diagnostics());
    assertNotNull(element(pay));
  }

  @Test
  void creationChecksOwnersPropertiesReferencesAndIds() {
    assertEquals(
        "INVALID_OWNER_KIND", rejection(CreateElement.named(ElementKind.ATTRIBUTE, SALES, "x")));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(new CreateElement(null, ElementKind.CLASS, SALES, Map.of(), null)));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(new CreateElement(null, ElementKind.ASSOCIATION, ORDER, Map.of(), null)));
    // End 0 of an association is played by its owner, its source (ADR 0009).
    assertEquals(
        "INVALID_VALUE",
        rejection(
            new CreateElement(
                null,
                ElementKind.ASSOCIATION,
                ORDER,
                Map.of("ends[0].typeId", CUSTOMER, "ends[1].typeId", ORDER),
                null)));
    assertEquals(
        "UNKNOWN_PROPERTY",
        rejection(
            new CreateElement(
                null, ElementKind.CLASS, SALES, Map.of("name", "X", "color", "red"), null)));
    assertEquals(
        "INVALID_VALUE",
        rejection(
            new CreateElement(
                null, ElementKind.CLASS, SALES, Map.of("name", "X", "isAbstract", "yes"), null)));
    assertEquals("INVALID_VALUE", rejection(CreateElement.named(ElementKind.CLASS, SALES, "  ")));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.GENERALIZATION, ORDER, Map.of("generalId", PRICED), null)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.ATTRIBUTE, ORDER, Map.of("name", "a", "typeId", SALES), null)));
    assertEquals(
        "NOT_FOUND",
        rejection(
            new CreateElement(
                null,
                ElementKind.ATTRIBUTE,
                ORDER,
                Map.of("name", "a", "typeId", UUID.randomUUID()),
                null)));
    assertEquals(
        "NOT_FOUND", rejection(CreateElement.named(ElementKind.CLASS, UUID.randomUUID(), "X")));
    assertEquals(
        "DUPLICATE_ID",
        rejection(new CreateElement(ORDER, ElementKind.CLASS, SALES, Map.of("name", "X"), null)));
    assertEquals(
        "INVALID_PLACEMENT",
        rejection(
            new CreateElement(
                null, ElementKind.CLASS, SALES, Map.of("name", "X"), Placement.START)));
    assertEquals("UNSUPPORTED", rejection(CreateElement.named(ElementKind.MODEL, MODEL, "Second")));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(new CreateDiagram(null, ORDER_NUMBER, DiagramKind.CLASS_DIAGRAM, "D")));
  }

  List<String> attributeNames(UUID owner) {
    return editor.state().children(owner).stream()
        .filter(e -> e.kind() == ElementKind.ATTRIBUTE)
        .map(Element::label)
        .toList();
  }

  @Test
  void orderedMembersArePlacedReorderedAndRebalancedExplicitly() {
    assertEquals(List.of("number", "status", "total", "instances"), attributeNames(ORDER));
    var id =
        editor
            .execute(
                new CreateElement(
                    null,
                    ElementKind.ATTRIBUTE,
                    ORDER,
                    Map.of("name", "first"),
                    Placement.before(ORDER_NUMBER)))
            .created()
            .getFirst();
    assertEquals(List.of("first", "number", "status", "total", "instances"), attributeNames(ORDER));
    var result = editor.execute(Move.reorder(id, Placement.after(ORDER_TOTAL)));
    assertEquals(Set.of(id), result.delta().changedIds(), "reordering rewrites one record");
    assertEquals(List.of("number", "status", "total", "first", "instances"), attributeNames(ORDER));
    assertEquals("INVALID_PLACEMENT", rejection(Move.reorder(id, Placement.after(ADD_LINE))));

    // A merge can leave two members with the same key: inserting between them needs a rebalance.
    var status = (UmlAttribute) element(ORDER_STATUS);
    var same = ElementProperties.withOrder(element(ORDER_TOTAL), status.order());
    var merged =
        new ModelEditor(editor.state().snapshot().edit().put(same).build(), Ids.seeded(2), 10);
    var attributes =
        merged.state().children(ORDER).stream()
            .filter(a -> a.kind() == ElementKind.ATTRIBUTE)
            .toList();
    var firstOfPair =
        attributes.get(
            attributes.get(1).id().equals(ORDER_STATUS)
                    || attributes.get(1).id().equals(ORDER_TOTAL)
                ? 1
                : 2);
    var e =
        assertThrows(
            CommandException.class,
            () ->
                merged.execute(
                    new CreateElement(
                        null,
                        ElementKind.ATTRIBUTE,
                        ORDER,
                        Map.of("name", "x"),
                        Placement.after(firstOfPair.id()))));
    assertEquals("ORDER_KEYS_NEED_REBALANCE", e.code());
    assertTrue(
        merged.state().diagnostics().stream()
            .anyMatch(d -> d.code().equals("DUPLICATE_ORDER_KEY")));
    var rebalance = merged.execute(new RebalanceOrder(ORDER, ElementKind.ATTRIBUTE));
    assertTrue(rebalance.delta().size() >= 2);
    assertTrue(
        merged.state().diagnostics().isEmpty(), () -> merged.state().diagnostics().toString());
    merged.execute(
        new CreateElement(
            null,
            ElementKind.ATTRIBUTE,
            ORDER,
            Map.of("name", "x"),
            Placement.after(ORDER_STATUS)));
  }

  @Test
  void renameAndPropertyEditsChangeOneRecord() {
    var result = editor.execute(new Rename(ORDER, "Bestellung"));
    assertEquals(Set.of(ORDER), result.delta().changedIds());
    assertEquals("Bestellung", element(ORDER).label());
    editor.execute(new SetProperty(ORDER_NUMBER, "visibility", Visibility.PROTECTED));
    assertEquals(Visibility.PROTECTED, ((UmlAttribute) element(ORDER_NUMBER)).visibility());
    editor.execute(new SetProperty(OVERVIEW, "documentation", "Line one\nline two"));
    editor.execute(new Rename(OVERVIEW, "Übersicht"));
    assertEquals("Übersicht", editor.state().snapshot().diagrams().get(OVERVIEW).name());
    var unchanged = editor.execute(new Rename(ORDER, "Bestellung"));
    assertFalse(unchanged.changed());
    assertEquals("UNKNOWN_PROPERTY", rejection(new Rename(GENERALIZATION_ID, "x")));
    assertEquals("UNKNOWN_PROPERTY", rejection(new SetProperty(OVERVIEW, "kind", "x")));
    assertEquals("INVALID_VALUE", rejection(new SetProperty(ORDER, "documentation", "a\r\n")));
    assertEquals("INVALID_VALUE", rejection(new SetProperty(OVERVIEW, "name", "")));
    assertEquals("NOT_FOUND", rejection(new Rename(UUID.randomUUID(), "x")));
  }

  @Test
  void movesCheckOwnerKindsAndCyclesAndTouchOnlyTheMovedRecord() {
    var result = editor.execute(Move.to(SALES, PAYMENTS));
    assertEquals(Set.of(SALES), result.delta().changedIds(), "descendants are not rewritten");
    assertEquals("OWNERSHIP_CYCLE", rejection(Move.to(PAYMENTS, ORDERING)));
    assertEquals("OWNERSHIP_CYCLE", rejection(Move.to(SALES, SALES)));
    assertEquals("INVALID_OWNER_KIND", rejection(Move.to(TYPES, ORDER)));
    assertEquals("ROOT_IMMUTABLE", rejection(Move.to(MODEL, SALES)));
    editor.execute(Move.to(LINE_ITEM, ORDER_SERVICE));
    editor.execute(Move.to(ORDER_NUMBER, LINE_ITEM));
    assertEquals(List.of("quantity", "number"), attributeNames(LINE_ITEM));
    editor.execute(Move.to(OVERVIEW, MODEL));
    assertEquals(MODEL, editor.state().snapshot().diagrams().get(OVERVIEW).ownerId());
    assertEquals("INVALID_OWNER_KIND", rejection(Move.to(OVERVIEW, PRICED)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void relationshipEndsAreRetargetedAndStaleEdgeViewsRemoved() {
    var result = editor.execute(new ChangeEnd(GENERALIZATION_ID, ChangeEnd.End.TARGET, CUSTOMER));
    assertEquals(CUSTOMER, ((Generalization) element(GENERALIZATION_ID)).generalId());
    assertEquals(Set.of(GENERALIZATION_ID, GENERALIZATION_EDGE), result.delta().changedIds());
    assertFalse(editor.state().snapshot().edges().containsKey(GENERALIZATION_EDGE));

    editor.execute(new ChangeEnd(GENERALIZATION_ID, ChangeEnd.End.SOURCE, LINE_ITEM));
    assertEquals(LINE_ITEM, element(GENERALIZATION_ID).ownerId());

    // Swapping association ends to the reverse direction keeps the (undirected) edge view.
    editor.execute(
        "swap",
        List.of(
            new ChangeEnd(ASSOCIATION_ID, ChangeEnd.End.SOURCE, LINE_ITEM),
            new ChangeEnd(ASSOCIATION_ID, ChangeEnd.End.TARGET, ORDER)));
    assertTrue(editor.state().snapshot().edges().containsKey(LINES_EDGE));
    editor.execute(new ChangeEnd(ASSOCIATION_ID, ChangeEnd.End.TARGET, CUSTOMER));
    assertFalse(editor.state().snapshot().edges().containsKey(LINES_EDGE));

    editor.execute(new ChangeEnd(DEPENDENCY_ID, ChangeEnd.End.TARGET, PRICED));
    assertEquals(PRICED, ((Dependency) element(DEPENDENCY_ID)).supplierId());
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new ChangeEnd(REALIZATION_ID, ChangeEnd.End.TARGET, CUSTOMER)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(new ChangeEnd(GENERALIZATION_ID, ChangeEnd.End.SOURCE, PRICED)));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(new ChangeEnd(REALIZATION_ID, ChangeEnd.End.SOURCE, PRICED)));
    assertEquals("UNSUPPORTED", rejection(new ChangeEnd(ORDER, ChangeEnd.End.TARGET, CUSTOMER)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingCyclicOwnershipIsRejectedWithoutChangingState() {
    var orders = SampleModels.orders();
    for (var owner : List.of(SALES, ORDERING)) {
      var cyclic =
          orders.edit().put(ElementEdits.moved(orders.elements().get(SALES), owner)).build();
      editor = new ModelEditor(cyclic);
      var events = new ArrayList<ModelChange>();
      editor.addListener(events::add);
      assertEquals("OWNERSHIP_CYCLE", rejection(new Duplicate(SALES, MODEL)));
      assertFalse(editor.canUndo());
      assertTrue(events.isEmpty());
      assertFalse(editor.isDirty());
    }
  }

  @Test
  void duplicatingIntoADescendantCopiesOnlyTheOriginalSubtree() {
    var source = editor.state().snapshot();
    var copy = editor.execute(new Duplicate(SALES, ORDERING)).created().getFirst();
    assertEquals(ORDERING, element(copy).ownerId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    assertEquals(sameContent(source), sameContent(editor.state().snapshot()));
  }

  @Test
  void multipleBrokenRelationshipReferencesCanBeRepairedAtomically() {
    var orders = SampleModels.orders();
    for (var id : List.of(ASSOCIATION_ID, DEPENDENCY_ID)) {
      var original = orders.elements().get(id);
      var refs = original.references();
      var ends = UmlRules.relationshipEnds(original);
      for (var invalidTarget : List.of(Ids.of("missing-target"), MODEL)) {
        var broken = original;
        for (var ref : refs) broken = ElementProperties.with(broken, ref.field(), invalidTarget);
        var damaged = orders.edit().put(broken).build();
        editor = new ModelEditor(damaged);
        var events = new ArrayList<ModelChange>();
        editor.addListener(events::add);
        // A valid first repair does not permit a new invalid second endpoint or partial commit.
        var repairSource = new ChangeEnd(id, ChangeEnd.End.SOURCE, ends.get(0));
        assertEquals(
            "NOT_FOUND",
            rejection(
                repairSource, new ChangeEnd(id, ChangeEnd.End.TARGET, Ids.of("other-missing"))));
        assertEquals(
            "INVALID_REFERENCE_KIND",
            rejection(repairSource, new ChangeEnd(id, ChangeEnd.End.TARGET, MODEL)));
        assertTrue(events.isEmpty());
        assertFalse(editor.canUndo());
        editor.execute(
            "Repair both ends",
            List.of(repairSource, new ChangeEnd(id, ChangeEnd.End.TARGET, ends.get(1))));
        assertEquals(original, element(id));
        assertEquals(List.of(), editor.state().structuralDiagnostics());
        assertEquals(1, events.size());
        assertEquals(1, editor.history().size());
        editor.undo();
        assertEquals(sameContent(damaged), sameContent(editor.state().snapshot()));
        editor.redo();
        assertEquals(sameContent(orders), sameContent(editor.state().snapshot()));
      }
    }
  }

  @Test
  void duplicatingAClassCopiesOwnedMembersWithNewIds() {
    var copyId = editor.execute(new Duplicate(ORDER, null)).created().getFirst();
    var s = editor.state();
    var copy = (UmlClass) s.snapshot().elements().get(copyId);
    assertEquals("Order copy", copy.name());
    assertEquals(ORDERING, copy.ownerId());
    var members = s.children(copyId);
    var original = s.children(ORDER);
    assertEquals(
        original.stream().map(Element::label).sorted().toList(),
        members.stream().map(Element::label).sorted().toList());
    // Equal keys across kinds are ordered by ID, so compare per kind in sibling order.
    members =
        members.stream()
            .sorted(
                Comparator.comparing((Element e) -> e.kind())
                    .thenComparing(ModelSnapshot.TREE_ORDER))
            .toList();
    original =
        original.stream()
            .sorted(
                Comparator.comparing((Element e) -> e.kind())
                    .thenComparing(ModelSnapshot.TREE_ORDER))
            .toList();
    for (int i = 0; i < members.size(); i++) {
      assertNotEquals(original.get(i).id(), members.get(i).id());
      if (members.get(i) instanceof Element.Ordered o)
        assertEquals(((Element.Ordered) original.get(i)).order(), o.order());
    }
    // External references are kept; relationships owned elsewhere are not copied.
    var realization =
        (InterfaceRealization)
            members.stream()
                .filter(e -> e.kind() == ElementKind.INTERFACE_REALIZATION)
                .findFirst()
                .orElseThrow();
    assertEquals(PRICED, realization.contractId());
    var addLine =
        members.stream().filter(e -> e.label().equals("addLine")).findFirst().orElseThrow();
    assertEquals(LINE_ITEM, ((UmlOperation) addLine).returnTypeId());
    assertEquals(2, s.children(addLine.id()).size());
    // Outgoing relationships are owned by the class and copied with it (ADR 0009); incoming ones,
    // such as PriorityOrder's generalization, are not.
    var copied = new HashSet<>(members.stream().map(Element::id).toList());
    assertFalse(s.index().incoming(copyId).isEmpty(), "the copied association starts at the copy");
    assertTrue(
        s.index().incoming(copyId).stream().allMatch(u -> copied.contains(u.sourceId())),
        "no incoming relationship was copied");
    assertEquals(List.of(), s.structuralDiagnostics());

    var second = editor.execute(new Duplicate(ORDER, null)).created().getFirst();
    assertEquals("Order copy 2", element(second).label());
    var attributeCopy = editor.execute(new Duplicate(ORDER_NUMBER, null)).created().getFirst();
    assertEquals("number copy", element(attributeCopy).label());
    assertEquals(
        List.of("number", "number copy", "status", "total", "instances"), attributeNames(ORDER));
  }

  @Test
  void duplicatingAPackageRemapsInternalReferencesAndDiagrams() {
    var copyId = editor.execute(new Duplicate(ORDERING, null)).created().getFirst();
    var s = editor.state();
    assertEquals("Ordering copy", s.snapshot().elements().get(copyId).label());
    Map<String, Element> copies = new HashMap<>();
    for (var e : s.children(copyId)) copies.put(e.label(), e);
    var order = copies.get("Order");
    var lineItem = copies.get("LineItem");
    var priority = copies.get("PriorityOrder");
    var lines =
        (Association)
            s.children(order.id()).stream()
                .filter(Association.class::isInstance)
                .findFirst()
                .orElseThrow();
    assertEquals(List.of(order.id(), lineItem.id()), UmlRules.relationshipEnds(lines));
    var original = (Association) element(ASSOCIATION_ID);
    assertNotEquals(original.ends().get(0).id(), lines.ends().get(0).id());
    var generalization = (Generalization) s.children(priority.id()).getFirst();
    assertEquals(order.id(), generalization.generalId(), "internal references point to the copies");
    var addLine =
        s.children(order.id()).stream()
            .filter(e -> e.label().equals("addLine"))
            .findFirst()
            .orElseThrow();
    assertEquals(lineItem.id(), ((UmlOperation) addLine).returnTypeId());
    var realization =
        s.children(order.id()).stream()
            .filter(e -> e instanceof InterfaceRealization)
            .findFirst()
            .orElseThrow();
    assertEquals(PRICED, ((InterfaceRealization) realization).contractId(), "external kept");

    var diagram = s.diagrams(copyId).getFirst();
    assertEquals("Order overview", diagram.name());
    var views = s.index().diagramViews(diagram.id());
    assertEquals(7, views.size(), "all four nodes and three edges are copied");
    for (var view : views) {
      var node = s.snapshot().nodes().get(view);
      var shown = node != null ? node.elementId() : s.snapshot().edges().get(view).elementId();
      if (shown.equals(PRICED)) continue; // outside the copied package: shown unchanged
      var owner = shown;
      while (owner != null && !owner.equals(copyId))
        owner = s.snapshot().elements().get(owner).ownerId();
      assertEquals(copyId, owner, "copied views show the copies");
    }
    assertEquals(List.of(), s.structuralDiagnostics());
    assertEquals(List.of(), s.diagnostics().stream().filter(Diagnostic::isError).toList());
  }

  @Test
  void duplicatingADiagramCopiesViewsOfTheSameElements() {
    var copyId = editor.execute(new Duplicate(CUSTOMER_VIEW, null)).created().getFirst();
    var s = editor.state();
    assertEquals("Customer view copy", s.snapshot().diagrams().get(copyId).name());
    assertEquals(3, s.index().diagramViews(copyId).size());
    assertEquals(3, s.index().views(ORDER).size());
    assertEquals(sameContent(SampleModels.orders()).get(1), s.snapshot().elements());
  }

  @Test
  void deletionRemovesDescendantsConnectedRelationshipsAndViewsAndClearsTypes() {
    var impact = editor.previewDelete(Set.of(LINE_ITEM));
    assertEquals(
        new TreeSet<>(Set.of(LINE_ITEM, Ids.of("attribute:LineItem.quantity"), ASSOCIATION_ID)),
        impact.elements());
    assertEquals(
        List.of(new ModelIndex.Usage(ADD_LINE, "returnTypeId")), impact.clearedReferences());
    assertEquals(
        new TreeSet<>(Set.of(Ids.of("node:overview/LineItem"), LINES_EDGE)), impact.views());
    assertTrue(impact.diagrams().isEmpty());

    var before = editor.state().snapshot();
    var result = editor.execute(Delete.of(LINE_ITEM));
    assertEquals(impact.elements().size() + impact.views().size() + 1, result.delta().size());
    assertNull(((UmlOperation) element(ADD_LINE)).returnTypeId());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    assertEquals(sameContent(before), sameContent(editor.state().snapshot()));
  }

  @Test
  void deletingAPackageRemovesOwnedDiagramsButDiagramDeletionKeepsElements() {
    var impact = editor.previewDelete(Set.of(ORDERING));
    assertEquals(new TreeSet<>(Set.of(OVERVIEW)), impact.diagrams());
    assertTrue(
        impact
            .elements()
            .containsAll(List.of(ORDER, ORDER_NUMBER, ADD_LINE, GENERALIZATION_ID, DEPENDENCY_ID)));
    assertTrue(
        impact.views().contains(Ids.of("node:customer/Order")), "views on other diagrams too");
    editor.execute(Delete.of(ORDERING));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    assertFalse(editor.state().snapshot().diagrams().containsKey(OVERVIEW));

    editor.undo();
    var elements = editor.state().snapshot().elements();
    editor.execute(Delete.of(CUSTOMER_VIEW));
    assertEquals(elements, editor.state().snapshot().elements(), "diagram deletion keeps elements");
    var nodeImpact = editor.previewDelete(Set.of(ORDER_NODE));
    assertEquals(4, nodeImpact.views().size(), "a node view and its three edges");
    assertTrue(nodeImpact.elements().isEmpty());
    assertEquals("ROOT_IMMUTABLE", rejection(Delete.of(MODEL)));
    assertEquals("NOT_FOUND", rejection(Delete.of(UUID.randomUUID())));
  }

  @Test
  void extensionsAreSetAndRemovedWithoutTouchingOthers() {
    editor.execute(new SetExtension(ORDER, "org.acme:owner", new JsonValue.JsonString("team-a")));
    var values = element(ORDER).extensions().values();
    assertEquals(Set.of("com.example:review", "org.acme:owner"), values.keySet());
    editor.execute(new SetExtension(ORDER, "com.example:review", null));
    assertEquals(Set.of("org.acme:owner"), element(ORDER).extensions().values().keySet());
    editor.execute(new SetExtension(OVERVIEW, "org.acme:zoom", new JsonValue.JsonBoolean(true)));
    assertEquals(
        "INVALID_VALUE",
        rejection(new SetExtension(ORDER, "no namespace", JsonValue.JsonNull.INSTANCE)));
  }
}
