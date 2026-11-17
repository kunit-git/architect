package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.ModelQueries;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/**
 * Evaluates rule-language {@link Expr expressions} over a model snapshot
 * (docs/profile-definition.md, "Rules"). Every expression yields a sequence of items and values;
 * references are values until {@code follow} resolves them. Iteration is deterministic: stored
 * order for multi-valued properties, ID order for items. Each evaluation step and each produced
 * member (including intermediate collections) costs one unit of a fixed budget, charged before
 * allocation; exceeding it throws {@link LimitExceeded}, which validation reports as {@code
 * RULE_LIMIT_EXCEEDED} rather than treating the rule as satisfied. The whole-model queries {@code
 * items} and {@code referrers} are answered by {@link ModelQueries} and cost one step plus one per
 * member they yield, so a rule's cost does not grow with unrelated items (FIX_ARCH.md B1).
 */
final class Evaluator {
  /** The step budget of one constraint evaluated for one item. */
  static final int BUDGET = 100_000;

  static final class LimitExceeded extends RuntimeException {
    LimitExceeded() {
      super("rule evaluation exceeded " + BUDGET + " steps", null, false, false);
    }
  }

  private static final List<Object> TRUE = List.of(new Bool(true));
  private static final List<Object> FALSE = List.of(new Bool(false));

  private final ProfileEnvironment env;
  private final ItemLookup model;
  private final ModelQueries queries;
  private int remaining;

  /** The (item, key) pairs whose expression derivation is being evaluated: a guard for cycles. */
  private final Set<List<Object>> deriving = new HashSet<>();

  /**
   * The value of an expression derivation, or why there is none: {@code problem} is {@code
   * TYPE_MISMATCH} when the result does not fit the property, null otherwise.
   */
  record Derived(Value value, String problem, String message) {
    static final Derived ABSENT = new Derived(null, null, null);
  }

  Evaluator(ProfileEnvironment env, ItemLookup model) {
    this(env, model, ModelQueries.scan(env, model));
  }

  /** An evaluator sharing {@code queries}, built once for {@code model} by its caller. */
  Evaluator(ProfileEnvironment env, ItemLookup model, ModelQueries queries) {
    this.env = env;
    this.model = model;
    this.queries = queries;
  }

  /** The steps the last evaluation spent, for tests of a rule's cost. */
  int spent() {
    return BUDGET - remaining;
  }

  /** True when {@code rule} evaluates to the single value {@code true} for {@code self}. */
  boolean holds(Expr rule, Item self) {
    remaining = BUDGET;
    return truth(eval(rule, Map.of("self", List.of(self))));
  }

  /**
   * True when {@code rule} holds for {@code self} with further variables bound, each to one item or
   * value (a structured member of a connection, for example).
   */
  boolean holds(Expr rule, Item self, Map<String, Object> bound) {
    remaining = BUDGET;
    var vars = new HashMap<String, List<Object>>();
    bound.forEach((k, v) -> vars.put(k, List.of(v)));
    vars.put("self", List.of(self));
    return truth(eval(rule, vars));
  }

  List<Object> evaluate(Expr e, Item self) {
    remaining = BUDGET;
    return eval(e, Map.of("self", List.of(self)));
  }

  /**
   * The value of {@code property}'s expression derivation for {@code item}, with a fresh budget
   * that nested derivations share (FIX_ARCH.md P4c). Throws {@link LimitExceeded} past it.
   */
  Derived derive(Item item, PropertyDescriptor property) {
    remaining = BUDGET;
    deriving.clear();
    return derived(item, property);
  }

  private Derived derived(Item item, PropertyDescriptor property) {
    if (!(property.derivation() instanceof PropertyDescriptor.DerivedBy.ByExpression e))
      return new Derived(env.derive(model, item, property), null, null);
    var token = List.<Object>of(item.id(), property.key());
    // A cycle through data (an owner's label reading its child's): the inner value is absent.
    if (!deriving.add(token)) return Derived.ABSENT;
    try {
      return fit(property, eval(e.expr(), Map.of("self", List.of(item))));
    } finally {
      deriving.remove(token);
    }
  }

  /** {@code xs} as a value of {@code p}, or a mismatch when it does not fit its type or bounds. */
  private Derived fit(PropertyDescriptor p, List<Object> xs) {
    if (xs.isEmpty()) return Derived.ABSENT;
    if (p.upper() != -1 && xs.size() > p.upper())
      return new Derived(
          null,
          "TYPE_MISMATCH",
          p.key() + " is derived as " + xs.size() + " values, at most " + p.upper() + " fit");
    var values = new ArrayList<Value>();
    for (var x : xs) {
      var v = member(p.type(), x);
      if (v == null)
        return new Derived(
            null, "TYPE_MISMATCH", p.key() + " is derived as a value that is not " + kind(p));
      values.add(v);
    }
    return new Derived(p.many() ? new Many(values) : values.getFirst(), null, null);
  }

  private Value member(ValueType type, Object x) {
    return switch (type) {
      case ValueType.Primitive prim ->
          switch (prim) {
            case TEXT -> x instanceof Text t ? t : null;
            case BOOLEAN -> x instanceof Bool b ? b : null;
            case INTEGER -> x instanceof Int i ? i : null;
            case DECIMAL ->
                switch (x) {
                  case Decimal d -> d;
                  case Int i -> new Decimal(new BigDecimal(i.value()));
                  default -> null;
                };
          };
      case ValueType.Enumeration en ->
          switch (x) {
            case Literal l when en.literals().contains(l.name()) -> l;
            case Text t when en.literals().contains(t.value()) -> new Literal(t.value());
            default -> null;
          };
      case ValueType.Reference r -> {
        var item =
            switch (x) {
              case Item i -> i;
              case Ref ref -> model.item(ref.target()).orElse(null);
              default -> null;
            };
        if (item == null) yield x instanceof Ref ref && r.targets().isEmpty() ? ref : null;
        yield r.targets().isEmpty() || env.isAnyOf(item.stereotype(), r.targets())
            ? new Ref(item.id())
            : null;
      }
      case ValueType.Structure st -> x instanceof Struct struct ? struct : null;
    };
  }

  private static String kind(PropertyDescriptor p) {
    return switch (p.type()) {
      case ValueType.Primitive prim -> "a " + prim.jsonName();
      case ValueType.Enumeration e -> "one of its literals";
      case ValueType.Reference r ->
          "a reference to " + (r.targets().isEmpty() ? "an item" : r.targets());
      case ValueType.Structure st -> "a " + st.name();
    };
  }

  private void spend(int units) {
    if (units > remaining) throw new LimitExceeded();
    remaining -= units;
  }

  /** Reserve the budget before growing any intermediate or result sequence. */
  private final class BudgetList<T> extends ArrayList<T> {
    @Override
    public boolean add(T value) {
      spend(1);
      return super.add(value);
    }

    @Override
    public boolean addAll(Collection<? extends T> values) {
      spend(values.size());
      return super.addAll(values);
    }
  }

  private List<Object> eval(Expr e, Map<String, List<Object>> vars) {
    spend(1);
    var result =
        switch (e) {
          case Expr.Const c -> List.<Object>of(c.value());
          case Expr.Var v -> vars.getOrDefault(v.name(), List.of());
          case Expr.Prop p -> {
            var out = new BudgetList<Object>();
            for (var x : eval(p.of(), vars)) flatten(field(x, p.key()), out);
            yield out;
          }
          case Expr.Follow f -> {
            var out = new BudgetList<Object>();
            var values = new BudgetList<Object>();
            for (var x : eval(f.of(), vars)) flatten(field(x, f.key()), values);
            for (var v : values) if (v instanceof Ref r) model.item(r.target()).ifPresent(out::add);
            yield out;
          }
          case Expr.Referrers r -> referrers(r, vars);
          case Expr.Owner o -> {
            var out = new BudgetList<Object>();
            for (var x : items(eval(o.of(), vars)))
              if (x.ownerId() != null) model.item(x.ownerId()).ifPresent(out::add);
            yield out;
          }
          case Expr.Ancestors a -> {
            var out = new BudgetList<Object>();
            var seen = new HashSet<UUID>();
            for (var x : items(eval(a.of(), vars))) {
              var current = x;
              while (current.ownerId() != null && seen.add(current.ownerId())) {
                spend(1);
                var owner = model.item(current.ownerId());
                if (owner.isEmpty()) break;
                out.add(owner.get());
                current = owner.get();
              }
            }
            yield out;
          }
          case Expr.Children c -> {
            var out = new BudgetList<Object>();
            for (var x : items(eval(c.of(), vars)))
              for (var child : model.children(x.id())) {
                spend(1);
                if (c.role() == null || c.role().equals(env.ownerRole(x, child))) out.add(child);
              }
            yield out;
          }
          case Expr.Items i -> {
            var out = new BudgetList<Object>();
            spend(1);
            for (var x : queries.extent(i.stereotype())) out.add(x);
            yield out;
          }
          case Expr.IsA i -> {
            var xs = items(eval(i.of(), vars));
            yield bool(xs.size() == 1 && env.isA(xs.getFirst().stereotype(), i.stereotype()));
          }
          case Expr.Count c ->
              List.<Object>of(new Int(BigInteger.valueOf(eval(c.of(), vars).size())));
          case Expr.Length l -> {
            var xs = eval(l.of(), vars);
            yield xs.size() == 1 && xs.getFirst() instanceof Text t
                ? List.<Object>of(Int.of(t.value().codePointCount(0, t.value().length())))
                : List.of();
          }
          case Expr.Unique u -> {
            var xs = eval(u.of(), vars);
            var keys = new HashSet<Object>();
            var unique = true;
            for (var x : xs) unique &= keys.add(key(x));
            yield bool(unique);
          }
          case Expr.Present p -> bool(!eval(p.of(), vars).isEmpty());
          case Expr.Contains c -> {
            var element = eval(c.element(), vars);
            if (element.size() != 1) yield FALSE;
            var k = key(element.getFirst());
            yield bool(eval(c.collection(), vars).stream().anyMatch(x -> key(x).equals(k)));
          }
          case Expr.Compare c -> bool(compare(c.op(), eval(c.left(), vars), eval(c.right(), vars)));
          case Expr.And a -> {
            for (var operand : a.operands()) if (!truth(eval(operand, vars))) yield FALSE;
            yield TRUE;
          }
          case Expr.Or o -> {
            for (var operand : o.operands()) if (truth(eval(operand, vars))) yield TRUE;
            yield FALSE;
          }
          case Expr.Not n -> bool(!truth(eval(n.operand(), vars)));
          case Expr.Implies i ->
              bool(!truth(eval(i.condition(), vars)) || truth(eval(i.consequence(), vars)));
          case Expr.Quantified q -> quantified(q, vars);
          case Expr.Closure c -> closure(c, vars);
          case Expr.Concat c -> {
            var text = new StringBuilder();
            for (var operand : c.operands()) {
              var xs = eval(operand, vars);
              if (xs.isEmpty()) continue;
              var part = xs.size() == 1 ? scalar(xs.getFirst()) : null;
              if (part == null) yield List.of();
              grow(text, part);
            }
            yield List.<Object>of(new Text(text.toString()));
          }
          case Expr.Join j -> {
            var text = new StringBuilder();
            var first = true;
            for (var x : eval(j.of(), vars)) {
              var part = scalar(x);
              if (part == null) yield List.of();
              if (!first) grow(text, j.with());
              grow(text, part);
              first = false;
            }
            yield List.<Object>of(new Text(text.toString()));
          }
          case Expr.Reverse r -> {
            var out = new BudgetList<Object>();
            var xs = eval(r.of(), vars);
            for (int i = xs.size() - 1; i >= 0; i--) out.add(xs.get(i));
            yield out;
          }
          case Expr.First f -> {
            var xs = eval(f.of(), vars);
            yield xs.isEmpty() ? List.of() : List.of(xs.getFirst());
          }
          case Expr.If i ->
              truth(eval(i.condition(), vars)) ? eval(i.then(), vars) : eval(i.otherwise(), vars);
          case Expr.Arithmetic a -> arithmetic(a.op(), eval(a.left(), vars), eval(a.right(), vars));
        };
    if (!(result instanceof BudgetList<?>)) spend(result.size());
    return result;
  }

  /** Appends {@code part}, charging one step per code point before growing the text. */
  private void grow(StringBuilder text, String part) {
    spend(part.codePointCount(0, part.length()));
    text.append(part);
  }

  /** The text form of one scalar for {@code concat} and {@code join}; null for anything else. */
  private static String scalar(Object x) {
    return switch (x) {
      case Text t -> t.value();
      case Literal l -> l.name();
      case Int i -> i.value().toString();
      case Decimal d -> d.value().toPlainString();
      case Bool b -> Boolean.toString(b.value());
      default -> null;
    };
  }

  private List<Object> arithmetic(Expr.ArithmeticOp op, List<Object> left, List<Object> right) {
    if (left.size() != 1 || right.size() != 1) return List.of();
    var a = left.getFirst();
    var b = right.getFirst();
    if (number(a) == null || number(b) == null) return List.of();
    // Charge the size of the result before computing it: digits grow with every multiplication.
    var bits =
        Math.max(bits(a), bits(b)) + (op == Expr.ArithmeticOp.MUL ? Math.min(bits(a), bits(b)) : 1);
    spend(1 + bits / 64);
    if (a instanceof Int x && b instanceof Int y)
      return List.of(
          new Int(
              switch (op) {
                case ADD -> x.value().add(y.value());
                case SUB -> x.value().subtract(y.value());
                case MUL -> x.value().multiply(y.value());
              }));
    var x = number(a);
    var y = number(b);
    return List.of(
        new Decimal(
            switch (op) {
              case ADD -> x.add(y);
              case SUB -> x.subtract(y);
              case MUL -> x.multiply(y);
            }));
  }

  private static int bits(Object x) {
    return switch (x) {
      case Int i -> i.value().bitLength();
      case Decimal d -> d.value().unscaledValue().bitLength() + 4 * Math.abs(d.value().scale());
      default -> 0;
    };
  }

  private List<Object> quantified(Expr.Quantified q, Map<String, List<Object>> vars) {
    var selected = new BudgetList<Object>();
    for (var member : eval(q.in(), vars)) {
      var inner = new HashMap<>(vars);
      inner.put(q.as(), List.of(member));
      var passes = truth(eval(q.test(), inner));
      switch (q.quantifier()) {
        case SELECT -> {
          if (passes) selected.add(member);
        }
        case ALL -> {
          if (!passes) return FALSE;
        }
        case ANY -> {
          if (passes) return TRUE;
        }
      }
    }
    return switch (q.quantifier()) {
      case SELECT -> selected;
      case ALL -> TRUE;
      case ANY -> FALSE;
    };
  }

  private List<Object> closure(Expr.Closure c, Map<String, List<Object>> vars) {
    var reached = new LinkedHashMap<Object, Object>();
    var expanded = new HashSet<Object>();
    var queue = new ArrayDeque<>(eval(c.from(), vars));
    while (!queue.isEmpty()) {
      spend(1);
      var member = queue.poll();
      if (!expanded.add(key(member))) continue;
      var inner = new HashMap<>(vars);
      inner.put(c.as(), List.of(member));
      for (var next : eval(c.step(), inner))
        if (reached.putIfAbsent(key(next), next) == null) queue.add(next);
    }
    return new ArrayList<>(reached.values());
  }

  private List<Object> referrers(Expr.Referrers r, Map<String, List<Object>> vars) {
    var targets = new HashSet<UUID>();
    for (var x : eval(r.of(), vars)) {
      if (x instanceof Item i) targets.add(i.id());
      else if (x instanceof Ref ref) targets.add(ref.target());
    }
    var out = new BudgetList<Object>();
    if (targets.isEmpty()) return out;
    spend(1);
    for (var item : queries.referrers(targets, r.key())) out.add(item);
    return out;
  }

  /** A stored value, or for an item's derived property the value its derivation computes. */
  private Value field(Object x, String key) {
    return switch (x) {
      case Item i -> {
        var stored = i.values().get(key);
        if (stored != null) yield stored;
        var p = env.property(i.stereotype(), key).filter(PropertyDescriptor::derived);
        // An expression derivation is evaluated here, within this evaluation's budget.
        yield p.isEmpty() ? null : derived(i, p.get()).value();
      }
      case Struct s -> s.fields().get(key);
      default -> null;
    };
  }

  private static void flatten(Value v, List<Object> out) {
    if (v instanceof Many m) out.addAll(m.values());
    else if (v != null) out.add(v);
  }

  private List<Item> items(List<Object> xs) {
    var out = new BudgetList<Item>();
    for (var x : xs) {
      if (x instanceof Item i) out.add(i);
      else if (x instanceof Ref r) model.item(r.target()).ifPresent(out::add);
    }
    return out;
  }

  private static boolean truth(List<Object> xs) {
    return xs.size() == 1 && xs.getFirst() instanceof Bool b && b.value();
  }

  private static List<Object> bool(boolean b) {
    return b ? TRUE : FALSE;
  }

  /** The equality keys of {@code xs}, in order: equal sequences in the rule language's sense. */
  static List<Object> keys(List<Object> xs) {
    var out = new ArrayList<Object>(xs.size());
    for (var x : xs) out.add(key(x));
    return out;
  }

  /** Equality key: items and references by ID, numbers by value, literals as their names. */
  private static Object key(Object x) {
    return switch (x) {
      case Item i -> i.id();
      case Ref r -> r.target();
      case Int i -> new BigDecimal(i.value()).stripTrailingZeros();
      case Decimal d -> d.value().stripTrailingZeros();
      case Text t -> "text:" + t.value();
      case Literal l -> "text:" + l.name();
      case Struct s when s.memberId() != null -> s.memberId();
      default -> x;
    };
  }

  private static boolean compare(Expr.Op op, List<Object> left, List<Object> right) {
    if (left.size() != 1 || right.size() != 1) return false;
    var a = left.getFirst();
    var b = right.getFirst();
    Integer order = null;
    if (number(a) != null && number(b) != null) order = number(a).compareTo(number(b));
    else if (string(a) != null && string(b) != null) order = codePointCompare(string(a), string(b));
    return switch (op) {
      case EQ -> order != null ? order == 0 : key(a).equals(key(b));
      case NE -> order != null ? order != 0 : !key(a).equals(key(b));
      case LT -> order != null && order < 0;
      case LE -> order != null && order <= 0;
      case GT -> order != null && order > 0;
      case GE -> order != null && order >= 0;
    };
  }

  private static BigDecimal number(Object x) {
    return switch (x) {
      case Int i -> new BigDecimal(i.value());
      case Decimal d -> d.value();
      default -> null;
    };
  }

  private static String string(Object x) {
    return switch (x) {
      case Text t -> t.value();
      case Literal l -> l.name();
      default -> null;
    };
  }

  private static int codePointCompare(String a, String b) {
    return dev.architect.model.json.JsonValue.CODE_POINT_ORDER.compare(a, b);
  }
}
