package dev.architect.profile.kerml.syntax;

import dev.architect.profile.kerml.syntax.Ast.*;
import dev.architect.profile.kerml.syntax.Dialect.ArgType;
import dev.architect.profile.kerml.syntax.Dialect.Head;
import dev.architect.profile.kerml.syntax.Lexer.Kind;
import dev.architect.profile.kerml.syntax.Lexer.Token;
import java.util.*;

/**
 * A recursive-descent parser of KerML and SysML textual notation into {@link Ast}, driven by a
 * {@link Dialect}. Statements whose reading depends on what follows (an end or a declaration, a
 * member or a result expression) are tried one way and then the other, so the parser backtracks
 * within a statement only.
 *
 * <p>Errors never stop the parse: an error inside a member is reported at the furthest token any
 * alternative reached, the member is skipped to the next {@code ;} or to the end of its braces, and
 * parsing continues, so every statement of a text gets its diagnostics.
 */
public final class Parser {
  /** A syntax error. */
  public record Diagnostic(Span span, String message) {}

  /** The members of a text, with its syntax errors. */
  public record Result(Body root, List<Diagnostic> diagnostics) {
    public boolean ok() {
      return diagnostics.isEmpty();
    }
  }

  /** A failed alternative; cheap, without a stack trace. */
  private static final class Fail extends RuntimeException {
    final int at;

    Fail(int at, String message) {
      super(message, null, false, false);
      this.at = at;
    }
  }

  private final Dialect dialect;
  private final List<Token> tokens;
  private final List<Diagnostic> diagnostics = new ArrayList<>();
  private int pos;
  private Fail furthest;

  private Parser(Dialect dialect, Lexer.Result lexed) {
    this.dialect = dialect;
    this.tokens = lexed.tokens();
    // A comment is an element where a member starts (a raw token at the cursor there); between
    // the tokens of a statement it is skipped, and Architect does not keep it.
    for (var p : lexed.problems())
      diagnostics.add(new Diagnostic(new Span(p.start(), p.end()), p.message()));
  }

  /** Parses a whole text, a root namespace body. */
  public static Result parse(String text, Dialect dialect) {
    var p = new Parser(dialect, Lexer.lex(text));
    var root = p.body(null);
    return new Result(root, List.copyOf(p.diagnostics));
  }

  /** Parses one expression, the whole text. */
  public static Expr expression(String text, Dialect dialect) {
    var p = new Parser(dialect, Lexer.lex(text));
    if (!p.diagnostics.isEmpty()) throw new IllegalArgumentException(p.diagnostics.toString());
    try {
      var e = p.expr();
      p.expectEof();
      return e;
    } catch (Fail f) {
      throw new IllegalArgumentException(p.describe(p.furthest != null ? p.furthest : f));
    }
  }

  // ---- tokens ---------------------------------------------------------------------------------

  private Token peek() {
    return peek(0);
  }

  /** The {@code k}th token from the cursor, skipping comments. */
  private Token peek(int k) {
    int i = pos;
    for (int n = 0; ; i++) {
      if (i >= tokens.size()) return tokens.getLast();
      if (tokens.get(i).kind() == Kind.COMMENT) continue;
      if (n == k) return tokens.get(i);
      n++;
    }
  }

  private Token next() {
    skipComments();
    var t = tokens.get(pos);
    if (t.kind() != Kind.EOF) pos++;
    return t;
  }

  private void skipComments() {
    while (pos < tokens.size() - 1 && tokens.get(pos).kind() == Kind.COMMENT) pos++;
  }

  private Fail fail(String expected) {
    skipComments();
    var f = new Fail(pos, expected);
    if (furthest == null || f.at >= furthest.at) furthest = f;
    return f;
  }

  private String describe(Fail f) {
    var t = tokens.get(Math.min(f.at, tokens.size() - 1));
    return "Expected "
        + f.getMessage()
        + " but found "
        + (t.kind() == Kind.EOF ? "the end of the text" : "'" + t.text() + "'");
  }

  /** True if the token is the keyword {@code word} of this dialect or the symbol {@code word}. */
  private boolean is(Token t, String word) {
    if (t.kind() == Kind.SYMBOL) return t.text().equals(word);
    return t.kind() == Kind.NAME && t.text().equals(word) && dialect.isKeyword(word);
  }

  private boolean at(String word) {
    return is(peek(), word);
  }

  private boolean at(int k, String word) {
    return is(peek(k), word);
  }

  private boolean accept(String word) {
    if (!at(word)) return false;
    next();
    return true;
  }

  private Token expect(String word) {
    if (!at(word)) throw fail("'" + word + "'");
    return next();
  }

  private void expectEof() {
    if (peek().kind() != Kind.EOF) throw fail("the end of the text");
  }

  private boolean keyword(Token t) {
    return t.kind() == Kind.NAME && dialect.isKeyword(t.text());
  }

  private boolean isName(Token t) {
    return t.kind() == Kind.QUOTED || (t.kind() == Kind.NAME && !dialect.isKeyword(t.text()));
  }

  private String name() {
    var t = peek();
    if (!isName(t)) throw fail("a name");
    next();
    return t.value();
  }

  private int start() {
    skipComments();
    return tokens.get(pos).start();
  }

  private Span span(int start) {
    int end = pos == 0 ? start : tokens.get(pos - 1).end();
    return new Span(start, Math.max(start, end));
  }

  // ---- bodies and members ---------------------------------------------------------------------

  /** Members up to {@code }} (or the end of the text when {@code open} is null). */
  private Body body(Token open) {
    int start = open == null ? 0 : open.start();
    var members = new ArrayList<Element>();
    Expr result = null;
    while (true) {
      var raw = tokens.get(pos);
      if (raw.kind() == Kind.COMMENT) {
        pos++;
        if (result != null) continue;
        members.add(
            new Element(
                raw.span(),
                List.of(),
                "comment",
                null,
                List.of(),
                null,
                Lexer.commentLines(raw.value())));
        continue;
      }
      var t = peek();
      if (open == null ? t.kind() == Kind.EOF : is(t, "}")) break;
      if (t.kind() == Kind.EOF) {
        diagnostics.add(new Diagnostic(t.span(), "Expected '}' but found the end of the text"));
        return new Body(span(start), members, result);
      }
      if (result != null) {
        diagnostics.add(new Diagnostic(t.span(), "Expected '}' after the result expression"));
        recover();
        continue;
      }
      int save = pos;
      furthest = null;
      try {
        members.add(member(Set.of(), false));
        continue;
      } catch (Fail f) {
        var asMember = furthest != null ? furthest : f;
        pos = save;
        Fail asResult = null;
        if (open != null) {
          furthest = null;
          try {
            var e = expr();
            if (at("}")) {
              result = e;
              continue;
            }
            throw fail("';' or '}'");
          } catch (Fail g) {
            asResult = furthest != null ? furthest : g;
          }
        }
        var report = asResult != null && asResult.at > asMember.at ? asResult : asMember;
        pos = save;
        var tok = tokens.get(Math.min(report.at, tokens.size() - 1));
        diagnostics.add(new Diagnostic(tok.span(), describe(report)));
        recover();
      }
    }
    if (open != null) next();
    return new Body(span(start), members, result);
  }

  /** Skips the rest of a broken member: to after its {@code ;} or its closing brace. */
  private void recover() {
    int depth = 0;
    boolean moved = false;
    while (true) {
      skipComments();
      var t = tokens.get(pos);
      if (t.kind() == Kind.EOF) return;
      if (is(t, "}")) {
        if (depth == 0) {
          if (!moved) pos++;
          return;
        }
        depth--;
        pos++;
        moved = true;
        if (depth == 0) return;
        continue;
      }
      if (is(t, "{")) depth++;
      pos++;
      moved = true;
      if (depth == 0 && is(t, ";")) return;
    }
  }

  /** Clause keywords whose argument is a statement of that kind: {@code action a accept s}. */
  static final Set<String> NESTED_STATEMENTS =
      Set.of("accept", "send", "assign", "while", "loop", "for");

  private static final Set<String> PREFIX_WORDS =
      Set.of(
          "then", "entry", "do", "exit", "perform", "exhibit", "include", "satisfy", "verify",
          "assert", "require", "assume", "frame", "event", "render", "variant", "use");

  /**
   * One member, or with {@code nested} a statement that is the argument of a clause (no {@code ;}).
   * {@code stop} are the clause keywords the enclosing statement still accepts.
   */
  private Element member(Set<String> stop, boolean nested) {
    int start = start();
    var modifiers = new ArrayList<Modifier>();
    while (true) {
      var t = peek();
      if (keyword(t) && dialect.modifiers.contains(t.text())) {
        next();
        modifiers.add(t.text().equals("end") ? endModifier() : Modifier.of(t.text()));
      } else if (is(t, "#")) {
        next();
        modifiers.add(Modifier.meta(qualifiedName()));
      } else break;
    }
    var kind = kindPhrase();
    return statement(start, modifiers, kind, stop, nested);
  }

  /** What the cross feature of an end may declare. */
  private static final Set<String> CROSS = crossClauses();

  private static Set<String> crossClauses() {
    var c = new HashSet<>(Dialect.FEATURE);
    c.removeAll(Set.of("=", ":=", "default"));
    return Set.copyOf(c);
  }

  /** {@code end}, with the cross feature that may follow it before the kind keyword. */
  private Modifier endModifier() {
    int save = pos;
    try {
      int s = start();
      var name = identification();
      var cs = new ArrayList<Clause>();
      clauses(cs, CROSS, "");
      var t = peek();
      if ((name != null || !cs.isEmpty()) && keyword(t) && dialect.kinds.containsKey(t.text()))
        return Modifier.end(new Element(span(s), List.of(), "", name, cs, null, null));
    } catch (Fail f) {
      // Not a cross feature.
    }
    pos = save;
    return Modifier.of("end");
  }

  private String kindPhrase() {
    var words = new ArrayList<String>();
    if (at("@")) {
      next();
      return "@";
    }
    while (true) {
      var t = peek();
      if (!keyword(t)) break;
      var w = t.text();
      boolean known = dialect.kinds.containsKey(w);
      if (words.isEmpty()) {
        if (!known) break;
      } else {
        var prev = words.getLast();
        for (int i = words.size() - 1; i > 0 && dialect.continuations.contains(prev); i--)
          prev = words.get(i - 1);
        boolean continues =
            dialect.continuations.contains(w)
                || (known
                    && (PREFIX_WORDS.contains(prev)
                        || w.equals("def")
                        || (w.equals("case")
                            && Set.of("use", "analysis", "verification").contains(prev))
                        || (w.equals("flow") && prev.equals("succession"))
                        || (w.equals("struct") && prev.equals("assoc"))));
        if (!continues) break;
        // 'then' inside a phrase is the clause of the statement, not a kind word: 'first a then'.
        if (w.equals("then") || w.equals("first")) break;
      }
      words.add(w);
      next();
    }
    return String.join(" ", words);
  }

  private Element statement(
      int start, List<Modifier> modifiers, String kind, Set<String> stop, boolean nested) {
    var spec = dialect.spec(kind);
    var allowed = new HashSet<>(dialect.clauses(kind));
    allowed.removeAll(stop);
    Identification id = null;
    var clauses = new ArrayList<Clause>();
    List<String> text = null;
    switch (spec.head()) {
      case DECL -> id = identification();
      case REF -> {
        var t = peek();
        if (!kind.isEmpty()
            && PREFIX_WORDS.contains(kind.substring(kind.lastIndexOf(' ') + 1))
            && ((keyword(t) && dialect.modifiers.contains(t.text())) || is(t, "#"))) {
          // A prefix word followed by modifiers takes a nested member: 'then private action a'.
          int s = start();
          var inner = member(stop, true);
          clauses.add(new Clause(span(s), "", List.of(inner), false));
        } else {
          var head = ends(kind.equals("connect") || kind.equals("allocate"), allowed);
          if (head != null) clauses.add(head);
        }
      }
      case TYPED -> {
        int s = start();
        if (isName(peek()) && (at(1, ":") || at(1, "typed"))) {
          id = identification();
          if (!accept(":")) {
            expect("typed");
            expect("by");
          }
        } else if (at("<")) {
          id = identification();
          if (!accept(":")) {
            expect("typed");
            expect("by");
          }
        }
        var type = qualifiedName();
        clauses.add(new Clause(span(s), ":", List.of(type), false));
      }
      case PAYLOAD -> {
        var p = payload(allowed);
        if (p != null) clauses.add(p);
      }
      case EXPR -> {
        if (!at(";") && !at("{") && !startsClause(allowed)) {
          int s = start();
          var e = expr();
          clauses.add(new Clause(span(s), "", List.of(e), false));
        }
      }
      case IMPORT -> {
        int s = start();
        clauses.add(new Clause(span(s), "", List.of(importTarget()), false));
      }
      case TEXT -> {
        // The comment body may follow the keyword directly; a name after it is the next member's.
        if (tokens.get(pos).kind() != Kind.COMMENT && (isName(peek()) || at("<")))
          id = identification();
      }
      case ENDS_OR_DECL -> {
        int save = pos;
        Clause head = null;
        try {
          head = ends(false, allowed);
        } catch (Fail f) {
          head = null;
        }
        if (head != null && spec.endFollow().stream().anyMatch(this::atClause)) clauses.add(head);
        else {
          pos = save;
          id = identification();
        }
      }
      case IF -> ifStatement(clauses);
      case LOOP -> loopStatement(kind, clauses);
      case FOR -> forStatement(clauses);
    }
    if (spec.head() == Head.TEXT) {
      if (tokens.get(pos).kind() != Kind.COMMENT) clauses(clauses, allowed, kind);
      var t = tokens.get(pos);
      if (t.kind() != Kind.COMMENT) throw fail("a comment body /* ... */");
      pos++;
      text = Lexer.commentLines(t.value());
      return new Element(span(start), modifiers, kind, id, clauses, null, text);
    }
    if (spec.head() != Head.IF && spec.head() != Head.LOOP && spec.head() != Head.FOR)
      clauses(clauses, allowed, kind);
    if (spec.head() == Head.ENDS_OR_DECL && at("(")) {
      // An n-ary connector after its declaration: 'connector c : T (a ::> x, b ::> y, c ::> z)'.
      clauses.add(ends(true, allowed));
      clauses(clauses, allowed, kind);
    }
    if (kind.isEmpty() && modifiers.isEmpty() && id == null && clauses.isEmpty())
      throw fail("a member");
    Body body = null;
    if (at("{") && (spec.head() != Head.IF && spec.head() != Head.LOOP && spec.head() != Head.FOR))
      body = body(next());
    else if (!nested && !endsWithBrace(clauses)) expect(";");
    return new Element(span(start), modifiers, kind, id, clauses, body, text);
  }

  private static boolean endsWithBrace(List<Clause> clauses) {
    if (clauses.isEmpty()) return false;
    var args = clauses.getLast().args();
    if (args.isEmpty()) return false;
    return endsWithBrace(args.getLast());
  }

  static boolean endsWithBrace(Arg a) {
    return switch (a) {
      case Body b -> true;
      case Element e -> e.body() != null || (e.text() == null && endsWithBrace(e.clauses()));
      default -> false;
    };
  }

  private Identification identification() {
    String shortName = null;
    if (at("<")) {
      next();
      shortName = name();
      expect(">");
    }
    String name = isName(peek()) ? name() : null;
    return shortName == null && name == null ? null : new Identification(shortName, name);
  }

  /** The clause keyword at the cursor among {@code allowed}, longest first, or null. */
  private String clauseAt(Set<String> allowed) {
    for (var two :
        List.of(
            "typed by",
            "defined by",
            "inverse of",
            "featured by",
            "disjoint from",
            "default =",
            "default :=")) {
      var w = two.split(" ");
      if (allowed.contains(two) && at(w[0]) && at(1, w[1])) return two;
      if (w[0].equals("default") && allowed.contains("default") && at(w[0]) && at(1, w[1]))
        return two;
    }
    var t = peek();
    if (t.kind() == Kind.SYMBOL || keyword(t)) {
      var w = t.text();
      if (allowed.contains(w) && Dialect.ARGS.containsKey(w)) return w;
    }
    return null;
  }

  private boolean atClause(String keyword) {
    return clauseAt(Set.of(keyword)) != null;
  }

  private boolean startsClause(Set<String> allowed) {
    return clauseAt(allowed) != null;
  }

  private void clauses(List<Clause> clauses, Set<String> allowed, String kind) {
    while (true) {
      var k = clauseAt(allowed);
      if (k == null) return;
      int s = start();
      for (int i = 0; i < k.split(" ").length; i++) next();
      var type = Dialect.ARGS.get(k.startsWith("default") ? "default" : k);
      // 'for' names an alias's target, except after an action, where it starts a loop.
      if (k.equals("for") && kind.endsWith("action")) type = ArgType.NESTED;
      clauses.add(clause(s, k, type, allowed));
    }
  }

  private Clause clause(int s, String k, ArgType type, Set<String> allowed) {
    return switch (type) {
      case REFS -> new Clause(span(s), k, refs(), false);
      case EXPR -> new Clause(span(s), k, List.of(expr()), false);
      case MULT -> {
        var e = expr();
        expect("]");
        yield new Clause(span(s), k, List.of(e), false);
      }
      case NONE -> new Clause(span(s), k, List.of(), false);
      case ENDS -> {
        var c = ends(k.equals("connect") || k.equals("allocate"), allowed);
        if (c == null) throw fail("a connector end");
        yield new Clause(span(s), k, c.args(), c.grouped());
      }
      case NESTED -> new Clause(span(s), k, List.of(nested(k, allowed)), false);
      case BODY -> new Clause(span(s), k, List.of(body(tokens.get(pos - 1))), false);
      case ELSE -> {
        Arg a;
        if (at("if")) a = member(allowed, true);
        else if (at("{")) a = body(next());
        else a = end();
        yield new Clause(span(s), k, List.of(a), false);
      }
    };
  }

  /** The argument of {@code accept} or {@code do} inside another statement. */
  private Arg nested(String keyword, Set<String> outer) {
    int s = start();
    if (NESTED_STATEMENTS.contains(keyword)) return statement(s, List.of(), keyword, outer, true);
    var t = peek();
    if ((keyword(t)
            && (dialect.kinds.containsKey(t.text()) || dialect.modifiers.contains(t.text())))
        || is(t, "#")) return member(outer, true);
    return expr();
  }

  /**
   * An optional head of ends: a comma-separated list, or with {@code grouped} a parenthesized one.
   * Null when the statement has none.
   */
  private Clause ends(boolean grouped, Set<String> allowed) {
    int s = start();
    // An end may start with its multiplicity, which is not the multiplicity clause here.
    var others = new HashSet<>(allowed);
    others.remove("[");
    if (at(";") || at("{") || startsClause(others)) return null;
    if (grouped && at("(")) {
      next();
      var list = new ArrayList<Arg>();
      do list.add(end());
      while (accept(","));
      expect(")");
      return new Clause(span(s), "", list, true);
    }
    var list = new ArrayList<Arg>();
    do list.add(end());
    while (accept(","));
    return new Clause(span(s), "", list, false);
  }

  /** A connector end: {@code [mult]? (name ::>)? target}; a plain expression without either. */
  private Arg end() {
    int s = start();
    Expr mult = null;
    if (at("[")) {
      next();
      mult = expr();
      expect("]");
    }
    String name = null;
    if (isName(peek()) && (at(1, "::>") || at(1, "references"))) {
      name = name();
      next();
    }
    var target = expr();
    return mult == null && name == null ? target : new End(span(s), mult, name, target);
  }

  /** The payload of an accept: a type, or a declaration; null when the trigger has none. */
  private Clause payload(Set<String> allowed) {
    int s = start();
    if (at(";") || at("{") || startsClause(allowed)) return null;
    var featureClauses = new HashSet<>(Dialect.FEATURE);
    featureClauses.removeAll(Set.of("=", ":=", "default"));
    boolean declaration =
        at("<")
            || (isName(peek())
                && Set.of(
                        ":", ":>", ":>>", "::>", "[", "typed", "subsets", "redefines", "references")
                    .stream()
                    .anyMatch(k -> at(1, k)));
    Element payload;
    if (declaration) {
      var id = identification();
      var cs = new ArrayList<Clause>();
      clauses(cs, featureClauses, "");
      payload = new Element(span(s), List.of(), "", id, cs, null, null);
    } else {
      var type = ref();
      payload =
          new Element(
              span(s),
              List.of(),
              "",
              null,
              List.of(new Clause(span(s), ":", List.of(type), false)),
              null,
              null);
    }
    return new Clause(span(s), "", List.of(payload), false);
  }

  private void ifStatement(List<Clause> clauses) {
    int s = start();
    clauses.add(new Clause(span(s), "", List.of(expr()), false));
    if (at("{")) {
      int b = start();
      clauses.add(new Clause(span(b), "{", List.of(body(next())), false));
      if (at("else")) {
        int e = start();
        next();
        Arg a = at("if") ? member(Set.of(), true) : body(expect("{"));
        clauses.add(new Clause(span(e), "else", List.of(a), false));
      }
    } else {
      int t = start();
      expect("then");
      clauses.add(new Clause(span(t), "then", List.of(end()), false));
      if (at("else")) {
        int e = start();
        next();
        clauses.add(new Clause(span(e), "else", List.of(end()), false));
      }
    }
  }

  private void loopStatement(String kind, List<Clause> clauses) {
    if (kind.equals("while")) {
      int s = start();
      clauses.add(new Clause(span(s), "", List.of(expr()), false));
    }
    int b = start();
    clauses.add(new Clause(span(b), "{", List.of(body(expect("{"))), false));
    if (at("until")) {
      int u = start();
      next();
      clauses.add(new Clause(span(u), "until", List.of(expr()), false));
    }
  }

  private void forStatement(List<Clause> clauses) {
    int s = start();
    var id = identification();
    if (id == null) throw fail("a loop variable");
    var cs = new ArrayList<Clause>();
    var featureClauses = new HashSet<>(Dialect.FEATURE);
    featureClauses.removeAll(Set.of("=", ":=", "default"));
    clauses(cs, featureClauses, "");
    clauses.add(
        new Clause(
            span(s), "", List.of(new Element(span(s), List.of(), "", id, cs, null, null)), false));
    int i = start();
    expect("in");
    clauses.add(new Clause(span(i), "in", List.of(expr()), false));
    int b = start();
    clauses.add(new Clause(span(b), "{", List.of(body(expect("{"))), false));
  }

  // ---- names and references -------------------------------------------------------------------

  private Name qualifiedName() {
    int s = start();
    var segments = new ArrayList<String>();
    segments.add(name());
    while (at("::") && isName(peek(1))) {
      next();
      segments.add(name());
    }
    return new Name(span(s), segments);
  }

  /** A reference: a qualified name or a feature chain, optionally conjugated with {@code ~}. */
  private Expr ref() {
    int s = start();
    if (accept("~")) return new Op(span(s), "~", List.of(ref()));
    Expr e = qualifiedName();
    while (at(".") && isName(peek(1))) {
      next();
      e = new Op(span(s), ".", List.of(e, qualifiedName()));
    }
    return e;
  }

  private List<Arg> refs() {
    var list = new ArrayList<Arg>();
    do list.add(ref());
    while (accept(","));
    return list;
  }

  private Import importTarget() {
    int s = start();
    var name = qualifiedName();
    boolean members = false, recursive = false;
    if (at("::") && at(1, "*")) {
      next();
      next();
      members = true;
    }
    if (at("::") && at(1, "**")) {
      next();
      next();
      recursive = true;
    }
    var filters = new ArrayList<Expr>();
    while (at("[")) {
      next();
      filters.add(expr());
      expect("]");
    }
    return new Import(span(s), name, members, recursive, filters);
  }

  // ---- expressions (KerML §8.2.5.8) -----------------------------------------------------------

  Expr expr() {
    if (at("if")) {
      int s = start();
      next();
      var c = nullCoalescing();
      expect("?");
      var a = expr();
      expect("else");
      var b = expr();
      return new Op(span(s), "if", List.of(c, a, b));
    }
    return nullCoalescing();
  }

  private Expr nullCoalescing() {
    return left(this::implies, "??");
  }

  private Expr implies() {
    return left(this::or, "implies");
  }

  private Expr or() {
    return left(this::xor, "or", "|");
  }

  private Expr xor() {
    return left(this::and, "xor");
  }

  private Expr and() {
    return left(this::equality, "and", "&");
  }

  private Expr equality() {
    return left(this::classification, "==", "!=", "===", "!==");
  }

  static final Set<String> CLASSIFICATION = Set.of("istype", "hastype", "@", "@@", "as", "meta");

  private Expr classification() {
    int s = start();
    var left = relational();
    for (var op : CLASSIFICATION)
      if (at(op)) {
        next();
        return new Op(span(s), op, List.of(left, qualifiedName()));
      }
    return left;
  }

  private Expr relational() {
    return left(this::range, "<", ">", "<=", ">=");
  }

  private Expr range() {
    int s = start();
    var left = additive();
    if (at("..")) {
      next();
      return new Op(span(s), "..", List.of(left, additive()));
    }
    return left;
  }

  private Expr additive() {
    return left(this::multiplicative, "+", "-");
  }

  private Expr multiplicative() {
    return left(this::exponent, "*", "/", "%");
  }

  private Expr exponent() {
    int s = start();
    var left = unary();
    if (at("**") || at("^")) {
      var op = next().text();
      return new Op(span(s), op, List.of(left, exponent()));
    }
    return left;
  }

  private Expr unary() {
    int s = start();
    for (var op : List.of("+", "-", "~", "not"))
      if (at(op)) {
        next();
        return new Op(span(s), op, List.of(extent()));
      }
    return extent();
  }

  private Expr extent() {
    int s = start();
    if (at("all")) {
      next();
      return new Op(span(s), "all", List.of(qualifiedName()));
    }
    return postfix(primary());
  }

  private interface Level {
    Expr parse();
  }

  private Expr left(Level next, String... ops) {
    int s = start();
    var left = next.parse();
    while (true) {
      String op = null;
      for (var o : ops) if (at(o)) op = o;
      if (op == null) return left;
      next();
      left = new Op(span(s), op, List.of(left, next.parse()));
    }
  }

  private Expr primary() {
    int s = start();
    var t = peek();
    switch (t.kind()) {
      case INTEGER -> {
        next();
        return new Lit(t.span(), LitKind.INTEGER, t.text());
      }
      case REAL -> {
        next();
        return new Lit(t.span(), LitKind.REAL, t.text());
      }
      case STRING -> {
        next();
        return new Lit(t.span(), LitKind.STRING, t.value());
      }
      default -> {}
    }
    if (accept("true")) return new Lit(span(s), LitKind.TRUE, null);
    if (accept("false")) return new Lit(span(s), LitKind.FALSE, null);
    if (accept("null")) return new Lit(span(s), LitKind.NULL, null);
    if (accept("*")) return new Lit(span(s), LitKind.INFINITY, null);
    if (at(".") && (peek(1).kind() == Kind.INTEGER || peek(1).kind() == Kind.REAL)) {
      // A real without its integer part: '.6'.
      next();
      var digits = next();
      return new Lit(span(s), LitKind.REAL, "." + digits.text());
    }
    if (at("(")) {
      next();
      if (accept(")")) return new Op(span(s), "(", List.of());
      var first = expr();
      if (!at(",")) {
        expect(")");
        return first;
      }
      var list = new ArrayList<Expr>();
      list.add(first);
      while (accept(",")) {
        if (at(")")) break;
        list.add(expr());
      }
      expect(")");
      return new Op(span(s), "(", list);
    }
    if (at("{")) {
      var open = next();
      var b = body(open);
      return new Block(span(s), b);
    }
    if (accept("new")) {
      var type = qualifiedName();
      var args = arguments();
      return new Op(span(s), "new", List.of(new Call(span(s), null, type, CallStyle.PARENS, args)));
    }
    for (var op : CLASSIFICATION)
      if (!op.equals("as") && at(op)) {
        next();
        return new Op(span(s), op, List.of(qualifiedName()));
      }
    if (isName(peek())) {
      var name = qualifiedName();
      if (at("(")) return new Call(span(s), null, name, CallStyle.PARENS, arguments());
      return name;
    }
    throw fail("an expression");
  }

  private List<Expr> arguments() {
    expect("(");
    var args = new ArrayList<Expr>();
    if (accept(")")) return args;
    do {
      int s = start();
      if (isName(peek()) && at(1, "=")) {
        var n = qualifiedName();
        next();
        args.add(new Op(span(s), "=", List.of(n, expr())));
      } else args.add(expr());
    } while (accept(","));
    expect(")");
    return args;
  }

  private Expr postfix(Expr e) {
    int s = e.span().start();
    while (true) {
      if (at(".") && at(1, "metadata")) {
        next();
        next();
        e = new Op(span(s), "metadata", List.of(e));
      } else if (at(".") && isName(peek(1))) {
        next();
        var n = qualifiedName();
        if (at("("))
          e =
              new Call(
                  span(s),
                  null,
                  new Op(span(s), ".", List.of(e, n)),
                  CallStyle.PARENS,
                  arguments());
        else e = new Op(span(s), ".", List.of(e, n));
      } else if (at(".?")) {
        next();
        int b = start();
        var open = expect("{");
        e = new Op(span(s), ".?", List.of(e, new Block(span(b), body(open))));
      } else if (at("#") && at(1, "(")) {
        next();
        var args = new ArrayList<Expr>();
        args.add(e);
        args.addAll(arguments());
        e = new Op(span(s), "#", args);
      } else if (at("[")) {
        next();
        var inner = expr();
        expect("]");
        e = new Op(span(s), "[", List.of(e, inner));
      } else if (at("->")) {
        next();
        var f = qualifiedName();
        if (at("(")) e = new Call(span(s), e, f, CallStyle.PARENS, arguments());
        else if (at("{")) {
          int b = start();
          var open = next();
          e = new Call(span(s), e, f, CallStyle.BLOCK, List.of(new Block(span(b), body(open))));
        } else e = new Call(span(s), e, f, CallStyle.REFERENCE, List.of(qualifiedName()));
      } else return e;
    }
  }
}
