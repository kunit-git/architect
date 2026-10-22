package dev.architect.git;

import dev.architect.model.*;
import dev.architect.storage.ModelLayout;
import java.util.*;
import java.util.regex.Pattern;

/**
 * One persisted record of a model: the manifest, an element, a diagram's metadata or a node or edge
 * view. Views carry their diagram, which is part of their file path.
 */
public record RecordRef(Type type, UUID id, UUID diagramId) implements Comparable<RecordRef> {
  public enum Type {
    MANIFEST,
    ELEMENT,
    DIAGRAM,
    NODE,
    EDGE;

    /** True for diagram metadata and views: presentation rather than model semantics. */
    public boolean isPresentation() {
      return this == DIAGRAM || this == NODE || this == EDGE;
    }
  }

  private static final String UUID_TEXT =
      "([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})";
  private static final Pattern ELEMENT =
      Pattern.compile("elements/[0-9a-f]{2}/" + UUID_TEXT + "\\.json");
  private static final Pattern DIAGRAM =
      Pattern.compile("diagrams/" + UUID_TEXT + "/diagram\\.json");
  private static final Pattern VIEW =
      Pattern.compile("diagrams/" + UUID_TEXT + "/(nodes|edges)/" + UUID_TEXT + "\\.json");

  public RecordRef {
    Objects.requireNonNull(type);
    Objects.requireNonNull(id);
    if ((type == Type.NODE || type == Type.EDGE) != (diagramId != null))
      throw new IllegalArgumentException("Only views have a diagram");
  }

  public static RecordRef manifest(UUID modelId) {
    return new RecordRef(Type.MANIFEST, modelId, null);
  }

  public static RecordRef element(UUID id) {
    return new RecordRef(Type.ELEMENT, id, null);
  }

  public static RecordRef diagram(UUID id) {
    return new RecordRef(Type.DIAGRAM, id, null);
  }

  public static RecordRef node(UUID diagramId, UUID id) {
    return new RecordRef(Type.NODE, id, diagramId);
  }

  public static RecordRef edge(UUID diagramId, UUID id) {
    return new RecordRef(Type.EDGE, id, diagramId);
  }

  /**
   * The record stored at a model-relative path, or empty for paths outside the record layout (the
   * manifest maps to a reference with the given model ID).
   */
  public static Optional<RecordRef> ofPath(String modelPath, UUID modelId) {
    if (modelPath.equals(ModelLayout.MANIFEST))
      return modelId == null ? Optional.empty() : Optional.of(manifest(modelId));
    var m = ELEMENT.matcher(modelPath);
    if (m.matches() && modelPath.substring(9, 11).equals(m.group(1).substring(0, 2)))
      return Optional.of(element(UUID.fromString(m.group(1))));
    m = DIAGRAM.matcher(modelPath);
    if (m.matches()) return Optional.of(diagram(UUID.fromString(m.group(1))));
    m = VIEW.matcher(modelPath);
    if (m.matches()) {
      var diagram = UUID.fromString(m.group(1));
      var id = UUID.fromString(m.group(3));
      return Optional.of(m.group(2).equals("nodes") ? node(diagram, id) : edge(diagram, id));
    }
    return Optional.empty();
  }

  /** The model-relative file path of this record. */
  public String path() {
    return switch (type) {
      case MANIFEST -> ModelLayout.MANIFEST;
      case ELEMENT -> ModelLayout.element(id);
      case DIAGRAM -> ModelLayout.diagram(id);
      case NODE -> ModelLayout.node(diagramId, id);
      case EDGE -> ModelLayout.edge(diagramId, id);
    };
  }

  /** The record's value in a snapshot, or null when it is absent. */
  public Object value(ModelSnapshot snapshot) {
    return switch (type) {
      case MANIFEST -> snapshot.modelId().equals(id) ? snapshot.manifest() : null;
      case ELEMENT -> snapshot.elements().get(id);
      case DIAGRAM -> snapshot.diagrams().get(id);
      case NODE -> {
        var node = snapshot.nodes().get(id);
        yield node != null && node.diagramId().equals(diagramId) ? node : null;
      }
      case EDGE -> {
        var edge = snapshot.edges().get(id);
        yield edge != null && edge.diagramId().equals(diagramId) ? edge : null;
      }
    };
  }

  /** The record of a model value (element, diagram, view or manifest). */
  public static RecordRef of(Object value) {
    return switch (value) {
      case ModelManifest m -> manifest(m.modelId());
      case Element e -> element(e.id());
      case Diagram d -> diagram(d.id());
      case DiagramNode n -> node(n.diagramId(), n.id());
      case DiagramEdge e -> edge(e.diagramId(), e.id());
      default -> throw new IllegalArgumentException("Not a model record: " + value);
    };
  }

  /** Every record of a snapshot, sorted. */
  public static SortedSet<RecordRef> all(ModelSnapshot snapshot) {
    var refs = new TreeSet<RecordRef>();
    refs.add(manifest(snapshot.modelId()));
    snapshot.elements().keySet().forEach(id -> refs.add(element(id)));
    snapshot.diagrams().keySet().forEach(id -> refs.add(diagram(id)));
    snapshot.nodes().values().forEach(n -> refs.add(node(n.diagramId(), n.id())));
    snapshot.edges().values().forEach(e -> refs.add(edge(e.diagramId(), e.id())));
    return refs;
  }

  /** Manifest, elements, diagrams, then views; each by ID. */
  @Override
  public int compareTo(RecordRef other) {
    int c = type.compareTo(other.type);
    if (c != 0) return c;
    c = id.compareTo(other.id);
    if (c != 0) return c;
    return Comparator.nullsFirst(Comparator.<UUID>naturalOrder())
        .compare(diagramId, other.diagramId);
  }

  @Override
  public String toString() {
    return path();
  }
}
