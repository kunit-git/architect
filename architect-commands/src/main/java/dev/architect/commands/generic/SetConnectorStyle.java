package dev.architect.commands.generic;

import java.util.Objects;
import java.util.UUID;

/**
 * Draws a diagram's lines as right-angle connectors or as straight lines ({@link
 * dev.architect.model.generic.Diagram#orthogonal}). Stored bend points are kept either way.
 */
public record SetConnectorStyle(UUID diagram, boolean orthogonal) implements Edit {
  public SetConnectorStyle {
    Objects.requireNonNull(diagram);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var next = d.withOrthogonal(orthogonal);
    if (!next.equals(d)) scope.put(next);
  }

  @Override
  public String label() {
    return "Set connector style";
  }
}
