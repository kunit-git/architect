package dev.architect.diagrams;

import dev.architect.model.*;
import java.util.*;

/**
 * Which relationships can be drawn on a diagram once some elements are shown: when the user adds an
 * element to a diagram, its relationships to elements already shown are added too, as in
 * established modeling tools. A relationship that already has an edge view on the diagram is never
 * proposed again.
 */
public final class Connections {
  /** An edge view to add: the relationship and the node views showing its source and target. */
  public record Proposal(UUID relationshipId, UUID sourceNodeId, UUID targetNodeId) {}

  private Connections() {}

  /**
   * Edges for the relationships of the elements shown by {@code newNodes} whose other end is shown
   * on the same diagram, ordered by relationship ID. When an end element has several views, the
   * newly added one is preferred, then the view with the smallest ID.
   *
   * @param nodes the diagram's node views by ID, including {@code newNodes}
   * @param existingEdgeRelationships relationships that already have an edge view on the diagram
   */
  public static List<Proposal> missingEdges(
      ModelSnapshot snapshot,
      ModelIndex index,
      Map<UUID, DiagramNode> nodes,
      Collection<UUID> newNodes,
      Set<UUID> existingEdgeRelationships) {
    var viewsByElement = new HashMap<UUID, List<UUID>>();
    for (var node : nodes.values())
      viewsByElement.computeIfAbsent(node.elementId(), k -> new ArrayList<>()).add(node.id());
    viewsByElement.values().forEach(Collections::sort);
    var preferred = new HashMap<UUID, UUID>();
    for (var id : new TreeSet<>(newNodes)) {
      var node = nodes.get(id);
      if (node != null) preferred.putIfAbsent(node.elementId(), id);
    }
    var relationships = new TreeSet<UUID>();
    for (var elementId : preferred.keySet()) {
      for (var usage : index.incoming(elementId))
        if (isRelationship(snapshot, usage.sourceId())) relationships.add(usage.sourceId());
      for (var child : index.children(elementId))
        if (isRelationship(snapshot, child)) relationships.add(child);
    }
    var out = new ArrayList<Proposal>();
    for (var id : relationships) {
      if (existingEdgeRelationships.contains(id)) continue;
      var ends = UmlRules.relationshipEnds(snapshot.elements().get(id));
      var source = view(ends.get(0), preferred, viewsByElement);
      var target = view(ends.get(1), preferred, viewsByElement);
      if (source != null && target != null) out.add(new Proposal(id, source, target));
    }
    return out;
  }

  private static boolean isRelationship(ModelSnapshot snapshot, UUID id) {
    var e = snapshot.elements().get(id);
    return e != null && e.kind().isRelationship();
  }

  private static UUID view(
      UUID elementId, Map<UUID, UUID> preferred, Map<UUID, List<UUID>> viewsByElement) {
    var p = preferred.get(elementId);
    if (p != null) return p;
    var views = viewsByElement.get(elementId);
    return views == null ? null : views.getFirst();
  }
}
