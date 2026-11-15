package dev.architect.commands.generic;

import dev.architect.model.Point;
import dev.architect.model.generic.EdgeView;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Shows a connection on a diagram as its projection (ADR 0011 §4): two resolved ends become one
 * line from the presentation's source role to its target role, other counts a hub with one spoke
 * per end. Each end is attached to a view of its endpoint on the diagram (a node view, else an edge
 * view for relationships between relationships); an endpoint without a view is rejected with {@code
 * EDGE_ENDPOINT_MISSING}.
 */
public record AddEdge(UUID id, UUID diagram, UUID item, String presentation) implements Edit {
  public AddEdge {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(item);
  }

  public AddEdge(UUID diagram, UUID item) {
    this(null, diagram, item, null);
  }

  @Override
  public void execute(EditScope scope) {
    var edge = project(scope, diagram, item, presentation, scope.claim(id));
    scope.put(edge);
    scope.created(edge.id());
  }

  static EdgeView project(EditScope scope, UUID diagram, UUID item, String presentation, UUID id) {
    var d = scope.requireGraphical(diagram);
    var connection = scope.requireShown(item);
    var env = scope.env();
    if (!env.isConnection(connection.stereotype()))
      throw Reject.of(Reject.NOT_A_CONNECTION, connection.stereotype() + " has no roles", item);
    var chosen = presentation;
    if (chosen == null) {
      var allowed = env.diagramType(d.type()).map(DiagramType::presentations).orElse(List.of());
      chosen =
          env.presentations(connection.stereotype()).stream()
              .filter(n -> n instanceof Notation.Edge && allowed.contains(n.id()))
              .map(Notation::id)
              .findFirst()
              .orElseThrow(
                  () ->
                      Reject.of(
                          Reject.NO_PRESENTATION,
                          "No line presentation of " + connection.stereotype() + " on this diagram",
                          item));
    }
    var line = env.notation(chosen).orElse(null) instanceof Notation.Edge e ? e : null;
    var resolved = new ArrayList<>(Connections.ends(env, connection));
    boolean hub = resolved.size() != 2;
    if (!hub && line != null && line.sourceRole() != null) {
      resolved.sort(Comparator.comparing(end -> end.role().equals(line.sourceRole()) ? 0 : 1));
    }
    var ends = new ArrayList<EdgeView.End>();
    var centres = new ArrayList<Point>();
    for (var end : resolved) {
      var view =
          Support.viewOf(scope.snapshot(), diagram, end.target())
              .orElseThrow(
                  () ->
                      Reject.of(
                          Reject.EDGE_ENDPOINT_MISSING,
                          "The " + end.role() + " end has no view on this diagram",
                          end.target()));
      ends.add(new EdgeView.End(view, end.role(), end.memberId()));
      var node = scope.snapshot().nodes().get(view);
      if (node != null)
        centres.add(
            new Point(
                node.bounds().x().add(node.bounds().width().divide(BigDecimal.TWO)),
                node.bounds().y().add(node.bounds().height().divide(BigDecimal.TWO))));
    }
    Point centre = null;
    if (hub) {
      var x = BigDecimal.ZERO;
      var y = BigDecimal.ZERO;
      for (var c : centres) {
        x = x.add(c.x());
        y = y.add(c.y());
      }
      var n = BigDecimal.valueOf(Math.max(1, centres.size()));
      centre =
          new Point(x.divide(n, 2, RoundingMode.HALF_EVEN), y.divide(n, 2, RoundingMode.HALF_EVEN));
    }
    return new EdgeView(id, diagram, item, chosen, ends, List.of(), centre, null, null);
  }

  @Override
  public String label() {
    return "Show on diagram";
  }
}
