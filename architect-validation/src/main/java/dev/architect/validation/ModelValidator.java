package dev.architect.validation;

import static dev.architect.model.ElementKind.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Structural and supported-UML checks over a snapshot. Errors make a model unusable as-is (for
 * example after a clean textual Git merge that created a containment cycle); warnings are modeling
 * issues that may remain while work is in progress.
 */
public final class ModelValidator {
  private static final Set<ElementKind> CONTAINERS = EnumSet.of(MODEL, PACKAGE);
  private static final Set<ElementKind> TYPES =
      EnumSet.of(CLASS, INTERFACE, COMPONENT, PRIMITIVE_TYPE);
  private static final Set<ElementKind> STRUCTURED = EnumSet.of(CLASS, INTERFACE, COMPONENT);
  private static final Map<ElementKind, Set<ElementKind>> OWNERS = new EnumMap<>(ElementKind.class);
  private static final Set<ElementKind> DEPENDENCY_ENDS =
      EnumSet.of(PACKAGE, CLASS, INTERFACE, PRIMITIVE_TYPE, COMPONENT, ATTRIBUTE, OPERATION, PORT);
  private static final Set<ElementKind> NODE_ELEMENTS =
      EnumSet.of(PACKAGE, CLASS, INTERFACE, PRIMITIVE_TYPE, COMPONENT, PORT);
  private static final Set<ElementKind> DIAGRAM_OWNERS =
      EnumSet.of(MODEL, PACKAGE, CLASS, COMPONENT);

  static {
    OWNERS.put(PACKAGE, CONTAINERS);
    OWNERS.put(CLASS, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(INTERFACE, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(PRIMITIVE_TYPE, CONTAINERS);
    OWNERS.put(COMPONENT, EnumSet.of(MODEL, PACKAGE, COMPONENT));
    OWNERS.put(ATTRIBUTE, EnumSet.of(CLASS, INTERFACE));
    OWNERS.put(OPERATION, EnumSet.of(CLASS, INTERFACE));
    OWNERS.put(PARAMETER, EnumSet.of(OPERATION));
    OWNERS.put(PORT, EnumSet.of(COMPONENT));
    OWNERS.put(GENERALIZATION, STRUCTURED);
    OWNERS.put(INTERFACE_REALIZATION, EnumSet.of(CLASS, COMPONENT));
    OWNERS.put(DEPENDENCY, CONTAINERS);
    OWNERS.put(ASSOCIATION, CONTAINERS);
  }

  private final ModelSnapshot model;
  private final List<Diagnostic> out = new ArrayList<>();

  private ModelValidator(ModelSnapshot model) {
    this.model = model;
  }

  /** All findings, deterministically sorted. */
  public static List<Diagnostic> validate(ModelSnapshot model) {
    var validator = new ModelValidator(model);
    validator.run();
    return validator.out.stream().sorted(Diagnostic.ORDER).toList();
  }

  private void run() {
    checkUniqueIds();
    checkRoot();
    for (var element : model.elements().values()) {
      checkOwner(element);
      checkReferences(element);
    }
    checkOwnershipCycles();
    checkGeneralizationCycles();
    checkSiblings();
    checkDiagrams();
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
    if (!OWNERS.get(e.kind()).contains(owner.kind()))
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

  private Set<ElementKind> allowedTargets(Element e, String field) {
    return switch (e) {
      case UmlPort p -> STRUCTURED;
      case Association a -> STRUCTURED;
      case Generalization g -> {
        var owner = model.elements().get(g.ownerId());
        yield owner == null ? EnumSet.allOf(ElementKind.class) : EnumSet.of(owner.kind());
      }
      case InterfaceRealization r -> EnumSet.of(INTERFACE);
      case Dependency d -> DEPENDENCY_ENDS;
      default -> TYPES;
    };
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
      else if (!DIAGRAM_OWNERS.contains(owner.kind()))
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
      else if (!NODE_ELEMENTS.contains(element.kind()))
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
        var ends = relationshipEnds(element);
        var actual = List.of(source.elementId(), target.elementId());
        boolean matches =
            ends.equals(actual)
                || (element instanceof Association && ends.equals(actual.reversed()));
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

  private static List<UUID> relationshipEnds(Element e) {
    return switch (e) {
      case Generalization g -> List.of(g.ownerId(), g.generalId());
      case InterfaceRealization r -> List.of(r.ownerId(), r.contractId());
      case Dependency d -> List.of(d.clientId(), d.supplierId());
      case Association a -> List.of(a.ends().get(0).typeId(), a.ends().get(1).typeId());
      default -> List.of();
    };
  }
}
