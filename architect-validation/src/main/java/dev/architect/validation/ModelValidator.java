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
 * editing: inheritance and include cycles, duplicate names and parameter names, colliding order
 * keys, connector interface fit, use case rules, stereotype applicability and tag value types,
 * package import and merge rules, redundant deployments and manifestations, and activity rules
 * (control node edges, flow ends, call behavior actions without a behavior), state machine rules
 * (initial pseudostates, final states, pseudostate transitions, regions), interaction rules
 * (operand counts, lifeline creation and destruction, replies) and object rules (slot features,
 * duplicate slots, link conformance, lifeline types). They are reported but never block an edit.
 * Severity is independent of the category: {@code architect validate} fails on any error.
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
          "VIEW_PARENT_MISSING",
          "VIEW_NESTING_CYCLE",
          "EDGE_ENDPOINT_MISSING",
          "EDGE_ENDPOINT_MISMATCH",
          "CONNECTOR_END_OUT_OF_SCOPE",
          "INVALID_CONNECTOR",
          "EXTENSION_POINT_OUT_OF_SCOPE",
          "TAG_DEFINITION_OUT_OF_SCOPE",
          "ACTIVITY_EDGE_OUT_OF_SCOPE",
          "PARTITION_OUT_OF_SCOPE",
          "TRANSITION_OUT_OF_SCOPE",
          "MESSAGE_OUT_OF_SCOPE",
          "SEQUENCE_INTERACTION_MISMATCH");

  private final ModelSnapshot model;
  private final List<Diagnostic> out = new ArrayList<>();
  private ComponentRules.Lookup lookup;

  private ModelValidator(ModelSnapshot model) {
    this.model = model;
  }

  /** Element lookup with owner and reference indexes, built on first use. */
  private ComponentRules.Lookup lookup() {
    if (lookup == null) {
      var children = new HashMap<UUID, List<Element>>();
      var referrers = new HashMap<List<Object>, List<Element>>();
      for (var e : model.elements().values()) {
        if (e.ownerId() != null)
          children.computeIfAbsent(e.ownerId(), k -> new ArrayList<>()).add(e);
        for (var ref : e.references())
          referrers
              .computeIfAbsent(List.of(ref.targetId(), ref.field()), k -> new ArrayList<>())
              .add(e);
      }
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

            @Override
            public List<Element> referrers(UUID targetId, String field) {
              return referrers.getOrDefault(List.of(targetId, field), List.of());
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
      validator.checkExtends();
      validator.checkTagValueScope();
      validator.checkActivityScope();
      validator.checkTransitionScope();
      validator.checkMessageScope();
      validator.checkDiagrams();
    }
    if (semantic) {
      validator.checkGeneralizationCycles();
      validator.checkSiblings();
      validator.checkInterfaces();
      validator.checkUseCases();
      validator.checkStereotypes();
      validator.checkPackages();
      validator.checkDeployments();
      validator.checkActivities();
      validator.checkStateMachines();
      validator.checkInteractions();
      validator.checkInstances();
      validator.checkViewContainment();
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
    // A relationship is owned by its source (ADR 0009): an association by the type of its end 0.
    if (e instanceof Association a && !a.ends().get(0).typeId().equals(a.ownerId()))
      out.add(
          Diagnostic.error(
              "ASSOCIATION_END_NOT_OWNER",
              path(e),
              "Association '"
                  + a.label()
                  + "' is owned by '"
                  + owner.label()
                  + "' but its end 0 is typed by another element; end 0 is played by the owner",
              a.id(),
              a.ends().get(0).typeId()));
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
   * Connector scope (ADR 0006, ADR 0009): a connector is owned by its source end, and both ends lie
   * in the internal structure of one component ({@link ComponentRules#connectorOwner}): each is a
   * port of it, a part (a component it owns) or a port of a part; the ends differ and are not both
   * its boundary ports. Only connectors whose ends exist with the right kinds are checked here;
   * other problems are reported as owner or reference findings.
   */
  private void checkConnectors() {
    for (var e : model.elements().values()) {
      if (!(e instanceof Connector c)) continue;
      var source = model.elements().get(c.ownerId());
      var target = model.elements().get(c.targetId());
      if (source == null
          || target == null
          || !UmlRules.CONNECTABLE.contains(source.kind())
          || !UmlRules.CONNECTABLE.contains(target.kind())) continue;
      if (ComponentRules.connectorOwner(lookup(), source.id(), target.id()).isPresent()) continue;
      if (source.id().equals(target.id()))
        out.add(
            Diagnostic.error(
                "INVALID_CONNECTOR",
                path(c),
                "Connector '" + c.label() + "' connects an element to itself",
                c.id()));
      else if (source instanceof UmlPort
          && target instanceof UmlPort
          && source.ownerId().equals(target.ownerId()))
        out.add(
            Diagnostic.error(
                "INVALID_CONNECTOR",
                path(c),
                "Connector '"
                    + c.label()
                    + "' connects two ports of one component; one end must be a part or a"
                    + " part's port",
                c.id()));
      else
        out.add(
            Diagnostic.error(
                "CONNECTOR_END_OUT_OF_SCOPE",
                path(c),
                "Connector '"
                    + c.label()
                    + "' from '"
                    + source.label()
                    + "' ends at '"
                    + target.label()
                    + "', which is not inside the same component: the ends must be ports or parts"
                    + " of one component or ports of its parts",
                c.id(),
                target.id()));
    }
  }

  /**
   * Extend scope (ADR 0008): the extension point an extend names belongs to its extended case. Only
   * extends whose references resolve with the right kinds are checked here.
   */
  private void checkExtends() {
    for (var e : model.elements().values()) {
      if (!(e instanceof Extend x) || x.extensionPointId() == null) continue;
      if (!(model.elements().get(x.extensionPointId()) instanceof ExtensionPoint point)) continue;
      if (!(model.elements().get(x.extendedCaseId()) instanceof UmlUseCase extended)) continue;
      if (!point.ownerId().equals(extended.id()))
        out.add(
            Diagnostic.error(
                "EXTENSION_POINT_OUT_OF_SCOPE",
                path(x),
                "Extend from '"
                    + model.element(x.ownerId()).map(Element::label).orElse("?")
                    + "' names extension point '"
                    + point.name()
                    + "', which is not an extension point of the extended use case '"
                    + extended.name()
                    + "'",
                x.id(),
                point.id()));
    }
  }

  /**
   * Tagged value scope (ADR 0008): each value of a stereotype application is keyed by a tag
   * definition of the applied stereotype. Only applications whose references resolve with the right
   * kinds are checked here.
   */
  private void checkTagValueScope() {
    for (var e : model.elements().values()) {
      if (!(e instanceof StereotypeApplication a)) continue;
      if (!(model.elements().get(a.stereotypeId()) instanceof UmlStereotype stereotype)) continue;
      for (var tag : a.values().keySet())
        if (model.elements().get(tag) instanceof UmlAttribute definition
            && !definition.ownerId().equals(stereotype.id()))
          out.add(
              Diagnostic.error(
                  "TAG_DEFINITION_OUT_OF_SCOPE",
                  path(a),
                  "Application of «"
                      + stereotype.name()
                      + "» to '"
                      + model.element(a.ownerId()).map(Element::label).orElse("?")
                      + "' has a value for '"
                      + definition.name()
                      + "', which is not a tag definition of that stereotype",
                  a.id(),
                  definition.id()));
    }
  }

  /**
   * Semantic stereotype checks (ADR 0008): a stereotype applies only to elements of its
   * metaclasses, at most once per element, and tagged values match the primitive type of their tag
   * definition ({@link #tagValueProblem}).
   */
  private void checkStereotypes() {
    var applied = new HashMap<List<UUID>, List<StereotypeApplication>>();
    for (var e : model.elements().values()) {
      if (!(e instanceof StereotypeApplication a)) continue;
      if (!(model.elements().get(a.stereotypeId()) instanceof UmlStereotype stereotype)) continue;
      var owner = model.elements().get(a.ownerId());
      if (owner == null) continue;
      applied.computeIfAbsent(List.of(owner.id(), stereotype.id()), k -> new ArrayList<>()).add(a);
      if (!stereotype.metaclasses().contains(owner.kind()))
        out.add(
            Diagnostic.error(
                "STEREOTYPE_NOT_APPLICABLE",
                path(a),
                "«"
                    + stereotype.name()
                    + "» extends "
                    + (stereotype.metaclasses().isEmpty()
                        ? "no element kinds"
                        : String.join(
                            ", ",
                            stereotype.metaclasses().stream()
                                .map(ElementKind::jsonName)
                                .sorted()
                                .toList()))
                    + " and cannot be applied to "
                    + owner.kind().jsonName()
                    + " '"
                    + owner.label()
                    + "'",
                a.id(),
                stereotype.id(),
                owner.id()));
      for (var value : a.values().entrySet()) {
        if (!(model.elements().get(value.getKey()) instanceof UmlAttribute definition)) continue;
        var type = definition.typeId() == null ? null : model.elements().get(definition.typeId());
        var problem = tagValueProblem(type, value.getValue());
        if (problem != null)
          out.add(
              Diagnostic.error(
                  "INVALID_TAG_VALUE",
                  path(a),
                  "Tagged value "
                      + definition.name()
                      + " of «"
                      + stereotype.name()
                      + "» on '"
                      + owner.label()
                      + "' is \""
                      + value.getValue()
                      + "\": "
                      + problem,
                  a.id(),
                  definition.id()));
      }
    }
    for (var list : applied.values())
      if (list.size() > 1) {
        var a = list.stream().min(Comparator.comparing(Element::id)).orElseThrow();
        out.add(
            Diagnostic.error(
                "DUPLICATE_STEREOTYPE_APPLICATION",
                path(a),
                "«"
                    + model.elements().get(a.stereotypeId()).label()
                    + "» is applied "
                    + list.size()
                    + " times to '"
                    + model.element(a.ownerId()).map(Element::label).orElse("?")
                    + "'",
                list.stream().map(Element::id).sorted().toArray(UUID[]::new)));
      }
  }

  /**
   * Why {@code value} is not a value of a tag definition typed by {@code type}, or null if it is.
   * The UML primitive types are checked by name: Boolean ({@code true}, {@code false}), Integer,
   * UnlimitedNatural (a non-negative integer or {@code *}) and Real (a decimal number); any other
   * or no type accepts any text.
   */
  static String tagValueProblem(Element type, String value) {
    if (!(type instanceof UmlPrimitiveType primitive)) return null;
    return switch (primitive.name()) {
      case "Boolean" ->
          value.equals("true") || value.equals("false") ? null : "a Boolean is true or false";
      case "Integer" -> value.matches("-?[0-9]+") ? null : "an Integer is a whole number";
      case "UnlimitedNatural" ->
          value.matches("[0-9]+|\\*")
              ? null
              : "an UnlimitedNatural is a non-negative whole number or *";
      case "Real" ->
          value.matches("-?[0-9]+(\\.[0-9]+)?([eE][-+]?[0-9]+)?")
              ? null
              : "a Real is a decimal number such as 2.5";
      default -> null;
    };
  }

  /**
   * Semantic use case checks (ADR 0008): include cycles (a use case cannot include itself directly
   * or indirectly), self-extension, and actor associations to anything but use cases, classes and
   * components.
   */
  private void checkUseCases() {
    var includes = new HashMap<UUID, List<UUID>>();
    for (var e : model.elements().values()) {
      switch (e) {
        case Include i ->
            includes.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i.additionId());
        case Extend x when x.ownerId().equals(x.extendedCaseId()) ->
            out.add(
                Diagnostic.error(
                    "SELF_EXTEND",
                    path(x),
                    "Use case '"
                        + model.element(x.ownerId()).map(Element::label).orElse("?")
                        + "' extends itself",
                    x.id(),
                    x.ownerId()));
        case Association a -> {
          for (int i = 0; i < 2; i++) {
            var actor = model.elements().get(a.ends().get(i).typeId());
            var other = model.elements().get(a.ends().get(1 - i).typeId());
            if (actor instanceof UmlActor
                && other != null
                && !ACTOR_PARTNERS.contains(other.kind())) {
              out.add(
                  Diagnostic.warning(
                      "INVALID_ACTOR_ASSOCIATION",
                      path(a),
                      "Actor '"
                          + actor.label()
                          + "' is associated with "
                          + other.kind().jsonName()
                          + " '"
                          + other.label()
                          + "'; an actor may only be associated with use cases, classes and"
                          + " components",
                      a.id(),
                      actor.id(),
                      other.id()));
              break;
            }
          }
        }
        default -> {}
      }
    }
    cycles(includes, "INCLUDE_CYCLE", "Include cycle: ");
  }

  /**
   * Semantic package checks (ADR 0008 §7): redundant imports (of the importer itself, of a package
   * enclosing it, whose names it already sees, or of a package it already imports), merge cycles,
   * and merges between a package and a package that contains it or that it contains (UML {@code
   * PackageMerge} rules). Only imports and merges between packages (or the model) are checked;
   * other ends are structural findings.
   */
  private void checkPackages() {
    var merges = new HashMap<UUID, List<UUID>>();
    var imported = new HashSet<List<UUID>>();
    var imports =
        model.elements().values().stream()
            .filter(PackageImport.class::isInstance)
            .map(PackageImport.class::cast)
            .filter(i -> betweenPackages(i.ownerId(), i.importedPackageId()))
            .sorted(Comparator.comparing(PackageImport::id))
            .toList();
    for (var i : imports) {
      var importer = model.element(i.ownerId()).map(Element::label).orElse("?");
      var target = model.element(i.importedPackageId()).map(Element::label).orElse("?");
      String reason = null;
      if (i.importedPackageId().equals(i.ownerId())) reason = "imports itself";
      else if (encloses(i.importedPackageId(), i.ownerId()))
        reason = "imports '" + target + "', which encloses it, so its names are already visible";
      else if (!imported.add(List.of(i.ownerId(), i.importedPackageId())))
        reason = "imports '" + target + "' more than once";
      if (reason != null)
        out.add(
            Diagnostic.warning(
                "REDUNDANT_PACKAGE_IMPORT",
                path(i),
                "'" + importer + "' " + reason,
                i.id(),
                i.ownerId(),
                i.importedPackageId()));
    }
    for (var e : model.elements().values()) {
      if (!(e instanceof PackageMerge m) || !betweenPackages(m.ownerId(), m.mergedPackageId()))
        continue;
      merges.computeIfAbsent(m.ownerId(), k -> new ArrayList<>()).add(m.mergedPackageId());
      if (m.ownerId().equals(m.mergedPackageId())) continue; // a cycle, reported below
      var receiving = model.element(m.ownerId()).map(Element::label).orElse("?");
      var merged = model.element(m.mergedPackageId()).map(Element::label).orElse("?");
      String relation = null;
      if (encloses(m.mergedPackageId(), m.ownerId())) relation = "which contains it";
      else if (encloses(m.ownerId(), m.mergedPackageId())) relation = "which it contains";
      if (relation != null)
        out.add(
            Diagnostic.error(
                "INVALID_PACKAGE_MERGE",
                path(m),
                "'"
                    + receiving
                    + "' merges '"
                    + merged
                    + "', "
                    + relation
                    + "; a package cannot merge a package it contains or is contained in",
                m.id(),
                m.ownerId(),
                m.mergedPackageId()));
    }
    cycles(merges, "PACKAGE_MERGE_CYCLE", "Package merge cycle: ");
  }

  /**
   * Activity scope (ADR 0008 §9, §14, ADR 0009, ADR 0010): a flow is owned by its source node or
   * activity, and its two ends are owned by one activity, or both outside activities; a node's
   * partition belongs to the node's activity (directly or through enclosing partitions), so a node
   * outside an activity has none. Only elements whose owner and references resolve with the right
   * kinds are checked here.
   */
  private void checkActivityScope() {
    for (var e : model.elements().values()) {
      if (e.ownerId() == null) continue;
      var activity =
          model.elements().get(e.ownerId()) instanceof UmlActivity a ? a : (UmlActivity) null;
      if (e instanceof ActivityEdge f) {
        var source = model.elements().get(f.ownerId());
        var node = model.elements().get(f.targetId());
        if (source == null
            || node == null
            || !UmlRules.FLOW_ENDS.contains(source.kind())
            || !UmlRules.FLOW_ENDS.contains(node.kind())
            || source.ownerId() == null
            || node.ownerId() == null) continue;
        var flowActivity = Activities.activityOfNode(model.elements().get(source.ownerId()));
        var nodeActivity = Activities.activityOfNode(model.elements().get(node.ownerId()));
        if (Objects.equals(nodeActivity, flowActivity)) continue;
        out.add(
            Diagnostic.error(
                "ACTIVITY_EDGE_OUT_OF_SCOPE",
                path(f),
                f.label()
                    + " from '"
                    + source.label()
                    + (flowActivity == null
                        ? "', which is outside activities,"
                        : "' of activity '" + model.elements().get(flowActivity).label() + "'")
                    + " ends at '"
                    + node.label()
                    + (nodeActivity == null
                        ? "', which is not in that activity"
                        : "', which is a node of activity '"
                            + model.elements().get(nodeActivity).label()
                            + "'"),
                f.id(),
                node.id()));
        continue;
      }
      var partition = Activities.partition(e);
      if (partition == null || !(model.elements().get(partition) instanceof ActivityPartition p))
        continue;
      if (activity == null) {
        out.add(
            Diagnostic.error(
                "PARTITION_OUT_OF_SCOPE",
                path(e),
                "'"
                    + e.label()
                    + "' is not in an activity but is in partition '"
                    + p.name()
                    + "'; show it in the lane of what executes it instead",
                e.id(),
                p.id()));
        continue;
      }
      var owning = Activities.activityOf(lookup(), p.id());
      if (owning.isPresent() && !owning.get().equals(activity.id()))
        out.add(
            Diagnostic.error(
                "PARTITION_OUT_OF_SCOPE",
                path(e),
                "'"
                    + e.label()
                    + "' of activity '"
                    + activity.name()
                    + "' is in partition '"
                    + p.name()
                    + "', which is not a partition of that activity",
                e.id(),
                p.id()));
    }
  }

  /**
   * Semantic activity checks (ADR 0008 §9): initial nodes have no incoming and final nodes no
   * outgoing flows; decision and fork nodes have at most one incoming, merge and join nodes at most
   * one outgoing flow; control flows do not touch object nodes; an object flow has an object node
   * at one end (warning, as pins are not supported); a call behavior action calls an activity
   * (warning).
   */
  /**
   * An action in the lane of an object, class or component calls one of its functions (ADR 0008
   * §14, warning): an operation it owns, inherits or provides, or an activity it owns. Actors have
   * no functions; control and object nodes and unbound calls (reported already) are not checked.
   */
  private void checkResponsible(Element e) {
    if (!UmlRules.ACTIONS.contains(e.kind())) return;
    if (e instanceof CallBehaviorAction a && a.behaviorId() == null) return;
    if (e instanceof CallOperationAction a && a.operationId() == null) return;
    var responsible = model.elements().get(Activities.responsible(e));
    if (responsible == null
        || responsible instanceof UmlActor
        || !UmlRules.LANE_KINDS.contains(responsible.kind())) return;
    var performers = Activities.performers(lookup(), responsible.id());
    if (Activities.callsFunctionOf(lookup(), e, performers)) return;
    out.add(
        Diagnostic.warning(
            "ACTION_NOT_A_FUNCTION",
            path(e),
            "'"
                + e.label()
                + "' is executed by '"
                + responsible.label()
                + "' but "
                + (performers.isEmpty()
                    ? "that object has no class, so it has no operations to call"
                    : "does not call one of its operations or activities")
                + "; make it a call operation or call behavior action of '"
                + responsible.label()
                + "'",
            e.id(),
            responsible.id()));
  }

  private void checkActivities() {
    var incoming = new HashMap<UUID, List<ActivityEdge>>();
    var outgoing = new HashMap<UUID, List<ActivityEdge>>();
    var elements = model.elements().values().stream().sorted(Comparator.comparing(Element::id));
    for (var e : (Iterable<Element>) elements::iterator) {
      if (e instanceof ActivityEdge f) {
        incoming.computeIfAbsent(f.targetId(), k -> new ArrayList<>()).add(f);
        outgoing.computeIfAbsent(f.ownerId(), k -> new ArrayList<>()).add(f);
        var source = model.elements().get(f.ownerId());
        var target = model.elements().get(f.targetId());
        if (source == null || target == null) continue;
        boolean sourceObject = UmlRules.OBJECT_NODES.contains(source.kind());
        boolean targetObject = UmlRules.OBJECT_NODES.contains(target.kind());
        if (f.kind() == ElementKind.CONTROL_FLOW && (sourceObject || targetObject))
          out.add(
              Diagnostic.error(
                  "INVALID_CONTROL_FLOW",
                  path(f),
                  "Control flow from '"
                      + source.label()
                      + "' to '"
                      + target.label()
                      + "' ends at an object node; use an object flow",
                  f.id(),
                  (sourceObject ? source : target).id()));
        if (f.kind() == ElementKind.OBJECT_FLOW
            && !sourceObject
            && !targetObject
            && UmlRules.FLOW_ENDS.contains(source.kind())
            && UmlRules.FLOW_ENDS.contains(target.kind()))
          out.add(
              Diagnostic.warning(
                  "OBJECT_FLOW_WITHOUT_OBJECT_NODE",
                  path(f),
                  "Object flow from '"
                      + source.label()
                      + "' to '"
                      + target.label()
                      + "' has no object node at either end; show the object as an object node"
                      + " between them",
                  f.id()));
      }
      if (e instanceof CallBehaviorAction a && a.behaviorId() == null)
        out.add(
            Diagnostic.warning(
                "UNBOUND_CALL_BEHAVIOR_ACTION",
                path(a),
                "Call behavior action '" + a.name() + "' does not call an activity",
                a.id()));
      if (e instanceof CallOperationAction a && a.operationId() == null)
        out.add(
            Diagnostic.warning(
                "UNBOUND_CALL_OPERATION_ACTION",
                path(a),
                "Call operation action '" + a.name() + "' does not call an operation",
                a.id()));
      checkResponsible(e);
    }
    for (var e : model.elements().values()) {
      if (!(e instanceof ControlNode c)) continue;
      var in = incoming.getOrDefault(c.id(), List.of());
      var outs = outgoing.getOrDefault(c.id(), List.of());
      String problem =
          switch (c.kind()) {
            case INITIAL_NODE -> in.isEmpty() ? null : "has incoming flows";
            case ACTIVITY_FINAL_NODE, FLOW_FINAL_NODE ->
                outs.isEmpty() ? null : "has outgoing flows";
            case DECISION_NODE, FORK_NODE ->
                in.size() <= 1 ? null : "has " + in.size() + " incoming flows; at most one";
            case MERGE_NODE, JOIN_NODE ->
                outs.size() <= 1 ? null : "has " + outs.size() + " outgoing flows; at most one";
            default -> null;
          };
      if (problem == null) continue;
      var flows = new ArrayList<UUID>();
      flows.add(c.id());
      for (var f :
          c.kind() == ElementKind.INITIAL_NODE
                  || c.kind() == ElementKind.DECISION_NODE
                  || c.kind() == ElementKind.FORK_NODE
              ? in
              : outs) flows.add(f.id());
      out.add(
          Diagnostic.error(
              c.kind() == ElementKind.INITIAL_NODE
                  ? "INITIAL_NODE_INCOMING"
                  : c.kind() == ElementKind.ACTIVITY_FINAL_NODE
                          || c.kind() == ElementKind.FLOW_FINAL_NODE
                      ? "FINAL_NODE_OUTGOING"
                      : "INVALID_CONTROL_NODE_EDGES",
              path(c),
              ControlNode.defaultLabel(c.kind())
                  + (c.name().isEmpty() ? "" : " '" + c.name() + "'")
                  + " "
                  + problem,
              flows.toArray(UUID[]::new)));
    }
  }

  /**
   * Transition scope (ADR 0008 §10, ADR 0009): a transition is owned by its source vertex, and its
   * target is a vertex of the same state machine. Only transitions whose ends resolve with the
   * right kinds are checked here.
   */
  private void checkTransitionScope() {
    for (var e : model.elements().values()) {
      if (!(e instanceof Transition t)
          || !(model.elements().get(t.ownerId()) instanceof Element source)
          || !UmlRules.VERTICES.contains(source.kind())) continue;
      var machine = StateMachines.machineOf(lookup(), source.id());
      var vertex = model.elements().get(t.targetId());
      if (machine.isEmpty() || vertex == null || !UmlRules.VERTICES.contains(vertex.kind()))
        continue;
      var owning = StateMachines.machineOf(lookup(), vertex.id());
      if (owning.isPresent() && !owning.equals(machine))
        out.add(
            Diagnostic.error(
                "TRANSITION_OUT_OF_SCOPE",
                path(t),
                "Transition of state machine '"
                    + model.elements().get(machine.get()).label()
                    + "' ends at '"
                    + vertex.label()
                    + "', which is not a vertex of that state machine",
                t.id(),
                vertex.id()));
    }
  }

  /**
   * Semantic state machine checks (ADR 0008 §10): a state machine has a region; a region has at
   * most one initial pseudostate; an initial pseudostate has no incoming and at most one outgoing
   * transition, without a guard; a final state has no outgoing transitions; a fork has at most one
   * incoming, a join and a history pseudostate at most one outgoing transition; transitions leaving
   * pseudostates have no trigger; transitions entering a join have neither trigger nor guard.
   */
  private void checkStateMachines() {
    var incoming = new HashMap<UUID, List<Transition>>();
    var outgoing = new HashMap<UUID, List<Transition>>();
    var initials = new HashMap<UUID, List<Pseudostate>>();
    var elements = model.elements().values().stream().sorted(Comparator.comparing(Element::id));
    for (var e : (Iterable<Element>) elements::iterator) {
      switch (e) {
        case Transition t -> {
          incoming.computeIfAbsent(t.targetId(), k -> new ArrayList<>()).add(t);
          outgoing.computeIfAbsent(t.ownerId(), k -> new ArrayList<>()).add(t);
          if (!t.trigger().isEmpty()
              && model.elements().get(t.ownerId()) instanceof Pseudostate source)
            out.add(
                Diagnostic.error(
                    "TRIGGER_ON_PSEUDOSTATE_TRANSITION",
                    path(t),
                    "Transition from "
                        + vertexLabel(source)
                        + " has trigger '"
                        + firstLine(t.trigger())
                        + "'; transitions leaving pseudostates are taken without an event",
                    t.id(),
                    source.id()));
          if ((!t.trigger().isEmpty() || !t.guard().isEmpty())
              && model.elements().get(t.targetId()) instanceof Pseudostate target
              && target.pseudostateKind() == PseudostateKind.JOIN)
            out.add(
                Diagnostic.error(
                    "INVALID_JOIN_TRANSITION",
                    path(t),
                    "Transition into "
                        + vertexLabel(target)
                        + " must have neither trigger nor guard",
                    t.id(),
                    target.id()));
        }
        case Pseudostate p when p.pseudostateKind() == PseudostateKind.INITIAL ->
            initials.computeIfAbsent(p.ownerId(), k -> new ArrayList<>()).add(p);
        case UmlStateMachine m when StateMachines.regions(lookup(), m.id()).isEmpty() ->
            out.add(
                Diagnostic.warning(
                    "STATE_MACHINE_WITHOUT_REGION",
                    path(m),
                    "State machine '" + m.name() + "' has no region; its states belong to one",
                    m.id()));
        default -> {}
      }
    }
    for (var list : initials.values())
      if (list.size() > 1
          && model.elements().get(list.getFirst().ownerId()) instanceof Region region)
        out.add(
            Diagnostic.error(
                "MULTIPLE_INITIAL_PSEUDOSTATES",
                path(list.getFirst()),
                "Region '"
                    + region.label()
                    + "' has "
                    + list.size()
                    + " initial pseudostates; at most one",
                list.stream().map(Element::id).toArray(UUID[]::new)));
    var vertices = model.elements().values().stream().sorted(Comparator.comparing(Element::id));
    for (var e : (Iterable<Element>) vertices::iterator) {
      var in = incoming.getOrDefault(e.id(), List.of());
      var outs = outgoing.getOrDefault(e.id(), List.of());
      String code = null;
      String problem = null;
      List<Transition> involved = List.of();
      if (e instanceof FinalState && !outs.isEmpty()) {
        code = "FINAL_STATE_OUTGOING";
        problem = "has outgoing transitions";
        involved = outs;
      } else if (e instanceof Pseudostate p) {
        switch (p.pseudostateKind()) {
          case INITIAL -> {
            code = "INVALID_INITIAL_PSEUDOSTATE";
            if (!in.isEmpty()) {
              problem = "has incoming transitions";
              involved = in;
            } else if (outs.size() > 1) {
              problem = "has " + outs.size() + " outgoing transitions; at most one";
              involved = outs;
            } else if (outs.size() == 1 && !outs.getFirst().guard().isEmpty()) {
              problem = "has a guarded outgoing transition";
              involved = outs;
            }
          }
          case FORK -> {
            code = "INVALID_PSEUDOSTATE_TRANSITIONS";
            if (in.size() > 1) {
              problem = "has " + in.size() + " incoming transitions; at most one";
              involved = in;
            }
          }
          case JOIN, DEEP_HISTORY, SHALLOW_HISTORY -> {
            code = "INVALID_PSEUDOSTATE_TRANSITIONS";
            if (outs.size() > 1) {
              problem = "has " + outs.size() + " outgoing transitions; at most one";
              involved = outs;
            }
          }
          default -> {}
        }
      }
      if (problem == null) continue;
      var ids = new ArrayList<UUID>();
      ids.add(e.id());
      for (var t : involved) ids.add(t.id());
      out.add(
          Diagnostic.error(
              code,
              path(e),
              Character.toUpperCase(vertexLabel(e).charAt(0))
                  + vertexLabel(e).substring(1)
                  + " "
                  + problem,
              ids.toArray(UUID[]::new)));
    }
  }

  /**
   * Message scope (ADR 0008 §11, ADR 0009): a message's ends (its owner and its target) are
   * lifelines of the interaction of its {@code enclosingId}. Only messages whose interaction and
   * ends resolve with the right kinds are checked here.
   */
  private void checkMessageScope() {
    for (var e : model.elements().values()) {
      if (!(e instanceof Message m)) continue;
      var interaction = Interactions.interactionOf(lookup(), m.enclosingId());
      if (interaction.isEmpty()) continue;
      for (var end : new LinkedHashSet<>(List.of(m.ownerId(), m.targetId()))) {
        if (!(model.elements().get(end) instanceof Lifeline lifeline)) continue;
        if (!lifeline.ownerId().equals(interaction.get()))
          out.add(
              Diagnostic.error(
                  "MESSAGE_OUT_OF_SCOPE",
                  path(m),
                  "Message of interaction '"
                      + model.elements().get(interaction.get()).label()
                      + "' connects lifeline '"
                      + lifelineLabel(lifeline)
                      + "', which is not a lifeline of that interaction",
                  m.id(),
                  lifeline.id()));
      }
    }
  }

  /**
   * Semantic interaction checks (ADR 0008 §11): a combined fragment has an operand, and exactly one
   * for opt, loop, break, neg and assert; a lifeline created by a create message takes part in no
   * message before it and is created once; a deleted lifeline takes part in no later message; a
   * reply answers an unanswered synchronous call. Creation and deletion follow every path through
   * the fragments: alternatives (alt, opt, loop, break, neg) may each be taken or skipped, so only
   * what holds on every path is reported. Parallel operands are checked independently, with
   * possible creations from their siblings; their definite effects unite at the join.
   */
  private void checkInteractions() {
    var elements = model.elements().values().stream().sorted(Comparator.comparing(Element::id));
    for (var e : (Iterable<Element>) elements::iterator) {
      switch (e) {
        case CombinedFragment f -> {
          var operands = Interactions.operands(lookup(), f.id());
          if (operands.isEmpty())
            out.add(
                Diagnostic.warning(
                    "COMBINED_FRAGMENT_WITHOUT_OPERAND",
                    path(f),
                    "Combined fragment '"
                        + f.label()
                        + "' has no operand; its messages belong to one",
                    f.id()));
          else if (f.interactionOperator().singleOperand() && operands.size() > 1) {
            var ids = new ArrayList<UUID>();
            ids.add(f.id());
            for (var operand : operands) ids.add(operand.id());
            out.add(
                Diagnostic.error(
                    "INVALID_OPERAND_COUNT",
                    path(f),
                    "Combined fragment '"
                        + f.label()
                        + "' has "
                        + operands.size()
                        + " operands; with operator "
                        + f.label()
                        + " it has exactly one",
                    ids.toArray(UUID[]::new)));
          }
        }
        case UmlInteraction i -> {
          new Lifetimes(i.id()).check();
          checkReplies(i);
        }
        default -> {}
      }
    }
  }

  /**
   * Semantic object checks (ADR 0008 §13): a slot gives a value to an attribute of its object's
   * classifier (or of a classifier it specializes), at most one slot per attribute; a link's
   * objects conform to the end types of its association; a lifeline representing a classified
   * object is typed by that classifier or not at all. Only references that resolve with the right
   * kinds are checked here; others are structural findings.
   */
  private void checkInstances() {
    var elements = model.elements().values().stream().sorted(Comparator.comparing(Element::id));
    for (var e : (Iterable<Element>) elements::iterator) {
      switch (e) {
        case InstanceSpecification i when classified(i) -> {
          var features = new HashSet<UUID>();
          for (var feature : Instances.features(lookup(), i.classifierId()))
            features.add(feature.id());
          var byFeature = new LinkedHashMap<UUID, List<Slot>>();
          for (var slot : Instances.slots(lookup(), i.id())) {
            if (!(model.elements().get(slot.definingFeatureId()) instanceof UmlAttribute feature))
              continue;
            byFeature.computeIfAbsent(feature.id(), k -> new ArrayList<>()).add(slot);
            if (!features.contains(feature.id()))
              out.add(
                  Diagnostic.warning(
                      "SLOT_FEATURE_NOT_IN_CLASSIFIER",
                      path(slot),
                      "Object '"
                          + instanceLabel(i)
                          + "' has a slot for '"
                          + model.element(feature.ownerId()).map(Element::label).orElse("?")
                          + "::"
                          + feature.name()
                          + "', which is not an attribute of "
                          + (i.classifierId() == null
                              ? "its classifier (it has none)"
                              : "'" + typeLabel(i.classifierId()) + "' or its generals"),
                      slot.id(),
                      feature.id()));
          }
          for (var entry : byFeature.entrySet()) {
            if (entry.getValue().size() < 2) continue;
            var ids = new ArrayList<UUID>();
            for (var slot : entry.getValue()) ids.add(slot.id());
            ids.sort(Comparator.naturalOrder());
            out.add(
                Diagnostic.error(
                    "DUPLICATE_SLOT",
                    path(entry.getValue().getFirst()),
                    "Object '"
                        + instanceLabel(i)
                        + "' has "
                        + entry.getValue().size()
                        + " slots for '"
                        + model.elements().get(entry.getKey()).label()
                        + "'; an attribute has at most one slot",
                    ids.toArray(UUID[]::new)));
          }
        }
        case Link l -> {
          if (l.associationId() == null
              || !(model.elements().get(l.associationId()) instanceof Association a)) continue;
          if (!(model.elements().get(l.ownerId()) instanceof InstanceSpecification source)
              || !(model.elements().get(l.targetId()) instanceof InstanceSpecification target)
              || !classified(source)
              || !classified(target)) continue;
          boolean straight =
              Instances.fits(lookup(), source.id(), a, 0)
                  && Instances.fits(lookup(), target.id(), a, 1);
          boolean reversed =
              Instances.fits(lookup(), source.id(), a, 1)
                  && Instances.fits(lookup(), target.id(), a, 0);
          if (!straight && !reversed)
            out.add(
                Diagnostic.warning(
                    "LINK_NOT_CONFORMING",
                    path(l),
                    "Link between '"
                        + instanceLabel(source)
                        + "' and '"
                        + instanceLabel(target)
                        + "' is an instance of association '"
                        + a.label()
                        + "', which connects '"
                        + typeLabel(a.ends().get(0).typeId())
                        + "' and '"
                        + typeLabel(a.ends().get(1).typeId())
                        + "'; the objects' classifiers do not conform to its ends",
                    l.id(),
                    a.id()));
        }
        case Lifeline l -> {
          var instance = Instances.instanceOf(lookup(), l).orElse(null);
          if (instance == null || instance.classifierId() == null || l.typeId() == null) continue;
          if (!l.typeId().equals(instance.classifierId()))
            out.add(
                Diagnostic.warning(
                    "LIFELINE_TYPE_MISMATCH",
                    path(l),
                    "Lifeline '"
                        + lifelineLabel(l)
                        + "' is typed by '"
                        + typeLabel(l.typeId())
                        + "' but represents object '"
                        + instanceLabel(instance)
                        + "' of '"
                        + typeLabel(instance.classifierId())
                        + "'; clear its type to use the object's",
                    l.id(),
                    instance.id()));
        }
        default -> {}
      }
    }
  }

  /** True when an object is unclassified or classified by a kind that may classify it. */
  private boolean classified(InstanceSpecification i) {
    return i.classifierId() == null
        || model
            .element(i.classifierId())
            .map(c -> UmlRules.INSTANCE_CLASSIFIERS.contains(c.kind()))
            .orElse(false);
  }

  /** "order", ":Order" or "order : Order": an object for messages. */
  private String instanceLabel(InstanceSpecification instance) {
    if (instance.classifierId() == null) return instance.label();
    var type = typeLabel(instance.classifierId());
    return instance.name().isEmpty() ? ":" + type : instance.name() + " : " + type;
  }

  private String typeLabel(UUID id) {
    return model.element(id).map(Element::label).orElse("?");
  }

  /** What is known about lifelines at a point of an interaction, over every path reaching it. */
  private record LifetimeState(Set<UUID> maybeCreated, Set<UUID> created, Set<UUID> destroyed) {
    static LifetimeState initial() {
      return new LifetimeState(Set.of(), Set.of(), Set.of());
    }

    LifetimeState with(Set<UUID> maybeCreated, Set<UUID> created, Set<UUID> destroyed) {
      return new LifetimeState(
          Set.copyOf(maybeCreated), Set.copyOf(created), Set.copyOf(destroyed));
    }

    /** The state after one of several paths: possible facts unite, certain ones intersect. */
    static LifetimeState merge(List<LifetimeState> paths) {
      var maybe = new HashSet<UUID>();
      Set<UUID> created = null, destroyed = null;
      for (var p : paths) {
        maybe.addAll(p.maybeCreated());
        if (created == null) {
          created = new HashSet<>(p.created());
          destroyed = new HashSet<>(p.destroyed());
        } else {
          created.retainAll(p.created());
          destroyed.retainAll(p.destroyed());
        }
      }
      return new LifetimeState(Set.copyOf(maybe), Set.copyOf(created), Set.copyOf(destroyed));
    }
  }

  /** Creation and destruction of the lifelines of one interaction, in order. */
  private final class Lifetimes {
    private final UUID interaction;
    private final Set<UUID> createdByMessage = new HashSet<>();
    private final Set<String> reported = new HashSet<>();

    Lifetimes(UUID interaction) {
      this.interaction = interaction;
      for (var m : Interactions.messages(lookup(), interaction))
        if (m.messageSort() == MessageSort.CREATE_MESSAGE) createdByMessage.add(m.targetId());
    }

    void check() {
      walk(interaction, LifetimeState.initial(), new HashSet<>());
    }

    private LifetimeState walk(UUID ownerId, LifetimeState state, Set<UUID> seen) {
      if (!seen.add(ownerId)) return state;
      for (var fragment : Interactions.fragments(lookup(), ownerId)) {
        if (fragment instanceof Message m) state = message(m, state);
        else if (fragment instanceof CombinedFragment f) {
          var operands = Interactions.operands(lookup(), f.id());
          if (f.interactionOperator().optional()) {
            var paths = new ArrayList<LifetimeState>();
            paths.add(state);
            for (var operand : operands) paths.add(walk(operand.id(), state, seen));
            state = LifetimeState.merge(paths);
          } else if (f.interactionOperator() == InteractionOperator.PAR) {
            // Every operand runs, but display order says nothing about their interleaving.
            // Other operands may create a participant before this operand uses it.
            var paths = new ArrayList<LifetimeState>();
            for (var operand : operands) {
              var possible = new HashSet<>(state.maybeCreated());
              for (var other : operands)
                if (!other.id().equals(operand.id()))
                  for (var m : Interactions.messages(lookup(), other.id()))
                    if (m.messageSort() == MessageSort.CREATE_MESSAGE
                        && !m.ownerId().equals(m.targetId())) possible.add(m.targetId());
              paths.add(
                  walk(
                      operand.id(),
                      state.with(possible, state.created(), state.destroyed()),
                      seen));
            }
            var maybe = new HashSet<>(state.maybeCreated());
            var created = new HashSet<>(state.created());
            var destroyed = new HashSet<>(state.destroyed());
            for (var path : paths) {
              maybe.addAll(path.maybeCreated());
              created.addAll(path.created());
              destroyed.addAll(path.destroyed());
            }
            state = state.with(maybe, created, destroyed);
          } else for (var operand : operands) state = walk(operand.id(), state, seen);
        }
      }
      return state;
    }

    private LifetimeState message(Message m, LifetimeState state) {
      boolean create = m.messageSort() == MessageSort.CREATE_MESSAGE;
      for (var end : new LinkedHashSet<>(List.of(m.ownerId(), m.targetId()))) {
        if (!(model.elements().get(end) instanceof Lifeline lifeline)) continue;
        // A create message is the first message its target receives (but not one it sends).
        boolean creating = create && end.equals(m.targetId()) && !end.equals(m.ownerId());
        if (create && m.ownerId().equals(m.targetId())
            || createdByMessage.contains(end) && !state.maybeCreated().contains(end) && !creating)
          report(
              "MESSAGE_BEFORE_CREATION",
              m,
              lifeline,
              "Lifeline '"
                  + lifelineLabel(lifeline)
                  + "' takes part in message '"
                  + m.label()
                  + "' before the create message that creates it");
        if (state.destroyed().contains(end))
          report(
              "MESSAGE_AFTER_DESTRUCTION",
              m,
              lifeline,
              "Lifeline '"
                  + lifelineLabel(lifeline)
                  + "' takes part in message '"
                  + m.label()
                  + "' after it has been deleted");
      }
      var maybe = new HashSet<>(state.maybeCreated());
      var created = new HashSet<>(state.created());
      var destroyed = new HashSet<>(state.destroyed());
      if (create) {
        if (created.contains(m.targetId())
            && model.elements().get(m.targetId()) instanceof Lifeline lifeline)
          report(
              "MULTIPLE_CREATE_MESSAGES",
              m,
              lifeline,
              "Lifeline '"
                  + lifelineLabel(lifeline)
                  + "' is created again by message '"
                  + m.label()
                  + "'; a lifeline is created once");
        // A lifeline cannot create itself: such a message is reported above and creates nothing.
        if (!m.ownerId().equals(m.targetId())) {
          maybe.add(m.targetId());
          created.add(m.targetId());
        }
      }
      if (m.messageSort() == MessageSort.DELETE_MESSAGE) destroyed.add(m.targetId());
      return state.with(maybe, created, destroyed);
    }

    private void report(String code, Message m, Lifeline lifeline, String message) {
      if (reported.add(code + "/" + m.id() + "/" + lifeline.id()))
        out.add(Diagnostic.error(code, path(m), message, m.id(), lifeline.id()));
    }
  }

  /** A synchronous call's participants; replies reverse the two ends. */
  private record Call(UUID caller, UUID receiver) {}

  /**
   * Possible outstanding call counts, independently for each pair of lifelines. Alternatives start
   * with the same incoming counts and join by maximum, so a warning means no incoming path can
   * supply a call. This avoids enumerating exponentially many combinations of independent branches.
   */
  private void checkReplies(UmlInteraction interaction) {
    replies(interaction.id(), new HashMap<>(), new HashSet<>());
  }

  private Map<Call, Integer> replies(UUID owner, Map<Call, Integer> calls, Set<UUID> seen) {
    if (!seen.add(owner)) return calls;
    for (var fragment : Interactions.fragments(lookup(), owner)) {
      if (fragment instanceof Message m) {
        if (m.messageSort() == MessageSort.SYNCH_CALL)
          calls.merge(new Call(m.ownerId(), m.targetId()), 1, Integer::sum);
        else if (m.messageSort() == MessageSort.REPLY) {
          var call = new Call(m.targetId(), m.ownerId());
          int count = calls.getOrDefault(call, 0);
          if (count > 0) calls.put(call, count - 1);
          else
            out.add(
                Diagnostic.warning(
                    "REPLY_WITHOUT_CALL",
                    path(m),
                    "Reply '"
                        + m.label()
                        + "' answers no unanswered synchronous call from '"
                        + model.element(m.targetId()).map(this::endLabel).orElse("?")
                        + "' to '"
                        + model.element(m.ownerId()).map(this::endLabel).orElse("?")
                        + "'",
                    m.id()));
        }
      } else if (fragment instanceof CombinedFragment f) {
        var operands = Interactions.operands(lookup(), f.id());
        if (f.interactionOperator().optional()) {
          var merged = new HashMap<>(calls); // A fragment may be skipped.
          for (var operand : operands)
            replies(operand.id(), new HashMap<>(calls), seen)
                .forEach((call, count) -> merged.merge(call, count, Math::max));
          calls = merged;
        } else if (f.interactionOperator() == InteractionOperator.PAR) {
          // A reply may be preceded by calls from any other operand. Seed those possibilities
          // without imposing an operand order; retain a conservative upper bound at the join.
          var additions = new HashMap<UUID, Map<Call, Integer>>();
          for (var operand : operands) {
            var added = new HashMap<Call, Integer>();
            for (var m : Interactions.messages(lookup(), operand.id()))
              if (m.messageSort() == MessageSort.SYNCH_CALL)
                added.merge(new Call(m.ownerId(), m.targetId()), 1, Integer::sum);
            additions.put(operand.id(), added);
          }
          var upper = new HashMap<>(calls);
          for (var added : additions.values())
            added.forEach((call, count) -> upper.merge(call, count, Integer::sum));
          var remaining = new HashMap<Call, Integer>();
          for (var operand : operands) {
            var incoming = new HashMap<>(upper);
            additions
                .get(operand.id())
                .forEach((call, count) -> incoming.merge(call, -count, Integer::sum));
            replies(operand.id(), incoming, seen)
                .forEach(
                    (call, count) ->
                        remaining.merge(
                            call,
                            count,
                            (a, b) -> (int) Math.min((long) a + b, upper.getOrDefault(call, 0))));
          }
          calls = operands.isEmpty() ? calls : remaining;
        } else {
          for (var operand : operands) calls = replies(operand.id(), calls, seen);
        }
      }
    }
    return calls;
  }

  private String endLabel(Element e) {
    return e instanceof Lifeline l ? lifelineLabel(l) : e.label();
  }

  /**
   * "shop", ":Shop" or "shop : Shop": a lifeline for messages, with the name and classifier of the
   * object it represents unless it has its own.
   */
  private String lifelineLabel(Lifeline lifeline) {
    var typeId = Instances.lifelineType(lookup(), lifeline);
    var name = Instances.lifelineName(lookup(), lifeline);
    var type = typeId == null ? null : model.elements().get(typeId);
    if (type == null) return name.isEmpty() ? lifeline.label() : name;
    return name.isEmpty() ? ":" + type.label() : name + " : " + type.label();
  }

  private static String firstLine(String text) {
    return text.lines().findFirst().orElse("");
  }

  /** "initial pseudostate 'Start'", "final state", "state 'Paid'": a vertex for messages. */
  private static String vertexLabel(Element vertex) {
    return switch (vertex) {
      case Pseudostate p ->
          p.pseudostateKind().label().toLowerCase(Locale.ROOT)
              + (p.name().isEmpty() ? "" : " '" + p.name() + "'");
      case FinalState f -> "final state" + (f.name().isEmpty() ? "" : " '" + f.name() + "'");
      default -> "state '" + vertex.label() + "'";
    };
  }

  /**
   * Semantic deployment checks (ADR 0008 §8): an artifact deployed to the same target, or
   * manifesting the same element, more than once. Both are warnings: the duplicate adds nothing,
   * and two branches that each add the same deployment merge into this state.
   */
  private void checkDeployments() {
    var deployed = new HashSet<List<UUID>>();
    var manifested = new HashSet<List<UUID>>();
    var relationships =
        model.elements().values().stream()
            .filter(e -> e instanceof Deployment || e instanceof Manifestation)
            .sorted(Comparator.comparing(Element::id))
            .toList();
    for (var e : relationships) {
      // Both run from the artifact: to the deployment target or to the manifested element.
      var ends = UmlRules.relationshipEnds(e);
      var artifact = ends.get(0);
      var other = ends.get(1);
      var seen = e instanceof Deployment ? deployed : manifested;
      if (seen.add(List.of(artifact, other))) continue;
      var artifactName = model.element(artifact).map(Element::label).orElse("?");
      var otherName = model.element(other).map(Element::label).orElse("?");
      out.add(
          e instanceof Deployment
              ? Diagnostic.warning(
                  "REDUNDANT_DEPLOYMENT",
                  path(e),
                  "'" + artifactName + "' is deployed to '" + otherName + "' more than once",
                  e.id(),
                  artifact,
                  other)
              : Diagnostic.warning(
                  "REDUNDANT_MANIFESTATION",
                  path(e),
                  "'" + artifactName + "' manifests '" + otherName + "' more than once",
                  e.id(),
                  artifact,
                  other));
    }
  }

  private boolean betweenPackages(UUID source, UUID target) {
    var owner = model.elements().get(source);
    return (owner instanceof UmlPackage || owner instanceof UmlModel)
        && model.elements().get(target) instanceof UmlPackage;
  }

  /** True when {@code outer} is a strict owner of {@code inner}; safe on ownership cycles. */
  private boolean encloses(UUID outer, UUID inner) {
    var seen = new HashSet<UUID>();
    var current = model.elements().get(inner);
    while (current != null && current.ownerId() != null && seen.add(current.id())) {
      if (current.ownerId().equals(outer)) return true;
      current = model.elements().get(current.ownerId());
    }
    return false;
  }

  private static final Set<ElementKind> ACTOR_PARTNERS =
      EnumSet.of(ElementKind.USE_CASE, ElementKind.CLASS, ElementKind.COMPONENT);

  /** Semantic interface checks: connector interface fit and redundant provide/require pairs. */
  private void checkInterfaces() {
    for (var e : model.elements().values()) {
      if (e instanceof Connector c
          && model.elements().containsKey(c.ownerId())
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
                                + model.elements().get(c.ownerId()).label()
                                + "' and '"
                                + model.elements().get(c.targetId()).label()
                                + "': "
                                + why,
                            c.id(),
                            c.ownerId(),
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
    cycles(parents, "GENERALIZATION_CYCLE", "Inheritance cycle: ");
  }

  /** Reports each cycle of the directed graph {@code edges} once, as an error with {@code code}. */
  private void cycles(Map<UUID, List<UUID>> edges, String code, String message) {
    var state = new HashMap<UUID, Integer>(); // 1 visiting, 2 done
    var reported = new HashSet<UUID>();
    for (var start : edges.keySet().stream().sorted().toList())
      visit(start, edges, state, new ArrayDeque<>(), reported, code, message);
  }

  private void visit(
      UUID node,
      Map<UUID, List<UUID>> parents,
      Map<UUID, Integer> state,
      Deque<UUID> stack,
      Set<UUID> reported,
      String code,
      String message) {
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
                code,
                first == null ? null : path(first),
                message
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
      visit(parent, parents, state, stack, reported, code, message);
    stack.pop();
    state.put(node, 2);
  }

  private void checkSiblings() {
    var byOwner = new HashMap<UUID, List<Element>>();
    var byScope = new HashMap<UUID, List<Element>>();
    for (var e : model.elements().values()) {
      if (e.ownerId() != null) byOwner.computeIfAbsent(e.ownerId(), k -> new ArrayList<>()).add(e);
      // A message is ordered among the fragments of its enclosing interaction or operand.
      if (e instanceof Element.Ordered o && o.orderScope() != null)
        byScope.computeIfAbsent(o.orderScope(), k -> new ArrayList<>()).add(e);
    }
    for (var members : byScope.values()) {
      var orderKeys = new HashMap<String, List<Element>>();
      // Messages and combined fragments share one order.
      for (var e : members)
        orderKeys
            .computeIfAbsent(
                UmlRules.orderGroup(e.kind()).iterator().next()
                    + "/"
                    + ((Element.Ordered) e).order(),
                k -> new ArrayList<>())
            .add(e);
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
    }
    for (var siblings : byOwner.values()) {
      var names = new HashMap<String, List<Element>>();
      // Activity nodes are not namespace members: two actions may share a name. Elements that may
      // be unnamed (relationships, regions, pseudostates, final states) are not compared.
      for (var e : siblings)
        if (UmlRules.requiresName(e.kind()) && !UmlRules.ACTIVITY_NODES.contains(e.kind()))
          names.computeIfAbsent(e.kind() + "/" + e.label(), k -> new ArrayList<>()).add(e);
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
    var interactions = new HashMap<UUID, Set<UUID>>();
    for (var node : model.nodes().values())
      Interactions.interactionOf(lookup(), node.elementId())
          .ifPresent(
              id -> interactions.computeIfAbsent(node.diagramId(), key -> new TreeSet<>()).add(id));
    for (var edge : model.edges().values())
      Interactions.interactionOf(lookup(), edge.elementId())
          .ifPresent(
              id -> interactions.computeIfAbsent(edge.diagramId(), key -> new TreeSet<>()).add(id));
    for (var d : model.diagrams().values()) {
      var path = "diagrams/" + d.id() + "/diagram.json";
      var owner = model.elements().get(d.ownerId());
      if (d.kind() == DiagramKind.SEQUENCE_DIAGRAM) {
        var shown = interactions.computeIfAbsent(d.id(), key -> new TreeSet<>());
        if (owner instanceof UmlInteraction) shown.add(owner.id());
        if (shown.size() > 1)
          out.add(
              Diagnostic.error(
                  "SEQUENCE_INTERACTION_MISMATCH",
                  path,
                  "A sequence diagram must show a single interaction",
                  d.id()));
      }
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
    checkViewNesting();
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

  private static String nodePath(DiagramNode n) {
    return "diagrams/" + n.diagramId() + "/nodes/" + n.id() + ".json";
  }

  /** A nested view's parent is a node of the same diagram, and nesting has no cycle. */
  private void checkViewNesting() {
    var cyclic = new HashSet<UUID>();
    for (var n : model.nodes().values()) {
      if (n.parentId() == null) continue;
      var parent = model.nodes().get(n.parentId());
      if (parent == null || !parent.diagramId().equals(n.diagramId())) {
        out.add(
            Diagnostic.error(
                "VIEW_PARENT_MISSING",
                nodePath(n),
                "Node view's parent " + n.parentId() + " is not a node of this diagram",
                n.id(),
                n.parentId()));
        continue;
      }
      var seen = new HashSet<UUID>();
      var current = n;
      while (current != null && current.parentId() != null && seen.add(current.id()))
        current = model.nodes().get(current.parentId());
      if (current != null && current.parentId() != null && current.id().equals(n.id()))
        cyclic.add(n.id());
    }
    for (var id : cyclic) {
      var n = model.nodes().get(id);
      out.add(
          Diagnostic.error(
              "VIEW_NESTING_CYCLE",
              nodePath(n),
              "Node view is nested in itself through its parents",
              n.id()));
    }
  }

  /**
   * A nested view's parent shows an element that contains the view's element ({@link ViewNesting});
   * the semantic counterpart of {@link #checkViewNesting}, since moving an element in the tree can
   * leave a view nested in a view of its former owner.
   */
  private void checkViewContainment() {
    for (var n : model.nodes().values()) {
      if (n.parentId() == null) continue;
      var parent = model.nodes().get(n.parentId());
      var diagram = model.diagrams().get(n.diagramId());
      var element = model.elements().get(n.elementId());
      // A parent that is not a node of this diagram is a structural finding already.
      if (parent == null || element == null || !parent.diagramId().equals(n.diagramId())) continue;
      var container = model.elements().get(parent.elementId());
      if (container == null) continue;
      // A port sits in the frame of a view of its component: it shares that view's parent.
      if (element instanceof UmlPort port && sharesFrame(n, port)) continue;
      if (diagram != null && !ViewNesting.allowed(diagram.kind()))
        out.add(
            Diagnostic.warning(
                "VIEW_NOT_CONTAINED",
                nodePath(n),
                "Views on a sequence diagram are not nested; '"
                    + element.label()
                    + "' is drawn inside '"
                    + container.label()
                    + "'",
                n.id(),
                parent.id()));
      else if (!ViewNesting.canNest(lookup(), element, container))
        out.add(
            Diagnostic.warning(
                "VIEW_NOT_CONTAINED",
                nodePath(n),
                "'"
                    + element.label()
                    + "' is drawn inside '"
                    + container.label()
                    + "', which does not contain it",
                n.id(),
                parent.id()));
    }
  }

  /** Whether a view of the port's component on the port view's diagram has the same parent. */
  private boolean sharesFrame(DiagramNode portView, UmlPort port) {
    return model.nodes().values().stream()
        .anyMatch(
            host ->
                host.elementId().equals(port.ownerId())
                    && host.diagramId().equals(portView.diagramId())
                    && Objects.equals(host.parentId(), portView.parentId()));
  }
}
