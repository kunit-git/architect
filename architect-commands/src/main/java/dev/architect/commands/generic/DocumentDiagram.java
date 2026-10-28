package dev.architect.commands.generic;

import java.util.Objects;
import java.util.UUID;

/** Sets a diagram's documentation ({@link dev.architect.model.generic.Diagram#documentation}). */
public record DocumentDiagram(UUID diagram, String text) implements Edit {
  public DocumentDiagram {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(text);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var next = d.withDocumentation(text);
    if (!next.equals(d)) scope.put(next);
  }

  @Override
  public String label() {
    return "Set diagram documentation";
  }
}
