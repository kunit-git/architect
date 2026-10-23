package dev.architect.model;

/**
 * The operator of a {@link CombinedFragment}, as UML's {@code InteractionOperatorKind} (ADR 0008
 * §11). {@code ignore} and {@code consider}, which also need a list of message names, are not
 * supported.
 */
public enum InteractionOperator {
  ALT("alt"),
  OPT("opt"),
  LOOP("loop"),
  BREAK("break"),
  PAR("par"),
  STRICT("strict"),
  SEQ("seq"),
  CRITICAL("critical"),
  NEG("neg"),
  ASSERT("assert");

  private final String jsonName;

  InteractionOperator(String jsonName) {
    this.jsonName = jsonName;
  }

  /** The keyword, which is also how the operator is written on the diagram. */
  public String jsonName() {
    return jsonName;
  }

  public static InteractionOperator fromJson(String name) {
    for (var value : values()) if (value.jsonName.equals(name)) return value;
    throw new IllegalArgumentException("Unknown interaction operator: " + name);
  }

  /** Operators whose fragment has exactly one operand in UML: opt, loop, break, neg, assert. */
  public boolean singleOperand() {
    return this == OPT || this == LOOP || this == BREAK || this == NEG || this == ASSERT;
  }

  /**
   * Operators whose operands are alternatives that may also all be skipped (alt, opt, loop, break,
   * neg), conservatively ignoring guards and loop bounds. PAR runs all operands without imposing
   * their display order; the remaining operators preserve operand order for these checks.
   */
  public boolean optional() {
    return this == ALT || this == OPT || this == LOOP || this == BREAK || this == NEG;
  }

  /** "alt", "opt", …: the label of a combined fragment with this operator. */
  public String label() {
    return jsonName;
  }
}
