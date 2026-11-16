package dev.architect.diagrams.profile;

import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.Notation;
import dev.architect.profiles.Ordering;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * The interactions of a profile that declares the {@code sequence} layout, read from the diagram
 * alone: a node view drawn with the {@code lifeline} shape is a lifeline of the interaction that
 * owns its item; an edge view between two lifeline views is a message from its first end to its
 * second, in its item's order among its owner's members. A shape nested in a lifeline view is an
 * occurrence on that lifeline (a SysML event occurrence): a message whose end is drawn there runs
 * from or to that lifeline, and the occurrence is drawn as a point on the lifeline at the row of
 * the first such message, else in its own row. There are no fragments, gates, creation or
 * destruction.
 */
public final class ShapeSequence implements SequenceSemantics {
  private final Snapshot snapshot;
  private final ProfileEnvironment env;
  private final Set<UUID> lifelineItems = new HashSet<>();
  private final Set<UUID> lifelineViews = new HashSet<>();
  private final Map<UUID, UUID> sender = new HashMap<>();
  private final Map<UUID, UUID> receiver = new HashMap<>();

  /** Occurrence items drawn in a lifeline: their lifeline item, and the view of that lifeline. */
  private final Map<UUID, UUID> occurrenceLifeline = new HashMap<>();

  private final Map<UUID, UUID> lifelineViewOf = new HashMap<>();

  /** The message an occurrence is an end of, the first in edge order. */
  private final Map<UUID, UUID> occurrenceMessage = new HashMap<>();

  public ShapeSequence(SceneLayout.Input input) {
    this.snapshot = input.snapshot();
    this.env = snapshot.environment();
    // The lifeline item a view stands for: its own, or that of the lifeline it is drawn in.
    var itemOfView = new HashMap<UUID, UUID>();
    for (var n : input.nodes())
      if (lifeline(n)) {
        lifelineItems.add(n.itemId());
        lifelineViews.add(n.id());
        itemOfView.put(n.id(), n.itemId());
      }
    for (var n : input.nodes())
      if (!lifelineViews.contains(n.id())
          && n.parentId() != null
          && lifelineViews.contains(n.parentId())) {
        var lifeline = itemOfView.get(n.parentId());
        itemOfView.put(n.id(), lifeline);
        lifelineViewOf.put(n.id(), n.parentId());
        occurrenceLifeline.putIfAbsent(n.itemId(), lifeline);
      }
    if (input.diagram() == null) return;
    var views = new HashMap<UUID, NodeView>();
    for (var n : input.nodes()) views.put(n.id(), n);
    snapshot.edges().values().stream()
        .filter(e -> e.diagramId().equals(input.diagram().id()) && e.ends().size() == 2)
        .sorted(Comparator.comparing(EdgeView::id))
        .forEach(
            e -> {
              var from = itemOfView.get(e.ends().get(0).viewId());
              var to = itemOfView.get(e.ends().get(1).viewId());
              if (from == null || to == null || sender.containsKey(e.itemId())) return;
              sender.put(e.itemId(), from);
              receiver.put(e.itemId(), to);
              for (var end : e.ends()) {
                var v = views.get(end.viewId());
                if (v != null && lifelineViewOf.containsKey(v.id()))
                  occurrenceMessage.putIfAbsent(v.itemId(), e.itemId());
              }
            });
  }

  private boolean lifeline(NodeView view) {
    return env.notation(view.presentation()).orElse(null) instanceof Notation.Node node
        && node.shape() == Notation.Shape.LIFELINE;
  }

  @Override
  public Optional<Item> item(UUID id) {
    return id == null ? Optional.empty() : snapshot.item(id);
  }

  @Override
  public Kind kind(Item item, NodeView view) {
    boolean drawn = view != null ? lifelineViews.contains(view.id()) : true;
    if (drawn && lifelineItems.contains(item.id())) return Kind.LIFELINE;
    return occurrenceLifeline.containsKey(item.id()) ? Kind.EXECUTION : Kind.OTHER;
  }

  @Override
  public boolean isMessage(Item item) {
    return item != null && sender.containsKey(item.id());
  }

  @Override
  public UUID sender(Item message) {
    return sender.get(message.id());
  }

  @Override
  public UUID receiver(Item message) {
    return receiver.get(message.id());
  }

  /** A message end drawn on an occurrence is routed from its lifeline. */
  @Override
  public UUID senderView(EdgeView edge) {
    var v = edge.ends().getFirst().viewId();
    return lifelineViewOf.getOrDefault(v, v);
  }

  @Override
  public UUID receiverView(EdgeView edge) {
    if (edge.ends().size() < 2) return null;
    var v = edge.ends().get(1).viewId();
    return lifelineViewOf.getOrDefault(v, v);
  }

  @Override
  public UUID lifelineOf(Item occurrence) {
    return occurrenceLifeline.get(occurrence.id());
  }

  @Override
  public UUID start(Item occurrence) {
    return occurrenceMessage.get(occurrence.id());
  }

  @Override
  public UUID finish(Item occurrence) {
    return occurrenceMessage.get(occurrence.id());
  }

  @Override
  public boolean point(Item occurrence) {
    return occurrenceLifeline.containsKey(occurrence.id());
  }

  @Override
  public UUID interactionOfLifeline(Item lifeline) {
    return lifeline.ownerId();
  }

  @Override
  public Optional<UUID> interactionOf(UUID element) {
    if (lifelineItems.contains(element)) return item(element).map(Item::ownerId);
    var lifeline = occurrenceLifeline.get(element);
    if (lifeline != null) return item(lifeline).map(Item::ownerId);
    var from = sender.get(element);
    return from == null ? Optional.empty() : item(from).map(Item::ownerId);
  }

  /** The messages of an interaction, then the occurrences on its lifelines. */
  @Override
  public List<Item> fragments(UUID owner) {
    var out = messages(owner);
    var occurrences = new ArrayList<Item>();
    for (var entry : occurrenceLifeline.entrySet()) {
      var lifeline = item(entry.getValue()).orElse(null);
      if (lifeline != null && owner.equals(lifeline.ownerId()))
        item(entry.getKey()).ifPresent(occurrences::add);
    }
    occurrences.sort(Ordering.ORDER);
    out.addAll(occurrences);
    return out;
  }

  @Override
  public List<Item> messages(UUID owner) {
    var out = new ArrayList<Item>();
    for (var entry : sender.entrySet()) {
      var lifeline = item(entry.getValue()).orElse(null);
      if (lifeline != null && owner.equals(lifeline.ownerId()))
        item(entry.getKey()).ifPresent(out::add);
    }
    out.sort(Ordering.ORDER);
    return out;
  }

  @Override
  public boolean movable(Item item) {
    return true;
  }
}
