package dev.architect.desktop;

import dev.architect.model.*;
import java.util.*;

/**
 * Palette tools. Node tools create an element and its view where the user clicks; the port tool
 * creates a port of the component clicked, on its boundary. Relationship tools create a
 * relationship and its edge from the pressed node to the released node. Aggregation and composition
 * are associations whose source end (the whole) has shared or composite aggregation. A usage makes
 * the source require the target interface; a connector joins ports and parts inside a component.
 */
enum DiagramTool {
  SELECT("Select", null),
  PACKAGE("Package", ElementKind.PACKAGE),
  CLASS("Class", ElementKind.CLASS),
  INTERFACE("Interface", ElementKind.INTERFACE),
  PRIMITIVE_TYPE("Primitive type", ElementKind.PRIMITIVE_TYPE),
  COMPONENT("Component", ElementKind.COMPONENT),
  PORT("Port", ElementKind.PORT),
  GENERALIZATION("Generalization", ElementKind.GENERALIZATION),
  REALIZATION("Interface realization", ElementKind.INTERFACE_REALIZATION),
  DEPENDENCY("Dependency", ElementKind.DEPENDENCY),
  USAGE("Usage (requires)", ElementKind.USAGE),
  CONNECTOR("Connector", ElementKind.CONNECTOR),
  ASSOCIATION("Association", ElementKind.ASSOCIATION),
  AGGREGATION("Aggregation", ElementKind.ASSOCIATION),
  COMPOSITION("Composition", ElementKind.ASSOCIATION);

  final String label;
  final ElementKind kind;

  DiagramTool(String label, ElementKind kind) {
    this.label = label;
    this.kind = kind;
  }

  boolean createsNode() {
    return kind != null && !kind.isRelationship();
  }

  boolean createsEdge() {
    return kind != null && kind.isRelationship();
  }

  /** The tools offered for a diagram kind, in palette order. */
  static List<DiagramTool> palette(DiagramKind kind) {
    return switch (kind) {
      case CLASS_DIAGRAM ->
          List.of(
              SELECT,
              PACKAGE,
              CLASS,
              INTERFACE,
              PRIMITIVE_TYPE,
              GENERALIZATION,
              REALIZATION,
              ASSOCIATION,
              AGGREGATION,
              COMPOSITION,
              DEPENDENCY,
              USAGE);
      case COMPONENT_DIAGRAM ->
          List.of(
              SELECT,
              PACKAGE,
              COMPONENT,
              PORT,
              INTERFACE,
              CLASS,
              REALIZATION,
              USAGE,
              CONNECTOR,
              DEPENDENCY,
              ASSOCIATION,
              GENERALIZATION);
    };
  }

  /** Properties of a relationship created from {@code source} to {@code target}. */
  Map<String, Object> relationshipProperties(UUID source, UUID target) {
    var properties = new LinkedHashMap<String, Object>();
    switch (this) {
      case GENERALIZATION -> properties.put("generalId", target);
      case REALIZATION -> properties.put("contractId", target);
      case USAGE -> properties.put("supplierId", target);
      case CONNECTOR -> {
        properties.put("sourceId", source);
        properties.put("targetId", target);
      }
      case DEPENDENCY -> {
        properties.put("clientId", source);
        properties.put("supplierId", target);
      }
      case ASSOCIATION, AGGREGATION, COMPOSITION -> {
        properties.put("ends[0].typeId", source);
        properties.put("ends[1].typeId", target);
        if (this == AGGREGATION) properties.put("ends[0].aggregation", Aggregation.SHARED);
        if (this == COMPOSITION) properties.put("ends[0].aggregation", Aggregation.COMPOSITE);
      }
      default -> throw new IllegalStateException(this + " creates no relationship");
    }
    return properties;
  }
}
