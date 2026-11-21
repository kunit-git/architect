package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Capability {@code org.architect.uml.rules/1}: the checks of the UML profile its rule language
 * cannot express, keyed by constraint code. Contract: for a constraint whose {@code capability} is
 * this one and an item of one of its targets, the findings with the constraint's code, category and
 * severity, reading only the snapshot; an unknown code yields nothing. The checks are those of the
 * format-1 validator, on generic items (docs/standards/uml-baseline.md):
 *
 * <ul>
 *   <li>{@code INVALID_NAME}, {@code INVALID_MULTIPLICITY}: the native name and multiplicity
 *       syntax; {@code INVALID_UNLIMITED_NATURAL}: an unlimited natural literal's value.
 *   <li>{@code INVALID_GENERALIZATION}: a specific classifier is of its general's kind or a
 *       specialization of it (UML {@code Classifier::maySpecializeType}).
 *   <li>Scopes (ADR 0006, 0008, 0009, 0010): {@code CONNECTOR_END_OUT_OF_SCOPE}, {@code
 *       ACTIVITY_EDGE_OUT_OF_SCOPE}, {@code PARTITION_OUT_OF_SCOPE}, {@code
 *       TRANSITION_OUT_OF_SCOPE}, {@code MESSAGE_OUT_OF_SCOPE}.
 *   <li>{@code DUPLICATE_NAME}, {@code DUPLICATE_PARAMETER_NAME}, {@code
 *       STEREOTYPE_NOT_APPLICABLE}, {@code INVALID_TAG_VALUE}, {@code
 *       CONNECTOR_INTERFACE_MISMATCH}, {@code REDUNDANT_INTERFACE}, {@code ACTION_NOT_A_FUNCTION}
 *       (ADR 0008 §14), {@code LINK_NOT_CONFORMING}.
 *   <li>Structured classifiers (clauses 10–11, {@link UmlStructure}): {@code
 *       PART_WITH_PORT_AMBIGUOUS}, {@code PART_WITH_PORT_MISMATCH}, {@code
 *       CONNECTOR_TYPE_MISMATCH}, {@code CONNECTOR_END_MULTIPLICITY}, {@code
 *       ASSOCIATION_END_UNTYPED}, {@code ASSOCIATION_SPECIALIZED_END_NUMBER}, {@code
 *       ASSOCIATION_SPECIALIZED_END_TYPES}, {@code COMPOSITE_END_MULTIPLICITY}, {@code
 *       ASSOCIATION_CLASS_SELF_END}, {@code RECEPTION_SIGNAL_STRUCTURE}, {@code
 *       ROLE_BINDING_SCOPE}, {@code COLLABORATION_USE_CONNECTORS}.
 *   <li>Namespaces and profiles (clauses 7 and 12, {@link UmlNamespaces}): {@code
 *       MEMBERS_NOT_DISTINGUISHABLE}, {@code PROFILE_NOT_APPLIED}, {@code
 *       REQUIRED_STEREOTYPE_MISSING}, {@code STEREOTYPE_NAME_CLASH}.
 *   <li>Common behavior (clause 13, {@link UmlBehaviors}): {@code
 *       BEHAVIOR_SPECIFICATION_NOT_FEATURE}, {@code BEHAVIOR_SPECIFICATION_NOT_UNIQUE}, {@code
 *       FUNCTION_PARAMETER_TYPES}, {@code TIME_EVENT_NEGATIVE}.
 *   <li>State machines (clause 14, {@link UmlStateMachines}): {@code FORK_TARGETS_NOT_ORTHOGONAL},
 *       {@code JOIN_SOURCES_NOT_ORTHOGONAL}, {@code CONNECTION_POINT_NOT_OF_SUBMACHINE}, {@code
 *       PROTOCOL_STATE_MACHINE_CONTENTS}, {@code PROTOCOL_TRANSITION_OUTSIDE_PROTOCOL}, {@code
 *       PROTOCOL_TRANSITION_OPERATION}.
 *   <li>Activities and actions (clauses 15–16, {@link UmlActivities}): {@code
 *       ACTIVITY_PARAMETER_NODES}, {@code ACTIVITY_PARAMETER_NODE_MISSING}, {@code
 *       PARTITION_REPRESENTS}, {@code GROUP_OUT_OF_SCOPE}, {@code NESTED_GROUP_OVERLAP}, {@code
 *       INTERRUPTING_EDGE}, {@code DECISION_INPUT_PARAMETERS}, {@code
 *       OBJECT_FLOW_BEHAVIOR_PARAMETERS}, {@code OBJECT_NODE_SELECTION_PARAMETERS}, {@code
 *       OBJECT_FLOW_ENDS}, {@code EXCEPTION_HANDLER_BODY}, {@code EXCEPTION_HANDLER_TYPE}, {@code
 *       PIN_FLOW_OUT_OF_NODE}, {@code VALUE_PIN_TYPE}, {@code ACTION_INPUT_PIN_ACTION}, {@code
 *       CALL_PINS_MISMATCH}, {@code CALL_OPERATION_TARGET}, {@code ACTION_PIN_MISSING}; the other
 *       actions and structured nodes ({@link UmlActionChecks}): {@code ACTION_REFERENCE_MISSING},
 *       {@code ACTION_PIN_MISMATCH}, {@code STRUCTURAL_FEATURE_NOT_ACCESSIBLE}, {@code
 *       VARIABLE_OUT_OF_SCOPE}, {@code LINK_END_DATA}, {@code READ_SELF_CONTEXT}, {@code
 *       REDUCER_PARAMETERS}, {@code CONDITIONAL_NODE_CLAUSES}, {@code LOOP_NODE_PARTS}.
 *   <li>Interactions (clause 17, {@link UmlInteractions}): {@code INTERACTION_REFERENCE_MISSING},
 *       {@code MESSAGE_SIGNATURE}, {@code MESSAGE_CONNECTOR}, {@code GATE_MATCHING}, {@code
 *       GENERAL_ORDERING_CYCLE}, {@code COMBINED_FRAGMENT_BREAK}, {@code CONTINUATION_PLACEMENT},
 *       {@code INTERACTION_USE_MISMATCH}, {@code ACTION_EXECUTION_ACTION}, {@code
 *       LIFELINE_REPRESENTS}, {@code PART_DECOMPOSITION_PART}.
 *   <li>Use cases (clause 18, {@link UmlUseCases}): {@code USE_CASE_ASSOCIATION}.
 *   <li>Deployments (clause 19, {@link UmlDeployments}): {@code DEPLOYMENT_SPECIFICATION_ELEMENTS}.
 *   <li>Information flows (clause 20, {@link UmlInformationFlows}): {@code INFORMATION_ITEM_FLOWS},
 *       {@code INFORMATION_FLOW_REALIZATION}.
 *   <li>Interaction paths: {@code MESSAGE_BEFORE_CREATION}, {@code MESSAGE_AFTER_DESTRUCTION},
 *       {@code MULTIPLE_CREATE_MESSAGES}, {@code REPLY_WITHOUT_CALL}.
 * </ul>
 */
final class UmlChecks implements ConstraintCheck {
  private static final Pattern MULTIPLICITY = Pattern.compile("(\\d+)(\\.\\.(\\d+|\\*))?");

  @Override
  public List<Finding> check(ProfileEnvironment env, ItemLookup model, Item item, Constraint c) {
    var uml = Uml.of(env, model);
    var out = new Out(c, item);
    switch (c.code()) {
      case "INVALID_NAME" -> name(item, out);
      case "INVALID_MULTIPLICITY" -> multiplicity(item, out);
      case "INVALID_UNLIMITED_NATURAL" -> {
        var value = text(item, "value");
        var problem = UmlValues.unlimitedNaturalProblem(value);
        if (problem != null) out.add("value", "'" + value + "': " + problem);
      }
      case "INVALID_GENERALIZATION" -> generalization(uml, item, out);
      case "CONNECTOR_END_OUT_OF_SCOPE" -> connector(uml, item, out);
      case "ACTIVITY_EDGE_OUT_OF_SCOPE" -> flow(uml, item, out);
      case "PARTITION_OUT_OF_SCOPE" -> partition(uml, item, out);
      case "TRANSITION_OUT_OF_SCOPE" -> transition(uml, item, out);
      case "MESSAGE_OUT_OF_SCOPE" -> message(uml, item, out);
      case "DUPLICATE_NAME" -> duplicateName(uml, item, out);
      case "DUPLICATE_PARAMETER_NAME" -> duplicateParameterName(uml, item, out);
      case "STEREOTYPE_NOT_APPLICABLE" -> applicable(uml, item, out);
      case "PROFILE_NOT_APPLIED" -> profileApplied(uml, item, out);
      case "REQUIRED_STEREOTYPE_MISSING" -> requiredStereotypes(uml, item, out);
      case "MEMBERS_NOT_DISTINGUISHABLE" -> distinguishable(uml, item, out);
      case "STEREOTYPE_NAME_CLASH" -> stereotypeName(item, out);
      case "BEHAVIOR_SPECIFICATION_NOT_FEATURE" -> specificationFeature(uml, item, out);
      case "BEHAVIOR_SPECIFICATION_NOT_UNIQUE" -> specificationUnique(uml, item, out);
      case "FUNCTION_PARAMETER_TYPES" -> functionParameters(uml, item, out);
      case "TIME_EVENT_NEGATIVE" -> timeEvent(uml, item, out);
      case "FORK_TARGETS_NOT_ORTHOGONAL", "JOIN_SOURCES_NOT_ORTHOGONAL" ->
          segments(uml, item, c.code().startsWith("FORK"), out);
      case "CONNECTION_POINT_NOT_OF_SUBMACHINE" -> connectionPoints(uml, item, out);
      case "PROTOCOL_STATE_MACHINE_CONTENTS" -> protocolContents(uml, item, out);
      case "PROTOCOL_TRANSITION_OUTSIDE_PROTOCOL" -> {
        if (!uml.is(UmlStateMachines.of(uml).containingStateMachine(item), "ProtocolStateMachine"))
          out.add("", "the protocol transition is not in a protocol state machine");
      }
      case "PROTOCOL_TRANSITION_OPERATION" -> protocolOperations(uml, item, out);
      case "ACTIVITY_PARAMETER_NODES", "ACTIVITY_PARAMETER_NODE_MISSING" ->
          parameterNodes(uml, item, c.code().endsWith("MISSING"), out);
      case "PARTITION_REPRESENTS" -> represents(uml, item, out);
      case "GROUP_OUT_OF_SCOPE" -> regions(uml, item, out);
      case "NESTED_GROUP_OVERLAP" -> overlap(uml, item, out);
      case "INTERRUPTING_EDGE" -> interrupting(uml, item, out);
      case "DECISION_INPUT_PARAMETERS" -> decisionInput(uml, item, out);
      case "OBJECT_FLOW_BEHAVIOR_PARAMETERS" -> {
        selection(uml, uml.follow(item, "selection"), null, "selection", out);
        transformation(uml, item, out);
      }
      case "OBJECT_NODE_SELECTION_PARAMETERS" ->
          selection(uml, uml.follow(item, "selection"), item, "selection", out);
      case "OBJECT_FLOW_ENDS" -> objectFlowEnds(uml, item, out);
      case "EXCEPTION_HANDLER_BODY" -> handlerBody(uml, item, out);
      case "EXCEPTION_HANDLER_TYPE" -> handlerType(uml, item, out);
      case "PIN_FLOW_OUT_OF_NODE" -> structuredPin(uml, item, out);
      case "VALUE_PIN_TYPE" -> valuePin(uml, item, out);
      case "ACTION_INPUT_PIN_ACTION" -> actionInputPin(uml, item, out);
      case "CALL_PINS_MISMATCH" -> callPins(uml, item, out);
      case "CALL_OPERATION_TARGET" -> callTarget(uml, item, out);
      case "ACTION_PIN_MISSING" -> missingPins(uml, item, out);
      case "INTERACTION_REFERENCE_MISSING" -> UmlInteractions.of(uml).missingReferences(item, out);
      case "MESSAGE_SIGNATURE" -> UmlInteractions.of(uml).signature(item, out);
      case "MESSAGE_CONNECTOR" -> UmlInteractions.of(uml).connector(item, out);
      case "GATE_MATCHING" -> UmlInteractions.of(uml).gate(item, out);
      case "GENERAL_ORDERING_CYCLE" -> UmlInteractions.of(uml).generalOrderingCycle(item, out);
      case "COMBINED_FRAGMENT_BREAK" -> UmlInteractions.of(uml).breakCoverage(item, out);
      case "CONTINUATION_PLACEMENT" -> UmlInteractions.of(uml).continuation(item, out);
      case "INTERACTION_USE_MISMATCH" -> UmlInteractions.of(uml).interactionUse(item, out);
      case "ACTION_EXECUTION_ACTION" -> UmlInteractions.of(uml).actionExecution(item, out);
      case "LIFELINE_REPRESENTS" -> UmlInteractions.of(uml).lifeline(item, out);
      case "PART_DECOMPOSITION_PART" -> UmlInteractions.of(uml).partDecomposition(item, out);
      case "USE_CASE_ASSOCIATION" -> UmlUseCases.of(uml).associations(item, out);
      case "DEPLOYMENT_SPECIFICATION_ELEMENTS" ->
          UmlDeployments.of(uml).specificationElements(item, out);
      case "INFORMATION_ITEM_FLOWS" -> UmlInformationFlows.of(uml).itemFlows(item, out);
      case "INFORMATION_FLOW_REALIZATION" -> UmlInformationFlows.of(uml).realization(item, out);
      case "ACTION_REFERENCE_MISSING" -> UmlActionChecks.of(uml).missingReferences(item, out);
      case "ACTION_PIN_MISMATCH" -> UmlActionChecks.of(uml).pinMismatch(item, out);
      case "STRUCTURAL_FEATURE_NOT_ACCESSIBLE" -> UmlActionChecks.of(uml).featureAccess(item, out);
      case "VARIABLE_OUT_OF_SCOPE" -> UmlActionChecks.of(uml).variableScope(item, out);
      case "LINK_END_DATA" -> UmlActionChecks.of(uml).linkEndData(item, out);
      case "READ_SELF_CONTEXT" -> UmlActionChecks.of(uml).readSelf(item, out);
      case "REDUCER_PARAMETERS" -> UmlActionChecks.of(uml).reducer(item, out);
      case "CONDITIONAL_NODE_CLAUSES" -> UmlActionChecks.of(uml).conditionalClauses(item, out);
      case "LOOP_NODE_PARTS" -> UmlActionChecks.of(uml).loopParts(item, out);
      case "INVALID_TAG_VALUE" -> tagValues(uml, item, out);
      case "TAG_DEFINITION_OUT_OF_SCOPE" -> tagScope(uml, item, out);
      case "TAG_DEFINITION_TYPE" -> tagType(uml, item, out);
      case "EXTENSION_POINT_OUT_OF_SCOPE" -> extensionPoint(uml, item, out);
      case "SELF_EXTEND" -> {
        if (item.ownerId().equals(ref(item, "extendedCase")))
          out.add("extendedCase", "use case " + uml.name(item.ownerId()) + " extends itself");
      }
      case "UNBOUND_CALL_BEHAVIOR_ACTION" -> {
        if (ref(item, "behavior") == null)
          out.add("behavior", "call behavior action " + text(item, "name") + " calls no behavior");
      }
      case "UNBOUND_CALL_OPERATION_ACTION" -> {
        if (ref(item, "operation") == null)
          out.add(
              "operation", "call operation action " + text(item, "name") + " calls no operation");
      }
      case "CONNECTOR_INTERFACE_MISMATCH" -> interfaceFit(uml, item, out);
      case "REDUNDANT_INTERFACE" -> redundantInterface(uml, item, out);
      case "ACTION_NOT_A_FUNCTION" -> function(uml, item, out);
      case "LINK_NOT_CONFORMING" -> link(uml, item, out);
      case "MESSAGE_BEFORE_CREATION", "MESSAGE_AFTER_DESTRUCTION", "MULTIPLE_CREATE_MESSAGES" ->
          new Lifetimes(uml, item.id(), c.code(), out).check();
      case "REPLY_WITHOUT_CALL" -> replies(uml, item.id(), new HashMap<>(), new HashSet<>(), out);
      case "LIFELINE_TYPE_MISMATCH" -> lifelineType(uml, item, out);
      case "REDEFINED_LEAF", "REDEFINITION_OUT_OF_CONTEXT", "REDEFINITION_INCONSISTENT" ->
          redefinition(uml, item, c.code(), out);
      case "SUBSETTING_OUT_OF_CONTEXT", "SUBSETTING_INCONSISTENT" ->
          subsetting(uml, item, c.code(), out);
      case "DUPLICATE_PARAMETER_SET" -> parameterSet(uml, item, out);
      case "TEMPLATE_SUBSTITUTION_FORMAL" -> formals(uml, item, out);
      case "TEMPLATE_ARGUMENT_INCOMPATIBLE" -> argument(uml, item, out);
      case "EXTENDED_SIGNATURE_MISSING" -> extendedSignatures(uml, item, out);
      case "CLASSIFIER_ARGUMENT_NOT_CONSTRAINED" -> constrained(uml, item, out);
      case "OPERATION_DEFAULT_SIGNATURE" -> defaultOperation(uml, item, out);
      case "PART_WITH_PORT_AMBIGUOUS" -> ambiguousPart(uml, item, out);
      case "PART_WITH_PORT_MISMATCH" -> partWithPort(uml, item, out);
      case "CONNECTOR_TYPE_MISMATCH" -> connectorType(uml, item, out);
      case "CONNECTOR_END_MULTIPLICITY" -> connectorMultiplicity(uml, item, out);
      case "ASSOCIATION_END_UNTYPED" -> untypedEnds(uml, item, out);
      case "ASSOCIATION_SPECIALIZED_END_NUMBER", "ASSOCIATION_SPECIALIZED_END_TYPES" ->
          specializedEnds(uml, item, c.code(), out);
      case "COMPOSITE_END_MULTIPLICITY" -> compositeEnds(uml, item, out);
      case "ASSOCIATION_CLASS_SELF_END" -> associationClassEnds(uml, item, out);
      case "RECEPTION_SIGNAL_STRUCTURE" -> reception(uml, item, out);
      case "ROLE_BINDING_SCOPE" -> roleBindings(uml, item, out);
      case "COLLABORATION_USE_CONNECTORS" -> collaborationConnectors(uml, item, out);
      default -> {}
    }
    return out.findings;
  }

  /** Collects findings of one constraint for one item. */
  static final class Out {
    final Constraint constraint;
    final Item item;
    final List<Finding> findings = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();

    Out(Constraint constraint, Item item) {
      this.constraint = constraint;
      this.item = item;
    }

    void add(String path, String message, UUID... related) {
      var ids = new ArrayList<UUID>();
      ids.add(item.id());
      for (var id : related) if (id != null && !ids.contains(id)) ids.add(id);
      if (!seen.add(path + "|" + message)) return;
      findings.add(
          new Finding(
              constraint.category(),
              new Diagnostic(constraint.severity(), constraint.code(), message, path, ids)));
    }
  }

  // ---------------------------------------------------------------- values

  private static void name(Item item, Out out) {
    if (!(item.values().get("name") instanceof Text t)) return;
    var name = t.value();
    // Optional names may be empty (unnamed); a required one has multiplicity 1 and must be a name.
    if (name.isEmpty()) out.add("name", "the name is empty; an unnamed element has no name");
    else if (name.isBlank()) out.add("name", "a name must not be blank");
    else if (name.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f))
      out.add("name", "a name must not contain control characters");
  }

  private static void multiplicity(Item item, Out out) {
    var paths = new ArrayList<Map.Entry<String, String>>();
    if (item.values().get("multiplicity") instanceof Text t)
      paths.add(Map.entry("multiplicity", t.value()));
    if (item.values().get("ends") instanceof Many m)
      for (int i = 0; i < m.values().size(); i++)
        if (m.values().get(i) instanceof Struct s
            && s.fields().get("multiplicity") instanceof Text t)
          paths.add(Map.entry("ends[" + i + "].multiplicity", t.value()));
    for (var e : paths) {
      var problem = multiplicityProblem(e.getValue());
      if (problem != null) out.add(e.getKey(), "'" + e.getValue() + "': " + problem);
    }
  }

  /** Why {@code m} is not a multiplicity {@code L}, {@code L..U} or {@code *}, or null. */
  static String multiplicityProblem(String m) {
    if (m.equals("*")) return null;
    var matcher = MULTIPLICITY.matcher(m);
    if (!matcher.matches())
      return "a multiplicity is n, n..m, n..* or * (such as 1, 0..1, 1..*, *)";
    // The bounds XMI export accepts (Multiplicity.parse): no leading zeros, at most nine digits.
    for (var bound : new String[] {matcher.group(1), matcher.group(3)}) {
      if (bound == null || bound.equals("*")) continue;
      if (bound.length() > 1 && bound.startsWith("0")) return "a bound has no leading zeros";
      if (bound.length() > 9) return "a bound is at most 999999999";
    }
    if (matcher.group(3) != null && !matcher.group(3).equals("*")) {
      if (Integer.parseInt(matcher.group(3)) < Integer.parseInt(matcher.group(1)))
        return "the upper bound is below the lower bound";
      if (matcher.group(3).equals(matcher.group(1))) return "write " + matcher.group(1);
    }
    return null;
  }

  private static void generalization(Uml uml, Item g, Out out) {
    var specific = uml.owner(g);
    var general = uml.follow(g, "general");
    if (specific == null || general == null) return;
    if (!uml.env.isA(specific.stereotype(), general.stereotype()))
      out.add(
          "general",
          kind(specific)
              + " '"
              + text(specific, "name")
              + "' cannot generalize "
              + kind(general)
              + " '"
              + text(general, "name")
              + "'; a classifier specializes classifiers of its own kind",
          general.id());
  }

  // ---------------------------------------------------------------- scopes

  /**
   * UML's {@code Connector::roles}: each end is a role of the owner (or a parent), or a port of
   * such a role. A port of a part needs its part, which is inferred when only one part has the port
   * ({@link UmlStructure#partWithPort}).
   */
  private static void connector(Uml uml, Item c, Out out) {
    var structure = UmlStructure.of(uml);
    var roles = new HashSet<>(structure.allRoles(c.ownerId()));
    roles.addAll(structure.roles(c.ownerId()));
    for (var e : structure.ends(c)) {
      if (e.role() == null || roles.contains(e.role())) continue;
      // A role in another model that is not available is an unresolved warning, not out of scope.
      if (uml.item(e.role()).isEmpty() && uml.model.isForeign(e.role())) continue;
      var part = structure.partWithPort(c, e);
      if (part != null && roles.contains(part)) continue;
      if (part == null && structure.candidateParts(c, e).size() > 1) continue;
      out.add(
          "ends[" + e.index() + "].role",
          "end "
              + e.index()
              + " is attached to '"
              + uml.name(e.role())
              + "', which is neither a part or port of '"
              + uml.name(c.ownerId())
              + "' nor a port of one of its parts",
          e.role());
    }
  }

  private static void ambiguousPart(Uml uml, Item c, Out out) {
    var structure = UmlStructure.of(uml);
    for (var e : structure.ends(c)) {
      if (e.partWithPort() != null || structure.allRoles(c.ownerId()).contains(e.role())) continue;
      var parts = structure.candidateParts(c, e);
      if (parts.size() > 1)
        out.add(
            "ends[" + e.index() + "].partWithPort",
            "port '"
                + uml.name(e.role())
                + "' belongs to the type of several parts "
                + names(uml, parts)
                + "; choose the part with the port",
            parts.toArray(UUID[]::new));
    }
  }

  private static void partWithPort(Uml uml, Item c, Out out) {
    var structure = UmlStructure.of(uml);
    var classification = UmlClassification.of(uml);
    for (var e : structure.ends(c)) {
      if (e.partWithPort() == null || e.role() == null) continue;
      var part = uml.item(e.partWithPort()).orElse(null);
      var type = part == null ? null : ref(part, "type");
      boolean ok =
          uml.is(e.role(), "Port")
              && type != null
              && classification.members(type).stream().anyMatch(m -> m.id().equals(e.role()));
      if (!ok)
        out.add(
            "ends[" + e.index() + "].partWithPort",
            "'"
                + uml.name(e.role())
                + "' is not a port of the type of part '"
                + uml.name(e.partWithPort())
                + "'",
            e.partWithPort());
    }
  }

  private static void connectorType(Uml uml, Item c, Out out) {
    var association = uml.follow(c, "type");
    if (association == null) return;
    var structure = UmlStructure.of(uml);
    var classification = UmlClassification.of(uml);
    var ends = structure.ends(c);
    var defining = structure.associationEnds(association);
    if (ends.size() != defining.size()) {
      out.add(
          "type",
          "the connector has "
              + ends.size()
              + " ends; its association '"
              + text(association, "name")
              + "' has "
              + defining.size(),
          association.id());
      return;
    }
    for (var e : ends) {
      var type = structure.typeOf(e);
      var endType = defining.get(e.index()).type();
      if (type != null && endType != null && !classification.conformsTo(type, endType))
        out.add(
            "ends[" + e.index() + "].role",
            "end "
                + e.index()
                + " is typed by '"
                + uml.name(type)
                + "', which does not conform to the association end's type '"
                + uml.name(endType)
                + "'",
            association.id());
    }
  }

  private static void connectorMultiplicity(Uml uml, Item c, Out out) {
    var structure = UmlStructure.of(uml);
    for (var e : structure.ends(c)) {
      var defining = structure.definingEnd(c, e);
      if (defining == null || e.multiplicity() == null) continue;
      var end = UmlClassification.bounds(e.multiplicity());
      var limit = UmlClassification.bounds(defining.multiplicity());
      if (limit[0] > end[0] || !(limit[1] == -1 || (end[1] != -1 && end[1] <= limit[1])))
        out.add(
            "ends[" + e.index() + "].multiplicity",
            "the end's multiplicity "
                + e.multiplicity()
                + " is more general than its association end's "
                + defining.multiplicity());
    }
  }

  // ---------------------------------------------------------------- associations

  private static void untypedEnds(Uml uml, Item association, Out out) {
    for (var e : UmlStructure.of(uml).associationEnds(association))
      if (e.type() == null)
        out.add("ends[" + e.index() + "].type", "end " + e.index() + " has no type");
  }

  private static void specializedEnds(Uml uml, Item association, String code, Out out) {
    var structure = UmlStructure.of(uml);
    var classification = UmlClassification.of(uml);
    var ends = structure.associationEnds(association);
    for (var general : structure.generalAssociations(association)) {
      var generalEnds = structure.associationEnds(general);
      if (code.equals("ASSOCIATION_SPECIALIZED_END_NUMBER")) {
        if (generalEnds.size() != ends.size())
          out.add(
              "ends",
              "the association has "
                  + ends.size()
                  + " ends; its general '"
                  + text(general, "name")
                  + "' has "
                  + generalEnds.size(),
              general.id());
        continue;
      }
      for (int i = 0; i < Math.min(ends.size(), generalEnds.size()); i++) {
        var type = ends.get(i).type();
        var generalType = generalEnds.get(i).type();
        if (type != null && generalType != null && !classification.conformsTo(type, generalType))
          out.add(
              "ends[" + i + "].type",
              "end "
                  + i
                  + " is typed by '"
                  + uml.name(type)
                  + "', which does not conform to '"
                  + uml.name(generalType)
                  + "' of the general '"
                  + text(general, "name")
                  + "'",
              general.id());
      }
    }
  }

  private static void compositeEnds(Uml uml, Item association, Out out) {
    var structure = UmlStructure.of(uml);
    for (var e : structure.associationEnds(association)) {
      if (!e.aggregation().equals("composite")) continue;
      var opposite = structure.opposite(association, e.index());
      if (opposite == null) continue;
      int upper = UmlClassification.bounds(opposite.multiplicity())[1];
      if (upper == -1 || upper > 1)
        out.add(
            "ends[" + opposite.index() + "].multiplicity",
            "end "
                + e.index()
                + " is composite, so the whole at end "
                + opposite.index()
                + " has at most one; its multiplicity is "
                + opposite.multiplicity());
    }
  }

  private static void associationClassEnds(Uml uml, Item association, Out out) {
    var classification = UmlClassification.of(uml);
    for (var type : UmlStructure.of(uml).endTypes(association))
      if (type.equals(association.id())
          || classification.allParents(type).contains(association.id()))
        out.add(
            "ends",
            "association class '"
                + text(association, "name")
                + "' is the type of one of its ends, or a general of it",
            type);
  }

  // ---------------------------------------------------------------- signals and collaborations

  private static void reception(Uml uml, Item reception, Out out) {
    var signal = ref(reception, "signal");
    if (signal == null) return;
    var attributes = uml.children(signal, "Property");
    var parameters = uml.children(reception.id(), "Parameter");
    if (attributes.size() != parameters.size()) {
      out.add(
          "",
          "the reception has "
              + parameters.size()
              + " parameters; signal '"
              + uml.name(signal)
              + "' has "
              + attributes.size()
              + " attributes",
          signal);
      return;
    }
    for (int i = 0; i < attributes.size(); i++) {
      var a = attributes.get(i);
      var p = parameters.get(i);
      if (!literal(p, "direction").equals("in")
          || !text(p, "name").equals(text(a, "name"))
          || !Objects.equals(ref(p, "type"), ref(a, "type"))
          || !Arrays.equals(UmlClassification.bounds(p), UmlClassification.bounds(a)))
        out.add(
            "",
            "parameter "
                + (i + 1)
                + " '"
                + text(p, "name")
                + "' is not an in parameter of the name, type and multiplicity of attribute '"
                + text(a, "name")
                + "' of signal '"
                + uml.name(signal)
                + "'",
            p.id(),
            a.id());
    }
  }

  private record Binding(UUID role, UUID element) {}

  private static List<Binding> bindings(Item use) {
    var out = new ArrayList<Binding>();
    if (use.values().get("roleBindings") instanceof Many m)
      for (var v : m.values())
        if (v instanceof Struct s)
          out.add(
              new Binding(
                  s.fields().get("role") instanceof Ref r ? r.target() : null,
                  s.fields().get("element") instanceof Ref r ? r.target() : null));
    return out;
  }

  private static void roleBindings(Uml uml, Item use, Out out) {
    var elementOwners = new LinkedHashSet<UUID>();
    var roleOwners = new LinkedHashSet<UUID>();
    for (var b : bindings(use)) {
      uml.item(b.element()).ifPresent(e -> elementOwners.add(e.ownerId()));
      uml.item(b.role()).ifPresent(r -> roleOwners.add(r.ownerId()));
    }
    if (elementOwners.size() > 1)
      out.add(
          "roleBindings",
          "the bound elements belong to several classifiers " + names(uml, elementOwners),
          elementOwners.toArray(UUID[]::new));
    if (roleOwners.size() > 1)
      out.add(
          "roleBindings",
          "the bound roles belong to several collaborations " + names(uml, roleOwners),
          roleOwners.toArray(UUID[]::new));
  }

  /**
   * UML's {@code CollaborationUse::connectors}: the elements bound to the roles a connector of the
   * collaboration joins are joined by a connector of their classifier whose type is the same or
   * more general.
   */
  private static void collaborationConnectors(Uml uml, Item use, Out out) {
    var collaboration = ref(use, "type");
    if (collaboration == null) return;
    var structure = UmlStructure.of(uml);
    var classification = UmlClassification.of(uml);
    var bindings = bindings(use);
    for (var c : uml.children(collaboration, "Connector")) {
      var connected = new HashSet<UUID>();
      for (var e : structure.ends(c)) connected.add(e.role());
      var bound = new LinkedHashSet<UUID>();
      for (var b : bindings)
        if (connected.contains(b.role()) && b.element() != null) bound.add(b.element());
      if (bound.size() < 2) continue;
      var context = uml.item(bound.iterator().next()).map(Item::ownerId).orElse(null);
      var type = ref(c, "type");
      boolean joined = false;
      for (var d : context == null ? List.<Item>of() : uml.children(context, "Connector")) {
        var roles = new HashSet<UUID>();
        for (var e : structure.ends(d)) roles.add(e.role());
        var dType = ref(d, "type");
        if (roles.containsAll(bound)
            && (type == null || (dType != null && classification.conformsTo(type, dType)))) {
          joined = true;
          break;
        }
      }
      if (!joined)
        out.add(
            "roleBindings",
            "no connector of '"
                + uml.name(context)
                + "' joins "
                + names(uml, bound)
                + " as connector '"
                + text(c, "name")
                + "' of collaboration '"
                + uml.name(collaboration)
                + "' joins their roles",
            c.id());
    }
  }

  private static void flow(Uml uml, Item f, Out out) {
    var source = uml.owner(f);
    var target = uml.follow(f, "target");
    if (source == null || target == null || source.ownerId() == null || target.ownerId() == null)
      return;
    var flowActivity = uml.activityOfNode(source);
    var targetActivity = uml.activityOfNode(target);
    if (Objects.equals(flowActivity, targetActivity)) return;
    out.add(
        "target",
        "the flow from '"
            + text(source, "name")
            + (flowActivity == null
                ? "', which is outside activities,"
                : "' of activity '" + uml.name(flowActivity) + "'")
            + " ends at '"
            + text(target, "name")
            + (targetActivity == null
                ? "', which is not in that activity"
                : "', which is a node of activity '" + uml.name(targetActivity) + "'"),
        target.id());
  }

  private static void partition(Uml uml, Item element, Out out) {
    var activities = UmlActivities.of(uml);
    var activity = activities.containingActivity(element);
    var name = uml.is(element, "ActivityEdge") ? "the flow" : "'" + text(element, "name") + "'";
    for (var p : activities.partitions(element)) {
      var partition = uml.item(p).orElse(null);
      if (!uml.is(partition, "ActivityPartition")) continue;
      if (activity == null) {
        out.add(
            "partition",
            name
                + " is not in an activity but is in partition '"
                + text(partition, "name")
                + "'; show it in the lane of what executes it instead",
            partition.id());
        continue;
      }
      var owning = activities.groupActivity(partition);
      if (owning != null && !owning.id().equals(activity.id()))
        out.add(
            "partition",
            name
                + " of activity '"
                + text(activity, "name")
                + "' is in partition '"
                + text(partition, "name")
                + "', which is not a partition of that activity",
            partition.id());
    }
  }

  private static void transition(Uml uml, Item t, Out out) {
    var source = uml.owner(t);
    var target = uml.follow(t, "target");
    if (!uml.is(source, "Vertex") || !uml.is(target, "Vertex")) return;
    var machine = uml.machineOf(source.id());
    var owning = uml.machineOf(target.id());
    if (machine.isPresent() && owning.isPresent() && !owning.equals(machine))
      out.add(
          "target",
          "the transition of state machine '"
              + uml.name(machine.get())
              + "' ends at '"
              + text(target, "name")
              + "', which is not a vertex of that state machine",
          target.id());
  }

  private static void message(Uml uml, Item m, Out out) {
    var interaction = uml.interactionOf(ref(m, "enclosing"));
    if (interaction.isEmpty()) return;
    var ends = new LinkedHashSet<UUID>(Arrays.asList(m.ownerId(), ref(m, "receiver")));
    ends.remove(null);
    for (var end : ends) {
      var lifeline = uml.item(end).orElse(null);
      if (!uml.is(lifeline, "Lifeline")) continue;
      if (!interaction.get().equals(lifeline.ownerId()))
        out.add(
            end.equals(m.ownerId()) ? "" : "receiver",
            "the message of interaction '"
                + uml.name(interaction.get())
                + "' connects lifeline '"
                + text(lifeline, "name")
                + "', which is not a lifeline of that interaction",
            lifeline.id());
    }
  }

  // ---------------------------------------------------------------- semantic checks

  /**
   * Siblings of one kind share a name (warning). Activity nodes are not namespace members and
   * parameters have their own rule; elements that may be unnamed are compared only when named.
   */
  /**
   * Kinds whose names need not be distinct among siblings: activity nodes are not namespace
   * members, parameters have their own rule, and relationships, regions, final states,
   * pseudostates, lifelines and instance specifications may be unnamed or repeat a name.
   */
  private static final List<String> UNCOMPARED_NAMES =
      List.of(
          "ActivityNode",
          "Parameter",
          "Relationship",
          "Region",
          "FinalState",
          "Pseudostate",
          "Lifeline",
          "InstanceSpecification");

  private static void duplicateName(Uml uml, Item item, Out out) {
    if (item.ownerId() == null) return;
    for (var kind : UNCOMPARED_NAMES) if (uml.is(item, kind)) return;
    if (!(item.values().get("name") instanceof Text t) || t.value().isEmpty()) return;
    var name = t.value();
    var same =
        uml.model.children(item.ownerId()).stream()
            .filter(s -> s.stereotype().equals(item.stereotype()))
            .filter(s -> name.equals(text(s, "name")))
            .map(Item::id)
            .sorted()
            .toList();
    if (same.size() > 1)
      out.add(
          "name",
          same.size() + " " + kind(item) + " siblings are named '" + name + "'",
          same.toArray(UUID[]::new));
  }

  /**
   * Parameters of one operation (or behavior) have distinct names; unnamed ones are not compared.
   */
  private static void duplicateParameterName(Uml uml, Item item, Out out) {
    if (item.ownerId() == null || !uml.is(item, "Parameter")) return;
    if (!(item.values().get("name") instanceof Text t) || t.value().isEmpty()) return;
    var name = t.value();
    var same =
        uml.model.children(item.ownerId()).stream()
            .filter(s -> uml.is(s, "Parameter"))
            .filter(s -> name.equals(text(s, "name")))
            .map(Item::id)
            .sorted()
            .toList();
    if (same.size() > 1)
      out.add(
          "name",
          "parameters of one operation have distinct names: '" + name + "'",
          same.toArray(UUID[]::new));
  }

  private static void applicable(Uml uml, Item a, Out out) {
    var stereotype = uml.follow(a, "stereotype");
    var owner = uml.owner(a);
    if (!uml.is(stereotype, "Stereotype") || owner == null) return;
    var namespaces = UmlNamespaces.of(uml);
    var metaclasses = namespaces.metaclasses(stereotype.id());
    if (!namespaces.extendsElement(stereotype.id(), owner))
      out.add(
          "stereotype",
          "«"
              + text(stereotype, "name")
              + "» extends "
              + (metaclasses.isEmpty() ? "no element kinds" : String.join(", ", metaclasses))
              + " and cannot be applied to "
              + kind(owner)
              + " '"
              + text(owner, "name")
              + "'",
          stereotype.id(),
          owner.id());
  }

  /** The stereotype's profile is applied to a package containing the stereotyped element. */
  private static void profileApplied(Uml uml, Item a, Out out) {
    var stereotype = uml.follow(a, "stereotype");
    var owner = uml.owner(a);
    if (!uml.is(stereotype, "Stereotype") || owner == null) return;
    var namespaces = UmlNamespaces.of(uml);
    var profile = namespaces.containingProfile(stereotype);
    if (profile == null || namespaces.appliedProfiles(owner).contains(profile.id())) return;
    out.add(
        "stereotype",
        "profile "
            + text(profile, "name")
            + " of «"
            + text(stereotype, "name")
            + "» is not applied to a package containing "
            + kind(owner)
            + " '"
            + text(owner, "name")
            + "'",
        profile.id(),
        owner.id());
  }

  /** Each stereotype a required extension of an applied profile demands is applied. */
  private static void requiredStereotypes(Uml uml, Item element, Out out) {
    if (uml.is(element, "StereotypeApplication")) return;
    var required = UmlNamespaces.of(uml).requiredStereotypes(element);
    if (required.isEmpty()) return;
    var applied = new HashSet<UUID>();
    for (var a : uml.children(element.id(), "StereotypeApplication")) {
      var s = ref(a, "stereotype");
      if (s != null) applied.addAll(uml.generalsAndSelf(s));
    }
    for (var s : required)
      if (!applied.contains(s.id()))
        out.add(
            "",
            "«" + text(s, "name") + "» is required on every " + kind(element) + " but not applied",
            s.id());
  }

  /** The members of a namespace, imported and inherited ones included, can be told apart. */
  private static void distinguishable(Uml uml, Item namespace, Out out) {
    for (var pair : UmlNamespaces.of(uml).indistinguishableMembers(namespace.id())) {
      var a = pair.get(0);
      var b = pair.get(1);
      // Owned siblings of one kind are DUPLICATE_NAME's.
      if (namespace.id().equals(a.ownerId())
          && namespace.id().equals(b.ownerId())
          && a.stereotype().equals(b.stereotype())) continue;
      out.add(
          "",
          kind(a)
              + " '"
              + text(a, "name")
              + "' and "
              + kind(b)
              + " '"
              + text(b, "name")
              + "' are members of "
              + text(namespace, "name")
              + " that cannot be told apart",
          a.id(),
          b.id());
    }
  }

  /** UML's keywords (Annex C), which stereotype names should not repeat. */
  static final Set<String> KEYWORDS =
      Set.of(
          "abstraction",
          "access",
          "activity",
          "actor",
          "after",
          "all",
          "apply",
          "artifact",
          "artifacts",
          "at",
          "bind",
          "buildComponent",
          "centralBuffer",
          "component",
          "create",
          "datastore",
          "dataType",
          "decisionInput",
          "delegate",
          "deploy",
          "deployment spec",
          "device",
          "enumeration",
          "executionEnvironment",
          "extend",
          "external",
          "flow",
          "import",
          "include",
          "information",
          "interface",
          "iterative",
          "localPostcondition",
          "localPrecondition",
          "manifest",
          "merge",
          "metaclass",
          "model",
          "multicast",
          "multireceive",
          "occurrence",
          "parallel",
          "postcondition",
          "precondition",
          "primitive",
          "profile",
          "realization",
          "realize",
          "represents",
          "selection",
          "signal",
          "specification",
          "statemachine",
          "stereotype",
          "stream",
          "structured",
          "substitute",
          "transformation",
          "use",
          "when");

  private static void stereotypeName(Item stereotype, Out out) {
    var name = text(stereotype, "name");
    if (name.isEmpty()) return;
    var keyword = Character.toLowerCase(name.charAt(0)) + name.substring(1);
    if (KEYWORDS.contains(keyword))
      out.add("name", "stereotype " + name + " is named like the UML keyword «" + keyword + "»");
  }

  // ---------------------------------------------------------------- common behavior

  /** UML {@code Behavior::feature_of_context_classifier}: owned or inherited by the context. */
  private static void specificationFeature(Uml uml, Item behavior, Out out) {
    var specification = ref(behavior, "specification");
    if (specification == null) return;
    var context = UmlBehaviors.of(uml).context(behavior);
    if (context == null) {
      out.add("specification", "a behavior without a context is the method of a feature");
      return;
    }
    if (UmlClassification.of(uml).members(context.id()).stream()
        .noneMatch(m -> m.id().equals(specification)))
      out.add(
          "specification",
          uml.name(specification) + " is not a feature of " + uml.name(context.id()),
          specification,
          context.id());
  }

  // ---------------------------------------------------------------- state machines

  /**
   * UML {@code Pseudostate::transitions_outgoing} and {@code transitions_incoming}: a fork's
   * targets, or a join's sources, lie in different regions of one orthogonal state.
   */
  private static void segments(Uml uml, Item pseudostate, boolean fork, Out out) {
    if (!literal(pseudostate, "kind").equals(fork ? "fork" : "join")) return;
    var machines = UmlStateMachines.of(uml);
    var ends = new ArrayList<Item>();
    for (var t : fork ? machines.outgoing(pseudostate) : machines.incoming(pseudostate)) {
      var end = fork ? uml.follow(t, "target") : uml.owner(t);
      if (end != null) ends.add(end);
    }
    if (!machines.inOrthogonalRegions(ends))
      out.add(
          "",
          (fork
                  ? "the transitions leaving the fork enter "
                  : "the transitions into the join leave ")
              + String.join(", ", ends.stream().map(e -> label(uml, e)).toList())
              + ", which are not in different regions of one orthogonal state",
          ends.stream().map(Item::id).toArray(UUID[]::new));
  }

  /**
   * UML {@code State::destinations_or_sources_of_transitions}: the entry and exit points of a
   * connection point reference are those of its state's submachine.
   */
  private static void connectionPoints(Uml uml, Item reference, Out out) {
    var state = uml.owner(reference);
    var submachine = state == null ? null : ref(state, "submachine");
    if (submachine == null) return;
    for (var key : List.of("entry", "exit"))
      for (var id : refs(reference, key)) {
        var point = uml.item(id).orElse(null);
        if (point != null && !submachine.equals(point.ownerId()))
          out.add(
              key,
              label(uml, point) + " is not a connection point of " + uml.name(submachine),
              id,
              submachine);
      }
  }

  /**
   * UML {@code ProtocolStateMachine::deep_or_shallow_history}, {@code entry_exit_do} and {@code
   * protocol_transitions}.
   */
  private static void protocolContents(Uml uml, Item machine, Out out) {
    var machines = UmlStateMachines.of(uml);
    for (var v : machines.vertices(machine)) {
      if (uml.is(v, "Pseudostate")
          && List.of("deepHistory", "shallowHistory").contains(literal(v, "kind")))
        out.add("", "a protocol state machine has no history pseudostate", v.id());
      if (uml.is(v, "State"))
        for (var part : List.of("entry", "doActivity", "exit"))
          if (uml.part(v, part) != null)
            out.add("", label(uml, v) + " of a protocol state machine has a " + part, v.id());
      for (var t : machines.outgoing(v))
        if (!uml.is(t, "ProtocolTransition"))
          out.add(
              "",
              "a transition leaving " + label(uml, v) + " is not a protocol transition",
              t.id());
    }
  }

  /**
   * UML {@code ProtocolTransition::refers_to_operation}: the operations of its call events are
   * features of the machine's context classifier (the interface whose protocol it is).
   */
  private static void protocolOperations(Uml uml, Item transition, Out out) {
    var machine = UmlStateMachines.of(uml).containingStateMachine(transition);
    if (machine == null) return;
    var context = UmlBehaviors.of(uml).context(machine);
    if (context == null && uml.is(uml.owner(machine), "Interface")) context = uml.owner(machine);
    if (context == null) return;
    var members = UmlClassification.of(uml).members(context.id()).stream().map(Item::id).toList();
    for (var operation : UmlStateMachines.of(uml).referred(transition))
      if (!members.contains(operation))
        out.add(
            "triggers",
            uml.name(operation) + " is not a feature of " + uml.name(context.id()),
            operation,
            context.id());
  }

  /** UML {@code Behavior::most_one_behavior}: one method per feature in a context. */
  private static void specificationUnique(Uml uml, Item behavior, Out out) {
    var specification = ref(behavior, "specification");
    if (specification == null) return;
    var behaviors = UmlBehaviors.of(uml);
    var context = behaviors.context(behavior);
    if (context == null) return;
    for (var other : uml.children(context.id(), "Behavior"))
      if (!other.id().equals(behavior.id()) && specification.equals(ref(other, "specification")))
        out.add(
            "specification",
            uml.name(context.id()) + " has another method of " + uml.name(specification),
            other.id());
  }

  /** UML {@code FunctionBehavior::types_of_parameters}. */
  private static void functionParameters(Uml uml, Item function, Out out) {
    var behaviors = UmlBehaviors.of(uml);
    for (var p : UmlClassification.of(uml).parameters(function)) {
      var type = ref(p, "type");
      if (type == null || !uml.is(type, "DataType") || !behaviors.hasAllDataTypeAttributes(type))
        out.add(
            "",
            "parameter " + text(p, "name") + " is not typed by a data type of data types",
            p.id());
    }
  }

  /** UML {@code TimeEvent::when_non_negative}: a literal time is not negative. */
  private static void timeEvent(Uml uml, Item event, Out out) {
    var when = uml.part(event, "when");
    var expr = uml.part(when, "expr");
    if (expr == null) return;
    UmlValues.integerValue(expr)
        .filter(v -> v.signum() < 0)
        .ifPresent(v -> out.add("", "the time event is at " + v, when.id()));
  }

  private static void tagValues(Uml uml, Item a, Out out) {
    if (!(a.values().get("values") instanceof Many m)) return;
    for (int i = 0; i < m.values().size(); i++) {
      if (!(m.values().get(i) instanceof Struct s && s.fields().get("tag") instanceof Ref r))
        continue;
      var tag = uml.item(r.target()).orElse(null);
      if (tag == null) continue;
      var type = uml.follow(tag, "type");
      var value = s.fields().get("value") instanceof Text t ? t.value() : "";
      var problem = tagValueProblem(uml, type, value);
      if (problem != null)
        out.add(
            "values[" + i + "].value",
            "tagged value " + text(tag, "name") + " is \"" + value + "\": " + problem,
            tag.id());
    }
  }

  /** Each tagged value names a tag definition of the applied stereotype or one it specializes. */
  private static void tagScope(Uml uml, Item a, Out out) {
    var stereotype = ref(a, "stereotype");
    if (stereotype == null || !(a.values().get("values") instanceof Many m)) return;
    var scope = uml.generalsAndSelf(stereotype);
    for (int i = 0; i < m.values().size(); i++) {
      if (!(m.values().get(i) instanceof Struct s && s.fields().get("tag") instanceof Ref r))
        continue;
      var tag = uml.item(r.target()).orElse(null);
      if (tag != null && !scope.contains(tag.ownerId()))
        out.add(
            "values[" + i + "].tag",
            "tagged value "
                + text(tag, "name")
                + " is not a tag definition of stereotype "
                + uml.name(stereotype),
            tag.id());
    }
  }

  /** A tag definition, an attribute of a stereotype, is typed by a primitive type if typed. */
  private static void tagType(Uml uml, Item property, Out out) {
    var type = uml.follow(property, "type");
    if (uml.is(uml.owner(property), "Stereotype") && type != null && !uml.is(type, "PrimitiveType"))
      out.add(
          "type",
          "tag definition "
              + text(property, "name")
              + " is typed by "
              + uml.name(type.id())
              + ", which is not a primitive type",
          type.id());
  }

  /** The extension point of an extend is one of the extended use case. */
  private static void extensionPoint(Uml uml, Item extend, Out out) {
    var point = uml.follow(extend, "extensionLocation");
    var extended = ref(extend, "extendedCase");
    if (point != null && extended != null && !extended.equals(point.ownerId()))
      out.add(
          "extensionLocation",
          "extension point "
              + text(point, "name")
              + " is not one of the extended use case "
              + uml.name(extended),
          point.id());
  }

  /**
   * Why {@code value} is not a value of a tag typed by {@code type}: the UML primitive types are
   * checked by name; any other or no type accepts any text.
   */
  static String tagValueProblem(Uml uml, Item type, String value) {
    if (!uml.is(type, "PrimitiveType")) return null;
    return switch (text(type, "name")) {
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

  private static void interfaceFit(Uml uml, Item c, Out out) {
    var kind = uml.connectorKind(c).orElse(null);
    if (kind == null) return;
    var structure = UmlStructure.of(uml);
    var ends = structure.ends(c);
    if (ends.size() != 2) return;
    var a = ends.get(0);
    var b = ends.get(1);
    var sourceId = structure.offered(a);
    var targetId = structure.offered(b);
    if (sourceId == null || targetId == null) return;
    var source = uml.interfaces(sourceId);
    var target = uml.interfaces(targetId);
    if (source.isEmpty() || target.isEmpty()) return;
    if (kind.equals("assembly")) {
      if (uml.matched(target.provided(), source.required()).isEmpty()
          && uml.matched(source.provided(), target.required()).isEmpty())
        out.add("", "neither end provides an interface the other end requires", a.role(), b.role());
      return;
    }
    boolean sourceBoundary = structure.isBoundary(c, a);
    var boundary = sourceBoundary ? source : target;
    var inner = sourceBoundary ? target : source;
    var missingProvided = new TreeSet<>(boundary.provided());
    missingProvided.removeAll(uml.matched(inner.provided(), boundary.provided()));
    var missingRequired = new TreeSet<UUID>();
    for (var r : boundary.required())
      if (inner.required().stream().noneMatch(i -> uml.satisfies(r, i))) missingRequired.add(r);
    var parts = new ArrayList<String>();
    if (!missingProvided.isEmpty())
      parts.add("the inner end does not provide " + names(uml, missingProvided));
    if (!missingRequired.isEmpty())
      parts.add("the inner end does not require " + names(uml, missingRequired));
    if (!parts.isEmpty()) out.add("", String.join("; ", parts), a.role(), b.role());
  }

  private static String names(Uml uml, Collection<UUID> ids) {
    return ids.stream().map(id -> "'" + uml.name(id) + "'").toList().toString();
  }

  private static void redundantInterface(Uml uml, Item classifier, Out out) {
    var direct = uml.direct(classifier.id());
    var both = new TreeSet<>(direct.provided());
    both.retainAll(direct.required());
    for (var id : both)
      out.add(
          "", text(classifier, "name") + " both provides and requires '" + uml.name(id) + "'", id);
  }

  /**
   * An action in the lane of an object, class or component calls one of its functions (ADR 0008
   * §14): an operation it owns, inherits or provides, or an activity it owns. Actors have no
   * functions; unbound calls are reported by their own rules.
   */
  private static void function(Uml uml, Item action, Out out) {
    if (uml.is(action, "CallBehaviorAction") && ref(action, "behavior") == null) return;
    if (uml.is(action, "CallOperationAction") && ref(action, "operation") == null) return;
    var responsible = uml.follow(action, "responsible");
    if (responsible == null || uml.is(responsible, "Actor")) return;
    var performers = performers(uml, responsible);
    if (callsFunctionOf(uml, action, performers)) return;
    out.add(
        "responsible",
        "'"
            + text(action, "name")
            + "' is executed by '"
            + text(responsible, "name")
            + "' but "
            + (performers.isEmpty()
                ? "that object has no class, so it has no operations to call"
                : "does not call one of its operations or activities")
            + "; make it a call operation or call behavior action of '"
            + text(responsible, "name")
            + "'",
        responsible.id());
  }

  private static Set<UUID> performers(Uml uml, Item responsible) {
    var starts =
        uml.is(responsible, "InstanceSpecification")
            ? uml.classifiers(responsible)
            : List.of(responsible.id());
    var out = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>();
    for (var id : starts) if (uml.is(id, "Class") || uml.is(id, "Component")) queue.add(id);
    while (!queue.isEmpty()) {
      var next = queue.poll();
      for (var id : uml.generalsAndSelf(next))
        if (out.add(id)) for (var part : uml.children(id, "Component")) queue.add(part.id());
    }
    return out;
  }

  private static boolean callsFunctionOf(Uml uml, Item action, Set<UUID> performers) {
    if (uml.is(action, "CallOperationAction")) {
      var operation = uml.follow(action, "operation");
      if (operation == null) return false;
      var owner = operation.ownerId();
      if (performers.contains(owner)) return true;
      for (var performer : performers)
        for (var provided : uml.interfaces(performer).provided())
          if (uml.generalsAndSelf(provided).contains(owner)) return true;
      return false;
    }
    if (uml.is(action, "CallBehaviorAction")) {
      var seen = new HashSet<UUID>();
      for (var id = ref(action, "behavior"); id != null && seen.add(id); ) {
        if (performers.contains(id)) return true;
        id = uml.item(id).map(Item::ownerId).orElse(null);
      }
    }
    return false;
  }

  private static void link(Uml uml, Item l, Out out) {
    var association = uml.follow(l, "association");
    if (!uml.is(association, "Association")) return;
    var source = l.ownerId();
    var target = ref(l, "target");
    if (!classified(uml, source) || !classified(uml, target)) return;
    var types = uml.endTypes(association);
    boolean straight = uml.fits(source, types.get(0)) && uml.fits(target, types.get(1));
    boolean reversed = uml.fits(source, types.get(1)) && uml.fits(target, types.get(0));
    if (!straight && !reversed)
      out.add(
          "association",
          "the link is an instance of association '"
              + text(association, "name")
              + "', which connects '"
              + uml.name(types.get(0))
              + "' and '"
              + uml.name(types.get(1))
              + "'; the objects' classifiers do not conform to its ends",
          association.id());
  }

  private static boolean classified(Uml uml, UUID instance) {
    var i = uml.item(instance).orElse(null);
    if (!uml.is(i, "InstanceSpecification")) return false;
    var classifiers = uml.classifiers(i);
    return classifiers.isEmpty() || classifiers.stream().noneMatch(c -> uml.is(c, "PrimitiveType"));
  }

  private static void lifelineType(Uml uml, Item lifeline, Out out) {
    var instance = uml.instanceOf(lifeline);
    var type = ref(lifeline, "type");
    if (instance == null || type == null) return;
    var classifiers = uml.classifiers(instance);
    if (classifiers.isEmpty()) return;
    for (var c : classifiers) if (uml.generalsAndSelf(c).contains(type)) return;
    out.add(
        "type",
        "lifeline '"
            + uml.lifelineName(lifeline)
            + "' is typed by '"
            + uml.name(type)
            + "' but represents object '"
            + text(instance, "name")
            + "' of "
            + names(uml, classifiers),
        type,
        instance.id());
  }

  // ---------------------------------------------------------------- classification

  private static String label(Uml uml, Item item) {
    var name = text(item, "name");
    var owner = uml.owner(item);
    var prefix = owner == null || text(owner, "name").isEmpty() ? "" : text(owner, "name") + "::";
    return kind(item) + " '" + prefix + (name.isEmpty() ? "(unnamed)" : name) + "'";
  }

  private static void redefinition(Uml uml, Item item, String code, Out out) {
    var c = UmlClassification.of(uml);
    for (var id : c.redefinedElements(item)) {
      var redefined = uml.item(id).orElse(null);
      if (redefined == null) continue;
      var key = redefinitionKey(uml, item, id);
      switch (code) {
        case "REDEFINED_LEAF" -> {
          if (bool(redefined, "isLeaf"))
            out.add(key, label(uml, redefined) + " is a leaf and cannot be redefined", id);
        }
        case "REDEFINITION_OUT_OF_CONTEXT" -> {
          if (!c.isRedefinitionContextValid(item, redefined))
            out.add(
                key,
                label(uml, redefined)
                    + " is not a member of a general of the classifier owning "
                    + label(uml, item),
                id);
        }
        default -> {
          if (!c.isConsistentWith(redefined, item))
            out.add(
                key,
                label(uml, item)
                    + " is not consistent with the "
                    + label(uml, redefined)
                    + " it redefines (kind, type, multiplicity or parameters)",
                id);
        }
      }
    }
  }

  private static String redefinitionKey(Uml uml, Item item, UUID target) {
    for (var p : uml.env.properties(item.stereotype()))
      if (p.key().startsWith("redefined") && refs(item, p.key()).contains(target)) return p.key();
    return "redefinedElement";
  }

  private static void subsetting(Uml uml, Item property, String code, Out out) {
    var c = UmlClassification.of(uml);
    var contexts = c.subsettingContext(property);
    for (var id : refs(property, "subsettedProperty")) {
      var subsetted = uml.item(id).orElse(null);
      if (subsetted == null) continue;
      if (code.equals("SUBSETTING_OUT_OF_CONTEXT")) {
        var theirs = c.subsettingContext(subsetted);
        var fits =
            !contexts.isEmpty()
                && contexts.stream()
                    .allMatch(sc -> theirs.stream().anyMatch(t -> c.conformsTo(sc, t)));
        if (!fits)
          out.add(
              "subsettedProperty",
              label(uml, property)
                  + " subsets "
                  + label(uml, subsetted)
                  + ", which is not a property of its classifier or a general of it",
              id);
      } else if (!c.subsets(property, subsetted))
        out.add(
            "subsettedProperty",
            label(uml, property)
                + " subsets "
                + label(uml, subsetted)
                + " but its type does not conform or its upper bound is larger",
            id);
    }
  }

  private static void parameterSet(Uml uml, Item set, Out out) {
    var mine = new HashSet<>(refs(set, "parameter"));
    for (var other : uml.children(set.ownerId(), "ParameterSet"))
      if (!other.id().equals(set.id()) && new HashSet<>(refs(other, "parameter")).equals(mine))
        out.add(
            "parameter",
            "parameter sets '"
                + text(set, "name")
                + "' and '"
                + text(other, "name")
                + "' have the same parameters",
            other.id());
  }

  // ---------------------------------------------------------------- templates

  private static void formals(Uml uml, Item binding, Out out) {
    var signature = uml.follow(binding, "signature");
    if (signature == null) return;
    var parameters =
        UmlClassification.of(uml).signatureParameters(signature).stream().map(Item::id).toList();
    for (var s : uml.parts(binding, "parameterSubstitutions")) {
      var formal = ref(s, "formal");
      if (formal != null && !parameters.contains(formal))
        out.add(
            "parameterSubstitutions",
            "a substitution's formal is not a parameter of the template signature of '"
                + uml.name(signature.ownerId())
                + "'",
            s.id(),
            formal);
    }
  }

  private static void argument(Uml uml, Item item, Out out) {
    var c = UmlClassification.of(uml);
    Item parametered;
    Item argument;
    String key;
    if (uml.is(item, "TemplateParameterSubstitution")) {
      parametered = uml.follow(uml.follow(item, "formal"), "parameteredElement");
      argument = uml.follow(item, "actual");
      key = "actual";
    } else {
      parametered = uml.follow(item, "parameteredElement");
      argument = uml.follow(item, "default");
      key = "default";
    }
    if (argument == null || parametered == null || c.isCompatibleWith(argument, parametered))
      return;
    out.add(
        key,
        label(uml, argument) + " is not compatible with parameter " + label(uml, parametered),
        argument.id(),
        parametered.id());
  }

  private static void extendedSignatures(Uml uml, Item signature, Out out) {
    var c = UmlClassification.of(uml);
    var classifier = uml.owner(signature);
    if (!uml.is(classifier, "Classifier")) return;
    var extended = c.extendedSignatures(signature);
    for (var parent : c.allParents(classifier.id())) {
      var theirs = uml.item(parent).map(p -> uml.part(p, "ownedTemplateSignature")).orElse(null);
      if (theirs != null && !extended.contains(theirs.id()))
        out.add(
            "extendedSignature",
            "the template signature of '"
                + text(classifier, "name")
                + "' does not extend the signature of its general '"
                + uml.name(parent)
                + "'",
            theirs.id());
    }
  }

  private static void constrained(Uml uml, Item parameter, Out out) {
    var c = UmlClassification.of(uml);
    var constraining = refs(parameter, "constrainingClassifier");
    if (constraining.isEmpty()) return;
    var substitutable = bool(parameter, "allowSubstitutable");
    var candidates = new ArrayList<Map.Entry<String, UUID>>();
    var parametered = ref(parameter, "parameteredElement");
    if (parametered != null) candidates.add(Map.entry("parameteredElement", parametered));
    for (var s : uml.referrers(parameter.id(), "formal"))
      if (uml.is(s, "TemplateParameterSubstitution") && ref(s, "actual") != null)
        candidates.add(Map.entry("actual", ref(s, "actual")));
    for (var candidate : candidates)
      for (var cc : constraining) {
        var id = candidate.getValue();
        if (c.conformsTo(id, cc) || (substitutable && c.isSubstitutableFor(id, cc))) continue;
        out.add(
            candidate.getKey(),
            "'"
                + uml.name(id)
                + "' is not '"
                + uml.name(cc)
                + "', a specialization of it"
                + (substitutable ? " or substitutable for it" : ""),
            id,
            cc);
      }
  }

  private static void defaultOperation(Uml uml, Item parameter, Out out) {
    var c = UmlClassification.of(uml);
    var operation = uml.follow(parameter, "parameteredElement");
    var fallback = uml.follow(parameter, "default");
    if (!uml.is(operation, "Operation") || !uml.is(fallback, "Operation")) return;
    var expected = c.parameters(operation);
    var actual = c.parameters(fallback);
    var same = expected.size() == actual.size();
    for (int i = 0; same && i < expected.size(); i++) {
      var a = expected.get(i);
      var b = actual.get(i);
      same =
          Objects.equals(ref(a, "type"), ref(b, "type"))
              && Arrays.equals(UmlClassification.bounds(a), UmlClassification.bounds(b))
              && literal(a, "direction").equals(literal(b, "direction"))
              && bool(a, "isOrdered") == bool(b, "isOrdered")
              && bool(a, "isUnique") == bool(b, "isUnique");
    }
    if (!same)
      out.add(
          "default",
          "the parameters of default operation '"
              + text(fallback, "name")
              + "' do not match those of '"
              + text(operation, "name")
              + "'",
          fallback.id());
  }

  // ---------------------------------------------------------------- interaction paths

  private record LifetimeState(Set<UUID> maybeCreated, Set<UUID> created, Set<UUID> destroyed) {
    static LifetimeState initial() {
      return new LifetimeState(Set.of(), Set.of(), Set.of());
    }

    LifetimeState with(Set<UUID> maybe, Set<UUID> created, Set<UUID> destroyed) {
      return new LifetimeState(Set.copyOf(maybe), Set.copyOf(created), Set.copyOf(destroyed));
    }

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

  /** Operators whose operands are alternatives that may all be skipped. */
  static boolean optional(String operator) {
    return switch (operator) {
      case "alt", "opt", "loop", "break", "neg" -> true;
      default -> false;
    };
  }

  /**
   * Creation and destruction of an interaction's lifelines along every path through its fragments
   * (format-1 semantics): alternatives may be taken or skipped, parallel operands are checked
   * independently with possible creations from their siblings. Reports only {@code code}.
   */
  private static final class Lifetimes {
    private final Uml uml;
    private final UUID interaction;
    private final String code;
    private final Out out;
    private final Set<UUID> createdByMessage = new HashSet<>();

    Lifetimes(Uml uml, UUID interaction, String code, Out out) {
      this.uml = uml;
      this.interaction = interaction;
      this.code = code;
      this.out = out;
      for (var m : uml.messages(interaction))
        if (literal(m, "messageSort").equals("createMessage"))
          createdByMessage.add(ref(m, "receiver"));
    }

    void check() {
      walk(interaction, LifetimeState.initial(), new HashSet<>());
    }

    private LifetimeState walk(UUID owner, LifetimeState state, Set<UUID> seen) {
      if (!seen.add(owner)) return state;
      for (var fragment : uml.fragments(owner)) {
        if (uml.is(fragment, "Message")) state = message(fragment, state);
        else {
          var operands = uml.operands(fragment.id());
          var operator = literal(fragment, "interactionOperator");
          if (optional(operator)) {
            var paths = new ArrayList<LifetimeState>();
            paths.add(state);
            for (var operand : operands) paths.add(walk(operand.id(), state, seen));
            state = LifetimeState.merge(paths);
          } else if (operator.equals("par")) {
            var paths = new ArrayList<LifetimeState>();
            for (var operand : operands) {
              var possible = new HashSet<>(state.maybeCreated());
              for (var other : operands)
                if (!other.id().equals(operand.id()))
                  for (var m : uml.messages(other.id()))
                    if (literal(m, "messageSort").equals("createMessage")
                        && m.ownerId() != null
                        && ref(m, "receiver") != null
                        && !m.ownerId().equals(ref(m, "receiver")))
                      possible.add(ref(m, "receiver"));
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

    private LifetimeState message(Item m, LifetimeState state) {
      var sort = literal(m, "messageSort");
      boolean create = sort.equals("createMessage");
      var sender = m.ownerId();
      var receiver = ref(m, "receiver");
      // Conformance reports missing ends. Invalid snapshots must still be fully diagnosable.
      if (sender == null || receiver == null) return state;
      for (var end : new LinkedHashSet<>(Arrays.asList(sender, receiver))) {
        var lifeline = uml.item(end).orElse(null);
        if (!uml.is(lifeline, "Lifeline")) continue;
        boolean creating = create && end.equals(receiver) && !end.equals(sender);
        if (code.equals("MESSAGE_BEFORE_CREATION")
            && ((create && sender.equals(receiver))
                || (createdByMessage.contains(end)
                    && !state.maybeCreated().contains(end)
                    && !creating)))
          out.add(
              "",
              "lifeline '"
                  + uml.lifelineName(lifeline)
                  + "' takes part in message '"
                  + text(m, "name")
                  + "' before the create message that creates it",
              m.id(),
              lifeline.id());
        if (code.equals("MESSAGE_AFTER_DESTRUCTION") && state.destroyed().contains(end))
          out.add(
              "",
              "lifeline '"
                  + uml.lifelineName(lifeline)
                  + "' takes part in message '"
                  + text(m, "name")
                  + "' after it has been deleted",
              m.id(),
              lifeline.id());
      }
      var maybe = new HashSet<>(state.maybeCreated());
      var created = new HashSet<>(state.created());
      var destroyed = new HashSet<>(state.destroyed());
      if (create) {
        var lifeline = uml.item(receiver).orElse(null);
        if (code.equals("MULTIPLE_CREATE_MESSAGES")
            && created.contains(receiver)
            && uml.is(lifeline, "Lifeline"))
          out.add(
              "",
              "lifeline '"
                  + uml.lifelineName(lifeline)
                  + "' is created again by message '"
                  + text(m, "name")
                  + "'; a lifeline is created once",
              m.id(),
              lifeline.id());
        if (!sender.equals(receiver)) {
          maybe.add(receiver);
          created.add(receiver);
        }
      }
      if (sort.equals("deleteMessage")) destroyed.add(receiver);
      return state.with(maybe, created, destroyed);
    }
  }

  /** A synchronous call's participants; replies reverse the two ends. */
  record Call(UUID caller, UUID receiver) {}

  /**
   * Possible outstanding call counts per pair of lifelines along the fragments (format-1
   * semantics): alternatives start from the same counts and join by maximum; parallel operands may
   * be preceded by any sibling's calls, bounded by their sum.
   */
  private static Map<Call, Integer> replies(
      Uml uml, UUID owner, Map<Call, Integer> calls, Set<UUID> seen, Out out) {
    if (!seen.add(owner)) return calls;
    for (var fragment : uml.fragments(owner)) {
      // Calls and replies pair up between lifelines; gates, lost and found messages do not.
      if (uml.is(fragment, "Message")
          && uml.is(uml.owner(fragment), "Lifeline")
          && uml.is(ref(fragment, "receiver"), "Lifeline")) {
        var sort = literal(fragment, "messageSort");
        var receiver = ref(fragment, "receiver");
        if (sort.equals("synchCall"))
          calls.merge(new Call(fragment.ownerId(), receiver), 1, Integer::sum);
        else if (sort.equals("reply")) {
          var call = new Call(receiver, fragment.ownerId());
          int count = calls.getOrDefault(call, 0);
          if (count > 0) calls.put(call, count - 1);
          else
            out.add(
                "",
                "reply '"
                    + text(fragment, "name")
                    + "' answers no unanswered synchronous call from '"
                    + uml.item(receiver).map(uml::lifelineName).orElse("?")
                    + "' to '"
                    + uml.item(fragment.ownerId()).map(uml::lifelineName).orElse("?")
                    + "'",
                fragment.id());
        }
        continue;
      }
      var operands = uml.operands(fragment.id());
      var operator = literal(fragment, "interactionOperator");
      if (optional(operator)) {
        var merged = new HashMap<>(calls);
        for (var operand : operands)
          replies(uml, operand.id(), new HashMap<>(calls), seen, out)
              .forEach((call, count) -> merged.merge(call, count, Math::max));
        calls = merged;
      } else if (operator.equals("par")) {
        var additions = new HashMap<UUID, Map<Call, Integer>>();
        for (var operand : operands) {
          var added = new HashMap<Call, Integer>();
          for (var m : uml.messages(operand.id()))
            if (literal(m, "messageSort").equals("synchCall"))
              added.merge(new Call(m.ownerId(), ref(m, "receiver")), 1, Integer::sum);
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
          replies(uml, operand.id(), incoming, seen, out)
              .forEach(
                  (call, count) ->
                      remaining.merge(
                          call,
                          count,
                          (a, b) -> (int) Math.min((long) a + b, upper.getOrDefault(call, 0))));
        }
        calls = operands.isEmpty() ? calls : remaining;
      } else for (var operand : operands) calls = replies(uml, operand.id(), calls, seen, out);
    }
    return calls;
  }

  // ---------------------------------------------------------------- activities (clause 15)

  /**
   * UML {@code Activity::maximum_one_parameter_node} and {@code maximum_two_parameter_nodes}: too
   * many activity parameter nodes for a parameter are an error, too few a warning ({@code
   * missing}).
   */
  private static void parameterNodes(Uml uml, Item activity, boolean missing, Out out) {
    for (var p : uml.parts(activity, "ownedParameters")) {
      var nodes =
          uml.children(activity.id(), "ActivityParameterNode").stream()
              .filter(n -> p.id().equals(ref(n, "parameter")))
              .toList();
      boolean inout = literal(p, "direction").equals("inout");
      int wanted = inout ? 2 : 1;
      var name = text(p, "name").isEmpty() ? "a parameter" : "parameter " + text(p, "name");
      if (missing) {
        if (nodes.size() < wanted)
          out.add(
              "",
              name + " has " + nodes.size() + " activity parameter node(s), not " + wanted,
              p.id());
        continue;
      }
      if (nodes.size() > wanted)
        out.add(
            "", name + " has " + nodes.size() + " activity parameter nodes, not " + wanted, p.id());
      var activities = UmlActivities.of(uml);
      if (inout
          && (nodes.stream().filter(n -> !activities.incoming(n).isEmpty()).count() > 1
              || nodes.stream().filter(n -> !activities.outgoing(n).isEmpty()).count() > 1))
        out.add(
            "",
            name + " is inout but more than one of its nodes has incoming or outgoing flows",
            p.id());
    }
  }

  /**
   * UML {@code ActivityPartition::represents_classifier}, {@code represents_property} and {@code
   * represents_property_and_is_contained}.
   */
  private static void represents(Uml uml, Item partition, Out out) {
    var activities = UmlActivities.of(uml);
    var parent = activities.superGroup(partition);
    var represented = uml.follow(partition, "represents");
    if (parent == null || represented == null) return;
    var outer = uml.follow(parent, "represents");
    if (uml.is(represented, "Property")) {
      var expected =
          uml.is(outer, "Classifier")
              ? outer.id()
              : uml.is(outer, "Property") ? ref(outer, "type") : null;
      if (outer != null && !Objects.equals(represented.ownerId(), expected))
        out.add(
            "represents",
            "'"
                + text(represented, "name")
                + "' is not a property of what partition '"
                + text(parent, "name")
                + "' represents",
            represented.id());
      return;
    }
    if (bool(partition, "isExternal")) return;
    if (uml.is(outer, "Classifier")) {
      out.add(
          "represents",
          "partition '"
              + text(parent, "name")
              + "' represents a classifier, so its subpartitions represent its properties",
          outer.id());
      return;
    }
    if (!uml.is(represented, "Classifier")) return;
    if (!uml.is(outer, "Classifier")) {
      out.add(
          "represents",
          "partition '" + text(parent, "name") + "' does not represent a classifier",
          parent.id());
      return;
    }
    boolean owned =
        represented.ownerId() != null
            && represented.ownerId().equals(outer.id())
            && (uml.is(represented, "Behavior") || uml.is(outer, "Class"));
    boolean composed = false;
    for (var a : uml.model.items()) {
      if (!uml.is(a, "Association") || owned || composed) continue;
      var ends = uml.parts(a, "memberEnds");
      for (var end : ends)
        if (literal(end, "aggregation").equals("composite")
            && represented.id().equals(ref(end, "type"))
            && ends.stream().anyMatch(o -> o != end && outer.id().equals(ref(o, "type"))))
          composed = true;
    }
    if (!owned && !composed)
      out.add(
          "represents",
          "'"
              + text(represented, "name")
              + "' is not owned by or a composite part of '"
              + text(outer, "name")
              + "', which the enclosing partition represents",
          represented.id(),
          outer.id());
  }

  /** UML {@code ActivityGroup::nodes_and_edges} for interruptible regions. */
  private static void regions(Uml uml, Item element, Out out) {
    var activities = UmlActivities.of(uml);
    var activity = activities.containingActivity(element);
    var keys =
        uml.is(element, "ActivityEdge") ? List.of("interrupts") : List.of("inInterruptibleRegion");
    for (var key : keys)
      for (var r : refs(element, key)) {
        var region = uml.item(r).orElse(null);
        if (region == null) continue;
        var owning = activities.groupActivity(region);
        if (owning != null && (activity == null || !owning.id().equals(activity.id())))
          out.add(
              key,
              "interruptible region '"
                  + text(region, "name")
                  + "' is a region of activity '"
                  + text(owning, "name")
                  + "'"
                  + (activity == null ? "" : ", not of '" + text(activity, "name") + "'"),
              region.id());
      }
  }

  /** UML {@code ActivityGroup::not_contained}: no node or flow is in nested partitions. */
  private static void overlap(Uml uml, Item element, Out out) {
    var activities = UmlActivities.of(uml);
    var partitions = activities.partitions(element);
    for (var p : partitions) {
      var partition = uml.item(p).orElse(null);
      if (partition == null) continue;
      for (var outer : activities.superPartitions(partition))
        if (partitions.contains(outer.id()))
          out.add(
              "partition",
              "it is in partition '"
                  + text(partition, "name")
                  + "' and in its enclosing partition '"
                  + text(outer, "name")
                  + "'",
              p,
              outer.id());
    }
  }

  /** UML {@code InterruptibleActivityRegion::interrupting_edges}. */
  private static void interrupting(Uml uml, Item edge, Out out) {
    var region = uml.follow(edge, "interrupts");
    if (region == null) return;
    var activities = UmlActivities.of(uml);
    var source = activities.source(edge);
    var target = uml.follow(edge, "target");
    if (source == null || !refs(source, "inInterruptibleRegion").contains(region.id()))
      out.add(
          "interrupts", "the flow does not leave a node of the region it interrupts", region.id());
    if (target != null && refs(target, "inInterruptibleRegion").contains(region.id()))
      out.add("interrupts", "the flow ends inside the region it interrupts", region.id());
    var activity = activities.groupActivity(region);
    var targetActivity = activities.containingActivity(target);
    if (target != null
        && activity != null
        && (targetActivity == null || !activity.id().equals(targetActivity.id())))
      out.add(
          "interrupts",
          "the flow ends outside the activity of the region it interrupts",
          region.id());
  }

  /**
   * UML {@code DecisionNode::parameters}, {@code zero_input_parameters}, {@code
   * incoming_object_one_input_parameter}, {@code incoming_control_one_input_parameter} and {@code
   * two_input_parameters}.
   */
  private static void decisionInput(Uml uml, Item decision, Out out) {
    var behavior = uml.follow(decision, "decisionInput");
    if (behavior == null) return;
    var classification = UmlClassification.of(uml);
    var parameters = classification.parameters(behavior);
    if (parameters.stream().anyMatch(p -> Set.of("out", "inout").contains(literal(p, "direction"))))
      out.add(
          "decisionInput",
          "the decision input behavior has an out or inout parameter",
          behavior.id());
    if (parameters.stream().filter(p -> literal(p, "direction").equals("return")).count() != 1)
      out.add(
          "decisionInput",
          "the decision input behavior does not have one return parameter",
          behavior.id());
    var incoming = UmlActivities.of(uml).incoming(decision);
    boolean control = incoming.stream().anyMatch(e -> uml.is(e, "ControlFlow"));
    boolean flow = ref(decision, "decisionInputFlow") != null;
    int wanted = flow ? (control ? 1 : 2) : (control ? 0 : 1);
    int inputs = classification.inputParameters(behavior).size();
    if (inputs != wanted)
      out.add(
          "decisionInput",
          "the decision input behavior has "
              + inputs
              + " input parameter(s); with "
              + (control ? "a control flow" : "object flows")
              + (flow ? " and a decision input flow" : "")
              + " entering the node it needs "
              + wanted,
          behavior.id());
  }

  /**
   * UML {@code ObjectFlow::input_and_output_parameter} and {@code
   * ObjectNode::input_output_parameter}: a selection has one input parameter, not unique and
   * multivalued (of a type the node conforms to), and one output parameter.
   */
  private static void selection(Uml uml, Item behavior, Item node, String key, Out out) {
    if (behavior == null) return;
    var classification = UmlClassification.of(uml);
    var inputs = classification.inputParameters(behavior);
    var outputs = classification.outputParameters(behavior);
    if (inputs.size() != 1 || outputs.size() != 1) {
      out.add(key, "the selection does not have one input and one output parameter", behavior.id());
      return;
    }
    var input = inputs.getFirst();
    if (bool(input, "isUnique") || !UmlClassification.is(input, 0, -1))
      out.add(
          key,
          "the input parameter of the selection is not a non-unique 0..* parameter",
          input.id());
    if (node != null
        && ref(node, "type") != null
        && ref(input, "type") != null
        && !classification.conformsTo(ref(node, "type"), ref(input, "type")))
      out.add(
          key,
          "the object node's type does not conform to the type of the selection's input",
          input.id());
  }

  /** UML {@code ObjectFlow::transformation_behavior}. */
  private static void transformation(Uml uml, Item flow, Out out) {
    var behavior = uml.follow(flow, "transformation");
    if (behavior == null) return;
    var classification = UmlClassification.of(uml);
    if (classification.inputParameters(behavior).size() != 1
        || classification.outputParameters(behavior).size() != 1)
      out.add(
          "transformation",
          "the transformation does not have one input and one output parameter",
          behavior.id());
  }

  /**
   * UML {@code ObjectFlow::compatible_types}, {@code same_upper_bounds} and {@code target}: the
   * object nodes an object flow joins, through intervening control nodes.
   */
  private static void objectFlowEnds(Uml uml, Item flow, Out out) {
    var activities = UmlActivities.of(uml);
    var classification = UmlClassification.of(uml);
    var weight = uml.part(flow, "weight");
    var limit = weight == null ? null : UmlValues.integerValue(weight).orElse(null);
    for (var target : activities.objectEnds(flow, false)) {
      var bound = uml.part(target, "upperBound");
      var upper = bound == null ? null : UmlValues.integerValue(bound).orElse(null);
      if (limit != null && upper != null && upper.compareTo(limit) < 0)
        out.add(
            "weight",
            "the weight "
                + limit
                + " exceeds the upper bound "
                + upper
                + " of '"
                + text(target, "name")
                + "'",
            target.id());
      for (var source : activities.objectEnds(flow, true)) {
        var from = ref(source, "type");
        var to = ref(target, "type");
        if (from != null && to != null && !classification.conformsTo(from, to))
          out.add(
              "target",
              "'"
                  + text(source, "name")
                  + "' of type "
                  + uml.name(from)
                  + " flows to '"
                  + text(target, "name")
                  + "' of type "
                  + uml.name(to),
              source.id(),
              target.id());
        var a = UmlValues.notation(uml, uml.part(source, "upperBound"));
        var b = UmlValues.notation(uml, bound);
        if (!Objects.equals(a, b))
          out.add(
              "target",
              "'"
                  + text(source, "name")
                  + "' and '"
                  + text(target, "name")
                  + "' have different upper bounds",
              source.id(),
              target.id());
      }
    }
  }

  /**
   * UML {@code ExceptionHandler::one_input}, {@code output_pins} and {@code edge_source_target}.
   */
  private static void handlerBody(Uml uml, Item handler, Out out) {
    var body = uml.follow(handler, "handlerBody");
    if (body == null) return;
    if (!uml.is(body, "Action")) {
      out.add("handlerBody", "the handler body is not an action", body.id());
      return;
    }
    var activities = UmlActivities.of(uml);
    var input = ref(handler, "exceptionInput");
    var inputs = activities.input(body);
    if (inputs.size() != 1 || !inputs.getFirst().id().equals(input))
      out.add(
          "exceptionInput",
          "the exception input is not the only input pin of the handler body",
          body.id());
    var protectedNode = uml.owner(handler);
    var protectedOutputs = activities.output(protectedNode);
    var bodyOutputs = activities.output(body);
    var classification = UmlClassification.of(uml);
    if (!protectedOutputs.isEmpty()) {
      boolean matches = protectedOutputs.size() == bodyOutputs.size();
      for (int i = 0; matches && i < bodyOutputs.size(); i++) {
        var b = bodyOutputs.get(i);
        var p = protectedOutputs.get(i);
        matches =
            (ref(b, "type") == null
                    || ref(p, "type") == null
                    || classification.conformsTo(ref(b, "type"), ref(p, "type")))
                && bool(b, "isOrdered") == bool(p, "isOrdered")
                && UmlClassification.compatibleWith(b, p);
      }
      if (!matches)
        out.add(
            "handlerBody",
            "the output pins of the handler body do not match those of the protected node",
            body.id());
    }
    var nodes = new HashSet<UUID>();
    for (var n : activities.allOwnedNodes(body)) nodes.add(n.id());
    for (var n : activities.allOwnedNodes(body)) {
      for (var e : activities.outgoing(n))
        if (!nodes.contains(ref(e, "target")))
          out.add("handlerBody", "a flow leaves the handler body", e.id());
      for (var e : activities.incoming(n))
        if (!nodes.contains(e.ownerId()))
          out.add("handlerBody", "a flow enters the handler body", e.id());
    }
  }

  /** UML {@code ExceptionHandler::exception_input_type}. */
  private static void handlerType(Uml uml, Item handler, Out out) {
    var input = uml.follow(handler, "exceptionInput");
    var type = input == null ? null : ref(input, "type");
    if (type == null) return;
    var classification = UmlClassification.of(uml);
    for (var t : refs(handler, "exceptionType"))
      if (!classification.conformsTo(t, type))
        out.add(
            "exceptionType",
            uml.name(t) + " does not conform to " + uml.name(type) + ", the exception input's type",
            t);
  }

  // ---------------------------------------------------------------- pins and actions (clause 16)

  /**
   * UML {@code InputPin::outgoing_edges_structured_only}, {@code
   * OutputPin::incoming_edges_structured_only}, {@code StructuredActivityNode::input_pin_edges} and
   * {@code output_pin_edges}: flows of a structured activity node's input pins go in, those of its
   * output pins come out.
   */
  private static void structuredPin(Uml uml, Item pin, Out out) {
    var node = uml.owner(pin);
    if (!uml.is(node, "StructuredActivityNode")) return;
    var activities = UmlActivities.of(uml);
    var inside = new HashSet<UUID>();
    for (var n : activities.allOwnedNodes(node)) inside.add(n.id());
    boolean input = uml.is(pin, "InputPin");
    inside.removeAll(
        (input ? activities.input(node) : activities.output(node)).stream().map(Item::id).toList());
    for (var e : activities.outgoing(pin))
      if (input != inside.contains(ref(e, "target")))
        out.add(
            "",
            input
                ? "a flow of the input pin leaves the node"
                : "a flow of the output pin enters the node",
            e.id());
    for (var e : activities.incoming(pin))
      if (input == inside.contains(e.ownerId()))
        out.add(
            "",
            input
                ? "a flow into the input pin comes from inside the node"
                : "a flow into the output pin comes from outside the node",
            e.id());
  }

  /** UML {@code ValuePin::compatible_type}. */
  private static void valuePin(Uml uml, Item pin, Out out) {
    var value = uml.part(pin, "value");
    if (value == null) return;
    var type = ref(pin, "type");
    var valueType = ref(value, "type");
    if (type != null && valueType != null && !UmlClassification.of(uml).conformsTo(valueType, type))
      out.add(
          "value",
          "the value is of type " + uml.name(valueType) + ", not " + uml.name(type),
          value.id());
  }

  /**
   * UML {@code ActionInputPin::input_pin}, {@code one_output_pin} and {@code
   * no_control_or_object_flow}.
   */
  private static void actionInputPin(Uml uml, Item pin, Out out) {
    var action = uml.part(pin, "fromAction");
    if (action == null) return;
    var activities = UmlActivities.of(uml);
    if (activities.input(action).stream().anyMatch(p -> !uml.is(p, "ActionInputPin")))
      out.add("fromAction", "an input pin of the action is not an action input pin", action.id());
    if (activities.output(action).size() != 1)
      out.add("fromAction", "the action does not have one output pin", action.id());
    boolean flows =
        !activities.incoming(action).isEmpty() || !activities.outgoing(action).isEmpty();
    for (var p : activities.input(action)) flows |= !activities.incoming(p).isEmpty();
    for (var p : activities.output(action)) flows |= !activities.outgoing(p).isEmpty();
    if (flows) out.add("fromAction", "the action or its pins have flows", action.id());
  }

  /**
   * UML {@code CallAction::argument_pins} and {@code result_pins}: pins beyond the called
   * parameters or not matching them are errors; missing pins are {@code ACTION_PIN_MISSING}.
   */
  private static void callPins(Uml uml, Item action, Out out) {
    var activities = UmlActivities.of(uml);
    if (activities.called(action) == null) return;
    pins(
        uml,
        uml.parts(action, "argument"),
        activities.inputParameters(action),
        true,
        "argument",
        out);
    pins(
        uml,
        uml.parts(action, "result"),
        activities.outputParameters(action),
        false,
        "result",
        out);
  }

  private static void pins(
      Uml uml, List<Item> pins, List<Item> parameters, boolean in, String role, Out out) {
    var classification = UmlClassification.of(uml);
    if (pins.size() > parameters.size())
      out.add(
          role,
          pins.size() + " " + role + " pins for " + parameters.size() + " parameters",
          pins.get(parameters.size()).id());
    for (int i = 0; i < Math.min(pins.size(), parameters.size()); i++) {
      var pin = pins.get(i);
      var parameter = parameters.get(i);
      var from = in ? pin : parameter;
      var to = in ? parameter : pin;
      boolean typed =
          ref(from, "type") == null
              || ref(to, "type") == null
              || classification.conformsTo(ref(from, "type"), ref(to, "type"));
      if (!typed
          || bool(pin, "isOrdered") != bool(parameter, "isOrdered")
          || !UmlClassification.compatibleWith(from, to))
        out.add(
            role,
            role
                + " pin "
                + (text(pin, "name").isEmpty()
                    ? Integer.toString(i + 1)
                    : "'" + text(pin, "name") + "'")
                + " does not match parameter "
                + (text(parameter, "name").isEmpty()
                    ? Integer.toString(i + 1)
                    : "'" + text(parameter, "name") + "'"),
            pin.id(),
            parameter.id());
    }
  }

  /** UML {@code CallOperationAction::type_target_pin}. */
  private static void callTarget(Uml uml, Item action, Out out) {
    var operation = ref(action, "operation");
    var target = uml.part(action, "target");
    var type = target == null ? null : ref(target, "type");
    if (operation == null || type == null) return;
    var classification = UmlClassification.of(uml);
    var features = classification.allFeatures(type).stream().map(Item::id).toList();
    var port = uml.follow(action, "onPort");
    if (port == null) {
      if (!features.contains(operation))
        out.add(
            "operation",
            uml.name(operation) + " is not a feature of " + uml.name(type),
            operation,
            type);
      return;
    }
    if (!features.contains(port.id()))
      out.add(
          "onPort",
          "port " + text(port, "name") + " is not a feature of " + uml.name(type),
          port.id(),
          type);
    var offered = new ArrayList<UUID>();
    for (var key : List.of("provided", "required"))
      for (var i : uml.references(port, key))
        for (var f : classification.allFeatures(i)) offered.add(f.id());
    if (!offered.contains(operation))
      out.add(
          "operation",
          uml.name(operation)
              + " is not a feature of an interface port "
              + text(port, "name")
              + " provides or requires",
          operation,
          port.id());
  }

  /** The pins UML requires of an action that it does not have (a warning). */
  private static void missingPins(Uml uml, Item action, Out out) {
    var activities = UmlActivities.of(uml);
    var missing = new ArrayList<String>();
    if (uml.is(action, "CallOperationAction") && uml.part(action, "target") == null)
      missing.add("a target pin");
    if (uml.is(action, "CallAction") && activities.called(action) != null) {
      int arguments =
          activities.inputParameters(action).size() - uml.parts(action, "argument").size();
      int results = activities.outputParameters(action).size() - uml.parts(action, "result").size();
      if (arguments > 0) missing.add(arguments + " argument pin(s)");
      if (results > 0) missing.add(results + " result pin(s)");
    }
    missing.addAll(UmlActionChecks.of(uml).missingPins(action));
    if (!missing.isEmpty())
      out.add("", "'" + text(action, "name") + "' is missing " + String.join(" and ", missing));
  }
}
