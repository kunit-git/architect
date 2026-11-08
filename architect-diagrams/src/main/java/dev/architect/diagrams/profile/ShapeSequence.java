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
 * second, in its item's order among its owner's members. There are no fragments, gates, activation
 * bars, creation or destruction.
 */
public final class ShapeSequence implements SequenceSemantics {
  private final Snapshot snapshot;
  private final ProfileEnvironment env;
  private final Set<UUID> lifelineItems = new HashSet<>();
  private final Set<UUID> lifelineViews = new HashSet<>();
  private final Map<UUID, UUID> sender = new HashMap<>();
  private final Map<UUID, UUID> receiver = new HashMap<>();

  public ShapeSequence(SceneLayout.Input input) {
    this.snapshot = input.snapshot();
    this.env = snapshot.environment();
    var itemOfView = new HashMap<UUID, UUID>();
    for (var n : input.nodes())
      if (lifeline(n)) {
        lifelineItems.add(n.itemId());
        lifelineViews.add(n.id());
        itemOfView.put(n.id(), n.itemId());
      }
    if (input.diagram() == null) return;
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
    return drawn && lifelineItems.contains(item.id()) ? Kind.LIFELINE : Kind.OTHER;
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

  @Override
  public UUID senderView(EdgeView edge) {
    return edge.ends().getFirst().viewId();
  }

  @Override
  public UUID receiverView(EdgeView edge) {
    return edge.ends().size() < 2 ? null : edge.ends().get(1).viewId();
  }

  @Override
  public UUID interactionOfLifeline(Item lifeline) {
    return lifeline.ownerId();
  }

  @Override
  public Optional<UUID> interactionOf(UUID element) {
    if (lifelineItems.contains(element)) return item(element).map(Item::ownerId);
    var from = sender.get(element);
    return from == null ? Optional.empty() : item(from).map(Item::ownerId);
  }

  @Override
  public List<Item> fragments(UUID owner) {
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
  public List<Item> messages(UUID owner) {
    return fragments(owner);
  }

  @Override
  public boolean movable(Item item) {
    return true;
  }
}
