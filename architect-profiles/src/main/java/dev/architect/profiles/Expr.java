package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import java.util.List;

/**
 * An expression of the bounded rule language (docs/profile-definition.md, "Rules"). Every
 * expression evaluates to a sequence of values and items, in a deterministic order; a predicate is
 * true only when it evaluates to the single value {@code true}. There are no loops beyond
 * quantifiers and closures over finite model content, no side effects and no calls, and evaluation
 * is bounded by a step budget.
 */
public sealed interface Expr {
  /** A constant text, number or Boolean. */
  record Const(Value value) implements Expr {}

  /** A bound variable: {@code self}, or a quantifier's or closure's {@code as}. */
  record Var(String name) implements Expr {}

  /** The values of property or field {@code key} of the items and structures of {@code of}. */
  record Prop(String key, Expr of) implements Expr {}

  /** The items that the references in property or field {@code key} of {@code of} point to. */
  record Follow(String key, Expr of) implements Expr {}

  record Owner(Expr of) implements Expr {}

  /** The owners of {@code of}, nearest first, up to the root. */
  record Ancestors(Expr of) implements Expr {}

  /**
   * The items owned by {@code of}, in storage order; with a {@code role}, only those owned in that
   * containment role (stored, or the only role their owner offers them).
   */
  record Children(Expr of, String role) implements Expr {}

  /**
   * Incoming references: the items whose property {@code key} (at any depth) refers to a member of
   * {@code of}, by ID.
   */
  record Referrers(String key, Expr of) implements Expr {}

  /** All items of a stereotype (or a specialization), by ID. */
  record Items(StereotypeId stereotype) implements Expr {}

  /** True when {@code of} is one item (or reference) whose stereotype is or specializes it. */
  record IsA(StereotypeId stereotype, Expr of) implements Expr {}

  record Count(Expr of) implements Expr {}

  /** The length of a single text, in code points. */
  record Length(Expr of) implements Expr {}

  /** True when no two members of {@code of} are equal. */
  record Unique(Expr of) implements Expr {}

  /** True when {@code of} is not empty. */
  record Present(Expr of) implements Expr {}

  /** True when {@code element} is one value equal to a member of {@code collection}. */
  record Contains(Expr collection, Expr element) implements Expr {}

  enum Op {
    EQ,
    NE,
    LT,
    LE,
    GT,
    GE
  }

  /** A comparison of two single values; false when either side is not exactly one value. */
  record Compare(Op op, Expr left, Expr right) implements Expr {}

  record And(List<Expr> operands) implements Expr {
    public And {
      operands = List.copyOf(operands);
    }
  }

  record Or(List<Expr> operands) implements Expr {
    public Or {
      operands = List.copyOf(operands);
    }
  }

  record Not(Expr operand) implements Expr {}

  record Implies(Expr condition, Expr consequence) implements Expr {}

  enum Quantifier {
    SELECT,
    ALL,
    ANY
  }

  /** {@code select} filters, {@code all} and {@code any} test the members of {@code in}. */
  record Quantified(Quantifier quantifier, Expr in, String as, Expr test) implements Expr {}

  /**
   * The members reachable from {@code from} by repeating {@code step} (with {@code as} bound to the
   * current member), without the starting members unless a cycle reaches them again.
   */
  record Closure(Expr from, String as, Expr step) implements Expr {}

  // Schema 2 (ADR 0019 §5): text, sequence, choice and exact arithmetic operators.

  /**
   * One text joining the operands: each yields nothing (contributing nothing) or one text, literal,
   * number (in its stored lexical form) or Boolean; anything else makes the result empty.
   */
  record Concat(List<Expr> operands) implements Expr {
    public Concat {
      operands = List.copyOf(operands);
    }
  }

  /**
   * One text joining the members of {@code of}, scalars as for {@link Concat}, with {@code with}.
   */
  record Join(Expr of, String with) implements Expr {}

  /** The members of {@code of} in reverse order. */
  record Reverse(Expr of) implements Expr {}

  /** The first member of {@code of}, or nothing. */
  record First(Expr of) implements Expr {}

  /**
   * {@code then} when {@code condition} holds, otherwise {@code otherwise}; only one is evaluated.
   */
  record If(Expr condition, Expr then, Expr otherwise) implements Expr {}

  enum ArithmeticOp {
    ADD,
    SUB,
    MUL
  }

  /**
   * Exact arithmetic on two single numbers: an integer when both are integers, otherwise an exact
   * decimal; nothing when either side is not exactly one number. There is no division.
   */
  record Arithmetic(ArithmeticOp op, Expr left, Expr right) implements Expr {}
}
