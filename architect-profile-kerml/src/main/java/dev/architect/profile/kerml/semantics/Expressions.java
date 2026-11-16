package dev.architect.profile.kerml.semantics;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.syntax.Ast.*;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import java.util.*;

/**
 * Expressions and multiplicities kept as text (SV2-06), read as syntax: the names an expression
 * uses, what they resolve to from the element that holds the text, and the text with names
 * rewritten when their targets are renamed or moved.
 *
 * <p>The names checked are qualified names, the steps of feature chains whose source is a name
 * ({@code vehicle.engine.mass}), the types of classification operators ({@code x as T},
 * {@code @Safety}), invoked functions ({@code f(x)}) and units ({@code 14 [mm]}). Names inside body
 * expressions ({@code {in x; x + 1}}) and the functions of arrow invocations ({@code x->sum()}) are
 * not checked yet: their scopes are the body's and the library's.
 */
public final class Expressions {
  private Expressions() {}

  /**
   * The text properties that hold expressions, by property key: values, results, conditions,
   * multiplicities, the arguments of actions and filter conditions.
   */
  public static final Set<String> KEYS =
      Set.of(
          "value",
          "result",
          "multiplicity",
          "range",
          "condition",
          "assignedValue",
          "payload",
          "until",
          "sequence",
          "to",
          "filters");

  /** Words a stored accept payload may start with: 'when x', 'at t', 'after 5 [s]'. */
  static final List<String> PAYLOAD_PREFIXES = List.of("when ", "at ", "after ");

  /** One name an expression uses: a qualified name, then the member names of a chain. */
  public record Reference(List<Name> steps) {
    public List<List<String>> names() {
      return steps.stream().map(Name::segments).toList();
    }

    @Override
    public String toString() {
      return String.join(".", steps.stream().map(Name::toString).toList());
    }
  }

  /** An expression of one text: the parsed tree (or why it does not parse) and its offset. */
  public record Text(String key, String text, int offset, Expr expr, String problem) {}

  /** What a reference resolves to: the element of each step, or why it does not resolve. */
  public record Resolved(Reference reference, List<UUID> targets, String problem) {
    public boolean ok() {
      return problem == null;
    }
  }

  /** The expression texts of {@code item}: each expression-valued text, parsed. */
  public static List<Text> texts(Item item, Dialect dialect) {
    var out = new ArrayList<Text>();
    for (var key : new TreeSet<>(item.values().keySet())) {
      if (!KEYS.contains(key)) continue;
      var v = item.values().get(key);
      if (v instanceof Value.Text t) out.add(parse(key, t.value(), dialect));
      else if (v instanceof Value.Many m)
        for (var x : m.values())
          if (x instanceof Value.Text t) out.add(parse(key, t.value(), dialect));
    }
    return out;
  }

  /** {@code text} of property {@code key} parsed: a payload's leading keyword is skipped. */
  public static Text parse(String key, String text, Dialect dialect) {
    int offset = 0;
    if (key.equals("payload"))
      for (var p : PAYLOAD_PREFIXES)
        if (text.startsWith(p)) {
          offset = p.length();
          break;
        }
    var body = text.substring(offset);
    try {
      return new Text(key, text, offset, Parser.expression(body, dialect), null);
    } catch (IllegalArgumentException e) {
      // KerML library text in a SysML model may use a SysML keyword as a name ('frame').
      var other = dialect == Dialect.SYSML ? Dialect.KERML : Dialect.SYSML;
      try {
        return new Text(key, text, offset, Parser.expression(body, other), null);
      } catch (IllegalArgumentException ignored) {
        return new Text(key, text, offset, null, e.getMessage());
      }
    }
  }

  /** The names {@code e} uses, in text order. */
  public static List<Reference> references(Expr e) {
    var out = new ArrayList<Reference>();
    collect(e, out);
    out.sort(Comparator.comparingInt(r -> r.steps().getFirst().span().start()));
    return out;
  }

  private static void collect(Expr e, List<Reference> out) {
    switch (e) {
      case Name n -> out.add(new Reference(List.of(n)));
      case Lit l -> {}
      case Block b -> {}
      case Import i -> {}
      case Call c -> {
        if (c.source() != null) collect(c.source(), out);
        // f(x): the function; x->f(): the library's, not checked yet.
        else if (c.target() instanceof Name n) out.add(new Reference(List.of(n)));
        else collect(c.target(), out);
        for (var a : c.args())
          // A named argument names a parameter of the function, not a member of the scope.
          if (a instanceof Op o && o.op().equals("=") && o.operands().getFirst() instanceof Name)
            collect(o.operands().get(1), out);
          else collect(a, out);
      }
      case Op o -> {
        if (o.op().equals(".")) {
          var chain = chain(o);
          if (chain != null) {
            out.add(new Reference(chain));
            return;
          }
          // (x as T).q: the source's names; q is a member of what the source evaluates to.
          collect(o.operands().getFirst(), out);
          return;
        }
        if (o.op().equals("metadata")) return;
        for (var x : o.operands()) collect(x, out);
      }
    }
  }

  /** The names of a chain {@code a.b.c} whose source is a name, or null. */
  private static List<Name> chain(Expr e) {
    if (e instanceof Name n) return new ArrayList<>(List.of(n));
    if (e instanceof Op o
        && o.op().equals(".")
        && o.operands().size() == 2
        && o.operands().get(1) instanceof Name right
        && right.segments().size() == 1) {
      var left = chain(o.operands().getFirst());
      if (left == null) return null;
      left.add(right);
      return left;
    }
    return null;
  }

  /**
   * What {@code reference} resolves to from {@code context}: the first step as a qualified name,
   * each further step as a member of the previous step's element.
   */
  public static Resolved resolve(Kerml kerml, Reference reference, UUID context) {
    var targets = new ArrayList<UUID>();
    UUID at = null;
    for (int i = 0; i < reference.steps().size(); i++) {
      var step = reference.steps().get(i);
      Kerml.Resolution r;
      try {
        r =
            i == 0
                ? kerml.resolve(step.segments(), context, null)
                : kerml.member(at, step.segments().getLast(), null, null);
      } catch (Kerml.Postponed p) {
        return new Resolved(reference, targets, "'" + step + "' cannot be resolved yet");
      }
      if (r == null || !r.ok())
        return new Resolved(
            reference,
            targets,
            r == null || r.problem() == null ? "'" + step + "' is not visible here" : r.problem());
      at = r.element();
      targets.add(at);
    }
    return new Resolved(reference, targets, null);
  }
}
