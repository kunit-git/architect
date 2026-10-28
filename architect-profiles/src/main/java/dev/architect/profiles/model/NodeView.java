package dev.architect.profiles.model;

import dev.architect.model.Bounds;
import dev.architect.model.Extensions;
import dev.architect.model.Style;
import java.util.Objects;
import java.util.UUID;

/**
 * A node view of an item on one diagram, drawn with one of its stereotype's node presentations.
 * {@code diagramId} is implied by the record's directory. {@code parentId} is the node view of the
 * same diagram this view is drawn inside; nesting is presentation only and never changes the item's
 * owner (ADR 0011 §5). Bounds are relative to the parent view when there is one.
 */
public record NodeView(
    UUID id,
    UUID diagramId,
    UUID itemId,
    String presentation,
    UUID parentId,
    Bounds bounds,
    Style style,
    Extensions extensions) {
  public NodeView {
    Objects.requireNonNull(id);
    Objects.requireNonNull(diagramId);
    Objects.requireNonNull(itemId);
    Objects.requireNonNull(presentation);
    Objects.requireNonNull(bounds);
    style = style == null ? Style.DEFAULT : style;
    extensions = extensions == null ? Extensions.NONE : extensions;
    if (id.equals(parentId)) throw new IllegalArgumentException("A view cannot be its own parent");
  }

  public NodeView withBounds(Bounds b) {
    return new NodeView(id, diagramId, itemId, presentation, parentId, b, style, extensions);
  }

  public NodeView withParent(UUID newParent, Bounds b) {
    return new NodeView(id, diagramId, itemId, presentation, newParent, b, style, extensions);
  }

  public NodeView withStyle(Style newStyle) {
    return new NodeView(
        id, diagramId, itemId, presentation, parentId, bounds, newStyle, extensions);
  }
}
