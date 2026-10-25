package dev.architect.model;

import java.util.*;

/**
 * Which node views may be drawn inside which (format v1, node view {@code parentId}). A view may be
 * nested in a view of an element that contains its element: an owner, directly or through enclosing
 * owners, or for an activity node the element responsible for it (its lane) and the partition it is
 * in and that partition's enclosing partitions. Ports are never nested: they sit on their
 * component's boundary in the component view's frame (ADR 0006). Sequence diagrams derive their
 * layout and have no nested views.
 */
public final class ViewNesting {
  private ViewNesting() {}

  /** Whether views on a diagram of {@code kind} may be nested. */
  public static boolean allowed(DiagramKind kind) {
    return kind != DiagramKind.SEQUENCE_DIAGRAM;
  }

  /**
   * The elements whose views may contain a view of {@code child}, innermost first: the element
   * responsible for it, the partitions it is in, then its owners up to the model root. Empty for
   * ports.
   */
  public static Set<UUID> containers(ComponentRules.Lookup model, Element child) {
    if (child instanceof UmlPort) return new LinkedHashSet<>();
    return containers(
        model, child.ownerId(), Activities.partition(child), Activities.responsible(child));
  }

  /**
   * The containers of an element owned by {@code ownerId} and, for an activity node, in partition
   * {@code partitionId} (null for none): also for an element still to be created.
   */
  public static Set<UUID> containers(ComponentRules.Lookup model, UUID ownerId, UUID partitionId) {
    return containers(model, ownerId, partitionId, null);
  }

  /**
   * The containers of an element owned by {@code ownerId}, in partition {@code partitionId} and the
   * lane of {@code responsibleId} (null for none): also for an element still to be created.
   */
  public static Set<UUID> containers(
      ComponentRules.Lookup model, UUID ownerId, UUID partitionId, UUID responsibleId) {
    var out = new LinkedHashSet<UUID>();
    if (responsibleId != null) out.add(responsibleId);
    var current = partitionId == null ? null : model.element(partitionId).orElse(null);
    while (current instanceof ActivityPartition p && out.add(p.id()))
      current = model.element(p.ownerId()).orElse(null);
    for (var id = ownerId; id != null && out.add(id); )
      id = model.element(id).map(Element::ownerId).orElse(null);
    return out;
  }

  /**
   * The elements whose views belong directly inside a view of {@code container}, in tree order:
   * those it is the innermost container of ({@link #containers}) and that can be shown as nodes.
   * Lanes (objects, classes, components and actors) and partitions hold the activity nodes in them;
   * the activity holds the others.
   */
  public static List<Element> contents(ComponentRules.Lookup model, Element container) {
    var candidates = new ArrayList<>(model.children(container.id()));
    if (UmlRules.LANE_KINDS.contains(container.kind()))
      candidates.addAll(model.referrers(container.id(), "responsibleId"));
    if (container instanceof ActivityPartition)
      Activities.activityOf(model, container.id())
          .ifPresent(
              activity ->
                  model.children(activity).stream()
                      .filter(e -> container.id().equals(Activities.partition(e)))
                      .forEach(candidates::add));
    return candidates.stream()
        .filter(e -> UmlRules.NODE_ELEMENTS.contains(e.kind()))
        .filter(
            e -> {
              var containers = containers(model, e);
              return !containers.isEmpty() && containers.iterator().next().equals(container.id());
            })
        .distinct()
        .sorted(ModelSnapshot.TREE_ORDER)
        .toList();
  }

  /** Whether a view of {@code child} may be nested in a view of {@code container}. */
  public static boolean canNest(ComponentRules.Lookup model, Element child, Element container) {
    return UmlRules.NODE_ELEMENTS.contains(container.kind())
        && containers(model, child).contains(container.id());
  }
}
