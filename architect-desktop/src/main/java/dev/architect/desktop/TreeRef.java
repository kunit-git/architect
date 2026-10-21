package dev.architect.desktop;

import java.util.*;

/**
 * A containment-tree node: an element or a diagram, identified by ID only. Nodes carry no model
 * data, so a tree path stays meaningful across model states and the tree model can resolve children
 * lazily from the current state.
 */
public record TreeRef(UUID id, boolean diagram) {
  public TreeRef {
    Objects.requireNonNull(id);
  }

  public static TreeRef element(UUID id) {
    return new TreeRef(id, false);
  }

  public static TreeRef diagramRef(UUID id) {
    return new TreeRef(id, true);
  }

  @Override
  public String toString() {
    return id.toString();
  }
}
