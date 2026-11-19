package dev.architect.model.generic;

import dev.architect.model.Bounds;
import dev.architect.model.Extensions;
import dev.architect.model.Point;
import dev.architect.model.Style;
import java.util.*;

/**
 * A node view of an item on one diagram, drawn with one of its stereotype's node presentations.
 * {@code diagramId} is implied by the record's directory. {@code parentId} is the node view of the
 * same diagram this view is drawn inside; nesting is presentation only and never changes the item's
 * owner (ADR 0011 §5). Bounds are relative to the parent view when there is one. {@code labels}
 * keeps the text moved by hand (UB-S13), by key the offset from where it is drawn by default, so a
 * moved name follows its node; the only key is {@link #OUTSIDE}, the text drawn outside the shape.
 */
public record NodeView(
    UUID id,
    UUID diagramId,
    UUID itemId,
    String presentation,
    UUID parentId,
    Bounds bounds,
    Style style,
    Extensions extensions,
    SortedMap<String, Point> labels) {
  /** Built-in presentation for a read-only item from another model on a graphical diagram. */
  public static final String FOREIGN_REFERENCE = "org.architect:ForeignReference";

  /** The key of the text drawn outside a node's shape (a port's name) in {@link #labels}. */
  public static final String OUTSIDE = "outside";

  public NodeView {
    Objects.requireNonNull(id);
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(itemId);
    Objects.requireNonNull(presentation);
    Objects.requireNonNull(bounds);
    style = style == null ? Style.DEFAULT : style;
    extensions = extensions == null ? Extensions.NONE : extensions;
    if (id.equals(parentId)) throw new IllegalArgumentException("A view cannot be its own parent");
    labels = Collections.unmodifiableSortedMap(new TreeMap<>(labels == null ? Map.of() : labels));
    for (var key : labels.keySet())
      if (!OUTSIDE.equals(key))
        throw new IllegalArgumentException("No label " + key + " on a node view");
  }

  public NodeView(
      UUID id,
      UUID diagramId,
      UUID itemId,
      String presentation,
      UUID parentId,
      Bounds bounds,
      Style style,
      Extensions extensions) {
    this(id, diagramId, itemId, presentation, parentId, bounds, style, extensions, null);
  }

  public NodeView withBounds(Bounds b) {
    return new NodeView(
        id, diagramId, itemId, presentation, parentId, b, style, extensions, labels);
  }

  public NodeView withParent(UUID newParent, Bounds b) {
    return new NodeView(
        id, diagramId, itemId, presentation, newParent, b, style, extensions, labels);
  }

  public NodeView withPresentation(String newPresentation) {
    return new NodeView(
        id, diagramId, itemId, newPresentation, parentId, bounds, style, extensions, labels);
  }

  public NodeView withStyle(Style newStyle) {
    return new NodeView(
        id, diagramId, itemId, presentation, parentId, bounds, newStyle, extensions, labels);
  }

  /**
   * This view with the label {@code key} moved by {@code offset} from its default position, or back
   * to it when {@code offset} is null.
   */
  public NodeView withLabel(String key, Point offset) {
    var next = new TreeMap<>(labels);
    if (offset == null) next.remove(key);
    else next.put(key, offset);
    return new NodeView(
        id, diagramId, itemId, presentation, parentId, bounds, style, extensions, next);
  }
}
