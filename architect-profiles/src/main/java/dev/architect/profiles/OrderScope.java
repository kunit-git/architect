package dev.architect.profiles;

/**
 * Where an ordered item's order key is compared (ADR 0011 §5): among the items of the same owner,
 * of the same owner and containment role, or of the same value of a membership reference (a UML
 * message's enclosing interaction or operand).
 */
public sealed interface OrderScope {
  record ByOwner() implements OrderScope {}

  record ByOwnerRole() implements OrderScope {}

  record ByReference(String key) implements OrderScope {}
}
