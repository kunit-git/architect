package dev.architect.profiles;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value.Ref;
import java.util.*;

/**
 * Order groups declared by {@link OrderScope} (ADR 0011 §5). Items whose stereotype has an order
 * scope carry an order key that is compared only within their group: the items of one owner, of one
 * owner and containment role, or of one value of a membership reference. A group is named by its
 * holder and, for owner-role scopes, the role, so items of different stereotypes share a group when
 * they resolve to the same holder: a UML message enclosed by an operand (scope by reference) is
 * ordered among the fragments that operand owns (scope by owner).
 */
public final class Ordering {
  /** The group an ordered item is compared in. {@code role} is null except for role scopes. */
  public record Scope(UUID holder, String role) {}

  /** Group members in order: by key, then by ID for (invalid) duplicate keys. */
  public static final Comparator<Item> ORDER =
      Comparator.comparing(Item::order, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(Item::id);

  private Ordering() {}

  /** The item's group, or empty when its stereotype is not ordered or it has no holder. */
  public static Optional<Scope> scope(ProfileEnvironment env, ItemLookup model, Item item) {
    var declared = env.orderScope(item.stereotype());
    if (declared.isEmpty()) return Optional.empty();
    var scope =
        switch (declared.get()) {
          case OrderScope.ByOwner o -> new Scope(item.ownerId(), null);
          case OrderScope.ByOwnerRole o -> new Scope(item.ownerId(), role(env, model, item));
          case OrderScope.ByReference r ->
              item.get(r.key()).orElse(null) instanceof Ref ref
                  ? new Scope(ref.target(), null)
                  : new Scope(item.ownerId(), null);
        };
    return scope.holder() == null ? Optional.empty() : Optional.of(scope);
  }

  /** The item's containment role: the stored one, else its owner's default role for it. */
  public static String role(ProfileEnvironment env, ItemLookup model, Item item) {
    if (item.ownerRole() != null) return item.ownerRole();
    if (item.ownerId() == null) return null;
    var owner = model.stereotypeOf(item.ownerId());
    if (owner.isEmpty()) return null;
    return env.defaultRole(owner.get(), item.stereotype());
  }

  /** The members of {@code scope} in order. Scans the model; indexes answer this faster. */
  public static List<Item> members(ProfileEnvironment env, ItemLookup model, Scope scope) {
    return model.items().stream()
        .filter(i -> scope(env, model, i).filter(scope::equals).isPresent())
        .sorted(ORDER)
        .toList();
  }

  /**
   * An order key placing {@code item} after the last other member of its group, or null when the
   * item is not ordered.
   */
  public static OrderKey append(ProfileEnvironment env, ItemLookup model, Item item) {
    var scope = scope(env, model, item);
    if (scope.isEmpty()) return null;
    OrderKey last = null;
    for (var member : members(env, model, scope.get()))
      if (!member.id().equals(item.id()) && member.order() != null) last = member.order();
    return OrderKey.between(last, null);
  }
}
