package dev.architect.model;

import java.util.*;

/**
 * Immutable model content: manifest, elements, diagrams and views. A snapshot may be structurally
 * invalid (for example after a merge); validation reports such states rather than the snapshot
 * refusing them.
 */
public final class ModelSnapshot {
  private final ModelManifest manifest;
  private final Map<UUID, Element> elements;
  private final Map<UUID, Diagram> diagrams;
  private final Map<UUID, DiagramNode> nodes;
  private final Map<UUID, DiagramEdge> edges;
  private volatile Map<UUID, List<Element>> children;

  private ModelSnapshot(
      ModelManifest manifest,
      Map<UUID, Element> elements,
      Map<UUID, Diagram> diagrams,
      Map<UUID, DiagramNode> nodes,
      Map<UUID, DiagramEdge> edges) {
    this.manifest = Objects.requireNonNull(manifest);
    this.elements = Collections.unmodifiableMap(new HashMap<>(elements));
    this.diagrams = Collections.unmodifiableMap(new HashMap<>(diagrams));
    this.nodes = Collections.unmodifiableMap(new HashMap<>(nodes));
    this.edges = Collections.unmodifiableMap(new HashMap<>(edges));
  }

  /** A new model containing only its root element. */
  public static ModelSnapshot create(UUID modelId, String name) {
    return builder(ModelManifest.current(modelId))
        .put(new UmlModel(modelId, name, "", Extensions.NONE))
        .build();
  }

  public static Builder builder(ModelManifest manifest) {
    return new Builder(manifest);
  }

  public Builder edit() {
    var builder = new Builder(manifest);
    builder.elements.putAll(elements);
    builder.diagrams.putAll(diagrams);
    builder.nodes.putAll(nodes);
    builder.edges.putAll(edges);
    return builder;
  }

  public ModelManifest manifest() {
    return manifest;
  }

  public UUID modelId() {
    return manifest.modelId();
  }

  public Map<UUID, Element> elements() {
    return elements;
  }

  public Map<UUID, Diagram> diagrams() {
    return diagrams;
  }

  public Map<UUID, DiagramNode> nodes() {
    return nodes;
  }

  public Map<UUID, DiagramEdge> edges() {
    return edges;
  }

  public Optional<Element> element(UUID id) {
    return Optional.ofNullable(elements.get(id));
  }

  /** Owned elements in tree order: ordered members by key then ID, others by label then ID. */
  public List<Element> children(UUID ownerId) {
    var index = children;
    if (index == null) {
      var built = new HashMap<UUID, List<Element>>();
      for (var element : elements.values())
        if (element.ownerId() != null)
          built.computeIfAbsent(element.ownerId(), k -> new ArrayList<>()).add(element);
      built.replaceAll((k, v) -> v.stream().sorted(TREE_ORDER).toList());
      children = index = built;
    }
    return index.getOrDefault(ownerId, List.of());
  }

  /** Tree order: ordered members by key then ID, others by label then ID. */
  public static final Comparator<Element> TREE_ORDER =
      Comparator.<Element>comparingInt(e -> e instanceof Element.Ordered ? 0 : 1)
          .thenComparing(
              e -> e instanceof Element.Ordered o ? o.order().value() : e.label(),
              Comparator.naturalOrder())
          .thenComparing(Element::id);

  public static final class Builder {
    private final ModelManifest manifest;
    private final Map<UUID, Element> elements = new HashMap<>();
    private final Map<UUID, Diagram> diagrams = new HashMap<>();
    private final Map<UUID, DiagramNode> nodes = new HashMap<>();
    private final Map<UUID, DiagramEdge> edges = new HashMap<>();

    private Builder(ModelManifest manifest) {
      this.manifest = manifest;
    }

    public Builder put(Element element) {
      elements.put(element.id(), element);
      return this;
    }

    public Builder put(Diagram diagram) {
      diagrams.put(diagram.id(), diagram);
      return this;
    }

    public Builder put(DiagramNode node) {
      nodes.put(node.id(), node);
      return this;
    }

    public Builder put(DiagramEdge edge) {
      edges.put(edge.id(), edge);
      return this;
    }

    public Builder removeElement(UUID id) {
      elements.remove(id);
      return this;
    }

    /** Removes a diagram together with all of its views. */
    public Builder removeDiagram(UUID id) {
      diagrams.remove(id);
      nodes.values().removeIf(n -> n.diagramId().equals(id));
      edges.values().removeIf(e -> e.diagramId().equals(id));
      return this;
    }

    public Builder removeView(UUID id) {
      nodes.remove(id);
      edges.remove(id);
      return this;
    }

    public ModelSnapshot build() {
      return new ModelSnapshot(manifest, elements, diagrams, nodes, edges);
    }
  }
}
