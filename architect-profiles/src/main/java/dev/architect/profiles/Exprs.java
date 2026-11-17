package dev.architect.profiles;

import java.util.List;

/** Structural helpers over {@link Expr} trees. */
final class Exprs {
  private Exprs() {}

  /** The direct sub-expressions of {@code e}, in source order. */
  static List<Expr> children(Expr e) {
    return switch (e) {
      case Expr.Const c -> List.of();
      case Expr.Var v -> List.of();
      case Expr.Items i -> List.of();
      case Expr.Prop p -> List.of(p.of());
      case Expr.Follow f -> List.of(f.of());
      case Expr.Referrers r -> List.of(r.of());
      case Expr.Owner o -> List.of(o.of());
      case Expr.Ancestors a -> List.of(a.of());
      case Expr.Children c -> List.of(c.of());
      case Expr.IsA i -> List.of(i.of());
      case Expr.Count c -> List.of(c.of());
      case Expr.Length l -> List.of(l.of());
      case Expr.Unique u -> List.of(u.of());
      case Expr.Present p -> List.of(p.of());
      case Expr.Contains c -> List.of(c.collection(), c.element());
      case Expr.Compare c -> List.of(c.left(), c.right());
      case Expr.And a -> a.operands();
      case Expr.Or o -> o.operands();
      case Expr.Not n -> List.of(n.operand());
      case Expr.Implies i -> List.of(i.condition(), i.consequence());
      case Expr.Quantified q -> List.of(q.in(), q.test());
      case Expr.Closure c -> List.of(c.from(), c.step());
      case Expr.Concat c -> c.operands();
      case Expr.Join j -> List.of(j.of());
      case Expr.Reverse r -> List.of(r.of());
      case Expr.First f -> List.of(f.of());
      case Expr.If i -> List.of(i.condition(), i.then(), i.otherwise());
      case Expr.Arithmetic a -> List.of(a.left(), a.right());
    };
  }
}
