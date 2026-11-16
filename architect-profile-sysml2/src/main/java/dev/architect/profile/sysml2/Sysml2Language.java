package dev.architect.profile.sysml2;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.kerml.mapping.Language;
import dev.architect.profile.kerml.semantics.Implicit;
import dev.architect.profile.kerml.syntax.Dialect;
import java.util.*;

/**
 * The SysML 2.0 mapping table (ADR 0018): KerML's, extended by SysML's kind phrases (definitions,
 * usages and action, state, requirement and case statements), the containment roles some phrases
 * imply ({@code subject}, {@code actor}, {@code entry}), SysML's prefixes ({@code ref}, {@code
 * variation}, {@code individual}, {@code snapshot}) and its implicit specializations (SysML 2.0
 * §8.4: a part definition specializes {@code Parts::Part}, a part usage subsets {@code
 * Parts::parts}).
 */
public final class Sysml2Language {
  private Sysml2Language() {}

  static StereotypeId s(String name) {
    return new StereotypeId(Sysml2Profile.NS, name);
  }

  static final String[][] KINDS = {
    {"attribute def", "AttributeDefinition"},
    {"enum def", "EnumerationDefinition"},
    {"occurrence def", "OccurrenceDefinition"},
    {"def", "OccurrenceDefinition"},
    {"item def", "ItemDefinition"},
    {"part def", "PartDefinition"},
    {"port def", "PortDefinition"},
    {"connection def", "ConnectionDefinition"},
    {"interface def", "InterfaceDefinition"},
    {"allocation def", "AllocationDefinition"},
    {"flow def", "FlowDefinition"},
    {"action def", "ActionDefinition"},
    {"state def", "StateDefinition"},
    {"calc def", "CalculationDefinition"},
    {"constraint def", "ConstraintDefinition"},
    {"requirement def", "RequirementDefinition"},
    {"concern def", "ConcernDefinition"},
    {"case def", "CaseDefinition"},
    {"analysis def", "AnalysisCaseDefinition"},
    {"verification def", "VerificationCaseDefinition"},
    {"use case def", "UseCaseDefinition"},
    {"view def", "ViewDefinition"},
    {"viewpoint def", "ViewpointDefinition"},
    {"rendering def", "RenderingDefinition"},
    {"metadata def", "MetadataDefinition"},
    {"", "ReferenceUsage"},
    {"attribute", "AttributeUsage"},
    {"enum", "EnumerationUsage"},
    {"occurrence", "OccurrenceUsage"},
    {"item", "ItemUsage"},
    {"part", "PartUsage"},
    {"port", "PortUsage"},
    {"connection", "ConnectionUsage"},
    {"interface", "InterfaceUsage"},
    {"allocation", "AllocationUsage"},
    {"flow", "FlowUsage"},
    {"message", "FlowUsage"},
    {"succession flow", "SuccessionFlowUsage"},
    {"action", "ActionUsage"},
    {"state", "StateUsage"},
    {"calc", "CalculationUsage"},
    {"constraint", "ConstraintUsage"},
    {"requirement", "RequirementUsage"},
    {"concern", "ConcernUsage"},
    {"case", "CaseUsage"},
    {"analysis", "AnalysisCaseUsage"},
    {"verification", "VerificationCaseUsage"},
    {"use case", "UseCaseUsage"},
    {"view", "ViewUsage"},
    {"viewpoint", "ViewpointUsage"},
    {"rendering", "RenderingUsage"},
    {"metadata", "MetadataUsage"},
    {"@", "MetadataUsage"},
    {"event occurrence", "EventOccurrenceUsage"},
    {"event", "EventOccurrenceUsage"},
    {"binding", "BindingConnectorAsUsage"},
    {"bind", "BindingConnectorAsUsage"},
    {"connect", "ConnectionUsage"},
    {"allocate", "AllocationUsage"},
    {"succession", "SuccessionAsUsage"},
    {"first", "SuccessionAsUsage"},
    {"transition", "TransitionUsage"},
    {"accept", "AcceptActionUsage"},
    {"send", "SendActionUsage"},
    {"assign", "AssignmentActionUsage"},
    {"perform", "PerformActionUsage"},
    {"perform action", "PerformActionUsage"},
    {"exhibit", "ExhibitStateUsage"},
    {"exhibit state", "ExhibitStateUsage"},
    {"include", "IncludeUseCaseUsage"},
    {"include use case", "IncludeUseCaseUsage"},
    {"assert", "AssertConstraintUsage"},
    {"assert constraint", "AssertConstraintUsage"},
    {"assert not constraint", "AssertConstraintUsage"},
    {"assume", "ConstraintUsage"},
    {"assume constraint", "ConstraintUsage"},
    {"require", "ConstraintUsage"},
    {"require constraint", "ConstraintUsage"},
    {"satisfy", "SatisfyRequirementUsage"},
    {"satisfy requirement", "SatisfyRequirementUsage"},
    {"verify", "RequirementUsage"},
    {"verify requirement", "RequirementUsage"},
    {"subject", "ReferenceUsage"},
    {"actor", "PartUsage"},
    {"stakeholder", "PartUsage"},
    {"objective", "RequirementUsage"},
    {"frame", "ConcernUsage"},
    {"frame concern", "ConcernUsage"},
    {"render", "RenderingUsage"},
    {"fork", "ForkNode"},
    {"join", "JoinNode"},
    {"merge", "MergeNode"},
    {"decide", "DecisionNode"},
    {"terminate", "TerminateActionUsage"},
    {"entry", "ActionUsage"},
    {"entry action", "ActionUsage"},
    {"do", "ActionUsage"},
    {"do action", "ActionUsage"},
    {"exit", "ActionUsage"},
    {"exit action", "ActionUsage"},
    {"if", "IfActionUsage"},
    {"while", "WhileLoopActionUsage"},
    {"loop", "WhileLoopActionUsage"},
    {"for", "ForLoopActionUsage"},
  };

  /** Phrases whose elements are owned in a role other than their kind's default. */
  static final Map<String, String> ROLES =
      Map.ofEntries(
          Map.entry("subject", "subject"),
          Map.entry("actor", "actors"),
          Map.entry("stakeholder", "stakeholders"),
          Map.entry("objective", "objective"),
          Map.entry("assume", "assumptions"),
          Map.entry("assume constraint", "assumptions"),
          Map.entry("require", "requiredConstraints"),
          Map.entry("require constraint", "requiredConstraints"),
          Map.entry("frame", "framedConcerns"),
          Map.entry("frame concern", "framedConcerns"),
          Map.entry("entry", "entryAction"),
          Map.entry("entry action", "entryAction"),
          Map.entry("do", "doAction"),
          Map.entry("do action", "doAction"),
          Map.entry("exit", "exitAction"),
          Map.entry("exit action", "exitAction"),
          Map.entry("enum", "enumeratedValues"));

  /** Heads of reference statements and the property they fill. */
  static final Map<String, String> HEADS =
      Map.ofEntries(
          Map.entry("perform", "performedAction"),
          Map.entry("exhibit", "exhibitedState"),
          Map.entry("include", "includedUseCase"),
          Map.entry("event", "eventOccurrence"),
          Map.entry("satisfy", "satisfiedRequirement"),
          Map.entry("terminate", "terminated"),
          Map.entry("assign", "target"),
          Map.entry("assert", "references"),
          Map.entry("assume", "references"),
          Map.entry("require", "references"),
          Map.entry("frame", "references"),
          Map.entry("verify", "references"),
          Map.entry("render", "references"),
          Map.entry("entry", "references"),
          Map.entry("do", "references"),
          Map.entry("exit", "references"));

  /** SysML 2.0's implicit specializations (§8.4), most specific kinds first. */
  static final String[][] IMPLICIT = {
    {"SuccessionFlowUsage", "Flows::successionFlows"},
    {"FlowUsage", "Flows::flows"},
    {"FlowDefinition", "Flows::Message"},
    {"InterfaceUsage", "Interfaces::interfaces", "Interfaces::binaryInterfaces"},
    {"InterfaceDefinition", "Interfaces::Interface", "Interfaces::BinaryInterface"},
    {"AllocationUsage", "Allocations::allocations"},
    {"AllocationDefinition", "Allocations::Allocation"},
    {"ConnectionUsage", "Connections::connections", "Connections::binaryConnections"},
    {"ConnectionDefinition", "Connections::Connection", "Connections::BinaryConnection"},
    {"BindingConnectorAsUsage", "Links::selfLinks"},
    {"SuccessionAsUsage", "Occurrences::happensBeforeLinks"},
    {"ExhibitStateUsage", "States::stateActions"},
    {"StateUsage", "States::stateActions"},
    {"StateDefinition", "States::StateAction"},
    {"TransitionUsage", "Actions::transitionActions"},
    {"AcceptActionUsage", "Actions::acceptActions"},
    {"SendActionUsage", "Actions::sendActions"},
    {"AssignmentActionUsage", "Actions::assignmentActions"},
    {"IfActionUsage", "Actions::ifThenActions"},
    {"WhileLoopActionUsage", "Actions::whileLoopActions"},
    {"ForLoopActionUsage", "Actions::forLoopActions"},
    {"TerminateActionUsage", "Actions::terminateActions"},
    {"ForkNode", "Actions::Action::forks"},
    {"JoinNode", "Actions::Action::joins"},
    {"MergeNode", "Actions::Action::merges"},
    {"DecisionNode", "Actions::Action::decisions"},
    {"ControlNode", "Actions::Action::controls"},
    {"UseCaseUsage", "UseCases::useCases"},
    {"UseCaseDefinition", "UseCases::UseCase"},
    {"VerificationCaseUsage", "VerificationCases::verificationCases"},
    {"VerificationCaseDefinition", "VerificationCases::VerificationCase"},
    {"AnalysisCaseUsage", "AnalysisCases::analysisCases"},
    {"AnalysisCaseDefinition", "AnalysisCases::AnalysisCase"},
    {"CaseUsage", "Cases::cases"},
    {"CaseDefinition", "Cases::Case"},
    {"CalculationUsage", "Calculations::calculations"},
    {"CalculationDefinition", "Calculations::Calculation"},
    {"ViewpointUsage", "Views::viewpointChecks"},
    {"ViewpointDefinition", "Views::ViewpointCheck"},
    {"ConcernUsage", "Requirements::concernChecks"},
    {"ConcernDefinition", "Requirements::ConcernCheck"},
    {"RequirementUsage", "Requirements::requirementChecks"},
    {"RequirementDefinition", "Requirements::RequirementCheck"},
    {"AssertConstraintUsage", "Constraints::assertedConstraintChecks"},
    {"ConstraintUsage", "Constraints::constraintChecks"},
    {"ConstraintDefinition", "Constraints::ConstraintCheck"},
    {"PerformActionUsage", "Actions::actions"},
    {"ActionUsage", "Actions::actions"},
    {"ActionDefinition", "Actions::Action"},
    {"ViewUsage", "Views::views"},
    {"ViewDefinition", "Views::View"},
    {"RenderingUsage", "Views::renderings"},
    {"RenderingDefinition", "Views::Rendering"},
    {"MetadataUsage", "Metadata::metadataItems"},
    {"MetadataDefinition", "Metadata::MetadataItem"},
    {"PortUsage", "Ports::ports"},
    {"PortDefinition", "Ports::Port"},
    {"PartUsage", "Parts::parts"},
    {"PartDefinition", "Parts::Part"},
    {"ItemUsage", "Items::items"},
    {"ItemDefinition", "Items::Item"},
    {"EventOccurrenceUsage", "Occurrences::occurrences"},
    {"OccurrenceUsage", "Occurrences::occurrences"},
    {"OccurrenceDefinition", "Occurrences::Occurrence"},
    {"EnumerationUsage", "Attributes::attributeValues"},
    {"AttributeUsage", "Attributes::attributeValues"},
    {"EnumerationDefinition", "Attributes::AttributeValue"},
    {"AttributeDefinition", "Attributes::AttributeValue"},
  };

  private static Implicit.Entry e(String kind, String general, Implicit.Context when) {
    return new Implicit.Entry(s(kind), List.of(general.split("::"))).when(when);
  }

  private static Implicit.Context owners(String... kinds) {
    var ids = new StereotypeId[kinds.length];
    for (int i = 0; i < kinds.length; i++) ids[i] = s(kinds[i]);
    return Implicit.Context.owners(ids);
  }

  /**
   * SysML's implicit specializations in context (SysML 2.0 §8.4, the conditional
   * check…Specialization constraints), most specific first: a composite action of an action is a
   * subaction, a port of a part an owned port, a substate of a parallel state a substate.
   */
  static List<Implicit.Entry> inContext() {
    var actions = owners("ActionDefinition", "ActionUsage");
    var parts = owners("PartDefinition", "PartUsage");
    var states = owners("StateDefinition", "StateUsage");
    return List.of(
        e(
            "AcceptActionUsage",
            "Actions::TransitionAction::accepter",
            Implicit.Context.role("trigger")),
        e("AcceptActionUsage", "Actions::Action::acceptSubactions", actions.asComposite()),
        e("AssignmentActionUsage", "Actions::Action::assignments", actions.asComposite()),
        e("ForLoopActionUsage", "Actions::Action::forLoops", actions.asComposite()),
        e("WhileLoopActionUsage", "Actions::Action::whileLoops", actions.asComposite()),
        e("IfActionUsage", "Actions::Action::ifSubactions", actions.asComposite()),
        e("SendActionUsage", "Actions::Action::sendSubactions", actions.asComposite()),
        e("TerminateActionUsage", "Actions::Action::terminateSubactions", actions.asComposite()),
        e(
            "TransitionUsage",
            "States::StateAction::stateTransitions",
            states.asComposite().where("source", s("StateUsage"), true)),
        e(
            "TransitionUsage",
            "Actions::Action::decisionTransitions",
            actions.asComposite().where("source", s("StateUsage"), false)),
        e("ExhibitStateUsage", "Parts::Part::exhibitedStates", parts),
        e("StateUsage", "States::StateAction::substates", states.parallel(true)),
        e("StateUsage", "States::StateAction::exclusiveStates", states.parallel(false)),
        e("StateUsage", "Parts::Part::ownedStates", parts.asComposite()),
        e("PerformActionUsage", "Parts::Part::performedActions", parts),
        e(
            "IncludeUseCaseUsage",
            "UseCases::UseCase::includedUseCases",
            owners("UseCaseDefinition", "UseCaseUsage")),
        e("ActionUsage", "Actions::Action::subactions", actions.asComposite()),
        e("ActionUsage", "Parts::Part::ownedActions", parts.asComposite()),
        e(
            "ConcernUsage",
            "Requirements::RequirementCheck::concerns",
            Implicit.Context.role("framedConcerns")),
        e(
            "RequirementUsage",
            "Requirements::RequirementCheck::subrequirements",
            owners("RequirementDefinition", "RequirementUsage").asComposite()),
        e(
            "ConstraintUsage",
            "Requirements::RequirementCheck::assumptions",
            Implicit.Context.role("assumptions")),
        e(
            "ConstraintUsage",
            "Requirements::RequirementCheck::constraints",
            Implicit.Context.role("requiredConstraints")),
        e(
            "ConstraintUsage",
            "Items::Item::checkedConstraints",
            owners("ItemDefinition", "ItemUsage")),
        e(
            "AnalysisCaseUsage",
            "AnalysisCases::AnalysisCase::subAnalysisCases",
            owners("AnalysisCaseDefinition", "AnalysisCaseUsage").asComposite()),
        e(
            "VerificationCaseUsage",
            "VerificationCases::VerificationCase::subVerificationCases",
            owners("VerificationCaseDefinition", "VerificationCaseUsage").asComposite()),
        e(
            "UseCaseUsage",
            "UseCases::UseCase::subUseCases",
            owners("UseCaseDefinition", "UseCaseUsage").asComposite()),
        e(
            "CaseUsage",
            "Cases::Case::subcases",
            owners("CaseDefinition", "CaseUsage").asComposite()),
        e(
            "ViewpointUsage",
            "Views::View::viewpointSatisfactions",
            owners("ViewDefinition", "ViewUsage").asComposite()),
        e("ViewUsage", "Views::View::subviews", owners("ViewDefinition", "ViewUsage")),
        e(
            "RenderingUsage",
            "Views::Rendering::subrenderings",
            owners("RenderingDefinition", "RenderingUsage")),
        e(
            "PortUsage",
            "Ports::Port::subports",
            owners("PortDefinition", "PortUsage").asComposite()),
        e("PortUsage", "Parts::Part::ownedPorts", parts),
        e(
            "PartUsage",
            "Requirements::RequirementCheck::actors",
            owners("RequirementDefinition", "RequirementUsage").inRole("actors")),
        e("PartUsage", "Cases::Case::actors", Implicit.Context.role("actors")),
        e(
            "PartUsage",
            "Requirements::RequirementCheck::stakeholders",
            Implicit.Context.role("stakeholders")),
        e(
            "PartUsage",
            "Items::Item::subparts",
            owners("ItemDefinition", "ItemUsage").asComposite()),
        e(
            "EventOccurrenceUsage",
            "Occurrences::Occurrence::timeEnclosedOccurrences",
            owners("OccurrenceDefinition", "OccurrenceUsage")),
        e(
            "OccurrenceUsage",
            "Occurrences::Occurrence::snapshots",
            Implicit.Context.portion("snapshot")),
        e(
            "OccurrenceUsage",
            "Occurrences::Occurrence::timeSlices",
            Implicit.Context.portion("timeslice")),
        e(
            "OccurrenceUsage",
            "Occurrences::Occurrence::suboccurrences",
            owners("OccurrenceDefinition", "OccurrenceUsage").asComposite()));
  }

  /** The SysML 2.0 language. */
  public static final Language SYSML;

  static {
    var kinds = new HashMap<String, StereotypeId>();
    for (var k : KINDS) kinds.put(k[0], s(k[1]));
    var implicit = new ArrayList<Implicit.Entry>();
    for (var i : IMPLICIT)
      implicit.add(
          new Implicit.Entry(
              s(i[0]), List.of(i[1].split("::")), i.length > 2 ? List.of(i[2].split("::")) : null));
    implicit.addAll(0, inContext());
    var literals = new HashMap<String, Map.Entry<String, String>>();
    literals.put("snapshot", Map.entry("portionKind", "snapshot"));
    literals.put("timeslice", Map.entry("portionKind", "timeslice"));
    SYSML =
        Language.KERML.with(
            "SysML",
            Dialect.SYSML,
            kinds,
            ROLES,
            Map.of(
                "ref", "isReference",
                "variation", "isVariation",
                "individual", "isIndividual",
                "constant", "isConstant"),
            literals,
            HEADS,
            Implicit.kerml()
                .before(implicit)
                .withReferences(
                    List.of(
                        "performedAction",
                        "exhibitedState",
                        "includedUseCase",
                        "eventOccurrence",
                        "satisfiedRequirement",
                        // 'do senseTemperature { out temp; }', 'assert c': named by what they
                        // reference (SysML 2.0 Usage::namingFeature).
                        "references"))
                .withRedefiningRoles(List.of("subject", "objective"))
                .withUnnamedReferences(
                    java.util.Set.of("satisfiedRequirement", "eventOccurrence")));
  }
}
