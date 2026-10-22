package dev.architect.git;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.JsonString;
import java.util.*;

/** Human-readable names of records and field values for review and conflict text. */
final class ModelText {
  private ModelText() {}

  /** Owner path from below the root, for example {@code Sales::Order}; cycle-safe. */
  static String qualifiedName(ModelSnapshot snapshot, UUID id) {
    var parts = new ArrayDeque<String>();
    var seen = new HashSet<UUID>();
    var element = snapshot.elements().get(id);
    while (element != null && seen.add(element.id())) {
      if (element instanceof UmlModel && !parts.isEmpty()) break;
      parts.addFirst(element.label());
      element = element.ownerId() == null ? null : snapshot.elements().get(element.ownerId());
    }
    return parts.isEmpty() ? id.toString() : String.join("::", parts);
  }

  /** A record's kind as shown to people, for example "Class" or "Node view". */
  static String kind(Object value) {
    return switch (value) {
      case ModelManifest m -> "Manifest";
      case Element e -> e.kind().jsonName();
      case Diagram d -> d.kind().jsonName() + " diagram";
      case DiagramNode n -> "Node view";
      case DiagramEdge e -> "Edge view";
      default -> value.getClass().getSimpleName();
    };
  }

  /** A record's label in the snapshot that holds it. */
  static String label(ModelSnapshot snapshot, Object value) {
    return switch (value) {
      case ModelManifest m -> "model " + qualifiedName(snapshot, m.modelId());
      case Element e -> qualifiedName(snapshot, e.id());
      case Diagram d -> d.name();
      case DiagramNode n -> viewLabel(snapshot, n.elementId(), n.diagramId());
      case DiagramEdge e -> viewLabel(snapshot, e.elementId(), e.diagramId());
      default -> value.toString();
    };
  }

  private static String viewLabel(ModelSnapshot snapshot, UUID elementId, UUID diagramId) {
    var diagram = snapshot.diagrams().get(diagramId);
    return qualifiedName(snapshot, elementId)
        + " on "
        + (diagram == null ? diagramId.toString() : diagram.name());
  }

  /**
   * A field value for display; a UUID that names an element, diagram or view in {@code snapshot} is
   * shown by name.
   */
  static String value(ModelSnapshot snapshot, JsonValue value) {
    if (snapshot != null && value instanceof JsonString s && s.value().length() == 36) {
      try {
        var id = UUID.fromString(s.value());
        if (snapshot.elements().containsKey(id)) return qualifiedName(snapshot, id);
        var diagram = snapshot.diagrams().get(id);
        if (diagram != null) return "diagram " + diagram.name();
        var node = snapshot.nodes().get(id);
        if (node != null) return "view of " + qualifiedName(snapshot, node.elementId());
      } catch (IllegalArgumentException notAnId) {
        // An ordinary string.
      }
    }
    return RecordFields.display(value);
  }
}
