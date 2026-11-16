package dev.architect.commands.generic;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import java.util.*;

/**
 * Writes complete item records prepared outside the editor, such as a reviewed standard-file import
 * (docs/uml-design.md): each record either creates an item under an unused ID or replaces the
 * existing item of the same stereotype with that ID. The transaction is checked like any other, so
 * records that would add blocking problems reject the whole import and leave the model unchanged.
 * Edge views of a replaced connection are re-attached or removed when its ends changed.
 *
 * <p>Diagrams, node views and edge views (a standard file's diagram interchange) are written the
 * same way: each creates a diagram or view under an unused ID or replaces the one with that ID.
 * Nothing else on a replaced diagram is removed.
 *
 * <p>{@code deletions} (a text apply, or a re-import asked to replace) are deleted after the
 * records are written, with everything that depends on them ({@link DeleteItems}): a reference the
 * new records no longer hold does not restrict the deletion. A deleted item cannot also be a
 * record.
 */
public record ImportItems(
    String description,
    List<Item> records,
    List<Diagram> diagrams,
    List<NodeView> nodes,
    List<EdgeView> edges,
    Set<UUID> deletions)
    implements Edit {
  public ImportItems {
    Objects.requireNonNull(description);
    records = List.copyOf(records);
    diagrams = List.copyOf(diagrams);
    nodes = List.copyOf(nodes);
    edges = List.copyOf(edges);
    deletions = Collections.unmodifiableSortedSet(new TreeSet<>(deletions));
  }

  public ImportItems(
      String description,
      List<Item> records,
      List<Diagram> diagrams,
      List<NodeView> nodes,
      List<EdgeView> edges) {
    this(description, records, diagrams, nodes, edges, Set.of());
  }

  public ImportItems(String description, List<Item> records) {
    this(description, records, List.of(), List.of(), List.of(), Set.of());
  }

  /** Writes {@code records} and deletes {@code deletions}, in one edit. */
  public ImportItems(String description, List<Item> records, Set<UUID> deletions) {
    this(description, records, List.of(), List.of(), List.of(), deletions);
  }

  @Override
  public void execute(EditScope scope) {
    var seen = new HashSet<UUID>();
    var connections = new ArrayList<UUID>();
    for (var item : records) {
      if (!seen.add(item.id()))
        throw Reject.of(
            Reject.DUPLICATE_ID, "The import names item " + item.id() + " twice", item.id());
      scope.concrete(item.stereotype());
      if (item.id().equals(scope.snapshot().modelId()) || item.ownerId() == null)
        throw Reject.of(
            Reject.ROOT_IMMUTABLE, "An import cannot replace the model root", item.id());
      var existing = scope.item(item.id());
      if (existing.isPresent()) {
        if (!existing.get().stereotype().equals(item.stereotype()))
          throw Reject.of(
              Reject.INVALID_VALUE,
              "Item "
                  + item.id()
                  + " is a "
                  + existing.get().stereotype()
                  + ", not a "
                  + item.stereotype(),
              item.id());
        scope.put(item);
        if (scope.env().isConnection(item.stereotype())) connections.add(item.id());
      } else {
        if (scope.inUse(item.id()))
          throw Reject.of(Reject.DUPLICATE_ID, "ID " + item.id() + " is in use", item.id());
        for (var member : memberIds(item))
          if (scope.inUse(member))
            throw Reject.of(Reject.DUPLICATE_ID, "ID " + member + " is in use", item.id(), member);
        scope.put(item);
        scope.created(item.id());
      }
    }
    for (var c : connections) Support.repairEdges(scope, c);
    if (!deletions.isEmpty()) {
      for (var id : deletions)
        if (seen.contains(id))
          throw Reject.of(
              Reject.INVALID_VALUE, "The import both writes and deletes item " + id, id);
      new DeleteItems(deletions).execute(scope);
    }
    var snapshot = scope.snapshot();
    for (var d : diagrams) {
      if (!seen.add(d.id()))
        throw Reject.of(Reject.DUPLICATE_ID, "The import names " + d.id() + " twice", d.id());
      if (!snapshot.diagrams().containsKey(d.id()) && scope.inUse(d.id()))
        throw Reject.of(Reject.DUPLICATE_ID, "ID " + d.id() + " is in use", d.id());
      scope.put(d);
    }
    for (var n : nodes) {
      if (!seen.add(n.id()))
        throw Reject.of(Reject.DUPLICATE_ID, "The import names " + n.id() + " twice", n.id());
      if (!snapshot.nodes().containsKey(n.id()) && scope.inUse(n.id()))
        throw Reject.of(Reject.DUPLICATE_ID, "ID " + n.id() + " is in use", n.id());
      scope.put(n);
    }
    for (var e : edges) {
      if (!seen.add(e.id()))
        throw Reject.of(Reject.DUPLICATE_ID, "The import names " + e.id() + " twice", e.id());
      if (!snapshot.edges().containsKey(e.id()) && scope.inUse(e.id()))
        throw Reject.of(Reject.DUPLICATE_ID, "ID " + e.id() + " is in use", e.id());
      scope.put(e);
    }
  }

  private static List<UUID> memberIds(Item item) {
    var out = new ArrayList<UUID>();
    for (var v : item.values().values()) collect(v, out);
    return out;
  }

  private static void collect(Value v, List<UUID> out) {
    switch (v) {
      case Value.Struct s -> {
        if (s.memberId() != null) out.add(s.memberId());
        for (var f : s.fields().values()) collect(f, out);
      }
      case Value.Many m -> {
        for (var e : m.values()) collect(e, out);
      }
      default -> {}
    }
  }

  @Override
  public String label() {
    return description;
  }
}
