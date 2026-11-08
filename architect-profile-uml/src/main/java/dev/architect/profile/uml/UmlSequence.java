package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.diagrams.profile.SceneLayout;
import dev.architect.diagrams.profile.SequenceSemantics;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import java.util.*;

/**
 * UML interactions for the shared sequence layout (capability {@code
 * org.architect.uml.sequence/1}): a message is owned by its sending lifeline (or by its interaction
 * or operand when found) and refers to its receiver; fragments, operands, gates, execution
 * specifications and general orderings follow UML 2.5.1 §17.
 */
final class UmlSequence implements SequenceSemantics {
  private final Uml uml;

  UmlSequence(SceneLayout.Input input) {
    this.uml = Uml.of(input.snapshot().environment(), input.snapshot());
  }

  @Override
  public Optional<Item> item(UUID id) {
    return uml.item(id);
  }

  @Override
  public Kind kind(Item item, NodeView view) {
    if (uml.is(item, "Lifeline")) return Kind.LIFELINE;
    if (uml.is(item, "CombinedFragment")) return Kind.COMBINED_FRAGMENT;
    if (uml.is(item, "InteractionOperand")) return Kind.OPERAND;
    if (uml.is(item, "Gate")) return Kind.GATE;
    if (uml.is(item, "InteractionUse")) return Kind.INTERACTION_USE;
    if (uml.is(item, "StateInvariant")) return Kind.STATE_INVARIANT;
    if (uml.is(item, "Continuation")) return Kind.CONTINUATION;
    if (uml.is(item, "ExecutionSpecification")) return Kind.EXECUTION;
    if (uml.is(item, "Interaction")) return Kind.INTERACTION;
    return Kind.OTHER;
  }

  @Override
  public boolean isMessage(Item item) {
    return uml.is(item, "Message");
  }

  @Override
  public UUID sender(Item message) {
    return message.ownerId();
  }

  @Override
  public UUID receiver(Item message) {
    return ref(message, "receiver");
  }

  @Override
  public boolean found(Item message) {
    var owner = uml.owner(message);
    return uml.is(owner, "Interaction") || uml.is(owner, "InteractionOperand");
  }

  @Override
  public Sort sort(Item message) {
    return switch (literal(message, "messageSort")) {
      case "synchCall" -> Sort.SYNCH_CALL;
      case "reply" -> Sort.REPLY;
      case "createMessage" -> Sort.CREATE;
      case "deleteMessage" -> Sort.DELETE;
      default -> Sort.PLAIN;
    };
  }

  @Override
  public UUID senderView(EdgeView edge) {
    return viewOf(edge, "sender");
  }

  @Override
  public UUID receiverView(EdgeView edge) {
    return viewOf(edge, "receiver");
  }

  private static UUID viewOf(EdgeView e, String role) {
    for (var end : e.ends()) if (role.equals(end.role())) return end.viewId();
    return null;
  }

  @Override
  public UUID interactionOfLifeline(Item lifeline) {
    return lifeline.ownerId();
  }

  @Override
  public Optional<UUID> interactionOf(UUID element) {
    return uml.interactionOf(element);
  }

  @Override
  public List<Item> fragments(UUID owner) {
    return uml.fragments(owner);
  }

  @Override
  public List<Item> messages(UUID owner) {
    return uml.messages(owner);
  }

  @Override
  public List<Item> operands(UUID fragment) {
    return uml.operands(fragment);
  }

  @Override
  public String guard(Item operand) {
    return UmlText.firstLine(UmlValues.constraintText(uml, uml.part(operand, "guard")));
  }

  @Override
  public boolean optional(Item fragment) {
    return UmlChecks.optional(literal(fragment, "interactionOperator"));
  }

  @Override
  public boolean branching(Item fragment) {
    return optional(fragment) || literal(fragment, "interactionOperator").equals("par");
  }

  @Override
  public List<UUID> covered(Item fragment) {
    return uml.references(fragment, "covered");
  }

  @Override
  public UUID lifelineOf(Item execution) {
    return ref(execution, "covered");
  }

  @Override
  public UUID start(Item execution) {
    return ref(execution, "start");
  }

  @Override
  public UUID finish(Item execution) {
    return ref(execution, "finish");
  }

  @Override
  public List<Order> orderings() {
    var out = new ArrayList<Order>();
    for (var o : uml.model.items()) {
      if (!uml.is(o, "GeneralOrdering")) continue;
      var before = uml.item(ref(o, "before")).orElse(null);
      var after = uml.item(ref(o, "after")).orElse(null);
      if (before == null || after == null) continue;
      out.add(
          new Order(
              before,
              "receive".equals(literal(o, "beforeEnd")),
              after,
              "receive".equals(literal(o, "afterEnd"))));
    }
    return out;
  }

  @Override
  public boolean movable(Item item) {
    return item == null || uml.is(item, "Lifeline");
  }
}
