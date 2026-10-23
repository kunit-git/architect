package dev.architect.model;

import java.util.*;

/**
 * Derived interaction information shared by validation, diagrams, the desktop and agents (ADR 0008
 * §11).
 */
public final class Interactions {
  private Interactions() {}

  /**
   * The interaction a lifeline, message, combined fragment or operand belongs to: its owner chain
   * through operands and combined fragments. Empty when the chain does not end at an interaction (a
   * missing owner, a wrong kind or a cycle).
   */
  public static Optional<UUID> interactionOf(ComponentRules.Lookup model, UUID elementId) {
    var seen = new HashSet<UUID>();
    var current = model.element(elementId).orElse(null);
    while (current != null
        && !(current instanceof UmlInteraction)
        && isInteractionContent(current.kind())
        && seen.add(current.id())) current = model.element(current.ownerId()).orElse(null);
    return current instanceof UmlInteraction i ? Optional.of(i.id()) : Optional.empty();
  }

  /** Lifelines, messages, combined fragments and operands: content of an interaction. */
  public static boolean isInteractionContent(ElementKind kind) {
    return kind == ElementKind.LIFELINE
        || kind == ElementKind.INTERACTION_OPERAND
        || UmlRules.FRAGMENTS.contains(kind);
  }

  /** The messages and combined fragments of an interaction or operand, in order (key, then ID). */
  public static List<Element> fragments(ComponentRules.Lookup model, UUID ownerId) {
    return model.children(ownerId).stream()
        .filter(e -> UmlRules.FRAGMENTS.contains(e.kind()))
        .sorted(ModelSnapshot.TREE_ORDER)
        .toList();
  }

  /** The operands of a combined fragment, in order. */
  public static List<InteractionOperand> operands(ComponentRules.Lookup model, UUID fragmentId) {
    return model.children(fragmentId).stream()
        .filter(InteractionOperand.class::isInstance)
        .map(InteractionOperand.class::cast)
        .sorted(ModelSnapshot.TREE_ORDER)
        .toList();
  }

  /** The lifelines of an interaction, in tree order. */
  public static List<Lifeline> lifelines(ComponentRules.Lookup model, UUID interactionId) {
    return model.children(interactionId).stream()
        .filter(Lifeline.class::isInstance)
        .map(Lifeline.class::cast)
        .sorted(ModelSnapshot.TREE_ORDER)
        .toList();
  }

  /**
   * The messages of an interaction or operand in diagram order: depth first through combined
   * fragments and their operands, each in order.
   */
  public static List<Message> messages(ComponentRules.Lookup model, UUID ownerId) {
    var out = new ArrayList<Message>();
    collect(model, ownerId, out, new HashSet<>());
    return out;
  }

  private static void collect(
      ComponentRules.Lookup model, UUID ownerId, List<Message> out, Set<UUID> seen) {
    if (!seen.add(ownerId)) return;
    for (var fragment : fragments(model, ownerId)) {
      if (fragment instanceof Message m) out.add(m);
      else
        for (var operand : operands(model, fragment.id())) collect(model, operand.id(), out, seen);
    }
  }
}
