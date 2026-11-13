package dev.architect.desktop;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.Value;
import dev.architect.profiles.ValueType;
import dev.architect.profiles.model.Snapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

/**
 * Which diagram double-clicking an element on a diagram opens. The element leads to a diagram of
 * the same type that it owns, or, failing that, one owned by the target of one of its single-valued
 * references, in property order. So an activity opens its activity diagram and a call behavior
 * action opens the diagram of the activity it calls. Nothing here knows a stereotype: the
 * references come from the profile.
 */
final class DrillDown {
  private DrillDown() {}

  /**
   * The diagram that {@code itemId}, shown on diagram {@code from}, leads to; empty if none other
   * than {@code from}. Among several diagrams of one owner, the first by name and then ID.
   */
  static Optional<UUID> target(Snapshot snapshot, UUID itemId, UUID from) {
    var diagram = snapshot.diagrams().get(from);
    var item = itemId == null ? null : snapshot.item(itemId).orElse(null);
    if (diagram == null || item == null) return Optional.empty();
    var owners = new ArrayList<UUID>();
    owners.add(item.id());
    for (var property : snapshot.environment().properties(item.stereotype()))
      if (!property.many()
          && !property.derived()
          && property.type() instanceof ValueType.Reference
          && item.get(property.key()).orElse(null) instanceof Value.Ref ref)
        owners.add(ref.target());
    for (var owner : owners) {
      var found =
          snapshot.diagrams().values().stream()
              .filter(d -> owner.equals(d.ownerId()))
              .filter(d -> d.type().equals(diagram.type()) && !d.id().equals(from))
              .min(Comparator.comparing(Diagram::name).thenComparing(Diagram::id));
      if (found.isPresent()) return found.map(Diagram::id);
    }
    return Optional.empty();
  }
}
