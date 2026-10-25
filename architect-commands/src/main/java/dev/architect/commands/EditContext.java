package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;
import java.util.function.*;

/**
 * The working copy of one transaction. Commands read the current values (including earlier commands
 * of the same transaction) and record changes here; nothing reaches the model until the whole
 * transaction succeeds. Lookups combine the base index with this transaction's own changes, so
 * their cost is proportional to the edit rather than to the model.
 */
public final class EditContext {
  private final ModelState base;
  private final Supplier<UUID> ids;
  private final Map<UUID, Element> elements = new HashMap<>();
  private final Map<UUID, Diagram> diagrams = new HashMap<>();
  private final Map<UUID, DiagramNode> nodes = new HashMap<>();
  private final Map<UUID, DiagramEdge> edges = new HashMap<>();

  // Keys that gained candidates in this transaction; queries filter by the current values.
  private final Map<UUID, Set<UUID>> addedChildren = new HashMap<>();
  private final Map<UUID, Set<UUID>> addedDiagrams = new HashMap<>();
  private final Map<UUID, Set<ModelIndex.Usage>> addedIncoming = new HashMap<>();
  private final Map<UUID, Set<UUID>> addedViews = new HashMap<>();
  private final Map<UUID, Set<UUID>> addedDiagramViews = new HashMap<>();
  private final Map<UUID, Set<UUID>> addedEdgesAt = new HashMap<>();
  private final Map<UUID, Set<UUID>> addedEnds = new HashMap<>();
  private final List<UUID> created = new ArrayList<>();
  private final Set<UUID> endsChanged = new TreeSet<>();

  EditContext(ModelState base, Supplier<UUID> ids) {
    this.base = base;
    this.ids = ids;
  }

  /** The committed state this transaction started from. */
  public ModelState base() {
    return base;
  }

  /** A fresh, unused ID from the session's generator (random v4 UUIDs in production). */
  public UUID newId() {
    for (int attempt = 0; attempt < 100; attempt++) {
      var id = ids.get();
      if (!inUse(id)) return id;
    }
    throw new IllegalStateException("The ID generator keeps returning IDs that are in use");
  }

  /** True if an element, association end, diagram or view currently has this ID. */
  public boolean inUse(UUID id) {
    return element(id).isPresent()
        || diagram(id).isPresent()
        || node(id).isPresent()
        || edge(id).isPresent()
        || isAssociationEnd(id);
  }

  private boolean isAssociationEnd(UUID id) {
    var candidates = new HashSet<UUID>();
    base.index().associationOfEnd(id).ifPresent(candidates::add);
    candidates.addAll(addedEnds.getOrDefault(id, Set.of()));
    for (var candidate : candidates)
      if (element(candidate)
          .filter(
              e ->
                  e instanceof Association a
                      && a.ends().stream().anyMatch(end -> end.id().equals(id)))
          .isPresent()) return true;
    return false;
  }

  void created(UUID id) {
    created.add(id);
  }

  List<UUID> createdIds() {
    return List.copyOf(created);
  }

  /**
   * Notes that a relationship's ends changed. When the transaction ends, its edge views that no
   * longer show those ends are removed; deferring this lets one transaction swap both ends.
   */
  void endsChanged(UUID relationshipId) {
    endsChanged.add(relationshipId);
  }

  /** Completes transaction-level consequences; called once after the last command. */
  void finish() {
    for (var id : endsChanged) CommandSupport.dropStaleEdges(this, id);
  }

  // Current values.

  public Optional<Element> element(UUID id) {
    return current(id, elements, base.snapshot().elements());
  }

  public Optional<Diagram> diagram(UUID id) {
    return current(id, diagrams, base.snapshot().diagrams());
  }

  public Optional<DiagramNode> node(UUID id) {
    return current(id, nodes, base.snapshot().nodes());
  }

  public Optional<DiagramEdge> edge(UUID id) {
    return current(id, edges, base.snapshot().edges());
  }

  private <T> Optional<T> current(UUID id, Map<UUID, T> overlay, Map<UUID, T> committed) {
    if (overlay.containsKey(id)) return Optional.ofNullable(overlay.get(id));
    return Optional.ofNullable(committed.get(id));
  }

  public Element requireElement(UUID id) {
    return element(id).orElseThrow(() -> reject(NOT_FOUND, "No element has ID " + id, id));
  }

  // Changes.

  public void put(Element e) {
    elements.put(e.id(), e);
    if (e.ownerId() != null) add(addedChildren, e.ownerId(), e.id());
    for (var ref : e.references())
      add(addedIncoming, ref.targetId(), new ModelIndex.Usage(e.id(), ref.field()));
    if (e instanceof Association a) for (var end : a.ends()) add(addedEnds, end.id(), a.id());
  }

  public void put(Diagram d) {
    diagrams.put(d.id(), d);
    add(addedDiagrams, d.ownerId(), d.id());
  }

  public void put(DiagramNode n) {
    nodes.put(n.id(), n);
    add(addedViews, n.elementId(), n.id());
    add(addedDiagramViews, n.diagramId(), n.id());
  }

  public void put(DiagramEdge e) {
    edges.put(e.id(), e);
    add(addedViews, e.elementId(), e.id());
    add(addedDiagramViews, e.diagramId(), e.id());
    add(addedEdgesAt, e.sourceId(), e.id());
    add(addedEdgesAt, e.targetId(), e.id());
  }

  public void removeElement(UUID id) {
    elements.put(id, null);
  }

  public void removeDiagram(UUID id) {
    diagrams.put(id, null);
  }

  /** Removes a node or edge view. */
  public void removeView(UUID id) {
    if (node(id).isPresent()) nodes.put(id, null);
    if (edge(id).isPresent()) edges.put(id, null);
  }

  private static <K, V> void add(Map<K, Set<V>> map, K key, V value) {
    map.computeIfAbsent(key, k -> new HashSet<>()).add(value);
  }

  // Index queries over the current values. Results are sorted for determinism.

  /** Elements currently owned by {@code ownerId}, sorted by ID. */
  public List<Element> children(UUID ownerId) {
    return query(
        base.index().children(ownerId),
        addedChildren.get(ownerId),
        id -> element(id).filter(e -> ownerId.equals(e.ownerId())));
  }

  /**
   * Members ordered together with {@code kind} ({@link UmlRules#orderGroup}: its own kind, or the
   * messages and combined fragments of an interaction or operand) under {@code scopeId} (their
   * owner, or for ordered members their {@link Element.Ordered#orderScope()}), in sibling order: by
   * order key (if any), then by ID. Messages are found by their {@code enclosingId}, since their
   * owner is their source lifeline.
   */
  public List<Element> siblings(UUID scopeId, ElementKind kind) {
    var group = UmlRules.orderGroup(kind);
    var out = new ArrayList<Element>();
    for (var e : children(scopeId))
      if (group.contains(e.kind())
          && (!(e instanceof Element.Ordered o) || o.orderScope().equals(scopeId))) out.add(e);
    if (group.contains(ElementKind.MESSAGE))
      for (var usage : incoming(scopeId))
        if (usage.field().equals("enclosingId"))
          element(usage.sourceId()).filter(Message.class::isInstance).ifPresent(out::add);
    out.sort(ModelSnapshot.TREE_ORDER);
    return List.copyOf(out);
  }

  public List<Diagram> diagramsOwnedBy(UUID ownerId) {
    return query(
        base.index().diagrams(ownerId),
        addedDiagrams.get(ownerId),
        id -> diagram(id).filter(d -> d.ownerId().equals(ownerId)));
  }

  /** References from current elements to {@code targetId}, sorted by source then field. */
  public List<ModelIndex.Usage> incoming(UUID targetId) {
    var candidates = new TreeSet<>(base.index().incoming(targetId));
    candidates.addAll(addedIncoming.getOrDefault(targetId, Set.of()));
    var out = new ArrayList<ModelIndex.Usage>();
    for (var usage : candidates)
      element(usage.sourceId())
          .filter(e -> e.references().contains(new Element.Reference(usage.field(), targetId)))
          .ifPresent(e -> out.add(usage));
    return out;
  }

  /** IDs of node and edge views currently showing {@code elementId}. */
  public List<UUID> views(UUID elementId) {
    return queryIds(
        base.index().views(elementId),
        addedViews.get(elementId),
        id ->
            node(id).map(n -> n.elementId().equals(elementId)).orElse(false)
                || edge(id).map(e -> e.elementId().equals(elementId)).orElse(false));
  }

  /** IDs of node and edge views currently on {@code diagramId}. */
  public List<UUID> diagramViews(UUID diagramId) {
    return queryIds(
        base.index().diagramViews(diagramId),
        addedDiagramViews.get(diagramId),
        id ->
            node(id).map(n -> n.diagramId().equals(diagramId)).orElse(false)
                || edge(id).map(e -> e.diagramId().equals(diagramId)).orElse(false));
  }

  /** IDs of edge views currently attached to node view {@code nodeId}. */
  public List<UUID> edgesAt(UUID nodeId) {
    return queryIds(
        base.index().edgesAt(nodeId),
        addedEdgesAt.get(nodeId),
        id ->
            edge(id)
                .map(e -> e.sourceId().equals(nodeId) || e.targetId().equals(nodeId))
                .orElse(false));
  }

  private <T> List<T> query(
      Set<UUID> committed, Set<UUID> added, Function<UUID, Optional<T>> current) {
    var candidates = new TreeSet<>(committed);
    if (added != null) candidates.addAll(added);
    var out = new ArrayList<T>();
    for (var id : candidates) current.apply(id).ifPresent(out::add);
    return out;
  }

  private List<UUID> queryIds(Set<UUID> committed, Set<UUID> added, Predicate<UUID> current) {
    var candidates = new TreeSet<>(committed);
    if (added != null) candidates.addAll(added);
    return candidates.stream().filter(current).toList();
  }

  /** True if {@code candidate} is {@code ancestor} or is (transitively) owned by it. */
  public boolean isWithin(UUID candidate, UUID ancestor) {
    var seen = new HashSet<UUID>();
    for (var id = candidate; id != null && seen.add(id); ) {
      if (id.equals(ancestor)) return true;
      id = element(id).map(Element::ownerId).orElse(null);
    }
    return false;
  }

  /** The changes recorded so far, relative to the base state. */
  ModelDelta delta() {
    return new ModelDelta(
        changes(elements, base.snapshot().elements()),
        changes(diagrams, base.snapshot().diagrams()),
        changes(nodes, base.snapshot().nodes()),
        changes(edges, base.snapshot().edges()));
  }

  private static <T> SortedMap<UUID, ModelDelta.Change<T>> changes(
      Map<UUID, T> overlay, Map<UUID, T> committed) {
    var out = new TreeMap<UUID, ModelDelta.Change<T>>();
    overlay.forEach(
        (id, after) -> {
          var before = committed.get(id);
          if (!Objects.equals(before, after)) out.put(id, new ModelDelta.Change<>(before, after));
        });
    return out;
  }
}
