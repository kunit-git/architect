package dev.architect.commands.generic;

import java.util.Objects;
import java.util.UUID;

/**
 * Draws a diagram in black and white only, or in the colours of its profile and views ({@link
 * dev.architect.model.generic.Diagram#monochrome}). Stored colours are kept either way.
 */
public record SetColorMode(UUID diagram, boolean monochrome) implements Edit {
  public SetColorMode {
    Objects.requireNonNull(diagram);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var next = d.withMonochrome(monochrome);
    if (!next.equals(d)) scope.put(next);
  }

  @Override
  public String label() {
    return "Set color mode";
  }
}
