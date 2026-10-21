package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Sets the explicit style of a node or edge view; {@link Style#DEFAULT} returns it to the notation
 * defaults. Styles are theme-independent colors stored in the view record only.
 */
public record SetStyle(UUID viewId, Style style) implements Command {
  public SetStyle {
    Objects.requireNonNull(viewId);
    Objects.requireNonNull(style);
  }

  @Override
  public void execute(EditContext ctx) {
    var node = ctx.node(viewId);
    if (node.isPresent()) {
      ctx.put(node.get().withStyle(style));
      return;
    }
    var edge =
        ctx.edge(viewId)
            .orElseThrow(() -> reject(NOT_FOUND, "No node or edge view has ID " + viewId, viewId));
    ctx.put(edge.withStyle(style));
  }

  @Override
  public String label() {
    return "Set style";
  }
}
