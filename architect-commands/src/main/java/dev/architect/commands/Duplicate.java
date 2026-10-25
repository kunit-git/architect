package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Copies an element (or diagram) with everything it owns. Copy rules:
 *
 * <ul>
 *   <li>The copy set is the source, its owned descendants (with the messages among the fragments of
 *       a copied interaction or operand), the diagrams any of them owns and those diagrams' views.
 *       Every copied record and association end gets a new ID.
 *   <li>References to elements inside the copy set are remapped to the copies; references to
 *       elements outside it are kept. Relationships are owned by their source (ADR 0009), so a
 *       copied class keeps its outgoing generalizations, dependencies and associations to the same
 *       targets, and a copied package's internal relationships connect the copies. A copied
 *       stereotype application keeps its stereotype unless that was copied too, and its tagged
 *       values follow copied tag definitions.
 *   <li>Relationships into the copy set from outside it are not copied (for example an association
 *       from another class to a copied class).
 *   <li>Copied views show the copied element when it was copied, otherwise the same element. A
 *       copied edge view whose endpoints no longer show its relationship's ends is left out.
 *   <li>The copy's root goes to {@code targetOwnerId} (null: the source's owner). If a sibling of
 *       the same kind already has its name, the root is named "name copy", "name copy 2", … An
 *       ordered root is placed right after the source when it stays with the same owner, else at
 *       the end. Descendants keep their names and order keys.
 * </ul>
 *
 * @param copyId the ID of the copy's root, or null to generate one; it is reported by {@link
 *     CommitResult#created()}, and lets one transaction refer to the copy (for example to show it
 *     on a diagram)
 */
public record Duplicate(UUID sourceId, UUID targetOwnerId, UUID copyId) implements Command {
  /** The extension holding an imported element's external identity (architect-interchange). */
  static final String INTERCHANGE_KEY = "architect:interchange";

  public Duplicate {
    Objects.requireNonNull(sourceId);
  }

  public Duplicate(UUID sourceId, UUID targetOwnerId) {
    this(sourceId, targetOwnerId, null);
  }

  private UUID rootId(EditContext ctx) {
    if (copyId == null) return ctx.newId();
    if (ctx.inUse(copyId))
      throw reject(DUPLICATE_ID, "ID " + copyId + " is already in use", copyId);
    return copyId;
  }

  @Override
  public void execute(EditContext ctx) {
    if (ctx.diagram(sourceId).isPresent()) {
      duplicateDiagram(ctx, ctx.diagram(sourceId).get());
      return;
    }
    var source = ctx.requireElement(sourceId);
    if (source instanceof UmlModel)
      throw reject(ROOT_IMMUTABLE, "The model root cannot be duplicated", sourceId);
    var ownerId = targetOwnerId == null ? source.ownerId() : targetOwnerId;
    var owner = ctx.requireElement(ownerId);
    CommandSupport.checkOwner(owner, source.kind(), sourceId);

    // Collect from the current state before adding anything, so copying into the source's own
    // subtree terminates and copies only the original content.
    var elements = new ArrayList<Element>();
    var visited = new HashSet<UUID>();
    collect(ctx, source, elements, visited);
    // Messages are owned by their source lifeline (ADR 0009): a copied interaction or operand also
    // copies the messages among its fragments.
    for (int i = 0; i < elements.size(); i++)
      for (var fragment : ctx.siblings(elements.get(i).id(), ElementKind.MESSAGE))
        if (fragment instanceof Message && !visited.contains(fragment.id()))
          collect(ctx, fragment, elements, visited);
    var diagrams = new ArrayList<Diagram>();
    for (var e : elements) diagrams.addAll(ctx.diagramsOwnedBy(e.id()));

    var ids = new HashMap<UUID, UUID>();
    ids.put(source.id(), rootId(ctx));
    for (var e : elements) if (e != source) ids.put(e.id(), ctx.newId());
    for (var d : diagrams) ids.put(d.id(), ctx.newId());
    var rootId = ids.get(sourceId);

    for (var e : elements) {
      var copy = ElementProperties.withId(e, ids.get(e.id()));
      copy =
          e == source
              ? ElementProperties.withOwner(copy, ownerId)
              : ElementProperties.withOwner(copy, ids.getOrDefault(e.ownerId(), e.ownerId()));
      for (var ref : e.references())
        if (ids.containsKey(ref.targetId()))
          copy = ElementProperties.withReference(copy, ref.field(), ids.get(ref.targetId()));
      if (copy instanceof Association a)
        copy = ElementProperties.withEndIds(a, ctx.newId(), ctx.newId());
      // A copy is a new element, not the one an XMI file names (ADR 0008 §6).
      if (copy.extensions().values().containsKey(INTERCHANGE_KEY)) {
        var values = new TreeMap<>(copy.extensions().values());
        values.remove(INTERCHANGE_KEY);
        copy = ElementProperties.withExtensions(copy, Extensions.of(values));
      }
      if (e == source) copy = placeRoot(ctx, source, copy, ownerId);
      ctx.put(copy);
    }
    for (var d : diagrams)
      copyDiagram(ctx, d, ids.get(d.id()), ids.get(d.ownerId()), d.name(), ids);
    ctx.created(rootId);
  }

  private Element placeRoot(EditContext ctx, Element source, Element copy, UUID ownerId) {
    // A message is not a namespace member: a copy keeps its name (pay() is sent again).
    if (UmlRules.hasName(source.kind()) && source.kind() != ElementKind.MESSAGE) {
      var name = (String) ElementProperties.get(source, "name");
      if (!name.isEmpty()) {
        var taken = new HashSet<String>();
        for (var sibling : ctx.siblings(ownerId, source.kind()))
          if (sibling.kind() == source.kind())
            taken.add((String) ElementProperties.get(sibling, "name"));
        copy = ElementProperties.with(copy, "name", CommandSupport.uniqueCopyName(name, taken));
      }
    }
    if (copy instanceof Element.Ordered ordered) {
      var scope = ordered.orderScope();
      var placement =
          scope.equals(((Element.Ordered) source).orderScope())
              ? Placement.after(sourceId)
              : Placement.END;
      copy =
          ElementProperties.withOrder(
              copy, CommandSupport.orderKey(ctx, scope, source.kind(), placement, copy.id()));
    }
    return copy;
  }

  /** Adds {@code root} and its owned descendants, rejecting an ownership cycle. */
  private static void collect(
      EditContext ctx, Element root, List<Element> elements, Set<UUID> visited) {
    var queue = new ArrayDeque<Element>(List.of(root));
    while (!queue.isEmpty()) {
      var e = queue.poll();
      if (!visited.add(e.id()))
        throw reject(
            OWNERSHIP_CYCLE, "Cannot duplicate a subtree containing an ownership cycle", e.id());
      elements.add(e);
      queue.addAll(ctx.children(e.id()));
    }
  }

  private void duplicateDiagram(EditContext ctx, Diagram d) {
    var ownerId = targetOwnerId == null ? d.ownerId() : targetOwnerId;
    var owner = ctx.requireElement(ownerId);
    if (!UmlRules.DIAGRAM_OWNERS.contains(owner.kind()))
      throw reject(
          INVALID_OWNER_KIND,
          "A diagram cannot be owned by a " + owner.kind().jsonName(),
          sourceId);
    var taken = new HashSet<String>();
    for (var sibling : ctx.diagramsOwnedBy(ownerId)) taken.add(sibling.name());
    var diagramCopyId = rootId(ctx);
    copyDiagram(
        ctx, d, diagramCopyId, ownerId, CommandSupport.uniqueCopyName(d.name(), taken), Map.of());
    ctx.created(diagramCopyId);
  }

  private void copyDiagram(
      EditContext ctx, Diagram d, UUID copyId, UUID ownerId, String name, Map<UUID, UUID> ids) {
    ctx.put(new Diagram(copyId, ownerId, d.kind(), name, d.documentation(), d.extensions()));
    var viewIds = new HashMap<UUID, UUID>();
    var viewList = ctx.diagramViews(d.id());
    for (var viewId : viewList) viewIds.put(viewId, ctx.newId());
    for (var viewId : viewList)
      ctx.node(viewId)
          .ifPresent(
              n ->
                  ctx.put(
                      new DiagramNode(
                          viewIds.get(n.id()),
                          copyId,
                          ids.getOrDefault(n.elementId(), n.elementId()),
                          n.parentId() == null ? null : viewIds.get(n.parentId()),
                          n.x(),
                          n.y(),
                          n.width(),
                          n.height(),
                          n.style(),
                          n.extensions())));
    for (var viewId : viewList)
      ctx.edge(viewId)
          .ifPresent(
              e -> {
                if (!viewIds.containsKey(e.sourceId()) || !viewIds.containsKey(e.targetId()))
                  return;
                var copy =
                    new DiagramEdge(
                        viewIds.get(e.id()),
                        copyId,
                        ids.getOrDefault(e.elementId(), e.elementId()),
                        viewIds.get(e.sourceId()),
                        viewIds.get(e.targetId()),
                        e.points(),
                        e.style(),
                        e.extensions());
                var relationship = ctx.element(copy.elementId()).orElse(null);
                if (relationship != null && CommandSupport.edgeMatches(ctx, copy, relationship))
                  ctx.put(copy);
              });
  }

  @Override
  public String label() {
    return "Duplicate";
  }
}
