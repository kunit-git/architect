package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Interactions, lifelines, messages, combined fragments and operands (ADR 0008 §11). */
class InteractionCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  static final UUID PLACE = of("shop:message:Checkout.placeOrder");
  static final UUID CREATE = of("shop:message:Checkout.create");
  static final UUID AUTHORIZE = of("shop:message:Checkout.authorize");
  static final UUID AUTHORIZED = of("shop:message:Checkout.authorized");
  static final UUID CONFIRM = of("shop:message:Checkout.confirm");
  static final UUID DELETE = of("shop:message:Checkout.delete");
  static final UUID STATUS = of("shop:message:Checkout.status");

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(31), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  ComponentRules.Lookup lookup() {
    return ComponentRules.lookup(snapshot(), editor.state().index());
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  UUID create(ElementKind kind, UUID owner, Map<String, Object> properties, Placement placement) {
    return editor
        .execute(new CreateElement(null, kind, owner, properties, placement))
        .created()
        .getFirst();
  }

  CreateElement creation(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return new CreateElement(null, kind, owner, properties, null);
  }

  List<UUID> fragments(UUID owner) {
    return Interactions.fragments(lookup(), owner).stream().map(Element::id).toList();
  }

  @Test
  void renamingEitherHalfOfASequenceUpdatesTheUnifiedEntryAndIsUndoable() {
    editor.execute(new SetProperty(CHECKOUT, "name", "Purchase"));
    assertEquals("Purchase", snapshot().diagrams().get(SEQUENCE_DIAGRAM).name());
    editor.undo();
    assertEquals("Checkout", snapshot().diagrams().get(SEQUENCE_DIAGRAM).name());
    editor.execute(new Rename(SEQUENCE_DIAGRAM, "Payment"));
    assertEquals("Payment", ((UmlInteraction) snapshot().elements().get(CHECKOUT)).name());
    editor.undo();
    assertEquals("Checkout", ((UmlInteraction) snapshot().elements().get(CHECKOUT)).name());
    var another = UUID.randomUUID();
    editor.execute(
        new CreateDiagram(another, CHECKOUT, DiagramKind.SEQUENCE_DIAGRAM, "Alternative"));
    editor.execute(new Rename(SEQUENCE_DIAGRAM, "Separate view"));
    assertEquals("Checkout", ((UmlInteraction) snapshot().elements().get(CHECKOUT)).name());
    assertEquals("Alternative", snapshot().diagrams().get(another).name());
  }

  @Test
  void sequenceCreationAndSingleInteractionViewsAreAtomic() {
    var before = snapshot();
    var diagramId = UUID.randomUUID();
    var result =
        editor.execute(
            new CreateDiagram(diagramId, DOMAIN, DiagramKind.SEQUENCE_DIAGRAM, "New sequence"));
    assertEquals(diagramId, result.created().getFirst());
    var owner = snapshot().diagrams().get(diagramId).ownerId();
    assertInstanceOf(UmlInteraction.class, snapshot().elements().get(owner));
    editor.undo();
    assertTrue(ModelDelta.between(before, snapshot()).isEmpty());
    editor.redo();
    assertEquals(owner, snapshot().diagrams().get(diagramId).ownerId());
    assertEquals(
        Problems.INVALID_VIEW_KIND,
        rejection(AddNode.defaultSize(null, diagramId, CHECKOUT, Point.of(10, 10))));
    assertEquals(
        Problems.INVALID_VIEW_KIND,
        rejection(AddNode.defaultSize(null, diagramId, CUSTOMER_LIFELINE, Point.of(10, 10))));
    var lifeline = create(ElementKind.LIFELINE, owner, Map.of("name", "actor"), null);
    editor.execute(AddNode.defaultSize(null, diagramId, lifeline, Point.of(60, 60)));
    assertEquals(1, editor.state().index().diagramViews(diagramId).size());
  }

  @Test
  void interactionContentHasDefaultsAndOwners() {
    var interaction = create(ElementKind.INTERACTION, DOMAIN, Map.of("name", "Refund"), null);
    // Lifelines may be anonymous; a message defaults to an unnamed synchronous call.
    var clerk = create(ElementKind.LIFELINE, interaction, Map.of(), null);
    assertEquals(
        new Lifeline(clerk, interaction, "", null, null, "", Extensions.NONE),
        snapshot().elements().get(clerk));
    var order = create(ElementKind.LIFELINE, interaction, Map.of("typeId", ORDER), null);
    var refund =
        create(
            ElementKind.MESSAGE,
            clerk,
            Map.of("enclosingId", interaction, "targetId", order, "name", "refund(amount)"),
            null);
    var message = (Message) snapshot().elements().get(refund);
    assertEquals(MessageSort.SYNCH_CALL, message.messageSort());
    assertEquals("refund(amount)", message.label());
    var fragment = create(ElementKind.COMBINED_FRAGMENT, interaction, Map.of(), null);
    assertEquals(
        InteractionOperator.ALT,
        ((CombinedFragment) snapshot().elements().get(fragment)).interactionOperator());
    var operand = create(ElementKind.INTERACTION_OPERAND, fragment, Map.of(), null);
    assertEquals("Operand", snapshot().elements().get(operand).label());
    create(
        ElementKind.MESSAGE,
        order,
        Map.of("enclosingId", operand, "targetId", order, "messageSort", MessageSort.ASYNCH_SIGNAL),
        null);

    // Lifelines belong to interactions; messages to their source lifeline (ADR 0009), among the
    // fragments of an interaction or operand; operands to fragments; lifelines are typed by
    // classifiers; ignore and consider are not supported.
    assertEquals("INVALID_OWNER_KIND", rejection(creation(ElementKind.LIFELINE, DOMAIN, Map.of())));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            creation(
                ElementKind.MESSAGE, clerk, Map.of("enclosingId", fragment, "targetId", order))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            creation(
                ElementKind.MESSAGE,
                interaction,
                Map.of("enclosingId", interaction, "targetId", order))));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(creation(ElementKind.INTERACTION_OPERAND, interaction, Map.of())));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(creation(ElementKind.LIFELINE, interaction, Map.of("typeId", DECIMAL))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            creation(
                ElementKind.MESSAGE,
                clerk,
                Map.of("enclosingId", interaction, "targetId", ORDER))));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(creation(ElementKind.MESSAGE, clerk, Map.of("enclosingId", interaction))));
    assertEquals(
        "INVALID_VALUE", rejection(new SetProperty(fragment, "interactionOperator", "ignore")));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void messagesAndCombinedFragmentsShareOneOrder() {
    assertEquals(
        List.of(PLACE, CREATE, AUTHORIZE, AUTHORIZED, PAYMENT_ALT, STATUS), fragments(CHECKOUT));
    // A message placed after the alt fragment goes between it and the final reply.
    var thanks =
        create(
            ElementKind.MESSAGE,
            SERVICE_LIFELINE,
            Map.of("enclosingId", CHECKOUT, "targetId", CUSTOMER_LIFELINE, "name", "thanks"),
            Placement.after(PAYMENT_ALT));
    assertEquals(
        List.of(PLACE, CREATE, AUTHORIZE, AUTHORIZED, PAYMENT_ALT, thanks, STATUS),
        fragments(CHECKOUT));
    // A fragment placed before a message moves ahead of it; reordering crosses kinds too.
    var loop =
        create(
            ElementKind.COMBINED_FRAGMENT,
            CHECKOUT,
            Map.of("interactionOperator", InteractionOperator.LOOP),
            Placement.before(AUTHORIZE));
    assertEquals(
        List.of(PLACE, CREATE, loop, AUTHORIZE, AUTHORIZED, PAYMENT_ALT, thanks, STATUS),
        fragments(CHECKOUT));
    editor.execute(Move.reorder(STATUS, Placement.before(PAYMENT_ALT)));
    assertEquals(
        List.of(PLACE, CREATE, loop, AUTHORIZE, AUTHORIZED, STATUS, PAYMENT_ALT, thanks),
        fragments(CHECKOUT));
    // Moving a message into an operand puts it among that operand's fragments.
    var operand = create(ElementKind.INTERACTION_OPERAND, loop, Map.of(), null);
    editor.execute(new Move(AUTHORIZE, operand, Placement.START));
    assertEquals(List.of(AUTHORIZE), fragments(operand));
    assertEquals(
        List.of(PLACE, CREATE, AUTHORIZE, AUTHORIZED, STATUS, CONFIRM, DELETE, thanks),
        Interactions.messages(lookup(), CHECKOUT).stream().map(Element::id).toList());
    // Rebalancing rewrites the shared order without changing it.
    var before = fragments(CHECKOUT);
    editor.execute(new RebalanceOrder(CHECKOUT, ElementKind.COMBINED_FRAGMENT));
    assertEquals(before, fragments(CHECKOUT));
    assertEquals(List.of(), editor.state().diagnostics());
  }

  @Test
  void messagesStayWithinTheirInteraction() {
    var other = create(ElementKind.INTERACTION, DOMAIN, Map.of("name", "Refund"), null);
    var clerk = create(ElementKind.LIFELINE, other, Map.of("name", "clerk"), null);
    assertEquals(
        "MESSAGE_OUT_OF_SCOPE",
        rejection(
            creation(
                ElementKind.MESSAGE,
                SERVICE_LIFELINE,
                Map.of("enclosingId", CHECKOUT, "targetId", clerk))));
    // Moving a connected lifeline, or a message among another interaction's fragments, is refused.
    assertEquals("SEQUENCE_INTERACTION_MISMATCH", rejection(Move.to(ORDER_LIFELINE, other)));
    assertEquals("MESSAGE_OUT_OF_SCOPE", rejection(Move.to(PLACE, other)));
    // Retargeting a message to another lifeline of its interaction keeps its row and operand.
    editor.execute(new ChangeEnd(CONFIRM, ChangeEnd.End.TARGET, GATEWAY_LIFELINE));
    var confirm = (Message) snapshot().elements().get(CONFIRM);
    assertEquals(GATEWAY_LIFELINE, confirm.targetId());
    assertEquals(PAID_OPERAND, confirm.enclosingId());
    assertTrue(
        snapshot().edges().values().stream().noneMatch(e -> e.elementId().equals(CONFIRM)),
        "the edge to the order no longer shows the message");
    assertEquals(
        "MESSAGE_OUT_OF_SCOPE", rejection(new ChangeEnd(CONFIRM, ChangeEnd.End.SOURCE, clerk)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void deletingALifelineDeletesItsMessagesAndAFragmentItsOperands() {
    var impact = editor.previewDelete(List.of(ORDER_LIFELINE));
    assertTrue(impact.elements().containsAll(Set.of(CREATE, CONFIRM, DELETE)));
    assertFalse(impact.elements().contains(PAYMENT_ALT));
    editor.execute(Delete.of(ORDER_LIFELINE));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();

    editor.execute(Delete.of(PAYMENT_ALT));
    for (var id : List.of(PAID_OPERAND, DECLINED_OPERAND, CONFIRM, DELETE))
      assertFalse(snapshot().elements().containsKey(id), id.toString());
    assertEquals(List.of(PLACE, CREATE, AUTHORIZE, AUTHORIZED, STATUS), fragments(CHECKOUT));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    assertEquals(
        List.of(PLACE, CREATE, AUTHORIZE, AUTHORIZED, PAYMENT_ALT, STATUS), fragments(CHECKOUT));

    // Deleting the use case deletes its interaction with its lifelines, messages and diagram.
    editor.execute(Delete.of(PLACE_ORDER));
    assertFalse(snapshot().elements().containsKey(CHECKOUT));
    assertFalse(snapshot().elements().containsKey(STATUS));
    assertFalse(snapshot().diagrams().containsKey(SEQUENCE_DIAGRAM));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingAnInteractionRemapsMessagesToTheCopiedLifelines() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(CHECKOUT, DOMAIN, copyId));
    var messages = Interactions.messages(lookup(), copyId);
    assertEquals(7, messages.size());
    assertEquals(
        "placeOrder(basket)", messages.getFirst().name(), "a copied message keeps its name");
    for (var m : messages) {
      assertEquals(copyId, snapshot().elements().get(m.ownerId()).ownerId());
      assertEquals(copyId, snapshot().elements().get(m.targetId()).ownerId());
    }
    // Duplicating one message places the copy right after it, under the same name.
    var copy = UUID.randomUUID();
    editor.execute(new Duplicate(AUTHORIZE, null, copy));
    assertEquals(
        List.of(PLACE, CREATE, AUTHORIZE, copy, AUTHORIZED, PAYMENT_ALT, STATUS),
        fragments(CHECKOUT));
    assertEquals("authorize(total)", snapshot().elements().get(copy).label());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void invalidLifetimesRemainEditableAndUndoable() {
    // Moving the final reply ahead of the creation is a semantic error, never a refusal.
    editor.execute(Move.reorder(CREATE, Placement.after(STATUS)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    assertEquals(
        List.of("MESSAGE_BEFORE_CREATION"),
        editor.state().diagnostics().stream().map(Diagnostic::code).distinct().toList());
    editor.undo();
    assertEquals(List.of(), editor.state().diagnostics());
    editor.redo();
    assertFalse(editor.state().diagnostics().isEmpty());
  }

  @Test
  void aMessageSavesAsOneFileAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    UUID created;
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      created =
          session
              .execute(
                  new CreateElement(
                      null,
                      ElementKind.MESSAGE,
                      GATEWAY_LIFELINE,
                      Map.of(
                          "enclosingId",
                          CHECKOUT,
                          "targetId",
                          GATEWAY_LIFELINE,
                          "name",
                          "log()",
                          "messageSort",
                          MessageSort.ASYNCH_SIGNAL),
                      Placement.after(AUTHORIZE)))
              .created()
              .getFirst();
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(1, changed.size(), changed.toString());
    }
    var reloaded = ModelReader.load(dir);
    assertEquals(List.of(), reloaded.diagnostics());
    var message = (Message) reloaded.snapshot().elements().get(created);
    assertEquals("log()", message.name());
    assertEquals(MessageSort.ASYNCH_SIGNAL, message.messageSort());
    var order = (Message) reloaded.snapshot().elements().get(AUTHORIZE);
    var next = (Message) reloaded.snapshot().elements().get(AUTHORIZED);
    assertTrue(order.order().compareTo(message.order()) < 0);
    assertTrue(message.order().compareTo(next.order()) < 0);
  }

  private static UUID of(String name) {
    return Ids.of(name);
  }
}
