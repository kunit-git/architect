package dev.architect.validation;

import dev.architect.model.*;
import java.util.*;

/**
 * Structural and supported-UML checks over a snapshot.
 *
 * <p><b>Structural</b> findings ({@link #STRUCTURAL_CODES}) concern the integrity every tool relies
 * on: identity, the containment tree, reference targets and view integrity. The command engine
 * refuses any transaction that introduces one. A model can still contain them after a clean textual
 * Git merge (for example a containment cycle); it opens so that it can be repaired.
 *
 * <p><b>Semantic</b> findings are modeling issues that may remain temporarily unresolved while
 * editing: inheritance cycles, duplicate names and parameter names, and colliding order keys. They
 * are reported but never block an edit. Severity is independent of the category: {@code architect
 * validate} fails on any error.
 */
public final class ModelValidator {
  /** Codes of structural findings; every other validation code is semantic. */
  public static final Set<String> STRUCTURAL_CODES =
      Set.of(
          "DUPLICATE_ID",
          "MISSING_ROOT",
          "MULTIPLE_ROOTS",
          "MISSING_OWNER",
          "INVALID_OWNER_KIND",
          "OWNERSHIP_CYCLE",
          "DANGLING_REFERENCE",
          "INVALID_REFERENCE_KIND",
          "VIEW_OF_MISSING_ELEMENT",
          "INVALID_VIEW_KIND",
          "EDGE_ENDPOINT_MISSING",
          "EDGE_ENDPOINT_MISMATCH",
          "CONNECTOR_END_OUT_OF_SCOPE",
          "INVALID_CONNECTOR");

  private final ModelSnapshot model;
  private final List<Diagnostic> out = new ArrayList<>();
  private ComponentRules.Lookup lookup;

  private ModelValidator(ModelSnapshot model) {
    this.model = model;
  }

  /** Element lookup with an owner index, built on first use. */
  private ComponentRules.Lookup lookup() {
    if (lookup == null) {
      var children = new HashMap<UUID, List<Element>>();
      for (var e : model.elements().values())
        if (e.ownerId() != null)
          children.computeIfAbsent(e.ownerId(), k -> new ArrayList<>()).add(e);
      lookup =
          new ComponentRules.Lookup() {
            @Override
            public Optional<Element> element(UUID id) {
              return model.element(id);
            }

            @Override
            public List<Element> children(UUID ownerId) {
              return children.getOrDefault(ownerId, List.of());
            }
          };
    }
    return lookup;
  }

  /** All findings, deterministically sorted. */
  public static List<Diagnostic> validate(ModelSnapshot model) {
    return run(model, true, true);
  }

  /** Structural findings only: the integrity that every committed edit must preserve. */
  public static List<Diagnostic> validateStructure(ModelSnapshot model) {
    return run(model, true, false);
  }

  /** Semantic findings only: modeling issues that may remain while work is in progress. */
  public static List<Diagnostic> validateSemantics(ModelSnapshot model) {
    return run(model, false, true);
  }

  public static boolean isStructural(Diagnostic diagnostic) {
    return STRUCTURAL_CODES.contains(diagnostic.code());
  }

  private static List<Diagnostic> run(ModelSnapshot model, boolean structural, boolean semantic) {
    var validator = new ModelValidator(model);
    if (structural) {
      validator.checkUniqueIds();
      validator.checkRoot();
      for (var element : model.elements().values()) {
        validator.checkOwner(element);
        validator.checkReferences(element);
      }
      validator.checkOwnershipCycles();
      validator.checkConnectors();
      validator.checkDiagrams();
    }
    if (semantic) {
      validator.checkGeneralizationCycles();
      validator.checkSiblings();
      validator.checkInterfaces();
    }
    return validator.out.stream().sorted(Diagnostic.ORDER).toList();
  }

  private String path(Element e) {
    var id = e.id().toString();
    return "elements/" + id.substring(0, 2) + "/" + id + ".json";
  }

  private void checkUniqueIds() {
    var seen = new HashMap<UUID, String>();
    model.elements().keySet().forEach(id -> seen.put(id, "element"));
    for (var id : model.diagrams().keySet()) duplicate(seen, id, "diagram");
    for (var id : model.nodes().keySet()) duplicate(seen, id, "node view");
    for (var id : model.edges().keySet()) duplicate(seen, id, "edge view");
    for (var e : model.elements().values())
      if (e instanceof Association a)
        for (var end : a.ends()) duplicate(seen, end.id(), "association end");
  }

  private void duplicate(Map<UUID, String> seen, UUID id, String what) {
    var previous = seen.putIfAbsent(id, what);
    if (previous != null)
      out.add(
          Diagnostic.error(
              "DUPLICATE_ID",
              null,
              "ID " + id + " is used by a " + previous + " and a " + what,
              id));
  }

  private void checkRoot() {
    var root = model.elements().get(model.modelId());
    if (!(root instanceof UmlModel))
      out.add(
          Diagnostic.error(
              "MISSING_ROOT",
              "architect-model.json",
              "No Model element has the manifest's model ID " + model.modelId(),
              model.modelId()));
    for (var e : model.elements().values())
      if (e instanceof UmlModel && !e.id().equals(model.modelId()))
        out.add(
            Diagnostic.error(
                "MULTIPLE_ROOTS",
                path(e),
                "Only the manifest's Model element may be a root",
                e.id()));
  }

  private void checkOwner(Element e) {
    if (e.ownerId() == null) return;
    var owner = model.elements().get(e.ownerId());
    if (owner == null) {
      out.add(
          Diagnostic.error(
              "MISSING_OWNER",
              path(e),
              e.kind().jsonName()
                  + " '"
                  + e.label()
                  + "' is owned by missing element "
                  + e.ownerId(),
              e.id(),
              e.ownerId()));
      return;
    }
    if (!UmlRules.canOwn(owner.kind(), e.kind()))
      out.add(
          Diagnostic.error(
              "INVALID_OWNER_KIND",
              path(e),
              "A " + e.kind().jsonName() + " cannot be owned by a " + owner.kind().jsonName(),
              e.id(),
              owner.id()));
  }

  private void checkReferences(Element e) {
    for (var ref : e.references()) {
      var target = model.elements().get(ref.targetId());
      if (target == null) {
        out.add(
            Diagnostic.error(
                "DANGLING_REFERENCE",
                path(e),
                e.kind().jsonName()
                    + " '"
                    + e.label()
                    + "' field "
                    + ref.field()
                    + " refers to missing element "
                    + ref.targetId(),
                e.id(),
                ref.targetId()));
        continue;
      }
      var allowed = allowedTargets(e, ref.field());
      if (!allowed.contains(target.kind()))
        out.add(
            Diagnostic.error(
                "INVALID_REFERENCE_KIND",
                path(e),
                e.kind().jsonName()
                    + " field "
                    + ref.field()
                    + " cannot refer to a "
                    + target.kind().jsonName(),
                e.id(),
                target.id()));
    }
  }

  /**
   * Connector scope (ADR 0006): each end is a port of the owner, a part (a component the owner
   * owns) or a port of a part; the ends differ and are not both boundary ports. Only connectors
   * whose owner and ends exist with the right kinds are checked here; other problems are reported
   * as owner or reference findings.
   */
  private void checkConnectors() {
    for (var e : model.elements().values()) {
      if (!(e instanceof Connector c)) continue;
      if (!(model.elements().get(c.ownerId()) instanceof UmlComponent)) continue;
      boolean kindsOk = true;
      for (var end : List.of(c.sourceId(), c.targetId())) {
        var target = model.elements().get(end);
        if (target == null || !UmlRules.CONNECTABLE.contains(target.kind())) kindsOk = false;
      }
      if (!kindsOk) continue;
      boolean scoped = true;
      for (var end : List.of(c.sourceId(), c.targetId()))
        if (ComponentRules.endRole(lookup(), c.ownerId(), end)
            == ComponentRules.EndRole.OUT_OF_SCOPE) {
          scoped = false;
          out.add(
              Diagnostic.error(
                  "CONNECTOR_END_OUT_OF_SCOPE",
                  path(c),
                  "Connector '"
                      + c.label()
                      + "' end '"
                      + model.elements().get(end).label()
                      + "' is not a port or part of '"
                      + model.elements().get(c.ownerId()).label()
                      + "' or a port of one of its parts",
                  c.id(),
                  end));
        }
      if (scoped && ComponentRules.connectorKind(lookup(), c).isEmpty())
        out.add(
            Diagnostic.error(
                "INVALID_CONNECTOR",
                path(c),
                c.sourceId().equals(c.targetId())
                    ? "Connector '" + c.label() + "' connects an element to itself"
                    : "Connector '"
                        + c.label()
                        + "' connects two ports of its own component; one end must be a part or a"
                        + " part's port",
                c.id()));
    }
  }

  /** Semantic interface checks: connector interface fit and redundant provide/require pairs. */
  private void checkInterfaces() {
    for (var e : model.elements().values()) {
      if (e instanceof Connector c
          && model.elements().get(c.ownerId()) instanceof UmlComponent
          && model.elements().containsKey(c.sourceId())
          && model.elements().containsKey(c.targetId()))
        ComponentRules.interfaceMismatch(lookup(), c)
            .ifPresent(
                why ->
                    out.add(
                        Diagnostic.warning(
                            "CONNECTOR_INTERFACE_MISMATCH",
                            path(c),
                            "Connector '"
                                + c.label()
                                + "' between '"
                                + model.elements().get(c.sourceId()).label()
                                + "' and '"
                                + model.elements().get(c.targetId()).label()
                                + "': "
                                + why,
                            c.id(),
                            c.sourceId(),
                            c.targetId())));
      if (e instanceof UmlClass || e instanceof UmlComponent) {
        var direct = ComponentRules.direct(lookup(), e.id());
        var both = new TreeSet<>(direct.provided());
        both.retainAll(direct.required());
        for (var id : both)
          out.add(
              Diagnostic.warning(
                  "REDUNDANT_INTERFACE",
                  path(e),
                  e.kind().jsonName()
                      + " '"
                      + e.label()
                      + "' both provides and requires '"
                      + model.element(id).map(Element::label).orElse(id.toString())
                      + "'",
                  e.id(),
                  id));
      }
    }
  }

  private Set<ElementKind> allowedTargets(Element e, String field) {
    var owner = e.ownerId() == null ? null : model.elements().get(e.ownerId());
    return UmlRules.referenceTargets(e.kind(), field, owner == null ? null : owner.kind());
  }

  /** Every element must reach the root through owners; anything else is a cycle or orphan. */
  private void checkOwnershipCycles() {
    var reported = new HashSet<UUID>();
    for (var start : model.elements().values()) {
      var seen = new LinkedHashSet<UUID>();
      var current = start;
      while (current != null && current.ownerId() != null && seen.add(current.id()))
        current = model.elements().get(current.ownerId());
      if (current != null && current.ownerId() != null && seen.contains(current.id())) {
        var cycle = cycleFrom(current.id(), seen);
        if (reported.addAll(cycle) || !reported.containsAll(cycle)) {
          var ids = cycle.stream().sorted().toArray(UUID[]::new);
          out.add(
              Diagnostic.error(
                  "OWNERSHIP_CYCLE",
                  path(model.elements().get(ids[0])),
                  "Containment cycle: "
                      + cycle.stream().map(id -> model.elements().get(id).label()).toList(),
                  ids));
        }
      }
    }
  }

  private List<UUID> cycleFrom(UUID first, LinkedHashSet<UUID> path) {
    var cycle = new ArrayList<UUID>();
    boolean in = false;
    for (var id : path) {
      if (id.equals(first)) in = true;
      if (in) cycle.add(id);
    }
    return cycle;
  }

  private void checkGeneralizationCycles() {
    var parents = new HashMap<UUID, List<UUID>>();
    for (var e : model.elements().values())
      if (e instanceof Generalization g)
        parents.computeIfAbsent(g.ownerId(), k -> new ArrayList<>()).add(g.generalId());
    var state = new HashMap<UUID, Integer>(); // 1 visiting, 2 done
    var reported = new HashSet<UUID>();
    for (var start : parents.keySet().stream().sorted().toList())
      visit(start, parents, state, new ArrayDeque<>(), reported);
  }

  private void visit(
      UUID node,
      Map<UUID, List<UUID>> parents,
      Map<UUID, Integer> state,
      Deque<UUID> stack,
      Set<UUID> reported) {
    var s = state.get(node);
    if (s != null && s == 2) return;
    if (s != null && s == 1) {
      var cycle = new ArrayList<UUID>();
      var it = stack.descendingIterator();
      boolean in = false;
      while (it.hasNext()) {
        var id = it.next();
        if (id.equals(node)) in = true;
        if (in) cycle.add(id);
      }
      if (!reported.containsAll(cycle)) {
        reported.addAll(cycle);
        var first = model.elements().get(cycle.stream().sorted().findFirst().orElseThrow());
        out.add(
            Diagnostic.error(
                "GENERALIZATION_CYCLE",
                first == null ? null : path(first),
                "Inheritance cycle: "
                    + cycle.stream()
                        .map(id -> model.element(id).map(Element::label).orElse(id.toString()))
                        .toList(),
                cycle.stream().sorted().toArray(UUID[]::new)));
      }
      return;
    }
    state.put(node, 1);
    stack.push(node);
    for (var parent : parents.getOrDefault(node, List.of()))
      visit(parent, parents, state, stack, reported);
    stack.pop();
    state.put(node, 2);
  }

  private void checkSiblings() {
    var byOwner = new HashMap<UUID, List<Element>>();
    for (var e : model.elements().values())
      if (e.ownerId() != null) byOwner.computeIfAbsent(e.ownerId(), k -> new ArrayList<>()).add(e);
    for (var siblings : byOwner.values()) {
      var orderKeys = new HashMap<String, List<Element>>();
      var names = new HashMap<String, List<Element>>();
      for (var e : siblings) {
        if (e instanceof Element.Ordered o)
          orderKeys.computeIfAbsent(e.kind() + "/" + o.order(), k -> new ArrayList<>()).add(e);
        if (!e.kind().isRelationship())
          names.computeIfAbsent(e.kind() + "/" + e.label(), k -> new ArrayList<>()).add(e);
      }
      orderKeys.values().stream()
          .filter(list -> list.size() > 1)
          .forEach(
              list ->
                  out.add(
                      Diagnostic.warning(
                          "DUPLICATE_ORDER_KEY",
                          path(first(list)),
                          list.size()
                              + " "
                              + first(list).kind().jsonName()
                              + " siblings share order key "
                              + ((Element.Ordered) first(list)).order()
                              + "; they are ordered by ID until the keys are rebalanced",
                          ids(list))));
      names.values().stream()
          .filter(list -> list.size() > 1 && !(first(list) instanceof UmlParameter))
          .forEach(
              list ->
                  out.add(
                      Diagnostic.warning(
                          "DUPLICATE_NAME",
                          path(first(list)),
                          list.size()
                              + " "
                              + first(list).kind().jsonName()
                              + " siblings are named '"
                              + first(list).label()
                              + "'",
                          ids(list))));
      names.values().stream()
          .filter(list -> list.size() > 1 && first(list) instanceof UmlParameter)
          .forEach(
              list ->
                  out.add(
                      Diagnostic.error(
                          "DUPLICATE_PARAMETER_NAME",
                          path(first(list)),
                          "Parameters of one operation must have distinct names: '"
                              + first(list).label()
                              + "'",
                          ids(list))));
    }
  }

  private static Element first(List<Element> list) {
    return list.stream().min(Comparator.comparing(Element::id)).orElseThrow();
  }

  private static UUID[] ids(List<Element> list) {
    return list.stream().map(Element::id).sorted().toArray(UUID[]::new);
  }

  private void checkDiagrams() {
    for (var d : model.diagrams().values()) {
      var path = "diagrams/" + d.id() + "/diagram.json";
      var owner = model.elements().get(d.ownerId());
      if (owner == null)
        out.add(
            Diagnostic.error(
                "MISSING_OWNER",
                path,
                "Diagram '" + d.name() + "' is owned by missing element " + d.ownerId(),
                d.id(),
                d.ownerId()));
      else if (!UmlRules.DIAGRAM_OWNERS.contains(owner.kind()))
        out.add(
            Diagnostic.error(
                "INVALID_OWNER_KIND",
                path,
                "A diagram cannot be owned by a " + owner.kind().jsonName(),
                d.id(),
                owner.id()));
    }
    for (var n : model.nodes().values()) {
      var path = "diagrams/" + n.diagramId() + "/nodes/" + n.id() + ".json";
      var element = model.elements().get(n.elementId());
      if (element == null)
        out.add(
            Diagnostic.error(
                "VIEW_OF_MISSING_ELEMENT",
                path,
                "Node view shows missing element " + n.elementId(),
                n.id(),
                n.elementId()));
      else if (!UmlRules.NODE_ELEMENTS.contains(element.kind()))
        out.add(
            Diagnostic.error(
                "INVALID_VIEW_KIND",
                path,
                "A " + element.kind().jsonName() + " cannot be shown as a node",
                n.id(),
                element.id()));
    }
    for (var e : model.edges().values()) {
      var path = "diagrams/" + e.diagramId() + "/edges/" + e.id() + ".json";
      var element = model.elements().get(e.elementId());
      var source = model.nodes().get(e.sourceId());
      var target = model.nodes().get(e.targetId());
      if (element == null) {
        out.add(
            Diagnostic.error(
                "VIEW_OF_MISSING_ELEMENT",
                path,
                "Edge view shows missing element " + e.elementId(),
                e.id(),
                e.elementId()));
      } else if (!element.kind().isRelationship()) {
        out.add(
            Diagnostic.error(
                "INVALID_VIEW_KIND",
                path,
                "A " + element.kind().jsonName() + " cannot be shown as an edge",
                e.id(),
                element.id()));
        element = null;
      }
      boolean endpointsOk = true;
      for (var end :
          List.of(Map.entry(e.sourceId(), "source"), Map.entry(e.targetId(), "target"))) {
        var node = model.nodes().get(end.getKey());
        if (node == null || !node.diagramId().equals(e.diagramId())) {
          endpointsOk = false;
          out.add(
              Diagnostic.error(
                  "EDGE_ENDPOINT_MISSING",
                  path,
                  "Edge " + end.getValue() + " " + end.getKey() + " is not a node of this diagram",
                  e.id(),
                  end.getKey()));
        }
      }
      if (element != null && endpointsOk) {
        var ends = UmlRules.relationshipEnds(element);
        var actual = List.of(source.elementId(), target.elementId());
        boolean matches =
            ends.equals(actual)
                || (UmlRules.isUndirected(element.kind()) && ends.equals(actual.reversed()));
        if (!matches)
          out.add(
              Diagnostic.error(
                  "EDGE_ENDPOINT_MISMATCH",
                  path,
                  "Edge endpoints do not show the ends of " + element.label(),
                  e.id(),
                  element.id()));
      }
    }
  }
}
