package dev.architect.profile.kerml.syntax;

import java.util.List;
import java.util.Objects;

/**
 * The syntax tree of KerML 1.0 and SysML 2.0 textual notation (§8.2 of both specifications), as the
 * {@link Parser} reads it and the {@link Printer} writes it. It is a concrete tree, close to the
 * text, not the abstract syntax: one {@link Element} shape covers every declaration, relationship
 * statement, action and comment, identified by its kind phrase ({@code part def}, {@code exhibit
 * state}, {@code then action}, {@code import}) and carrying its clauses in source order. Mapping it
 * to metaclasses is the item mapping's job.
 *
 * <p>Spans locate nodes in the parsed text for diagnostics and editors; they take no part in
 * equality ({@link #equals} of every node ignores them), so a tree reparsed from its printed text
 * equals the original.
 */
public sealed interface Ast {
  /** A source range, by UTF-16 offsets: {@code start} inclusive, {@code end} exclusive. */
  record Span(int start, int end) {
    public static final Span NONE = new Span(0, 0);

    public Span to(Span other) {
      return new Span(start, other.end);
    }
  }

  Span span();

  /**
   * A namespace body or a whole file: its members and, for function, constraint and expression
   * bodies, the result expression that ends it (null when there is none).
   */
  record Body(Span span, List<Element> members, Expr result) implements Ast, Arg {
    public Body {
      members = List.copyOf(members);
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Body b && members.equals(b.members) && Objects.equals(result, b.result);
    }

    @Override
    public int hashCode() {
      return Objects.hash(members, result);
    }
  }

  /** A name and short name; either may be null, not both. */
  record Identification(String shortName, String name) {
    public Identification {
      if (shortName == null && name == null)
        throw new IllegalArgumentException("An identification needs a name or a short name");
    }
  }

  /**
   * A prefix keyword ({@code abstract}, {@code private}, {@code in}) or a {@code #Metadata}. An
   * {@code end} may carry the cross feature of its end, a declaration without a kind before the
   * end's own kind: {@code end self2 [1] feature sameThing} has the cross feature {@code self2
   * [1]}.
   */
  record Modifier(String keyword, Expr metadata, Element cross) {
    public static Modifier of(String keyword) {
      return new Modifier(Objects.requireNonNull(keyword), null, null);
    }

    public static Modifier meta(Expr name) {
      return new Modifier(null, Objects.requireNonNull(name), null);
    }

    /** {@code end} with a cross feature. */
    public static Modifier end(Element cross) {
      return new Modifier("end", null, Objects.requireNonNull(cross));
    }
  }

  /**
   * One member, statement or nested declaration.
   *
   * @param modifiers prefix keywords and prefix metadata, in source order
   * @param kind the kind phrase, words separated by one space; {@code ""} for a declaration without
   *     a keyword ({@code :>> mass = 10;}), {@code "comment"} for a bare {@code /* *}{@code /}
   *     comment
   * @param id the declared identification, or null
   * @param clauses the clauses in source order; a clause with keyword {@code ""} is the head of a
   *     statement whose target is a reference ({@code perform providePower}, {@code connect a to
   *     b}, {@code accept Signal})
   * @param body the body in braces, or null for {@code ;}
   * @param text the processed lines of a comment, documentation or textual representation body;
   *     null for other elements
   */
  record Element(
      Span span,
      List<Modifier> modifiers,
      String kind,
      Identification id,
      List<Clause> clauses,
      Body body,
      List<String> text)
      implements Ast, Arg {
    public Element {
      modifiers = List.copyOf(modifiers);
      Objects.requireNonNull(kind);
      clauses = List.copyOf(clauses);
      text = text == null ? null : List.copyOf(text);
    }

    /** The first clause with {@code keyword}, or null. */
    public Clause clause(String keyword) {
      for (var c : clauses) if (c.keyword().equals(keyword)) return c;
      return null;
    }

    public boolean has(String modifier) {
      return modifiers.stream().anyMatch(m -> modifier.equals(m.keyword()));
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Element e
          && modifiers.equals(e.modifiers)
          && kind.equals(e.kind)
          && Objects.equals(id, e.id)
          && clauses.equals(e.clauses)
          && Objects.equals(body, e.body)
          && Objects.equals(text, e.text);
    }

    @Override
    public int hashCode() {
      return Objects.hash(modifiers, kind, id, clauses, body, text);
    }
  }

  /**
   * A clause: a keyword or operator ({@code :}, {@code :>}, {@code specializes}, {@code from},
   * {@code =}, {@code [}) with its arguments. {@code grouped} is true for a parenthesized list of
   * connector ends ({@code connect (a, b, c)}).
   */
  record Clause(Span span, String keyword, List<Arg> args, boolean grouped) implements Ast {
    public Clause {
      Objects.requireNonNull(keyword);
      args = List.copyOf(args);
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Clause c
          && keyword.equals(c.keyword)
          && args.equals(c.args)
          && grouped == c.grouped;
    }

    @Override
    public int hashCode() {
      return Objects.hash(keyword, args, grouped);
    }
  }

  /** An argument of a clause. */
  sealed interface Arg permits Expr, End, Element, Body {}

  /**
   * A connector end with a multiplicity or a name: {@code [1] name ::> target}. Ends without either
   * are plain expressions.
   */
  record End(Span span, Expr multiplicity, String name, Expr target) implements Ast, Arg {
    @Override
    public boolean equals(Object o) {
      return o instanceof End e
          && Objects.equals(multiplicity, e.multiplicity)
          && Objects.equals(name, e.name)
          && target.equals(e.target);
    }

    @Override
    public int hashCode() {
      return Objects.hash(multiplicity, name, target);
    }
  }

  /** An expression, a qualified name or a feature chain. */
  sealed interface Expr extends Ast, Arg permits Name, Lit, Op, Call, Block, Import {}

  /** A qualified name, by its unescaped segments: {@code ISQ::mass}. */
  record Name(Span span, List<String> segments) implements Expr {
    public Name {
      segments = List.copyOf(segments);
      if (segments.isEmpty()) throw new IllegalArgumentException("An empty name");
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Name n && segments.equals(n.segments);
    }

    @Override
    public int hashCode() {
      return segments.hashCode();
    }

    @Override
    public String toString() {
      return String.join("::", segments);
    }
  }

  /** The kinds of literals. */
  enum LitKind {
    INTEGER,
    REAL,
    STRING,
    TRUE,
    FALSE,
    NULL,
    INFINITY
  }

  /** A literal: numbers keep their source text, strings their unescaped value. */
  record Lit(Span span, LitKind kind, String text) implements Expr {
    @Override
    public boolean equals(Object o) {
      return o instanceof Lit l && kind == l.kind && Objects.equals(text, l.text);
    }

    @Override
    public int hashCode() {
      return Objects.hash(kind, text);
    }
  }

  /**
   * An operator application. Binary and unary operators use their symbol or keyword ({@code +},
   * {@code not}, {@code istype}); a classification without a left operand ({@code @Safety}) has one
   * operand. Others: {@code "."} (feature chain: source, then a name), {@code ".?"} (select:
   * source, block), {@code "#"} (index: source, then indexes), {@code "["} (bracket: source, then
   * contents), {@code "if"} (condition, then, else), {@code "("} (a sequence of zero or more than
   * one), {@code "metadata"} (metadata access of a name), {@code "new"} (type, then arguments),
   * {@code "->"} ({@link Call} target as operand 0; see {@link Call}).
   */
  record Op(Span span, String op, List<Expr> operands) implements Expr {
    public Op {
      Objects.requireNonNull(op);
      operands = List.copyOf(operands);
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Op x && op.equals(x.op) && operands.equals(x.operands);
    }

    @Override
    public int hashCode() {
      return Objects.hash(op, operands);
    }
  }

  /** How a {@link Call} passes its arguments. */
  enum CallStyle {
    /** {@code f(a, b)} or {@code f(x = 1)}. */
    PARENS,
    /** {@code x->collect {in v; v}}: one block. */
    BLOCK,
    /** {@code x->reduce '+'}: one function name. */
    REFERENCE
  }

  /**
   * An invocation: {@code target(args)}, or with {@code arrow} {@code source->target(args)}, where
   * {@code source} is non-null. Named arguments are {@code "="} operations of a one-segment name
   * and a value.
   */
  record Call(Span span, Expr source, Expr target, CallStyle style, List<Expr> args)
      implements Expr {
    public Call {
      Objects.requireNonNull(target);
      args = List.copyOf(args);
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Call c
          && Objects.equals(source, c.source)
          && target.equals(c.target)
          && style == c.style
          && args.equals(c.args);
    }

    @Override
    public int hashCode() {
      return Objects.hash(source, target, style, args);
    }
  }

  /** A body expression in braces: {@code {in x; x + 1}}. */
  record Block(Span span, Body body) implements Expr {
    @Override
    public boolean equals(Object o) {
      return o instanceof Block b && body.equals(b.body);
    }

    @Override
    public int hashCode() {
      return body.hashCode();
    }
  }

  /**
   * The target of an import or exposure: a namespace or member, {@code ::*} for its members, {@code
   * ::**} for all nested members, and filter conditions in brackets.
   *
   * @param members {@code ::*} follows the name
   * @param recursive {@code ::**} follows the name (after {@code ::*} when both)
   */
  record Import(Span span, Name name, boolean members, boolean recursive, List<Expr> filters)
      implements Expr {
    public Import {
      Objects.requireNonNull(name);
      filters = List.copyOf(filters);
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Import i
          && name.equals(i.name)
          && members == i.members
          && recursive == i.recursive
          && filters.equals(i.filters);
    }

    @Override
    public int hashCode() {
      return Objects.hash(name, members, recursive, filters);
    }
  }
}
