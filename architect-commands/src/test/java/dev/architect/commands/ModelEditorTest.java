package dev.architect.commands;

import static dev.architect.commands.IndexAndDeltaTest.sameContent;
import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ModelEditorTest {
  private final ModelSnapshot orders = SampleModels.orders();

  @Test
  void aTransactionAppliesAllCommandsOrNone() {
    var editor = new ModelEditor(orders, Ids.seeded(1), 10);
    var events = new ArrayList<ModelChange>();
    editor.addListener(events::add);
    var invoice = UUID.fromString("10000000-0000-4000-8000-000000000001");
    var before = editor.state();
    var e =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    "batch",
                    List.of(
                        new CreateElement(
                            invoice, ElementKind.CLASS, SALES, Map.of("name", "Invoice"), null),
                        new Rename(ORDER, "Bestellung"),
                        new Rename(invoice, ""))));
    assertEquals("INVALID_VALUE", e.code());
    assertEquals(List.of(invoice), e.problems().getFirst().ids());
    assertSame(before, editor.state());
    assertTrue(events.isEmpty());
    assertFalse(editor.canUndo());

    // Later commands see earlier ones; the whole batch is one undo entry.
    var result =
        editor.execute(
            "batch",
            List.of(
                new CreateElement(
                    invoice, ElementKind.CLASS, SALES, Map.of("name", "Invoice"), null),
                CreateElement.named(ElementKind.ATTRIBUTE, invoice, "amount"),
                new Rename(ORDER, "Bestellung")));
    assertEquals(2, result.created().size());
    assertEquals(invoice, result.created().getFirst());
    assertEquals(1, editor.state().revision());
    assertEquals(1, events.size());
    assertEquals(ModelChange.Kind.EXECUTE, events.getFirst().kind());
    assertEquals("batch", editor.nextUndo().orElseThrow().label());
    editor.undo();
    assertEquals(sameContent(orders), sameContent(editor.state().snapshot()));
  }

  @Test
  void undoAndRedoRestoreExactRecordsAndAreLinear() {
    var editor = new ModelEditor(orders, Ids.seeded(2), 10);
    var events = new ArrayList<ModelChange.Kind>();
    editor.addListener(c -> events.add(c.kind()));
    editor.execute(new Rename(ORDER, "A"));
    var afterFirst = editor.state().snapshot();
    editor.execute(Move.to(CUSTOMER, PAYMENTS));
    var afterSecond = editor.state().snapshot();
    assertEquals("Move", editor.undo().orElseThrow().transaction().label());
    assertEquals(sameContent(afterFirst), sameContent(editor.state().snapshot()));
    editor.undo();
    assertEquals(sameContent(orders), sameContent(editor.state().snapshot()));
    assertTrue(editor.undo().isEmpty());
    editor.redo();
    editor.redo();
    assertEquals(sameContent(afterSecond), sameContent(editor.state().snapshot()));
    assertTrue(editor.redo().isEmpty());
    editor.undo();
    editor.execute(new Rename(ORDER, "B"));
    assertFalse(editor.canRedo(), "a new transaction discards the redo branch");
    assertEquals(
        List.of(
            ModelChange.Kind.EXECUTE,
            ModelChange.Kind.EXECUTE,
            ModelChange.Kind.UNDO,
            ModelChange.Kind.UNDO,
            ModelChange.Kind.REDO,
            ModelChange.Kind.REDO,
            ModelChange.Kind.UNDO,
            ModelChange.Kind.EXECUTE),
        events);
    assertEquals(8, editor.state().revision());
    assertEquals(
        List.of("Rename to 'A'", "Rename to 'B'"),
        editor.history().stream().map(Transaction::label).toList());
  }

  @Test
  void aSpecificEarlierTransactionIsUndoneOnlyWhenItsRecordsAreUnchanged() {
    var editor = new ModelEditor(orders, Ids.seeded(3), 10);
    var agent = editor.execute(new Rename(ORDER, "AgentOrder"));
    var user = editor.execute(new Rename(CUSTOMER, "Client"));
    var before = editor.state();

    // Stale revision and unknown transactions change nothing.
    assertThrows(
        StaleRevisionException.class,
        () -> editor.undoTransaction(agent.transaction().id(), "Undo agent", 0L));
    assertEquals(
        "UNDO_UNAVAILABLE",
        assertThrows(
                CommandException.class,
                () -> editor.undoTransaction(UUID.randomUUID(), "Undo agent", null))
            .code());
    assertSame(before, editor.state());

    // The earlier agent transaction is reverted alone; the user's later rename stays.
    var reversal = editor.undoTransaction(agent.transaction().id(), "Undo agent", null);
    assertEquals("Undo agent", reversal.transaction().label());
    assertEquals(before.revision() + 1, editor.state().revision());
    assertEquals(
        "Order", ElementProperties.get(editor.state().snapshot().element(ORDER).get(), "name"));
    assertEquals(
        "Client", ElementProperties.get(editor.state().snapshot().element(CUSTOMER).get(), "name"));
    assertEquals(
        List.of(user.transaction().id(), reversal.transaction().id()),
        editor.history().stream().map(Transaction::id).toList());
    // The reversal is itself undoable, re-applying the agent's change.
    editor.undo();
    assertEquals(
        "AgentOrder",
        ElementProperties.get(editor.state().snapshot().element(ORDER).get(), "name"));

    // A transaction whose records were edited later cannot be undone alone.
    var second = editor.execute(new Rename(ORDER, "Second"));
    editor.execute(new Rename(ORDER, "Third"));
    var conflicted = editor.state();
    var e =
        assertThrows(
            CommandException.class,
            () -> editor.undoTransaction(second.transaction().id(), "Undo", null));
    assertEquals("UNDO_CONFLICT", e.code());
    assertEquals(List.of(ORDER), e.problems().getFirst().ids());
    assertSame(conflicted, editor.state());

    // The latest transaction is undone linearly and can be redone.
    var latest = editor.nextUndo().orElseThrow().id();
    editor.undoTransaction(latest, "ignored", conflicted.revision());
    assertTrue(editor.canRedo());
    assertEquals(
        "Second", ElementProperties.get(editor.state().snapshot().element(ORDER).get(), "name"));
  }

  @Test
  void undoingAnEarlierCreationIsRejectedWhenLaterEditsDependOnIt() {
    var editor = new ModelEditor(orders, Ids.seeded(4), 10);
    var type = UUID.fromString("10000000-0000-4000-8000-000000000002");
    var created =
        editor.execute(
            new CreateElement(
                type, ElementKind.PRIMITIVE_TYPE, TYPES, Map.of("name", "Money"), null));
    editor.execute(new SetProperty(ORDER_TOTAL, "typeId", type));
    var before = editor.state();
    var e =
        assertThrows(
            CommandException.class,
            () -> editor.undoTransaction(created.transaction().id(), "Undo", null));
    assertEquals("DANGLING_REFERENCE", e.code());
    assertSame(before, editor.state());
  }

  @Test
  void historyIsBounded() {
    var editor = new ModelEditor(orders, Ids.seeded(3), 3);
    for (int i = 0; i < 5; i++) editor.execute(new Rename(ORDER, "Name " + i));
    assertEquals(3, editor.history().size());
    while (editor.canUndo()) editor.undo();
    assertEquals("Name 1", editor.state().snapshot().elements().get(ORDER).label());
  }

  @Test
  void dirtyStateFollowsTheCleanStateThroughUndoAndRedo() {
    var editor = new ModelEditor(orders, Ids.seeded(4), 10);
    assertFalse(editor.isDirty());
    editor.execute(new Rename(ORDER, "A"));
    assertTrue(editor.isDirty());
    assertEquals(Set.of(ORDER), editor.pendingChanges().changedIds());
    editor.undo();
    assertFalse(editor.isDirty(), "undoing to the clean state is clean");
    editor.redo();
    editor.markSaved();
    assertFalse(editor.isDirty());
    editor.undo();
    assertTrue(editor.isDirty(), "undoing past a save makes the model dirty");
    editor.redo();
    assertFalse(editor.isDirty());
  }

  @Test
  void staleRevisionsAreRejected() {
    var editor = new ModelEditor(orders, Ids.seeded(5), 10);
    var revision = editor.state().revision();
    editor.execute("a", revision, List.of(new Rename(ORDER, "A")));
    var e =
        assertThrows(
            StaleRevisionException.class,
            () -> editor.execute("b", revision, List.of(new Rename(ORDER, "B"))));
    assertEquals(revision, e.expected());
    assertEquals(revision + 1, e.actual());
    assertEquals("STALE_REVISION", e.code());
    assertEquals("A", editor.state().snapshot().elements().get(ORDER).label());
  }

  @Test
  void newStructuralErrorsAreRejectedButExistingOnesAndSemanticIssuesDoNotBlock() {
    // A clean textual merge produced a containment cycle; the model must stay editable to repair
    // it.
    var cyclic =
        orders.edit().put(ElementEdits.moved(orders.elements().get(SALES), ORDERING)).build();
    var editor = new ModelEditor(cyclic, Ids.seeded(6), 10);
    assertEquals("OWNERSHIP_CYCLE", editor.state().structuralDiagnostics().getFirst().code());
    editor.execute(new Rename(ORDER, "Still editable"));
    editor.execute(Move.to(SALES, MODEL));
    assertEquals(List.of(), editor.state().structuralDiagnostics());

    // Semantic issues are reported, not blocking.
    editor.execute(CreateElement.named(ElementKind.CLASS, ORDERING, "LineItem"));
    assertTrue(
        editor.state().diagnostics().stream().anyMatch(d -> d.code().equals("DUPLICATE_NAME")));
    editor.execute(
        new CreateElement(
            null,
            ElementKind.GENERALIZATION,
            ORDER,
            Map.of("generalId", Ids.of("class:PriorityOrder")),
            null));
    assertTrue(
        editor.state().diagnostics().stream()
            .anyMatch(d -> d.code().equals("GENERALIZATION_CYCLE")));

    // Association-end IDs are in use too, although ends are not separate records.
    var endId =
        ((Association) orders.elements().get(Ids.of("association:Order-LineItem")))
            .ends()
            .getFirst()
            .id();
    var e =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new CreateElement(endId, ElementKind.CLASS, SALES, Map.of("name", "X"), null)));
    assertEquals("DUPLICATE_ID", e.code());
  }

  @Test
  void previewsComputeResultsWithoutChangingTheState() {
    var editor = new ModelEditor(orders, Ids.seeded(7), 10);
    var before = editor.state();
    var preview =
        editor.preview(List.of(CreateElement.named(ElementKind.CLASS, ORDERING, "Order")));
    assertSame(before, editor.state());
    assertFalse(editor.canUndo());
    assertEquals(1, preview.delta().size());
    assertEquals(
        List.of("DUPLICATE_NAME"),
        preview.newDiagnostics().stream().map(Diagnostic::code).toList());
    assertThrows(CommandException.class, () -> editor.preview(List.of(Move.to(SALES, ORDERING))));
  }

  @Test
  void listenersCannotEditAndTheirFailuresDoNotUndoTheChange() {
    var editor = new ModelEditor(orders, Ids.seeded(8), 10);
    var failures = new ArrayList<Throwable>();
    var thread = Thread.currentThread();
    var previous = thread.getUncaughtExceptionHandler();
    thread.setUncaughtExceptionHandler((t, e) -> failures.add(e));
    try {
      editor.addListener(c -> editor.execute(new Rename(ORDER, "nested")));
      editor.addListener(
          c -> {
            throw new IllegalArgumentException("listener bug");
          });
      editor.execute(new Rename(ORDER, "A"));
    } finally {
      thread.setUncaughtExceptionHandler(previous);
    }
    assertEquals("A", editor.state().snapshot().elements().get(ORDER).label());
    assertEquals(2, failures.size());
    assertInstanceOf(IllegalStateException.class, failures.get(0));
  }

  /**
   * Seeded random command sequences: every accepted command keeps structural integrity and an index
   * equal to a full rebuild; every rejected one leaves the state untouched; undoing all
   * transactions restores the original records exactly and redoing all restores the final ones.
   */
  @Test
  void randomCommandSequencesAndTheirInversesRestoreEquivalentStates() {
    for (long seed = 1; seed <= 12; seed++) {
      var random = new Random(seed);
      var editor = new ModelEditor(orders, Ids.seeded(seed), 1000);
      int accepted = 0;
      for (int step = 0; step < 60; step++) {
        var command = randomCommand(editor.state(), random);
        var before = editor.state();
        try {
          editor.execute(command);
          accepted++;
        } catch (CommandException e) {
          assertSame(before, editor.state(), "seed " + seed + ": " + command);
          continue;
        }
        var state = editor.state();
        assertEquals(List.of(), state.structuralDiagnostics(), "seed " + seed + ": " + command);
        assertEquals(
            ModelIndex.of(state.snapshot()), state.index(), "seed " + seed + ": " + command);
      }
      assertTrue(accepted > 20, "seed " + seed + " accepted only " + accepted);
      var finalContent = sameContent(editor.state().snapshot());
      while (editor.canUndo()) editor.undo();
      assertEquals(sameContent(orders), sameContent(editor.state().snapshot()), "seed " + seed);
      assertFalse(editor.isDirty());
      while (editor.canRedo()) editor.redo();
      assertEquals(finalContent, sameContent(editor.state().snapshot()), "seed " + seed);
      assertEquals(ModelIndex.of(editor.state().snapshot()), editor.state().index());
    }
  }

  private static Command randomCommand(ModelState state, Random random) {
    var elements = new ArrayList<>(state.snapshot().elements().values());
    elements.sort(Comparator.comparing(Element::id));
    var diagrams = new ArrayList<>(state.snapshot().diagrams().keySet());
    Collections.sort(diagrams);
    var e = elements.get(random.nextInt(elements.size()));
    var other = elements.get(random.nextInt(elements.size()));
    var nodes = new ArrayList<>(state.snapshot().nodes().keySet());
    Collections.sort(nodes);
    var edges = new ArrayList<>(state.snapshot().edges().keySet());
    Collections.sort(edges);
    return switch (random.nextInt(11)) {
      case 0 -> new Rename(e.id(), "N" + random.nextInt(5));
      case 1 -> new Move(e.id(), other.id(), null);
      case 2 -> new Duplicate(e.id(), random.nextBoolean() ? null : other.id());
      case 3 -> Delete.of(e.id());
      case 4 -> {
        var kinds = ElementKind.values();
        var kind = kinds[1 + random.nextInt(kinds.length - 1)];
        var props = new HashMap<String, Object>();
        for (var p : ElementProperties.of(kind))
          switch (p.type()) {
            case NAME -> props.put(p.name(), "New" + random.nextInt(3));
            case REFERENCE ->
                props.put(p.name(), elements.get(random.nextInt(elements.size())).id());
            default -> {}
          }
        yield new CreateElement(null, kind, other.id(), props, null);
      }
      case 5 ->
          new ChangeEnd(
              e.id(),
              random.nextBoolean() ? ChangeEnd.End.SOURCE : ChangeEnd.End.TARGET,
              other.id());
      case 6 -> new SetProperty(e.id(), "documentation", "doc " + random.nextInt(3));
      case 7 ->
          diagrams.isEmpty()
              ? new Rename(e.id(), "x")
              : random.nextBoolean()
                  ? Delete.of(diagrams.get(random.nextInt(diagrams.size())))
                  : new Duplicate(diagrams.get(random.nextInt(diagrams.size())), null);
      case 8 ->
          diagrams.isEmpty()
              ? new Rename(e.id(), "y")
              : random.nextBoolean()
                  ? AddNode.defaultSize(
                      null,
                      diagrams.get(random.nextInt(diagrams.size())),
                      e.id(),
                      Point.of(random.nextInt(500), random.nextInt(500)))
                  : nodes.size() < 2
                      ? new Rename(e.id(), "z")
                      : new AddEdge(
                          null,
                          state.snapshot().nodes().get(nodes.getFirst()).diagramId(),
                          e.id(),
                          nodes.get(random.nextInt(nodes.size())),
                          nodes.get(random.nextInt(nodes.size())),
                          List.of(Point.of(random.nextInt(100), 5)));
      case 9 -> {
        if (nodes.isEmpty()) yield new Rename(e.id(), "w");
        var node = nodes.get(random.nextInt(nodes.size()));
        yield switch (random.nextInt(3)) {
          case 0 -> MoveViews.of(Set.of(node), random.nextInt(21) - 10, random.nextInt(21) - 10);
          case 1 ->
              new SetBounds(node, Bounds.of(random.nextInt(300), 7.5, 40 + random.nextInt(9), 30));
          default ->
              new SetStyle(
                  node, random.nextBoolean() ? Style.DEFAULT : new Style("#abcdef", null, null));
        };
      }
      case 10 ->
          edges.isEmpty()
              ? new Rename(e.id(), "v")
              : random.nextBoolean()
                  ? new SetRoute(
                      edges.get(random.nextInt(edges.size())),
                      random.nextBoolean() ? List.of() : List.of(Point.of(1, 2), Point.of(3.25, 4)))
                  : MoveViews.of(
                      new HashSet<>(edges.subList(0, 1 + random.nextInt(edges.size()))), 2, -3);
      default ->
          UmlRules.isOrdered(e.kind())
              ? Move.reorder(e.id(), random.nextBoolean() ? Placement.START : Placement.END)
              : new SetProperty(e.id(), "typeId", random.nextBoolean() ? null : other.id());
    };
  }
}
