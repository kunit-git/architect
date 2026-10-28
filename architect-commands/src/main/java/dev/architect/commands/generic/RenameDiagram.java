package dev.architect.commands.generic;

import java.util.*;

public record RenameDiagram(UUID diagram, String name) implements Edit {
  public RenameDiagram {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(name);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    if (!d.name().equals(name)) scope.put(d.withName(name));
  }

  @Override
  public String label() {
    return "Rename diagram";
  }
}
