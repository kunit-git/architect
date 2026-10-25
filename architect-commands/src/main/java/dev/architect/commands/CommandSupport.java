package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/** Rules shared by several commands. */
final class CommandSupport {
  private CommandSupport() {}

  /** Rejects an owner that may not own an element of {@code kind}. */
  static void checkOwner(Element owner, ElementKind kind, UUID childId) {
    if (!UmlRules.canOwn(owner.kind(), kind))
      throw reject(
          INVALID_OWNER_KIND,
          "A "
              + kind.jsonName()
              + " cannot be owned by a "
              + owner.kind().jsonName()
              + "; allowed owners: "
              + UmlRules.allowedOwners(kind).stream().map(ElementKind::jsonName).toList(),
          childId,
          owner.id());
  }

  /** Rejects moving an element into itself or one of its descendants. */
  static void checkNoCycle(EditContext ctx, UUID id, UUID newOwnerId) {
    if (ctx.isWithin(newOwnerId, id))
      throw reject(
          OWNERSHIP_CYCLE,
          "An element cannot be moved into itself or one of its descendants",
          id,
          newOwnerId);
  }

  /** Checks every reference on creation or after changing an owner. */
  static void checkReferences(EditContext ctx, Element e) {
    for (var ref : e.references()) checkReference(ctx, e, ref);
  }

  /** Checks only the edited field, allowing unrelated existing reference errors to be repaired. */
  static void checkReference(EditContext ctx, Element e, String field) {
    for (var ref : e.references()) if (ref.field().equals(field)) checkReference(ctx, e, ref);
  }

  private static void checkReference(EditContext ctx, Element e, Element.Reference ref) {
    var target =
        ctx.element(ref.targetId())
            .orElseThrow(
                () ->
                    reject(
                        NOT_FOUND,
                        "Reference " + ref.field() + " names missing element " + ref.targetId(),
                        e.id(),
                        ref.targetId()));
    var owner = e.ownerId() == null ? null : ctx.element(e.ownerId()).orElse(null);
    var allowed =
        UmlRules.referenceTargets(e.kind(), ref.field(), owner == null ? null : owner.kind());
    if (!allowed.contains(target.kind()))
      throw reject(
          INVALID_REFERENCE_KIND,
          e.kind().jsonName()
              + " "
              + ref.field()
              + " cannot refer to a "
              + target.kind().jsonName()
              + "; allowed: "
              + allowed.stream().map(ElementKind::jsonName).sorted().toList(),
          e.id(),
          target.id());
  }

  /**
   * The order key for an ordered element of {@code kind} placed among the current siblings under
   * {@code ownerId}, ignoring {@code movingId} itself.
   */
  static OrderKey orderKey(
      EditContext ctx, UUID ownerId, ElementKind kind, Placement placement, UUID movingId) {
    var siblings =
        ctx.siblings(ownerId, kind).stream().filter(e -> !e.id().equals(movingId)).toList();
    OrderKey before = null, after = null;
    switch (placement.anchor()) {
      case START -> after = siblings.isEmpty() ? null : key(siblings.getFirst());
      case END -> before = siblings.isEmpty() ? null : key(siblings.getLast());
      case BEFORE, AFTER -> {
        int index = -1;
        for (int i = 0; i < siblings.size(); i++)
          if (siblings.get(i).id().equals(placement.siblingId())) index = i;
        if (index < 0)
          throw reject(
              INVALID_PLACEMENT,
              "Placement sibling "
                  + placement.siblingId()
                  + " is not a "
                  + kind.jsonName()
                  + " of the target owner",
              placement.siblingId());
        if (placement.anchor() == Placement.Anchor.BEFORE) {
          before = index == 0 ? null : key(siblings.get(index - 1));
          after = key(siblings.get(index));
        } else {
          before = key(siblings.get(index));
          after = index + 1 < siblings.size() ? key(siblings.get(index + 1)) : null;
        }
      }
    }
    if (before != null && after != null && before.compareTo(after) >= 0)
      throw reject(
          ORDER_KEYS_NEED_REBALANCE,
          "Siblings share order key "
              + before
              + " (for example after a merge); rebalance the "
              + kind.jsonName()
              + " order of this owner first",
          ownerId);
    return OrderKey.between(before, after);
  }

  private static OrderKey key(Element e) {
    return ((Element.Ordered) e).order();
  }

  static void requireEndPlacement(Element e, Placement placement) {
    if (!UmlRules.isOrdered(e.kind()) && placement != null && placement != Placement.END)
      throw reject(
          INVALID_PLACEMENT,
          e.kind().jsonName() + " elements are unordered; only END placement applies",
          e.id());
  }

  /**
   * Removes edge views of a relationship whose endpoints no longer show the relationship's ends
   * (after one of its ends changed). Views are presentation; the consequence is part of the same
   * transaction and visible in its delta.
   */
  static void dropStaleEdges(EditContext ctx, UUID relationshipId) {
    var relationship = ctx.element(relationshipId).orElse(null);
    for (var viewId : ctx.views(relationshipId))
      ctx.edge(viewId)
          .filter(edge -> relationship == null || !edgeMatches(ctx, edge, relationship))
          .ifPresent(edge -> ctx.removeView(edge.id()));
  }

  static boolean edgeMatches(EditContext ctx, DiagramEdge edge, Element relationship) {
    var source = ctx.node(edge.sourceId()).orElse(null);
    var target = ctx.node(edge.targetId()).orElse(null);
    if (source == null || target == null) return false;
    var ends = UmlRules.relationshipEnds(relationship);
    var actual = List.of(source.elementId(), target.elementId());
    return ends.equals(actual)
        || (UmlRules.isUndirected(relationship.kind()) && ends.equals(actual.reversed()));
  }

  /** {@code name}, or "name copy", "name copy 2", … — the first not in {@code taken}. */
  static String uniqueCopyName(String name, Set<String> taken) {
    if (!taken.contains(name)) return name;
    var candidate = name + " copy";
    for (int n = 2; taken.contains(candidate); n++) candidate = name + " copy " + n;
    return candidate;
  }

  /** Computes what deleting {@code ids} (elements, diagrams or views) removes and changes. */
  static DeletionImpact deletionImpact(EditContext ctx, Collection<UUID> ids) {
    var elements = new TreeSet<UUID>();
    var diagrams = new TreeSet<UUID>();
    var views = new TreeSet<UUID>();
    var queue = new ArrayDeque<UUID>();
    for (var id : new TreeSet<>(ids)) {
      if (ctx.element(id).isPresent()) {
        if (ctx.element(id).get() instanceof UmlModel)
          throw reject(ROOT_IMMUTABLE, "The model root cannot be deleted", id);
        queue.add(id);
      } else if (ctx.diagram(id).isPresent()) diagrams.add(id);
      else if (ctx.node(id).isPresent() || ctx.edge(id).isPresent()) views.add(id);
      else throw reject(NOT_FOUND, "Nothing to delete has ID " + id, id);
    }
    // Owned descendants, incident relationships (those with the element as an end) and
    // applications of deleted stereotypes, to a fixed point.
    while (!queue.isEmpty()) {
      var id = queue.poll();
      if (!elements.add(id)) continue;
      for (var child : ctx.children(id)) queue.add(child.id());
      for (var usage : ctx.incoming(id)) {
        var source = ctx.element(usage.sourceId()).orElseThrow();
        if (UmlRules.deletedWith(source, id)) queue.add(usage.sourceId());
      }
    }
    // References from surviving elements are optional (types, an extend's extension point, tagged
    // values of deleted tag definitions); they are cleared.
    var cleared = new TreeSet<ModelIndex.Usage>();
    for (var id : elements)
      for (var usage : ctx.incoming(id))
        if (!elements.contains(usage.sourceId())) cleared.add(usage);
    for (var id : elements) {
      for (var diagram : ctx.diagramsOwnedBy(id)) diagrams.add(diagram.id());
      views.addAll(ctx.views(id));
    }
    for (var diagram : diagrams) views.addAll(ctx.diagramViews(diagram));
    // A port is drawn on its component (ADR 0006): removing a component view removes the ports
    // attached to it, and every port view of that component once none of its views remain there.
    for (var view : List.copyOf(views)) {
      var node = ctx.node(view).orElse(null);
      if (node == null || !(ctx.element(node.elementId()).orElse(null) instanceof UmlComponent))
        continue;
      ViewSupport.attachedPorts(ctx, node).forEach(p -> views.add(p.id()));
      var hosts = ViewSupport.sameDiagramNodes(ctx, node.diagramId(), node.elementId());
      if (!hosts.stream().allMatch(h -> views.contains(h.id()))) continue;
      for (var child : ctx.children(node.elementId()))
        if (child instanceof UmlPort)
          ViewSupport.sameDiagramNodes(ctx, node.diagramId(), child.id())
              .forEach(p -> views.add(p.id()));
    }
    // Views nested in a removed view are drawn inside it and are removed with it.
    for (var view : List.copyOf(views))
      ctx.node(view).ifPresent(node -> views.addAll(ViewSupport.descendants(ctx, node)));
    for (var view : List.copyOf(views)) views.addAll(ctx.edgesAt(view));
    return new DeletionImpact(new TreeSet<>(ids), elements, List.copyOf(cleared), diagrams, views);
  }
}
