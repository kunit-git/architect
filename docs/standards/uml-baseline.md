# Current UML behaviour baseline

Milestone 0 inventory of what Architect does today (commit `0ea8d29`, branch `activity-lanes`),
classified for the profile refactoring (PLAN_PROFILE.md §3.1, §9.2). Every row must reach
milestone 4 with an explicit outcome: **preserved** (same behaviour behind descriptors or a UML
capability), **mapped** (a native representation with a documented standard mapping and
round-trip tests), or **corrected** (changed to the standard, with the old behaviour's tests
updated deliberately). Nothing is dropped silently.

Machine-generated coverage of the metamodel is in [inventory/uml-2.5.1.csv](inventory/uml-2.5.1.csv):
62 metaclasses and 48 metamodel properties have native counterparts (status `partial`), and 23
native fields have no same-named UML property (status `decision`). This page explains those rows
and the behaviour the CSV cannot show.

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

## 3. Prototype simplifications (correct or complete in milestone 4)

These are the release notes' known limitations ([release.md](../release.md)) seen as coverage
gaps. Each corresponds to `open` rows in the inventory; they are listed here because they change
existing behaviour when completed, not only add to it.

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

## 4. Open provisional choices (owner input pending before milestone 4)

| ID | Choice | Status |
| --- | --- | --- |
| UB-P1 | The aggregation diamond is drawn at the end whose `aggregation` is set (ADR 0005) | Awaiting owner confirmation since Phase 4; to be settled against the association notation of UML 2.5.1 §11.5.4 with standards-backed fixtures. Raised again as Q5 in [profile-milestone-0.md](../profile-milestone-0.md) |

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
| `Stereotype.metaclasses` | UB-R11 (UML uses `Extension` elements) |
| `StereotypeApplication.stereotypeId`, `.documentation` | UB-R11 |

## 6. Documentation drift found

The Phase 7 requirement rows still describe some pre-ADR 0009 ownership (for example P7-31:
"deployments are owned by their target … communication paths … are owned by packages"). The code,
tests, format-v1.md and ADR 0009 agree with each other; the requirement text is stale. It is left
unchanged here and should be corrected with the next Phase 7 documentation pass, so that milestone
4 uses the code and ADR 0009 as the behaviour source.
