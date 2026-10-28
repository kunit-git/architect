package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.model.Bounds;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.testkit.Ids;
import dev.architect.testkit.TestProfiles;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The current UML relationship workflows (ADR 0009, ADR 0008 §14, PLAN_PROFILE.md §3.1) expressed
 * in a file-defined profile and run through the generic engine: owner-derived connection roles,
 * source retargeting with its view updates as one transaction, association end 0 following the
 * owner, and messages owned by their sender but ordered, copied and deleted by their enclosing
 * fragment.
 */
class RelationshipWorkflowsTest {
  static final ProfileEnvironment ENV = TestProfiles.sequences();
  static final UUID MODEL = Ids.of("sequences-model");

  static StereotypeId s(String name) {
    return new StereotypeId(TestProfiles.SEQUENCES, name);
  }

  final Editor editor =
      new Editor(Snapshot.create(MODEL, "Model", ENV), Ids.seeded(11), 100, Map.of());

  UUID create(String stereotype, UUID owner, Map<String, Value> values) {
    return editor.execute(new CreateItem(s(stereotype), owner, values)).created().getFirst();
  }

  UUID named(String stereotype, UUID owner, String name) {
    return create(stereotype, owner, Map.of("name", new Text(name)));
  }

  Item item(UUID id) {
    return editor.state().snapshot().item(id).orElseThrow();
  }

  Snapshot snapshot() {
    return editor.state().snapshot();
  }

  @Test
  void sourceRetargetingMovesTheConnectionAndItsViewsInOneTransaction() {
    var a = named("Class", MODEL, "A");
    var b = named("Class", MODEL, "B");
    var c = named("Class", MODEL, "C");
    var d = named("Class", MODEL, "D");
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SEQUENCES, "ClassDiagram"), MODEL, "Classes"))
            .created()
            .getFirst();
    for (var x : List.of(a, b, c))
      editor.execute(new AddNode(diagram, x, Bounds.of(0, 0, 100, 50)));
    var g =
        editor
            .execute(CreateConnection.between(ENV, s("Generalization"), a, b))
            .created()
            .getFirst();
    assertEquals(a, item(g).ownerId(), "the specific class owns the generalization");
    assertEquals(Set.of("general"), item(g).values().keySet(), "the source is not stored twice");
    var edge = editor.execute(new AddEdge(diagram, g)).created().getFirst();

    var moved = editor.execute(new Retarget(g, "specific", c));
    assertEquals(c, item(g).ownerId());
    assertEquals(Map.of("general", new Ref(b)), item(g).values(), "no stored field changed");
    var view = snapshot().edges().get(edge);
    assertEquals(
        c, snapshot().nodes().get(view.ends().getFirst().viewId()).itemId(), "the line follows");
    assertEquals(Set.of(g), moved.delta().items().keySet());
    assertEquals(Set.of(edge), moved.delta().edges().keySet());

    editor.execute(new Retarget(g, "specific", d));
    assertNull(
        snapshot().edges().get(edge), "a source without a view on the diagram drops the line");
    editor.undo();
    assertEquals(c, item(g).ownerId());
    assertNotNull(snapshot().edges().get(edge), "undo restores the move and the line together");

    var cycle = assertThrows(CommandException.class, () -> editor.execute(new MoveItem(MODEL, a)));
    assertEquals("ROOT_IMMUTABLE", cycle.code());
    var wrong =
        assertThrows(
            CommandException.class, () -> editor.execute(new Retarget(g, "general", MODEL)));
    assertEquals("ROLE_TARGET", wrong.code());
  }

  @Test
  void associationEndZeroFollowsTheOwner() {
    var a = named("Class", MODEL, "A");
    var b = named("Class", MODEL, "B");
    var c = named("Class", MODEL, "C");
    var assoc =
        editor
            .execute(
                new CreateConnection(
                    null, s("Association"), Map.of("end", List.of(a, b)), null, Map.of()))
            .created()
            .getFirst();
    var ends = ((Many) item(assoc).get("ends").orElseThrow()).values();
    var end0 = (Struct) ends.get(0);
    var end1 = (Struct) ends.get(1);
    assertEquals(a, item(assoc).ownerId());
    assertFalse(end0.fields().containsKey("type"), "end 0's type is the owner, never stored");
    assertEquals(new Ref(b), end1.fields().get("type"));
    assertNotNull(end0.memberId());
    assertNotNull(end1.memberId());

    editor.execute(new Retarget(assoc, "end", end0.memberId(), c));
    assertEquals(c, item(assoc).ownerId(), "retargeting end 0 is a move");
    assertEquals(
        List.of(c, b),
        Connections.ends(ENV, item(assoc)).stream().map(Connections.End::target).toList());
    var stored =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(assoc, "ends[0].type", new Ref(a))));
    assertEquals("OWNER_DERIVED_STORED", stored.code());

    editor.execute(DeleteItems.of(b));
    assertTrue(
        snapshot().item(assoc).isEmpty(), "an association losing an end below two is deleted");
  }

  /** An interaction with two lifelines, a fragment with one operand, and two messages. */
  record Scene(UUID interaction, UUID l1, UUID l2, UUID fragment, UUID operand, UUID m1, UUID m2) {}

  Scene scene() {
    var interaction = named("Interaction", MODEL, "Checkout");
    var l1 = named("Lifeline", interaction, "Shop");
    var l2 = named("Lifeline", interaction, "Bank");
    var fragment = create("CombinedFragment", interaction, Map.of());
    var operand = create("Operand", fragment, Map.of("guard", new Text("ok")));
    var m1 = message(l1, l2, interaction, "pay");
    var m2 = message(l1, l2, operand, "confirm");
    return new Scene(interaction, l1, l2, fragment, operand, m1, m2);
  }

  UUID message(UUID sender, UUID receiver, UUID enclosing, String name) {
    return editor
        .execute(
            new CreateConnection(
                null,
                s("Message"),
                Map.of("sender", List.of(sender), "receiver", List.of(receiver)),
                null,
                Map.of("name", new Text(name), "enclosing", new Ref(enclosing))))
        .created()
        .getFirst();
  }

  List<UUID> group(UUID holder) {
    return editor.state().index().ordered(new Ordering.Scope(holder, null)).stream()
        .map(Item::id)
        .toList();
  }

  @Test
  void messagesAreOrderedByTheirEnclosingFragmentNotTheirOwner() {
    var x = scene();
    assertEquals(x.l1(), item(x.m1()).ownerId(), "the sender owns the message");
    assertEquals(
        List.of(x.fragment(), x.m1()),
        group(x.interaction()),
        "fragments and messages share one order");
    assertEquals(List.of(x.m2()), group(x.operand()));

    editor.execute(new Reorder(x.m1(), null));
    assertEquals(List.of(x.m1(), x.fragment()), group(x.interaction()));

    // Moving the source keeps enclosure and position; changing the enclosure moves it in order.
    editor.execute(new Retarget(x.m1(), "sender", x.l2()));
    assertEquals(x.l2(), item(x.m1()).ownerId());
    assertEquals(List.of(x.m1(), x.fragment()), group(x.interaction()));
    editor.execute(SetValue.of(x.m2(), "enclosing", new Ref(x.interaction())));
    assertEquals(List.of(x.m1(), x.fragment(), x.m2()), group(x.interaction()));
    assertEquals(List.of(), group(x.operand()));
    assertEquals(x.l1(), item(x.m2()).ownerId(), "changing the enclosure is not a move");

    var elsewhere =
        assertThrows(
            CommandException.class, () -> editor.execute(new Reorder(x.m1(), x.operand())));
    assertEquals("INVALID_PLACEMENT", elsewhere.code());
    editor.execute(new Rebalance(x.m1()));
    assertEquals(List.of(x.m1(), x.fragment(), x.m2()), group(x.interaction()));
    assertEquals(List.of(), editor.state().structuralFindings());
  }

  @Test
  void deletingAFragmentDeletesTheMessagesItEnclosesWhereverTheyAreOwned() {
    var x = scene();
    var impact = editor.previewDelete(List.of(x.fragment()));
    assertEquals(new TreeSet<>(Set.of(x.fragment(), x.operand(), x.m2())), impact.deleted());
    editor.execute(DeleteItems.of(x.fragment()));
    assertTrue(snapshot().item(x.m2()).isEmpty());
    assertTrue(snapshot().item(x.l1()).isPresent(), "the owning lifeline stays");
    assertTrue(snapshot().item(x.m1()).isPresent());
    editor.execute(DeleteItems.of(x.l2()));
    assertTrue(snapshot().item(x.m1()).isEmpty(), "deleting the receiver deletes its messages");
  }

  @Test
  void copyingAFragmentCopiesItsMessagesAndCopyingASenderCopiesOutgoingMessages() {
    var x = scene();
    var copy = editor.execute(new DuplicateItems(Set.of(x.fragment()), null)).created().getFirst();
    var s = snapshot();
    var operandCopy = s.children(copy).getFirst().id();
    var messages =
        s.children(x.l1()).stream().filter(i -> i.stereotype().equals(s("Message"))).toList();
    assertEquals(3, messages.size(), "the enclosed message is copied, owned by the same sender");
    var copiedMessage =
        messages.stream()
            .filter(m -> m.get("enclosing").orElseThrow().equals(new Ref(operandCopy)))
            .findFirst()
            .orElseThrow();
    assertEquals(
        new Ref(x.l2()), copiedMessage.get("receiver").orElseThrow(), "external receiver kept");
    assertEquals(
        List.of(x.fragment(), copy, x.m1()),
        group(x.interaction()),
        "the copy follows its original");

    var lifeline = editor.execute(new DuplicateItems(Set.of(x.l1()), null)).created().getFirst();
    var outgoing = snapshot().children(lifeline);
    assertEquals(3, outgoing.size(), "outgoing messages are copied with their sender");
    var g = group(x.interaction());
    assertEquals(x.m1(), g.get(g.indexOf(x.m1())), "originals keep their order");
    assertEquals(List.of(), editor.state().structuralFindings(), "copies get unique order keys");
  }

  @Test
  void profileVersionChangesAreTransactionsValidatedUnderTheNewDefinitions() {
    var x = scene();
    var optional =
        TestProfiles.sequences(
            "1.1.0",
            files -> {
              files.put(
                  "stereotypes/class.json",
                  files
                      .get("stereotypes/class.json")
                      .replace("\"label\": \"Abstract\",", "\"label\": \"Abstract class\","));
              return files;
            });
    var before = editor.state().environment();
    var upgraded = editor.execute(new ChangeProfile(optional));
    assertNotEquals(before, editor.state().environment());
    assertEquals(editor.state().environment(), upgraded.transaction().environment());
    assertNotNull(upgraded.delta().binding());
    editor.undo();
    assertEquals(before, editor.state().environment(), "undo restores the binding");

    var stricter =
        TestProfiles.sequences(
            "1.2.0",
            files -> {
              files.put(
                  "stereotypes/lifeline.json",
                  files
                      .get("stereotypes/lifeline.json")
                      .replace(
                          "\"label\": \"Represents\",",
                          "\"label\": \"Represents\",\n      \"multiplicity\": \"1\","));
              return files;
            });
    var rejected =
        assertThrows(CommandException.class, () -> editor.execute(new ChangeProfile(stricter)));
    assertEquals("MISSING_VALUE", rejected.code());
    assertEquals(before, editor.state().environment());
    var cls = named("Class", MODEL, "Shop");
    var adapted =
        editor.execute(
            "Upgrade",
            List.of(
                new ChangeProfile(stricter),
                SetValue.of(x.l1(), "represents", new Ref(cls)),
                SetValue.of(x.l2(), "represents", new Ref(cls))));
    assertTrue(adapted.changed(), "edits adapting the items make the change acceptable");

    var other =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new ChangeProfile(TestProfiles.services())));
    assertEquals("PROFILE_CHANGE_UNSUPPORTED", other.code());
  }
}
