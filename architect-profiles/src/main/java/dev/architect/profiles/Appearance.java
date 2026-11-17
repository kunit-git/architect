package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import java.util.*;

/**
 * How one item looks under one presentation (docs/profile-definition.md): the presentation with its
 * first holding variant applied, and for a connection with member ends the label and decoration of
 * each line end. Conditions are rules of the bounded rule language; one that cannot be evaluated
 * within its budget does not hold, so a model can never make a diagram fail to draw.
 */
public final class Appearance {
  private Appearance() {}

  /** {@code notation} with the first variant whose condition holds for {@code item} applied. */
  public static Notation effective(
      ProfileEnvironment env, ItemLookup model, Notation notation, Item item) {
    var evaluator = new Evaluator(env, model);
    return switch (notation) {
      case Notation.Node n -> {
        for (var v : n.variants()) if (holds(evaluator, v.when(), item, Map.of())) yield n.apply(v);
        yield n;
      }
      case Notation.Edge e -> {
        for (var v : e.variants()) if (holds(evaluator, v.when(), item, Map.of())) yield e.apply(v);
        yield e;
      }
    };
  }

  /** The label and decoration drawn at one line end; a null decoration keeps the presentation's. */
  public record End(String label, Notation.Decoration decoration) {}

  /**
   * The appearance of the line end showing member {@code here} of {@code connection}, whose other
   * end shows member {@code there} (null for none); both are member IDs of the structured values
   * the connection's ends role is bound to.
   */
  public static End memberEnd(
      ProfileEnvironment env,
      ItemLookup model,
      Notation.Edge edge,
      Item connection,
      UUID here,
      UUID there) {
    var ends = edge.memberEnds();
    if (ends == null || here == null) return new End("", null);
    var own = member(connection, here);
    var other = there == null ? null : member(connection, there);
    var label =
        own == null || ends.label() == null
            ? ""
            : Templates.render(ends.label(), key -> Labels.text(env, model, own.fields().get(key)));
    var evaluator = new Evaluator(env, model);
    for (var d : ends.decorations()) {
      var subject = d.at() == Notation.EndPlacement.END ? own : other;
      if (subject != null && holds(evaluator, d.when(), connection, Map.of("end", subject)))
        return new End(label, d.decoration());
    }
    return new End(label, null);
  }

  /**
   * The appearance of the source and target line ends of an edge showing {@code item}: its own
   * members {@code sourceMember} and {@code targetMember} (member IDs, null for none), or with
   * {@link Notation.MemberEnds#of} the members of the connection it refers to. Both ends are empty
   * when the edge has no member ends or that connection is missing.
   */
  public static List<End> lineEnds(
      ProfileEnvironment env,
      ItemLookup model,
      Notation.Edge edge,
      Item item,
      UUID sourceMember,
      UUID targetMember) {
    var none = List.of(new End("", null), new End("", null));
    var ends = edge.memberEnds();
    if (ends == null) return none;
    if (ends.of() == null)
      return List.of(
          memberEnd(env, model, edge, item, sourceMember, targetMember),
          memberEnd(env, model, edge, item, targetMember, sourceMember));
    if (!(env.value(model, item, ends.of()).orElse(null) instanceof Ref ref)) return none;
    var connection = model.item(ref.target()).orElse(null);
    if (connection == null) return none;
    var key =
        env.roles(connection.stereotype()).stream()
            .filter(Role.Ends.class::isInstance)
            .map(r -> ((Role.Ends) r).key())
            .findFirst()
            .orElse(null);
    var members = new ArrayList<UUID>();
    if (key != null && connection.values().get(key) instanceof Many many)
      for (var v : many.values()) if (v instanceof Struct st) members.add(st.memberId());
    if (members.size() < 2) return none;
    int position = 1;
    if (ends.sourceMember() != null
        && env.value(model, item, ends.sourceMember()).orElse(null) instanceof Int n
        && n.value().signum() > 0
        && n.value().compareTo(java.math.BigInteger.valueOf(members.size())) <= 0)
      position = n.value().intValue();
    var source = members.get(position - 1);
    var target = members.get(position == 1 ? 1 : 0);
    return List.of(
        memberEnd(env, model, edge, connection, source, target),
        memberEnd(env, model, edge, connection, target, source));
  }

  /** The structured member with ID {@code memberId} anywhere in {@code item}'s values. */
  public static Struct member(Item item, UUID memberId) {
    for (var v : item.values().values()) {
      var found = find(v, memberId);
      if (found != null) return found;
    }
    return null;
  }

  private static Struct find(Value v, UUID memberId) {
    return switch (v) {
      case Many m -> {
        for (var x : m.values()) {
          var found = find(x, memberId);
          if (found != null) yield found;
        }
        yield null;
      }
      case Struct s -> {
        if (memberId.equals(s.memberId())) yield s;
        for (var x : s.fields().values()) {
          var found = find(x, memberId);
          if (found != null) yield found;
        }
        yield null;
      }
      default -> null;
    };
  }

  private static boolean holds(
      Evaluator evaluator, Expr when, Item self, Map<String, Object> bound) {
    try {
      return evaluator.holds(when, self, bound);
    } catch (Evaluator.LimitExceeded e) {
      return false;
    }
  }
}
