package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.*;
import java.util.*;

/**
 * Resolves a connection's role bindings to endpoints, including owner-derived ones, and projects
 * them onto a diagram: two ends become one edge, more become a hub with one spoke per end. Every
 * projected end keeps its role and member identity (docs/profile-definition.md).
 */
public final class Connections {
  /**
   * One resolved end: its role, its member ID if it is an identified end (for an end of a list of
   * references, its target), and its endpoint.
   */
  public record End(String role, UUID memberId, UUID target, boolean ownerDerived) {}

  public sealed interface Projection {
    record Edge(End source, End target) implements Projection {}

    record Hub(List<End> spokes) implements Projection {
      public Hub {
        spokes = List.copyOf(spokes);
      }
    }
  }

  private Connections() {}

  /** The ends in role order; an unbound role is left out (validation reports it). */
  public static List<End> ends(ProfileEnvironment env, Item item) {
    var ends = new ArrayList<End>();
    for (var role : env.roles(item.stereotype())) {
      switch (role) {
        case Role.Owner o -> {
          if (item.ownerId() != null) ends.add(new End(o.id(), null, item.ownerId(), true));
        }
        case Role.Property p -> {
          switch (item.get(p.key()).orElse(null)) {
            case Ref r -> ends.add(new End(p.id(), null, r.target(), false));
            // Each reference of a list is one end, identified by its target.
            case Many m -> {
              var seen = new HashSet<UUID>();
              for (var v : m.values())
                if (v instanceof Ref r && seen.add(r.target()))
                  ends.add(new End(p.id(), r.target(), r.target(), false));
            }
            case null, default -> {}
          }
        }
        case Role.Ends e -> {
          if (!(item.get(e.key()).orElse(null) instanceof Many m)) continue;
          for (int i = 0; i < m.values().size(); i++) {
            if (!(m.values().get(i) instanceof Struct s)) continue;
            if (i == 0 && e.firstIsOwner()) {
              if (item.ownerId() != null)
                ends.add(new End(e.id(), s.memberId(), item.ownerId(), true));
            } else if (s.fields().get(e.typeField()) instanceof Ref r)
              ends.add(new End(e.id(), s.memberId(), r.target(), false));
            // A list-valued endpoint field is a feature chain: the end is its last feature.
            else if (s.fields().get(e.typeField()) instanceof Many chain
                && !chain.values().isEmpty()
                && chain.values().getLast() instanceof Ref r)
              ends.add(new End(e.id(), s.memberId(), r.target(), false));
          }
        }
      }
    }
    return ends;
  }

  public static Projection project(ProfileEnvironment env, Item item) {
    var ends = ends(env, item);
    return ends.size() == 2
        ? new Projection.Edge(ends.get(0), ends.get(1))
        : new Projection.Hub(ends);
  }

  /**
   * Changes the source of an owner-bound connection: the item moves to the new owner, and an
   * owner-derived end follows without any stored field being rewritten (ADR 0009 retargeting).
   */
  public static Item retargetSource(Item item, UUID newSource) {
    return item.withOwner(newSource, item.ownerRole());
  }

  /**
   * True if an item of {@code candidate} may be the endpoint of role {@code roleId} of a {@code
   * connection}. Palettes, connection previews, recipe inputs and validation use the same rule.
   */
  public static boolean eligible(
      ProfileEnvironment env, StereotypeId connection, String roleId, StereotypeId candidate) {
    return env.role(connection, roleId)
        .map(r -> env.isAnyOf(candidate, env.roleTargets(connection, r)))
        .orElse(false);
  }
}
