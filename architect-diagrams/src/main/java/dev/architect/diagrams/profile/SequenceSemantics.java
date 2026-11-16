package dev.architect.diagrams.profile;

import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import java.util.*;

/**
 * What {@link SequenceLayout} needs to know about a language's interactions: which items are
 * lifelines, messages and fragments, and how they are ordered. A language with combined fragments,
 * gates and execution occurrences (UML) supplies its own; {@link ShapeSequence} serves any profile
 * whose lifelines are drawn with the {@code lifeline} shape and whose messages are plain edges
 * between them (SysML).
 */
public interface SequenceSemantics {
  /** The part a node view's item plays in an interaction. */
  enum Kind {
    LIFELINE,
    COMBINED_FRAGMENT,
    OPERAND,
    GATE,
    INTERACTION_USE,
    STATE_INVARIANT,
    CONTINUATION,
    EXECUTION,
    INTERACTION,
    OTHER
  }

  /** How a message affects its lifelines: activation bars, creation and destruction. */
  enum Sort {
    PLAIN,
    SYNCH_CALL,
    REPLY,
    CREATE,
    DELETE
  }

  /** An ordering between two message ends: a message and whether it is its receive end. */
  record Order(Item before, boolean beforeReceive, Item after, boolean afterReceive) {}

  Optional<Item> item(UUID id);

  Kind kind(Item item, NodeView view);

  boolean isMessage(Item item);

  /** The sending lifeline of a message, or its interaction or gate for a found message. */
  UUID sender(Item message);

  /** The receiving lifeline, or null for a lost message. */
  UUID receiver(Item message);

  /** Whether a message comes from outside the interaction (no sending lifeline). */
  default boolean found(Item message) {
    return false;
  }

  default Sort sort(Item message) {
    return Sort.PLAIN;
  }

  /** The view at the sending end of a message's edge view. */
  UUID senderView(EdgeView edge);

  /** The view at the receiving end of a message's edge view. */
  UUID receiverView(EdgeView edge);

  /** The interaction a lifeline belongs to; lifelines are laid out per interaction. */
  UUID interactionOfLifeline(Item lifeline);

  /** The interaction any element belongs to. */
  Optional<UUID> interactionOf(UUID element);

  /** The fragments of an interaction or operand in order, messages included. */
  List<Item> fragments(UUID owner);

  /** The messages of an interaction or operand, depth first, in order. */
  List<Item> messages(UUID owner);

  default List<Item> operands(UUID fragment) {
    return List.of();
  }

  /** The first line of an operand's guard, or empty. */
  default String guard(Item operand) {
    return "";
  }

  /** Whether some operand of a combined fragment may be skipped (alt, opt, loop, break, neg). */
  default boolean optional(Item fragment) {
    return false;
  }

  /** Whether the operands of a combined fragment are alternative or parallel paths. */
  default boolean branching(Item fragment) {
    return optional(fragment);
  }

  /** The lifelines a fragment covers. */
  default List<UUID> covered(Item fragment) {
    return List.of();
  }

  /** The lifeline an execution occurrence is drawn on, or null. */
  default UUID lifelineOf(Item execution) {
    var covered = covered(execution);
    return covered.isEmpty() ? null : covered.getFirst();
  }

  /** The messages an execution occurrence starts and finishes with, or null. */
  default UUID start(Item execution) {
    return null;
  }

  default UUID finish(Item execution) {
    return null;
  }

  /**
   * Whether an execution is a point on its lifeline (a SysML event occurrence), drawn as a small
   * mark centred on its message's row rather than as a bar between two rows.
   */
  default boolean point(Item execution) {
    return false;
  }

  /** Orderings drawn between message ends. */
  default List<Order> orderings() {
    return List.of();
  }

  /** Whether people may move a view of this item; lifelines move sideways only. */
  default boolean movable(Item item) {
    return item == null || kind(item, null) == Kind.LIFELINE;
  }
}
