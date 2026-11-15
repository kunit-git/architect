# UML representation baseline and outcomes

This document retains the representation baseline from the original UML implementation and
records how the bundled profile preserved, mapped or corrected it. The original counts and
UB-S descriptions below are historical, not a list of current limitations. Current coverage is
in the [standards inventory](README.md); later representation decisions and implemented UMLDI
are in [UML design](../uml-design.md).

Outcomes are **preserved** (same behavior behind descriptors or a UML capability), **mapped**
(a native representation with a documented standard mapping and round-trip tests), or
**corrected** (changed to the standard, with regression evidence). Nothing is dropped silently.

## 1. Architect modeling extensions (preserve, keep out of conformance evidence)

| ID | Behaviour | Source | Tests | Interchange |
| --- | --- | --- | --- | --- |
| UB-E1 | An activity is a valid end of control and object flows; scope compares the activities owning the ends | ADR 0010; `UmlRules.FLOW_ENDS` | `ActivityValidationTest.ownersEndsAndScopesAreStructural`, `XmiRoundTripTest.flowsBetweenActivitiesAreReportedAndRoundTrip` | Exported with the activity as end, reported `FLOW_END_NOT_A_NODE`; extension fixtures only |
| UB-E2 | `ACTION_NOT_A_FUNCTION` (warning): an action in a lane should call an operation or activity of the lane's element | ADR 0008 §14 | `ActivityValidationTest.actionsInALaneShouldBeFunctionsOfWhatExecutesThem`, `ComponentValidationTest`, `ActivityDiagramTest` | Not a UML rule; no interchange effect |
| UB-E3 | Activity content (actions, nodes, flows) may be owned by a package, the model, a class, a component or a use case, outside any activity | ADR 0008 §14 | `ActivityValidationTest.topLevelContentLivesOutsideActivities` | Exported inside a generated activity (`ACTIVITY_GENERATED`); re-import does not reproduce the native owner identically, so round-trip expectations are explicit |

## 2. Native representations with standard mappings (map)

| ID | Native representation | UML representation | Source | Tests |
| --- | --- | --- | --- | --- |
| UB-R1 | Every relationship is owned by its source; the source is the owner, not a field | Namespace ownership (package, activity, region, interaction, component, target node) | ADR 0009; `XmiExport.umlOwner` | `ModelTreeModelTest.relationshipsAppearUnderTheirSource`, `PackageCommandsTest`, `UseCaseCommandsTest`, `DeploymentCommandsTest.changingTheSourceMovesTheDeploymentAndChangingTheTargetRetargetsIt`, `CommandsTest.relationshipEndsAreRetargetedAndStaleEdgeViewsRemoved` |
| UB-R2 | Association end 0 is typed by the owner (`ASSOCIATION_END_NOT_OWNER`); moving the association retypes it | `memberEnd` / `ownedEnd` properties, either end navigable-owned | ADR 0009 §2 | `ModelValidator` structural rule; association command tests |
| UB-R3 | A message is owned by its sending lifeline; `enclosingId` names the interaction or operand it appears in; its order is shared with combined fragments in that scope | Message owned by the interaction; occurrence specifications on lifelines; fragments ordered in the enclosing interaction or operand | ADR 0009 §3, ADR 0008 §11; `Element.Ordered.orderScope()` | `InteractionCommandsTest.messagesAndCombinedFragmentsShareOneOrder`, `.messagesStayWithinTheirInteraction`, `.deletingALifelineDeletesItsMessagesAndAFragmentItsOperands`, `XmiFixtureTest` |
| UB-R4 | A deployment is owned by the artifact and names its target by `locationId` | Deployment owned by the deployment target | ADR 0009 §3 | `DeploymentCommandsTest`, `DeploymentMergeScenariosTest` |
| UB-R5 | Swimlanes are views of classes, components, objects or actors; nodes name the executing element by `responsibleId`; moving a node between lanes changes only that field; deleting the element clears it | `ActivityPartition` with `represents`, nodes `inPartition` | ADR 0008 §14 | `ActivityCommandsTest.nodesMayBeExecutedByAnObjectClassComponentOrActor`, `.aResponsibleElementIsWrittenOnlyWhenSet`, `ActivityDiagramTest`, `NestedViewsTest`, `XmiCoverageTest` |
| UB-R6 | Connectors, flows and transitions: owner is the source end; the component, activity or region is derived | Owned by the structured classifier, activity or region | ADR 0009 §3 | `ActivityCommandsTest.flowsAndPartitionsStayWithinTheirActivity`, state machine and component command tests |
| UB-R7 | A link is an instance specification classified by its association, binary, owned by its source object; ends derived | `InstanceSpecification` with slots for the association ends | ADR 0008 §13 | object command and XMI tests |
| UB-R8 | A use case's single subject is its owner | `UseCase.subject` (many), ownership by any classifier | ADR 0008 §3 | use case command tests |
| UB-R9 | Guards, triggers, effects, state behaviours, conditions and slot values are plain text | `ValueSpecification`, `Trigger`/`Event`, `Behavior` | ADR 0008 §6, §9–§11 | XMI writes opaque expressions and behaviours |
| UB-R10 | Parts are components owned by a component; provided and required interfaces of ports are derived | Properties typed by components; `Port.provided`/`required` derived from the port's type | ADR 0006 | component command and validation tests |
| UB-R11 | Stereotype applications are items owned by the stereotyped element, one text value per tag | Instances of the stereotype's extension, slot values typed by the tag | ADR 0008 §5 | `ProfileCommandsTest` |
| UB-R12 | A lifeline is typed by a classifier (`typeId`) or represents an object (`instanceId`) | `Lifeline.represents` a connectable element (a property) | ADR 0008 §11, §13 | sequence and object tests |
| UB-R13 | The sequence diagram's vertical layout, activations and covered lifelines are derived from message order | Occurrence specifications and execution specifications are model elements | ADR 0008 §11; `SequenceLayout` | `SequenceDiagramTest`, `SequenceNotationTest` |

## 3. Historical prototype simplifications

These describe the old prototype, not current release limitations. The outcomes below record
how the bundled profile superseded them; current interchange evidence is in
[UML design](../uml-design.md#xmi-and-diagram-interchange).

| ID | Simplification | Inventory rows affected |
| --- | --- | --- |
| UB-S1 | Associations are binary; n-ary associations and association classes are absent | `uml:Association::memberEnd` (2..*), `uml:AssociationClass` |
| UB-S2 | Parts are not properties: a component type cannot be used twice, parts have no multiplicity; no conjugated ports or typed connectors | `uml:Property` (as part), `uml:Port::isConjugated`, `uml:Connector::type` |
| UB-S3 | Profiles: no profile diagrams, stereotype generalization, required extensions, icons or profile application to packages; one string per tag | `uml:ProfileApplication`, `uml:Extension::isRequired`, `uml:Image` |
| UB-S4 | Package imports only; no element imports or aliases; merges are not computed | `uml:ElementImport`, `uml:PackageMerge` semantics |
| UB-S5 | Type-level deployment only; no deployment specifications; artifacts do not nest | `uml:DeploymentSpecification`, `uml:Artifact::nestedArtifact` |
| UB-S6 | Activities: no pins, parameter nodes, regions, structured nodes, signal or other actions; one partition per node | 16 Actions metaclasses, `uml:Pin`, `uml:ActivityParameterNode`, `uml:InterruptibleActivityRegion`, `uml:ExpansionRegion`, `uml:StructuredActivityNode` |
| UB-S7 | State machines: no entry/exit points, submachines, internal or local transitions, protocol state machines | `uml:ConnectionPointReference`, `uml:State::submachine`, `uml:Transition::kind`, `uml:ProtocolStateMachine` |
| UB-S8 | Interactions: atomic messages; no occurrence specifications, gates, lost/found messages, interaction uses, state invariants, time constraints | 17 Interactions metaclasses including `uml:OccurrenceSpecification`, `uml:Gate`, `uml:InteractionUse` |
| UB-S9 | Objects: one classifier, one text value per slot, no value specifications | `uml:InstanceSpecification::classifier` (many), `uml:Slot::value` (ValueSpecification) |
| UB-S10 | Data types: no enumerations, data type generalization or data-typed association ends | `uml:Enumeration`, `uml:EnumerationLiteral` |
| UB-S11 | Five diagram families missing: composite structure, profile, communication, interaction overview, timing | `uml-diagram:*` rows with status `open` |
| UB-S12 | No UML diagram interchange (UMLDI); diagrams are not exported | `umldi:*` rows |
| UB-S13 | Label positions are automatic and not stored | UMLDI label shapes |

## 4. Resolved notation decision

| ID | Choice | Status |
| --- | --- | --- |
| UB-P1 | The aggregation diamond is drawn at the end whose `aggregation` is set (ADR 0005) | Answered 2026-10-28 (Q5): follow UML 2.5.1 §11.5.4 exactly in the UML profile; see §7 |

## 5. The 23 `native-only` inventory rows

| Native field | Category |
| --- | --- |
| `responsibleId` on the 12 activity node kinds | UB-R5 |
| `Message.enclosingId` | UB-R3 |
| `Message.targetId` | UB-R3 (receiving lifeline; UML uses the receive event) |
| `Connector.targetId`, `CommunicationPath.targetId` | UB-R1, UB-R6 (UML uses connector ends / member ends) |
| `Link.targetId` | UB-R7 |
| `Lifeline.typeId` | UB-R12 |
| `Association.ends[0].navigable`, `ends[1].navigable` | UB-R2 (UML derives navigability from end ownership and `navigableOwnedEnd`) |
| `StereotypeApplication.stereotypeId`, `.documentation` | UB-R11 |

## 6. Historical requirement text

The Phase 7 requirement rows still describe some pre-ADR 0009 ownership (for example P7-31:
"deployments are owned by their target … communication paths … are owned by packages"). The code,
tests, format-v1.md and ADR 0009 agree with each other; the requirement text is stale. The [requirements](../requirements.md) retain those original IDs and evidence as a historical
record, with replacement-test mappings. Use the current specifications and superseding decisions
for implemented behavior.

## 7. Outcomes on the bundled UML profile

Each row's outcome on `org.architect.uml@1.1.0`, with its evidence in `architect-profile-uml`'s
`UmlBehaviorTest` (one test per row, named after it). The following sections retain the representation outcomes. The original simplification list
above is historical; UMLDI is now implemented, with coverage reconciliation tracked separately
in the [roadmap](../roadmap.md).

| Row | Outcome | How |
| --- | --- | --- |
| UB-E1 | preserved | Activities are `ActivityEdge` ends; check `ACTIVITY_EDGE_OUT_OF_SCOPE` compares owning activities |
| UB-E2 | preserved | Check `ACTION_NOT_A_FUNCTION` (warning) |
| UB-E3 | preserved | Containment role `nodes` on packages, classes, components and use cases |
| UB-R1 | preserved | Owner-bound source roles; retargeting the source is `MoveItem`, with edge repair and undo |
| UB-R2 | preserved | `ends` role with `ownerFirst`: end 0's type is the owner and is not stored |
| UB-R3 | preserved | `enclosing` reference with `onDelete: cascade`, `onCopy: copy` and order scope `{reference: enclosing}` |
| UB-R4 | preserved | Deployment owned by its artifact, `location` reference with `cascade` |
| UB-R5 | preserved | Lane presentations on activity diagrams; nesting `sets: responsible`; `responsible` reference with `clear` |
| UB-R6 | preserved | Transitions and flows owned by their source; checks `TRANSITION_OUT_OF_SCOPE`, `CONNECTOR_END_OUT_OF_SCOPE` |
| UB-R7 | preserved | Link owned by its source object; check `LINK_NOT_CONFORMING` |
| UB-R8 | preserved | Containment role `ownedUseCases` on classes and components |
| UB-R9 | **corrected** in 4c | Labels by capability `org.architect.uml.text`. Since 4c step 4, guards, conditions, default values and slot values are owned constraints and value specifications shown in the same notation (`UmlBehaviorTest.ubR9…`, `UmlValuesTest`); since step 8, triggers, effects and state behaviors are triggers of events and behaviors the transition or state owns, labelled as before (`UmlBehaviorTest.ubR9…`, `UmlBehaviorsTest`) |
| UB-R10 | preserved | Derived `provided`/`required` references by capability `org.architect.uml.text` |
| UB-R11 | preserved | `StereotypeApplication` items in role `applications`; tagged values are identified `{tag, value}` members whose `tag` reference cascades |
| UB-R12 | preserved | `type` and `instance` references; derived `label` |
| UB-R13 | preserved | Layout capability `org.architect.uml.sequence` (rows, activations, operands, routes) |
| UB-P1 | **corrected** (owner decision Q5) | `aggregation` is set on the part's end and the diamond is drawn at the opposite end (`memberEnds` decorations). The converter moves each format-1 end's aggregation to the opposite end, so the whole is unchanged |

## 8. Simplifications resolved in milestone 4c

Evidence in `architect-profile-uml`'s `UmlMetamodelTest`, `UmlValuesTest`, `UmlClassificationTest`, `UmlStructureTest`, `UmlNamespacesTest`, `UmlBehaviorsTest`, `UmlStateMachinesTest`, `UmlActivitiesTest`, `UmlActionsTest`, `UmlInteractionsTest` and `UmlUseCasesTest`; the rows each resolution maps are in
[uml-coverage.csv](uml-coverage.csv).

| Row | Outcome | How |
| --- | --- | --- |
| UB-S13 | **corrected** | An edge view stores the labels moved by hand as offsets from their default positions (`labels`: the line's label and each end's), so they follow their line; a node view stores its outside text (a port's, ball's, socket's or decision node's name) the same way (`outside`), so it follows its node, and a selected node shows a dashed line from moved text to it; the desktop drags them and resets them, MCP sets them (`set_label`), and saves of views without moved labels are unchanged (4d step 9). UMLDI label shapes are 4e |
| UB-S11 | **corrected** | All fourteen diagram families: composite structure, profile, communication, interaction overview and timing diagrams added in 4d (steps 3, 4 and 8); every `uml-diagram` inventory row is `implemented`, with visual baselines (`UmlVisualBaselineTest`) |
| UB-S10 | **corrected** | Stereotypes `Enumeration` (a `DataType` with ordered `ownedLiterals`) and `EnumerationLiteral` (an `InstanceSpecification`; rule `LITERAL_OUTSIDE_ENUMERATION`, derived `classifier` with generic `DERIVED_STORED` protection), notation `Enumeration.box` and a class-diagram tool. Generalization accepts every classifier, checked by `INVALID_GENERALIZATION` (`maySpecializeType`), so data types generalize data types. Association ends may be typed by data types. XMI writes and reads enumerations and literals (`ownedLiteral`) |
| UB-S9 (values) | **corrected** in part | Slot values are ordered value specifications in role `values`; property and parameter default values are value specifications in role `defaultValue` (0..1). Value specifications cover clause 8: literals (`INVALID_UNLIMITED_NATURAL`), opaque expressions, expressions, string expressions, intervals, durations, time expressions, instance values and observations, with UML labels (`UmlValues`) |
| UB-S9 (classifiers) | **corrected** | An instance specification has any number of classifiers (`classifier`, 0..*), labelled `name : A, B`; a slot's attribute may belong to any of them or their generals (`SLOT_FEATURE_NOT_IN_CLASSIFIER`); an instance may own a `specification`. Lifelines, links and swimlanes read every classifier; `LIFELINE_TYPE_MISMATCH`, declared since 4a but without a check, is implemented. XMI writes and reads several classifiers |
| UB-S1 | **corrected** | Associations have two or more ends (`ASSOCIATION_AGGREGATION_NOT_BINARY` keeps aggregation binary), may be derived and specialize associations (`ASSOCIATION_SPECIALIZED_END_NUMBER`, `ASSOCIATION_SPECIALIZED_END_TYPES`); ends may have qualifiers (`ASSOCIATION_QUALIFIER`); a composition's whole end has at most one (`COMPOSITE_END_MULTIPLICITY`). `AssociationClass` is a class and an association (`ASSOCIATION_CLASS_SELF_END`). XMI writes and reads n-ary associations, qualifiers and association classes |
| UB-S2 | **corrected** | Parts are composite properties of structured classifiers, typed by any classifier and with a multiplicity, so one component type can be used for several parts. Ports may be conjugated (`~Type`, provided and required swapped), behavior or service ports. Connectors are owned by their structured classifier with UML ends (role, part with port, multiplicity), may be typed by an association (`CONNECTOR_TYPE_MISMATCH`, `CONNECTOR_END_MULTIPLICITY`) and have contracts; `CONNECTOR_END_OUT_OF_SCOPE` is UML's `Connector::roles`, with `PART_WITH_PORT_AMBIGUOUS`, `PART_WITH_PORT_MISMATCH` and `CONNECTOR_BOUNDARY_PART_WITH_PORT`. Collaborations, collaboration uses, signals, receptions and component realizations complete clauses 10–11 |
| UB-S3 | **corrected** in part | Extensions are items of their stereotype (`metaclass`, `isRequired`), including extensions of abstract metaclasses; stereotypes specialize stereotypes (`STEREOTYPE_GENERALIZATION`) and inherit their extensions; a required extension is enforced in applying packages (`REQUIRED_STEREOTYPE_MISSING`). Packages own profile applications (`isStrict`; `PROFILE_NOT_APPLIED`); stereotypes have icons (images with content, format and location). XMI writes and reads all of them. Profile diagrams and typed tag values remain open (4d, step 11) |
| UB-S4 | **corrected** in part | Namespaces own element imports (public or private, with an alias); members, imported members, collisions and visible members are computed (`UmlNamespaces`), with `MEMBERS_NOT_DISTINGUISHABLE`, `ELEMENT_IMPORT_NOT_PUBLIC`, `ELEMENT_IMPORT_OF_OWNED_MEMBER` and `IMPORT_OF_IMPORTING_NAMESPACE`. Package merges are still not computed |
| UB-S6, UB-S7 (guards) | **corrected** | An activity edge's guard and weight are value specifications in roles `guard` and `weight`; a transition's guard is a constraint in role `guard` (XMI: an owned rule named by `guard`); an extend's condition is a constraint in role `condition`. Activities are corrected below |
| UB-R9, UB-S7 (behaviors) | **corrected** in part | Clause 13: behaviors have parameters, parameter sets, preconditions and postconditions, reentrancy, redefinitions and a specification, whose methods are derived (`BEHAVIOR_PARAMETERS_MISMATCH`, `METHOD_OF_ABSTRACT_FEATURE`, `BEHAVIOR_SPECIFICATION_NOT_FEATURE`, `BEHAVIOR_SPECIFICATION_NOT_UNIQUE`); opaque and function behaviors (`FUNCTION_WITHOUT_OUTPUT`, `FUNCTION_PARAMETER_TYPES`); signal, call, any-receive, change and time events and triggers with ports (`TRIGGER_PORTS_NOT_MESSAGE_EVENT`, `TIME_EVENT_NEGATIVE`). A state's entry, do and exit behaviors and a transition's triggers and effect are owned items (`TRIGGER_ON_PSEUDOSTATE_TRANSITION`). XMI writes and reads all of them; a trigger without an event is reported |
| UB-S6 | **corrected** | Clauses 15 and 16: activity parameter nodes (`ACTIVITY_PARAMETER_NODES`, `ACTIVITY_PARAMETER_NODE_MISSING`, `ACTIVITY_PARAMETER_NODE_PARAMETER`, `ACTIVITY_PARAMETER_NODE_TYPE`, `ACTIVITY_PARAMETER_NODE_EDGES`, `ACTIVITY_PARAMETER_NODE_DIRECTION`); a node or flow in several partitions, partitions as dimensions or representing elements (`PARTITION_DIMENSION_NESTED`, `PARTITION_REPRESENTS`, `NESTED_GROUP_OVERLAP`, `PARTITION_OUT_OF_SCOPE`); interruptible regions (`GROUP_OUT_OF_SCOPE`, `INTERRUPTING_EDGE`); object nodes and flows (`OBJECT_NODE_SELECTION_ORDERING`, `OBJECT_NODE_SELECTION_PARAMETERS`, `OBJECT_NODE_CONTROL_FLOW`, `OBJECT_FLOW_AT_EXECUTABLE_NODE`, `OBJECT_FLOW_MULTICAST`, `OBJECT_FLOW_SELECTION_SOURCE`, `OBJECT_FLOW_BEHAVIOR_PARAMETERS`, `OBJECT_FLOW_ENDS`); control nodes (`CONTROL_NODE_INCOMPLETE`, `CONTROL_NODE_MIXED_FLOWS`, `DECISION_INPUT_FLOW_NOT_INCOMING`, `DECISION_INPUT_PARAMETERS`, `INITIAL_NODE_OBJECT_FLOW`); exception handlers (`EXCEPTION_HANDLER_BODY_OWNER`, `EXCEPTION_HANDLER_EDGES`, `EXCEPTION_HANDLER_BODY`, `EXCEPTION_HANDLER_TYPE`); variables; input, output, value and action input pins (`PIN_OWNER`, `PIN_UNIQUE`, `PIN_CONTROL_TYPE`, `INPUT_PIN_OUTGOING`, `OUTPUT_PIN_INCOMING`, `PIN_FLOW_OUT_OF_NODE`, `VALUE_PIN_INCOMING`, `VALUE_PIN_TYPE`, `ACTION_INPUT_PIN_ACTION`); opaque actions and calls (`OPAQUE_ACTION_LANGUAGES`, `CALL_BEHAVIOR_ACTION_ON_PORT`, `ASYNCHRONOUS_CALL_RESULT`, `CALL_PINS_MISMATCH`, `CALL_OPERATION_TARGET`, `ACTION_PIN_MISSING`); structured activity nodes; structural feature and variable actions (`STRUCTURAL_FEATURE_NOT_ACCESSIBLE`, `STRUCTURAL_FEATURE_STATIC`, `VARIABLE_OUT_OF_SCOPE`, `INSERT_AT_UNORDERED`, `REMOVE_AT_AND_VALUE`); link actions with end data by position (`LINK_END_DATA`, `LINK_END_POSITION`, `CREATE_LINK_ASSOCIATION`, `READ_LINK_OBJECT_END_ASSOCIATION`); object actions (`CREATE_OBJECT_CLASSIFIER`, `RECLASSIFY_ABSTRACT`, `READ_SELF_CONTEXT`, `REDUCER_PARAMETERS`); event and signal actions (`ACCEPT_EVENT_RESULTS`, `ACCEPT_EVENT_UNMARSHALL`, `ACCEPT_CALL_TRIGGER`, `REPLY_TO_CALL_EVENT`, `INVOCATION_ON_PORT`, `SEND_OBJECT_REQUEST`); pins of every action (`ACTION_PIN_MISMATCH`, `ACTION_REFERENCE_MISSING`); conditional, loop, sequence and expansion nodes (`CLAUSE_TEST_AND_BODY`, `CONDITIONAL_NODE_PINS`, `CONDITIONAL_NODE_CLAUSES`, `LOOP_NODE_PINS`, `LOOP_NODE_PARTS`, `SEQUENCE_NODE_ORDER`, `EXPANSION_NODE_REGION`). The queries are `UmlActivities`, the action checks `UmlActionChecks`. XMI writes and reads all of them; pins, reported before, are imported |
| UB-S8 | **corrected** | Clause 17, with messages atomic (UB-R13): message signatures, connectors and arguments (`MESSAGE_SIGNATURE`, `MESSAGE_CONNECTOR`); lost and found messages (`LOST_FOUND_MESSAGE`, `MESSAGE_RECEIVER_REQUIRED`); gates (`GATE_MATCHING`); interaction uses and part decompositions (`INTERACTION_USE_MISMATCH`, `PART_DECOMPOSITION_PART`); lifelines representing parts (`LIFELINE_REPRESENTS`, `LIFELINE_SELECTOR`); state invariants, continuations (`CONTINUATION_PLACEMENT`), general orderings (`GENERAL_ORDERING_SELF`, `GENERAL_ORDERING_CYCLE`), execution specifications (`EXECUTION_SAME_LIFELINE`, `ACTION_EXECUTION_ACTION`), consider and ignore fragments (`CONSIDER_IGNORE_OPERATOR`), break coverage (`COMBINED_FRAGMENT_BREAK`), operand guards as interaction constraints (`INTERACTION_CONSTRAINT_BOUNDS`), and `INTERACTION_REFERENCE_MISSING`. The queries are `UmlInteractions`. XMI writes and reads all of them; lost, gate and execution elements, reported before, are imported |
| UB-S5 | **corrected** | Clauses 18–20: use cases name their subjects (`USE_CASE_ASSOCIATION`; `INVALID_ACTOR_ASSOCIATION` requires binary associations with use cases or classes that are not behaviors); artifacts own attributes, operations and nested artifacts; deployment specifications configure deployments (`DEPLOYMENT_SPECIFICATION_TARGET`, `DEPLOYMENT_SPECIFICATION_ELEMENTS`); artifacts and their instances are deployed to nodes, parts of nodes and instances of nodes (`DEPLOYED_INSTANCE_ARTIFACT`, `DEPLOYMENT_TARGET_INSTANCE`, `DEPLOYMENT_TARGET_PART`, `NODE_PARTS`); information items and flows with their realizations (`INFORMATION_ITEM_ABSTRACT`, `INFORMATION_ITEM_FEATURES`, `INFORMATION_ITEM_FLOWS`, `INFORMATION_FLOW_REALIZATION`). The queries are `UmlUseCases`, `UmlDeployments` and `UmlInformationFlows`. XMI writes and reads all of them; several subjects, reported before, are imported |
| UB-S7 | **corrected** | Clause 14: entry and exit points of state machines and composite states (`CONNECTION_POINT_KIND`, `CONNECTION_POINTS_OF_SIMPLE_STATE`, `STATE_MACHINE_METHOD_CONNECTION_POINTS`); submachine states with connection point references (`SUBMACHINE_STATE_WITH_REGIONS`, `CONNECTIONS_OF_NON_SUBMACHINE_STATE`, `CONNECTION_POINT_REFERENCE_KIND`, `CONNECTION_POINT_NOT_OF_SUBMACHINE`); state invariants, deferrable triggers, a final state as a state (`FINAL_STATE_CONTENTS`); internal, local and external transitions (`INTERNAL_TRANSITION_NOT_SELF`, `LOCAL_TRANSITION_SOURCE`, `EXTERNAL_TRANSITION_FROM_ENTRY_POINT`); fork and join segments (`FORK_SEGMENT_GUARD`, `FORK_SEGMENT_TARGET`, `JOIN_SEGMENT_SOURCE`, `FORK_TARGETS_NOT_ORTHOGONAL`, `JOIN_SOURCES_NOT_ORTHOGONAL`) and pseudostate counts (`FORK_INCOMPLETE`, `JOIN_INCOMPLETE`, `BRANCH_INCOMPLETE`, `REGION_HISTORY_VERTICES`); redefinition by extending machines; protocol state machines, transitions and conformance (`PROTOCOL_STATE_MACHINE_CONTEXT`, `PROTOCOL_STATE_MACHINE_CONTENTS`, `PROTOCOL_TRANSITION_EFFECT`, `PROTOCOL_TRANSITION_OUTSIDE_PROTOCOL`, `PROTOCOL_TRANSITION_OPERATION`) as interface and port protocols. The queries are `UmlStateMachines`. XMI writes and reads all of them; entry and exit points and transition kinds, reported before, are imported |
