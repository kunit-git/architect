package dev.architect.commands.generic;

import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * Shows an item as a node on a diagram. Without a presentation the first node presentation of the
 * item's stereotype lineage that the diagram type allows is used; without a size, the
 * presentation's default size at {@code position} (or the origin if absent). {@code parent} draws
 * it inside another node view; that is presentation only and never changes the item's owner (ADR
 * 0011 §5). The item may belong to another model of the project (docs/projects.md): it is then
 * shown read-only and declared in the model's table of foreign references.
 */
public record AddNode(
    UUID id,
    UUID diagram,
    UUID item,
    String presentation,
    UUID parent,
    Bounds bounds,
    Point position)
    implements Edit {
  static final Bounds FALLBACK = Bounds.of(0, 0, 120, 60);

  public AddNode {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(item);
  }

  public AddNode(UUID diagram, UUID item, Bounds bounds) {
    this(null, diagram, item, null, null, bounds);
  }

  public AddNode(
      UUID id, UUID diagram, UUID item, String presentation, UUID parent, Bounds bounds) {
    this(id, diagram, item, presentation, parent, bounds, null);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireGraphical(diagram);
    var target = scope.requireShown(item);
    var env = scope.env();
    var chosen = presentation;
    if (chosen == null)
      chosen =
          defaultPresentation(env, env.diagramType(d.type()).orElse(null), target.stereotype())
              .map(Notation::id)
              .orElse(null);
    if (chosen == null) {
      if (scope.snapshot().isForeign(item)) chosen = NodeView.FOREIGN_REFERENCE;
      else
        throw Reject.of(
            Reject.NO_PRESENTATION,
            "No node presentation of " + target.stereotype() + " on this diagram",
            item);
    }
    var b = bounds;
    if (b == null) {
      var size =
          env.notation(chosen).orElse(null) instanceof Notation.Node n
              ? size(n)
              : new Notation.Size(FALLBACK.width(), FALLBACK.height());
      b =
          new Bounds(
              position == null ? BigDecimal.ZERO : position.x(),
              position == null ? BigDecimal.ZERO : position.y(),
              size.width(),
              size.height());
    }
    var view = new NodeView(scope.claim(id), diagram, item, chosen, parent, b, null, null);
    scope.put(view);
    scope.created(view.id());
  }

  /**
   * The node presentation a shape of {@code stereotype} gets on diagrams of {@code type} when none
   * is named: the first of its lineage, most specific first, that the type shows.
   */
  public static Optional<Notation.Node> defaultPresentation(
      ProfileEnvironment env, DiagramType type, StereotypeId stereotype) {
    var allowed = type == null ? List.<String>of() : type.presentations();
    return env.presentations(stereotype).stream()
        .filter(n -> n instanceof Notation.Node && allowed.contains(n.id()))
        .map(n -> (Notation.Node) n)
        .findFirst();
  }

  /** The presentation's default size, else its minimum, else 120 by 60. */
  public static Notation.Size size(Notation.Node n) {
    if (n.defaultSize() != null) return n.defaultSize();
    if (n.minimumSize() != null) return n.minimumSize();
    return new Notation.Size(FALLBACK.width(), FALLBACK.height());
  }

  @Override
  public String label() {
    return "Show on diagram";
  }
}
