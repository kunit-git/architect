# UML representation and runtime decisions

This reference preserves the semantic decisions made while moving UML onto the generic profile
runtime. Explanations of earlier representations are historical rationale, not pending tasks.
The [profile definition](profile-definition.md), [native format](format-v2.md),
[user guide](user-guide.md) and [coverage map](standards/uml-coverage.csv) provide the corresponding
contracts and evidence. Earlier decisions remain in ADRs 0005–0010; the decisions here record
their later refinements.

## Runtime integration

Design choices within the confirmed scope, recorded here and in the references:

- **Snapshot, delta and index stay in `architect-profiles`.** They are bound to the compiled
  environment (connection ends, order scopes, defaults). The records, values and IDs moved to
  `architect-model` (`dev.architect.model.generic`) as planned.
- **Capability implementations travel with the environment.** `Capabilities` carries the constraint
  checks and derived-value services next to the installed versions, and the bundled packages. The
  environment compiled with them evaluates them everywhere (validation, recipes, labels, rules).
  Only installed versions enter the lock and digest.
- **The composition root builds the runtime.** The CLI builds one `ApplicationRuntime` with the
  UML capabilities, layouts and XMI format and passes it to the desktop and the MCP servers. Generic modules never
  name `architect-profile-uml`.
- **Bundled packages in models.** A model's copy of an `org.architect` package is accepted only when
  its digest is a bundled package's (`UNKNOWN_BUNDLED_PACKAGE`). Packages from earlier releases must
  stay registered for their models to open. See [bundled profile releases](release.md#bundled-profile-releases).
- **UML names.** Stereotypes use UML metaclass names (format-1 `Attribute` is `Property`, labelled
  *Attribute*). Reference fields drop the `Id` suffix (`general`, `receiver`, `extensionLocation`).
  Absent replaces the empty string. Device and ExecutionEnvironment specialize Node, PrimitiveType
  specializes DataType and DataStoreNode specializes CentralBufferNode, as in UML. Generalization
  follows UML `maySpecializeType`: a classifier may specialize its own kind or a general kind
  (format 1 required the exact same kind).
- **Each diagram type declares the presentations it accepts.** Format 1 drew any element on any
  diagram; the diagram types carried over from it (class, activity, state machine and others)
  accept nearly every presentation, and their palettes differ. Others are narrow: the timing
  diagram accepts only lifelines, messages, comments and constraints, and the communication,
  interaction overview, profile and composite structure diagrams have short lists of their own. On activity diagrams classes,
  components, objects and actors are lanes.
- **Siblings are painted largest first.** A frame that is drawn behind shapes it does not hold (the
  format-1 sample's state machine) no longer hides them; hit testing finds the smaller shape.
- **A list that loses its last member becomes absent** (one spelling of absent), for example
  tagged values whose tag definition is deleted.
- **Operand views are optional.** The sequence layout draws operand separators and guards of
  operands without views, as format 1 did; the fragment tools no longer place operand shapes.
- **Preview tries other bindings.** `ProfilePreview` tries further input combinations before it
  reports a tool as refused. A rule that only some pairs satisfy is therefore not a broken tool.
- **Diagram documentation.** Format-2 diagrams have no documentation field. The converter keeps it
  in the extension `org.architect.uml:documentation`. It subsequently became the generic extension
  `architect:documentation` (`Diagram.documentation()`), edited in the documentation view of every
  profile.

## Semantic representation decisions

- **A node is in any number of partitions** (UB-S6). A node's `partition` and a new
  `partition` on flows are many-valued (UML `inPartition`). A diagram type's nesting `sets` may
  name a many-valued reference: dropping a node into a lane adds the lane's item, and dragging it
  out removes only that one. Lanes of objects, classes, components and actors still set
  `responsible` (ADR 0008 §14). In an Architect XMI document, only the partitions it generated
  for lanes (`-lane-` IDs) are read back as lanes, so partitions representing a class stay
  partitions.
- **Object flows connect pins**. Format 1 had no pins and warned about an object flow
  without an object node at either end (`OBJECT_FLOW_WITHOUT_OBJECT_NODE`). UML forbids object
  flows at actions, so that warning is replaced by `OBJECT_FLOW_AT_EXECUTABLE_NODE`, still a
  warning, since a flow drawn to an action is a sketch of one to a pin. An object flow between
  control nodes no longer warns. The shop sample's call actions have the pins UML requires.
- **Missing pins and parameter nodes are warnings**. As with pseudostates, a pin or node
  UML requires but the model lacks is a diagram being drawn:
  - a call without target, argument or result pins for its parameters (`ACTION_PIN_MISSING`);
  - a parameter without its activity parameter node (`ACTIVITY_PARAMETER_NODE_MISSING`);
  - a control node without its flows (`CONTROL_NODE_INCOMPLETE`).

  Pins or nodes beyond what UML allows, and mismatched ones, are errors.
- **Pins are owned in their action's roles**. These include `inputValue` and
  `outputValue` of an opaque action, `argument` of an invocation, `result` of a call, `target` of
  a call operation action, and `structuredNodeInput` and `structuredNodeOutput`. `Action::input`
  and `output` are derived from them. A pin is not unique by default, as UML requires
  (`PIN_UNIQUE`); XMI writes `isUnique="false"`, UML's default being true. A flow leaving a pin
  is owned by the pin (UB-R6); XMI writes it in the activity or structured activity node that
  encloses both its ends.
- **An object node's name is optional** , as in UML; central buffers and data stores keep
  requiring one. A call behavior action may call any behavior, not only an activity.
- **UML's `DecisionNode::parameters` is read as intended**. Its OCL requires exactly one
  parameter that is *not* a return parameter, which contradicts the zero and two input parameters
  of the constraints beside it. `DECISION_INPUT_PARAMETERS` requires one return parameter and the
  input parameters the node's flows need.

- **Pins are ordered**. UML orders an action's inputs and outputs, so a pin carries an
  order key among its action's pins, and XMI reads and writes them in that order. The shop
  sample's pins have order keys.
- **Link end data are structures, by position**. Association ends are structures of
  their association (UB-S1), so nothing can refer to one. A link action names its `association`,
  and end data `i` (`endData`, with its `value` pin, qualifier values and, for creation and
  destruction, `isReplaceAll`, `insertAt`, `isDestroyDuplicates` and `destroyAt`) stands for
  association end `i`, as connector end `i` does for its association's. A read link object end
  action names the association and the end's number, from 1. Association ends are unordered,
  unique, public and not static, so `insertAt` and `destroyAt` are never allowed
  (`LINK_END_POSITION`) and UML's visibility and static constraints always hold.
- **Redefined pin roles are the general ones**. A conditional or loop node's results are
  its structured node outputs, a loop node's loop variable inputs its structured node inputs and
  a send object action's request its one argument pin; XMI writes and reads them under UML's
  names (`result`, `loopVariableInput`, `request`). A sequence node owns its nodes like any
  structured node and lists their order in `executableNode` (`SEQUENCE_NODE_ORDER`), since
  activity nodes have no order keys; XMI writes them as `executableNode` in that order.
- **Expansion nodes belong to the enclosing activity** and name their region
  (`regionAsInput`, `regionAsOutput`; the region's `inputElement` and `outputElement` are
  derived). Drawing one in a region makes it the region's input.
- **What an action works on is a warning while missing**. Like a missing pin, a missing
  feature, variable, association, classifier, signal, reducer, call trigger, clause test or
  decider is `ACTION_REFERENCE_MISSING`, so a new action can be drawn first. Object nodes and
  variables may be typed by any classifier, such as the signal an accept event action receives.
- **UML's `ConditionalNode::clause_no_predecessor` is read as intended**. Its OCL forbids
  any clause of the node to precede another, contradicting `predecessorClause`;
  `CONDITIONAL_NODE_CLAUSES` reports a clause that precedes itself.

- **Messages stay atomic** (UB-S8; UB-R13 preserved). A message's send and receive
  events are derived from its owner and `receiver`, and XMI writes them as occurrence
  specifications. A message owned by a lifeline or gate is sent there; one without a receiver is
  lost; one owned by the interaction or operand it appears in is found (`LOST_FOUND_MESSAGE`);
  a create or delete message needs a receiver (`MESSAGE_RECEIVER_REQUIRED`). A general ordering
  names a message and which of its ends (`beforeEnd`, `afterEnd`); an execution specification
  starts and finishes at the occurrences of messages on its lifeline, so UML's execution
  occurrence specifications are those message occurrences.
- **Operand guards are interaction constraints** , replacing the guard text, the last of
  the UB-R9 texts. The shop sample's two guards were migrated.
- **A lifeline's `represents` is optional** and stands beside UB-R12's type and object:
  XMI imports a part or parameter as `represents`, and an attribute of the interaction as the
  lifeline's type and object, as before.
- **Five interaction constraints are out of scope**: InteractionConstraint's
  `dynamic_variables` and `global_data` and InteractionOperand's `guard_contain_references` are
  about what expressions mention, which Architect does not evaluate; PartDecomposition's `assume`
  and `commutativity_of_decomposition` are prose assumptions without OCL.
- **A use case names its subjects** (UB-S5). `subject` is stored and independent of
  ownership, as in UML: drawing a use case inside a class or component shape still moves it there
  and now also makes that classifier its subject. XMI writes and reads every subject, so a use
  case with several subjects imports (it was `MULTIPLE_SUBJECTS`), and a packaged use case stays in
  its package instead of moving into its subject. The shop sample's use cases name Shop.
- **Deployment targets and deployed artifacts are UML's** (UB-S5): a deployment is still
  owned by what it deploys, now an artifact or an instance of one, and names a node, a part of a
  node or an instance of a node. UML's `InstanceSpecification::deployment_target` is implemented
  as written: the instance's node must type a part of some node.
- **Information flows are packaged elements**: one flow may have several sources and
  targets, and its notation projects those ends onto the diagram. UML gives `InformationFlow::must_conform` only
  in prose; `INFORMATION_FLOW_REALIZATION` checks the flow's sources and targets against each
  realizing relationship in either direction, an element conforming to one it specializes.
- **Checks declared without an implementation run again**. `EXTENSION_POINT_OUT_OF_SCOPE`,
  `SELF_EXTEND`, `TAG_DEFINITION_OUT_OF_SCOPE`, `TAG_DEFINITION_TYPE`,
  `UNBOUND_CALL_BEHAVIOR_ACTION` and `UNBOUND_CALL_OPERATION_ACTION` were checks of the generic
  profile that nothing evaluated since 4a; `UmlChecks` implements them as format 1 did, a tagged
  value also accepting the tag definitions of the stereotypes its stereotype specializes.

- **A final state is a state**. A state's name moves from its multiplicity to the
  structural rule `STATE_NAME_REQUIRED`, which exempts final states, so `FinalState` specializes
  `State` and UML's final-state constraints are a rule (`FINAL_STATE_CONTENTS`) instead of the
  absence of roles. Unnamed states other than final states report `STATE_NAME_REQUIRED` where
  they reported `MISSING_VALUE`.
- **Connection points are pseudostates of a machine or a state**: entry and exit points
  are `connectionPoints` of a state machine or a composite state, and a submachine state's
  connection point references (`connections`) name them. Transitions stay owned by their source
  (UB-R6), so a transition can leave an entry point or a connection point reference. UML's
  `state_is_external` makes a transition leaving an entry point local; it is `external` by
  default, so drawing one reports `EXTERNAL_TRANSITION_FROM_ENTRY_POINT` until its kind is set.
- **Pseudostate counts below UML's minimum are warnings**: a fork with fewer than two
  outgoing transitions, a join with fewer than two incoming ones, a junction or choice without
  both (`FORK_INCOMPLETE`, `JOIN_INCOMPLETE`, `BRANCH_INCOMPLETE`) is a diagram being drawn;
  counts above UML's maximum stay errors (`INVALID_PSEUDOSTATE_TRANSITIONS`).
- **No transition leaving a pseudostate has a trigger**. `TRIGGER_ON_PSEUDOSTATE_TRANSITION`,
  declared since 4a with a check that was never implemented, is now a rule for every
  pseudostate, initial ones included (UML `outgoing_pseudostates` with `outgoing_from_initial`
  and `initial_transition`); step 8's `PSEUDOSTATE_TRANSITION_TRIGGER` is merged into it.
- **Protocol state machines reuse the transition's roles**. A protocol transition's
  precondition is its guard (UML's `preCondition` redefines `guard`; XMI writes `preCondition`)
  and its postcondition a constraint in role `postCondition`; `referred` is derived from its call
  events. A state machine's extended machines are its redefined behaviors (XMI
  `extendedStateMachine`); a region's `extendedRegion` counts as a redefinition. A protocol state
  machine needs a context classifier unless it is an interface's protocol, whose context UML
  leaves undefined (`PROTOCOL_STATE_MACHINE_CONTEXT`).
- **Internal transitions are drawn in their state**: a state's compartment lists its
  invariant `[inv]`, entry, do and exit behaviors, internal transitions and `trigger / defer`
  lines; an internal transition placed as a line is still drawn as one.
- **Behaviors, events and triggers are items**. A state owns its entry, do and exit
  behaviors (roles `entry`, `doActivity`, `exit`, 0..1 each), a transition its triggers
  (`triggers`) and effect (`effect`, 0..1); any behavior kind may fill a role. Events are
  packaged elements; a trigger names one (`event`, required; deleting the event deletes its
  triggers). An opaque behavior shows its first body where UML writes a behavior expression
  (`entry / open`, `/ notify`), any other behavior its name; a trigger shows its event: the
  signal's or operation's name, `when e`, `after t` or `at t`, `all`. The texts are gone: the
  shop sample's became opaque behaviors with the text as body, and each trigger text became a
  trigger of a signal event of a signal of that name, one per name in the package enclosing the
  state machine, so the diagrams read as before. On XMI import a trigger without an event is
  reported (`MISSING_VALUE`) and left out, where it was imported as its name; a behavior other
  than an opaque one in a state or transition is imported, no longer reduced to its name
  (`BEHAVIOR_AS_TEXT` is gone). The library fixture's trigger names a call event.
- **Behaviors may be unnamed**: a state's entry behavior usually is. The name `Class`
  required moved to the structural rule `CLASS_NAME_REQUIRED`, which exempts behaviors (an
  unnamed class or component is now reported by that code, not `MISSING_VALUE`); activities,
  state machines and interactions keep requiring theirs.
- **A behavior stores its specification** ; a behavioral feature's `method` is derived
  from the behaviors naming it, as UML's two ends are opposites. A behavior's `context` is
  derived as UML defines it (an entry behavior's context is the class whose state machine it is
  in). Classifier behaviors, owned behaviors and packaged elements accept every behavior kind.
- **Opaque expressions are not evaluated**: `isIntegral()`, `isPositive()` and
  `isNonNegative()` are false and `value()` is none, as UML's own bodies; `result` is the return
  parameter of the expression's behavior.

- **Extensions are items their stereotype owns** (UB-S3), replacing the `metaclasses`
  list; `Stereotype.metaclasses` is now derived from them. An extension names its metaclass by
  kind (`metaclass`) and whether it is required (`isRequired`); its stereotype end is the owning
  stereotype, as relationships are owned by their source (ADR 0009). An extension of an abstract
  metaclass (`Classifier`) extends its specializations, and a stereotype inherits the extensions
  of the stereotypes it specializes, so a stereotype extending `Class` now also applies to
  components and association classes, as in UML. XMI writes extensions in the profile with the
  base properties UML implies (0..1 when a stereotype has several), and no longer expands an
  imported extension of an abstract metaclass into the kinds it covers. The fixtures' stereotype
  became one with an extension of `Class`.
- **Profiles are applied by profile applications** the applying package owns. A
  stereotype whose profile no enclosing package applies is a warning (`PROFILE_NOT_APPLIED`),
  not an error, so models from before the step stay usable; the shop sample applies
  *Persistence* to the model. When a used profile is applied nowhere, XMI export still writes an
  application on the model, which import recognizes and does not keep. A required extension makes
  its stereotype required on every element of its kind in an applying package
  (`REQUIRED_STEREOTYPE_MISSING`); profiles and their contents are exempt.
- **Element imports follow package imports** (UB-S4): owned by the importing namespace,
  public or private, with an optional alias. A namespace's members are its owned, imported and
  inherited members (`UmlNamespaces.members`); imports that collide with each other or with an
  owned member are excluded, and `MEMBERS_NOT_DISTINGUISHABLE` reports members that cannot be
  told apart except owned siblings of one kind, which stay `DUPLICATE_NAME`'s. A self import is
  now an error (`IMPORT_OF_IMPORTING_NAMESPACE`) rather than a redundant import.
- **Visibility outside a namespace**: an element whose owner is not a namespace (a
  dependency owned by a property) keeps the default `public`, which stands for UML's empty
  visibility; another value is reported (`VISIBILITY_WITHOUT_NAMESPACE`).

- **Association ends stay identified structures of their association** (UB-S1), as ADR
  0009 has them: an association has two or more ends (`ends`, 2..*), end 0 typed by its owner. All
  ends are owned by the association (UML `ownedEnd`); `navigable` marks the navigable owned ends,
  and XMI imports class-owned ends this way. A qualifier is a property the association owns
  (`qualifiers`) and its end names (`ends[].qualifiers`, rule `ASSOCIATION_QUALIFIER`). Making
  ends items would need a generic role kind for ends that are items; nothing in clauses 10–11
  needs it.
- **An association is a classifier**: it can specialize associations and an association
  class is both a class and an association. The name a classifier requires moved from
  `Classifier` to the concrete classifiers (`Class`, `Interface`, `DataType`, `Actor`, `UseCase`,
  `Artifact`, `Signal`, `Collaboration` and the behaviors), so associations stay unnamed when
  they are. `CommunicationPath` remains a representation exception noted below.
- **Parts are properties; connectors belong to their structured classifier** (UB-S2),
  superseding ADR 0006's nested component acting as a part. A connector is owned by the class,
  component or collaboration whose structure it wires (`ownedConnectors`) and has UML connector
  ends (`role`, `partWithPort`, `multiplicity`). A port of a part whose `partWithPort` is empty
  names the only part of the owner with that port, so the connector tool works from the diagram;
  when several parts have it, `PART_WITH_PORT_AMBIGUOUS` asks to choose, and XMI writes the
  inferred part. UML allows connectors between two ports of the owner and from an element to
  itself, so ADR 0006's `INVALID_CONNECTOR` cases are no longer reported. The fixtures were
  converted: each component nested in a component got a part typed by it, its connectors moved
  to the component they wire, and the internal-structure diagram shows the parts.
- **A child without a stored role is held in the most specific role** (a generic
  facility, `ProfileEnvironment.defaultRoles`): a class holds an activity among its owned
  behaviors, not its nested classifiers, because `Activity` is more specific than `Class`. A
  stored role may still be any role that accepts the child. Where two roles are equally specific
  (a class in a component may be a packaged element or a nested classifier), the role is stored;
  the fixtures' classes and interfaces in components were given `packagedElements`, and
  `COMPONENT_NESTED_CLASSIFIER` reports the other.
- **Role bindings are structures** of their collaboration use (`roleBindings`: role, element):
  a UML role binding is a dependency the use owns, but dependencies here are owned by their
  client (ADR 0009). XMI writes and reads them as dependencies.
- **A component realization names one realizing classifier**, as dependencies have one supplier
  here; a component realized by several classifiers has one realization each.
- **Ports stay outside properties** (the exception below): a port has no aggregation or default
  value, which satisfies UML's `port_aggregation` and `default_value` by construction.

- **Return parameters**: an operation's result is a parameter with direction `return`,
  as in UML, and `Operation.type` is derived from it (`returnType` is gone). A return parameter
  may be unnamed (rule `PARAMETER_NAME_REQUIRED` keeps names required for the others); its
  multiplicity, ordering and uniqueness are the operation's, and the signature shows them after
  the parameter list. The fixtures were converted (the return parameter follows the others); XMI
  no longer writes a `-return` helper parameter or loses a return multiplicity on import.
- **UML flags and references in XMI are generic**: attributes named in `Kinds.FLAGS`
  (booleans and enumeration literals, written when not the declared default) and references named
  in `Kinds.REFERENCES` are written and read for every kind whose stereotype declares them, and
  containment roles are found by their UML name, a mapped name or its plural, so later families
  add names to these sets instead of cases.
- **Flags are stored** like other required values with defaults (`isLeaf` on every redefinable
  element, `isOrdered`/`isUnique` on multiplicity elements, …); the fixtures were rewritten with
  the defaults.
- **Template compatibility** (`UmlClassification.isCompatibleWith`): a classifier argument is
  compatible with any parametered classifier, and constraining classifiers restrict it. UML's
  `ParameterableElement::isCompatibleWith` would require the kind of the parametered classifier,
  so `List<T>` with a class `T` could not be bound to a primitive type. A redefinition between
  elements of a kind without its own consistency rule (classifiers) is consistent when the
  redefining element is of the redefined element's kind; UML's default is `false`.
- **A substitution's contract is its supplier** (UML's `contract` subsets `supplier`); XMI writes
  both. Abstractions and realizations are dependencies owned by their client, as dependencies are.
- **An enumeration literal's derived `classifier` is `1..*`**: it narrows the instance
  specification's `0..*`, and the generic engine does not let a redeclaration change a
  many-valued property into a single one; the value is the one owning enumeration.
- **Creating a template parameter** asks for its parametered element before the parameter can own
  one; the desktop flow is to pick any classifier, create the owned one under the parameter and
  pick it. The retained editing flow treats this as follows: creating both in one step is a convenience, not coverage.

- **Containment roles have multiplicities** (a generic facility, `ContainmentTest`): UML's
  0..1 and 1 compositions (`defaultValue`, `specification`, `guard`) are bounded roles. Too many
  items is structural (`TOO_MANY_CHILDREN`); too few is semantic (`MISSING_CHILD`), so a
  constraint can be created before its specification. The rule language selects children by role
  (`{"children": e, "role": "guard"}`), and creating an item drops an owner role its owner does not
  need, so one recipe serves owners with one role and with several. The desktop's *New* menu offers
  one entry per role when an owner has several (a transition's constraints are its guard or its
  owned rules), and asks for the target of each required reference before creating (a slot's
  attribute, an interval's bounds), so these items can be created from the tree
  (`EditingWorkflowTest.valueSpecificationsAndConstraintsAreCreatedInTheirRoles`). The runtime retains
  this nested editing, which the [architecture](architecture.md#presentation-and-desktop) permits for nonvisual content; typing a value
  into the owner's form instead is a later convenience.
- **Values are parsed by type when text is migrated** (`UmlValues.parse`): literals for the UML
  primitive types and for text that is one (`0`, `true`, `"NEW"`, `99.90`), else an opaque
  expression with the text as its body, so labels show what was typed. The samples and goldens
  were converted this way; a primitive type that is not a UML one (the sample's `Decimal`, `Text`)
  is treated as untyped.
- **Comments in XMI.** A comment annotating nothing or only its owner is the owner's
  documentation, as before; any other comment is a `Comment` item. A `Comment` item without
  annotated elements therefore imports as documentation, which is what UML tools write for one.
- **Value specifications keep the default visibility** `public` (PackageableElement's visibility
  is required here); step 7 maps UML's `visibility_needs_ownership` and
  `namespace_needs_visibility` on that basis.

- **Coverage outcomes are reviewed, not generated.** The map was seeded from the inventory's
  `partial` rows, then each row was checked. Native texts standing for UML value specifications,
  behaviors or constraints (default values, guards, entry/exit/effect behaviors, triggers, slot
  values, documentation as comment bodies) were tracked as `open` until replaced with semantic items. The multiplicity text
  `L..U` is the native representation of `lowerValue`/`upperValue`; the former `returnType` field
  was replaced by a return parameter as described above.
- **The stereotypes follow UML's generalizations, with three exceptions** that keep existing
  models valid and unambiguous: `CommunicationPath` is not a classifier here (`Association` was
  not either until step 6); `Port` is not a `Property`
  (UML's `ownedPort` subsets `ownedAttribute`, and two containment roles for one item would need a
  stored owner role); `Deployment`,
  `Manifestation` and `InterfaceRealization` are directed relationships but not dependencies
  (their roles are UML's subsetting ends, `location`/`deployedArtifact` and so on, which would
  otherwise sit beside the inherited `client`/`supplier`). These exceptions document the native representation rather than a future implementation schedule.
- **UML roles replace native ones where the hierarchy makes them equal.** Nested activities are
  `ownedBehaviors` (an activity is a behaviored classifier); stereotypes are `packagedElements` of
  their profile (a stereotype is a class), with the structural rule `STEREOTYPE_OUTSIDE_PROFILE`
  keeping the format-1 restriction. Neither role name was ever stored, so models are unchanged.
- **Inherited required values.** Kinds that became classifiers (activities, state machines,
  interactions, stereotypes, data types) have `isAbstract`; usages have `visibility`. The
  fixtures were rewritten with their defaults (`UmlSamplesTest` with
  `-Darchitect.updateFixtures=true`), and XMI writes and reads `isAbstract` for them.
- **Released packages are immutable.** During pre-release development the bundled UML package
  retained version 1.0.0 while its digest changed. A published version must retain its digest;
  released packages must remain registered for existing models.

## Diagnostic mapping from format 1

Every `ModelValidator` code has a home in the UML profile. **Rule**: a declarative constraint in
`org.architect.uml/rules/`. **Check**: the capability `org.architect.uml.rules/1` (`UmlChecks`).
**Generic**: a built-in finding of every profile model. Format 1 reported cycles and duplicates once
per group. The profile reports them once per member item, so each item that takes part is
navigable.

| Format-1 code | UML profile |
| --- | --- |
| `DUPLICATE_ID`, `MISSING_ROOT`, `MULTIPLE_ROOTS`, `MISSING_OWNER`, `OWNERSHIP_CYCLE`, `DANGLING_REFERENCE` | Generic (storage `DUPLICATE_ID`; `MISSING_ROOT`, `MULTIPLE_ROOTS` (4b; 4a reported nothing), `MISSING_OWNER`/`DANGLING_OWNER`, `OWNERSHIP_CYCLE`, `DANGLING_REFERENCE`; an owned model is `ROOT_OWNED`) |
| `INVALID_OWNER_KIND` | Generic `OWNER_NOT_ALLOWED` (containment roles and connection owners) |
| `INVALID_REFERENCE_KIND` | Generic `REFERENCE_TARGET`; same-kind generalization is check `INVALID_GENERALIZATION`, which follows UML and accepts a specialization's own kind (a device generalizing a node); a tag definition's type is rule `TAG_DEFINITION_TYPE` |
| `ASSOCIATION_END_NOT_OWNER` | Cannot occur: end 0 is owner-derived (`ownerFirst`) |
| `VIEW_OF_MISSING_ELEMENT`, `INVALID_VIEW_KIND`, `VIEW_PARENT_MISSING`, `VIEW_NESTING_CYCLE`, `EDGE_ENDPOINT_MISSING`, `EDGE_ENDPOINT_MISMATCH` | Generic `VIEW_ITEM_MISSING`, `PRESENTATION_NOT_ALLOWED`/`PRESENTATION_MISMATCH`, `INVALID_PARENT`, `VIEW_CYCLE`, `EDGE_ENDPOINT_MISSING`, `EDGE_ENDPOINT_MISMATCH` |
| `VIEW_NOT_CONTAINED` (warning) | Generic `NESTING_NOT_ALLOWED` (structural) for pairs the diagram type does not allow. Decided in 4b: a nesting the type allows is not compared with the current owners, because nesting is presentation; where the type says nesting means ownership, a drop re-owns the item (`PlaceNode`) |
| `SEQUENCE_INTERACTION_MISMATCH` | Obsolete (4b): a format-2 sequence diagram may show several interactions, each laid out on its own (`SequenceLayout`) |
| `CONNECTOR_END_OUT_OF_SCOPE`, `INVALID_CONNECTOR` | Check `CONNECTOR_END_OUT_OF_SCOPE` (one code with the format-1 messages) |
| `EXTENSION_POINT_OUT_OF_SCOPE`, `TAG_DEFINITION_OUT_OF_SCOPE` | Rules |
| `ACTIVITY_EDGE_OUT_OF_SCOPE`, `PARTITION_OUT_OF_SCOPE`, `TRANSITION_OUT_OF_SCOPE`, `MESSAGE_OUT_OF_SCOPE` | Checks |
| `GENERALIZATION_CYCLE`, `INCLUDE_CYCLE`, `PACKAGE_MERGE_CYCLE` | Rules (`closure`) |
| `DUPLICATE_NAME` | Check; like format 1 it skips activity nodes, parameters, relationships (messages included), regions, final states, pseudostates, lifelines and instance specifications (4b) |
| `DUPLICATE_PARAMETER_NAME` | Check (4b; declared in 4a without an implementation) |
| `DUPLICATE_STEREOTYPE_APPLICATION`, `DUPLICATE_SLOT` | Rules |
| `DUPLICATE_ORDER_KEY` (warning) | Generic `DUPLICATE_ORDER_KEY` (structural error since milestone 2; merges report it as a conflict) |
| `CONNECTOR_INTERFACE_MISMATCH`, `REDUNDANT_INTERFACE` | Checks |
| `SELF_EXTEND`, `INVALID_ACTOR_ASSOCIATION` | Rules |
| `STEREOTYPE_NOT_APPLICABLE`, `INVALID_TAG_VALUE` | Checks |
| `REDUNDANT_PACKAGE_IMPORT`, `INVALID_PACKAGE_MERGE`, `REDUNDANT_DEPLOYMENT`, `REDUNDANT_MANIFESTATION` | Rules |
| `INVALID_CONTROL_FLOW`, `OBJECT_FLOW_WITHOUT_OBJECT_NODE` (4c: replaced by `OBJECT_FLOW_AT_EXECUTABLE_NODE`), `UNBOUND_CALL_BEHAVIOR_ACTION`, `UNBOUND_CALL_OPERATION_ACTION`, `INITIAL_NODE_INCOMING`, `FINAL_NODE_OUTGOING`, `INVALID_CONTROL_NODE_EDGES` | Rules |
| `ACTION_NOT_A_FUNCTION` (UB-E2) | Check |
| `STATE_MACHINE_WITHOUT_REGION`, `MULTIPLE_INITIAL_PSEUDOSTATES`, `FINAL_STATE_OUTGOING`, `INVALID_INITIAL_PSEUDOSTATE`, `INVALID_PSEUDOSTATE_TRANSITIONS`, `TRIGGER_ON_PSEUDOSTATE_TRANSITION`, `INVALID_JOIN_TRANSITION` | Rules |
| `COMBINED_FRAGMENT_WITHOUT_OPERAND`, `INVALID_OPERAND_COUNT` | Rules |
| `MESSAGE_BEFORE_CREATION`, `MESSAGE_AFTER_DESTRUCTION`, `MULTIPLE_CREATE_MESSAGES`, `REPLY_WITHOUT_CALL` | Checks (on the interaction) |
| `SLOT_FEATURE_NOT_IN_CLASSIFIER`, `LIFELINE_TYPE_MISMATCH` | Rules |
| `LINK_NOT_CONFORMING` | Check |
| Format-1 value rules (names, multiplicities) | Checks `INVALID_NAME`, `INVALID_MULTIPLICITY` (structural) |

## XMI and diagram interchange

The UML adapter reads and writes XMI 2.5.1 and UMLDI, including the diagrams in the checked-in
Enterprise Architect exports. `XmiDiagramReader` and `XmiDiagramWriter` map semantic references, diagram kinds,
shapes, edges, labels and portable views; `ImportItems` applies the imported presentation with
the semantic import. Unsupported content produces report entries.

`XmiDiagramTest` covers all fourteen diagram families, UMLDI validity and supported foreign
diagram input. `XmiMetamodelTest` exercises writable properties and semantic round trips;
`XmiSchemaTest` validates against the pinned OMG metamodels. Those metamodel checks require
`scripts/standards.py fetch --standard UML --metamodels-only`; without the artifacts, the
schema-dependent tests are skipped in an ordinary local build. CI sets
`-Darchitect.xmi.required=true`, which makes missing artifacts a failure. `XmiIndependentTest` covers the checked-in independent
Enterprise Architect exports. Fixture provenance is documented
[beside the fixtures](../architect-interchange-uml/src/test/resources/fixtures/independent/README.md).

`XmiInteroperabilityIT` loads unchanged semantic exports in an isolated, pinned Eclipse UML2
consumer, resolves references, runs its UML validator, and compares expected semantic content.
It covers standard libraries, the standard profile, a custom profile and ignoring Architect
extensions. Negative controls check lost semantics, unknown attributes, dangling references and
a semantically invalid operation. [XMI verification](xmi-verification.md) records the consumer
setup, reproducible commands, evidence, and the separate limits on UMLDI and conformance claims.

The old DI/interchange inventory still needs a row-by-row evidence audit; implementation and
these tests do not imply blanket support for every vendor dialect. Source-scoped identities,
non-deleting re-imports and explicit loss reporting remain part of the interchange contract.
