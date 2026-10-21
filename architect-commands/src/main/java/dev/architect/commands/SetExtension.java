package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import java.util.*;

/**
 * Sets or (with a null value) removes one namespaced extension value of an element or diagram.
 * Other extensions, including ones Architect does not understand, are preserved unchanged.
 */
public record SetExtension(UUID id, String key, JsonValue value) implements Command {
  public SetExtension {
    Objects.requireNonNull(id);
    Objects.requireNonNull(key);
  }

  @Override
  public void execute(EditContext ctx) {
    var diagram = ctx.diagram(id);
    var current =
        diagram.isPresent() ? diagram.get().extensions() : ctx.requireElement(id).extensions();
    var values = new TreeMap<>(current.values());
    if (value == null) values.remove(key);
    else values.put(key, value);
    Extensions updated;
    try {
      updated = Extensions.of(values);
    } catch (IllegalArgumentException e) {
      throw reject(INVALID_VALUE, e.getMessage(), id);
    }
    if (diagram.isPresent()) {
      var d = diagram.get();
      ctx.put(new Diagram(d.id(), d.ownerId(), d.kind(), d.name(), d.documentation(), updated));
    } else {
      ctx.put(ElementProperties.withExtensions(ctx.requireElement(id), updated));
    }
  }

  @Override
  public String label() {
    return (value == null ? "Remove extension " : "Set extension ") + key;
  }
}
