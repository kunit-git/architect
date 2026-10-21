package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * Sets a node view's position and size (a resize gesture). Connected edges keep their bend points;
 * their end points are derived from the node bounds.
 */
public record SetBounds(UUID nodeId, Bounds bounds) implements Command {
  public SetBounds {
    Objects.requireNonNull(nodeId);
    Objects.requireNonNull(bounds);
  }

  @Override
  public void execute(EditContext ctx) {
    ctx.put(ViewSupport.requireNode(ctx, nodeId).withBounds(bounds));
  }

  @Override
  public String label() {
    return "Resize shape";
  }
}
