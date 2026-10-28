# Native model format, version 1

Status: **superseded by [format version 2](format-v2.md)** (profile milestone 4b). Architect
no longer reads or writes format-1 models: opening, validating, exporting, merging or serving
one reports `UNSUPPORTED_FORMAT_VERSION` and changes nothing, and the Git merge driver leaves
format-1 records in conflict. The rules format 2 shares by reference stay normative: canonical
text (§2), order keys (§3) and saving, locking and recovery (§7). The record schemas below
describe format 1 only.

The key words MUST, MUST NOT, SHOULD and MAY are normative.

## 1. Directory layout

```text
<model>/
  architect-model.json                      manifest
  elements/<id[0..1]>/<id>.json             one semantic element per file
  diagrams/<diagramId>/diagram.json         diagram metadata
  diagrams/<diagramId>/nodes/<viewId>.json  one node view per file
  diagrams/<diagramId>/edges/<viewId>.json  one edge view per file
  assets/<sha256>.<ext>                     optional binary attachments
  .architect-local/                         local only: lock, save journal (Git-ignored)
  .gitattributes                            written by `init`: LF for *.json
  .gitignore                                written by `init`: ignores .architect-local/
```

- `<id>` is the record's lowercase canonical UUID (`8-4-4-4-12` hex). Element files are
  sharded by the first two characters of the ID. The file name MUST equal the `id` field.
- Paths never contain names or package hierarchy. Renaming or moving an element rewrites
  only its own file.
- There is no global element index. Records are discovered from `elements/` and
  `diagrams/`; concurrent additions therefore never touch a shared file.
- Inside `elements/`, `diagrams/` and `assets/` every entry MUST match the layout above.
  Anything else (editor backups, `*.orig` merge leftovers, symbolic links, upper-case
  IDs, wrong shard) is an error, because silently ignoring a file there can lose data.
  Unknown entries at the model root are reported as warnings and otherwise ignored, so a
  model may live at a repository root beside `.git`, a README or build files.
- Asset file names are the lowercase SHA-256 of the content plus a lowercase extension
  (`[a-z0-9]{1,10}`); a hash mismatch is an error. No record references assets in v1.
- A record file larger than 1 MiB is rejected.

## 2. Canonical text

Every JSON file in the model MUST be byte-identical to the canonical writer's output for
the record it contains. `architect check` reports any other bytes as `NON_CANONICAL`;
`architect canonicalize` rewrites them through a journaled save.

1. UTF-8 without BOM. LF line endings. Exactly one terminal LF. No trailing whitespace.
2. Two-space indentation. Each object member and array element is on its own line;
   members use `"key": value`. Empty objects and arrays are written `{}` and `[]`.
3. Object keys appear in the schema order given in section 4. Extension maps (and every
   object nested inside an extension value) are sorted by Unicode code point.
4. Strings are escaped by one writer: `\"`, `\\`, `\b`, `\f`, `\n`, `\r`, `\t`, other
   U+0000–U+001F as `\u00xx` (lowercase hex). All other characters, including non-ASCII
   and `/`, are written literally. Unpaired surrogates are invalid.
5. Text is never Unicode-normalized; user-authored names and documentation are preserved
   exactly. `documentation` and `defaultValue` MUST NOT contain CR (use LF).
6. Numbers outside extensions are either integers (`formatVersion`) or geometry decimals:
   plain notation, no exponent, no leading `+`, no leading zeros, no trailing fractional
   zeros, no `-0`, at most two fractional digits, magnitude at most 1,000,000. NaN and
   infinity cannot be represented. Producers round to 0.01 using round-half-even.
7. No timestamps, authors, absolute paths, host names, UI selection, viewport, caches or
   last-opened state are stored in model files.

The parser is strict RFC 8259 JSON with these additions: duplicate keys, nesting deeper
than 64 levels, unknown fields, missing fields, wrong value types and invalid values are
errors. Git conflict markers are reported as `GIT_CONFLICT_MARKERS` rather than a generic
syntax error. Non-canonical but otherwise valid JSON (different key order, CRLF,
`10.0` instead of `10`) parses and is reported as a `NON_CANONICAL` warning.

### Absent values

Every field listed for a record type is always written; there are no omitted defaults.
"Nothing" has exactly one spelling per field:

| Field type | Absent value |
| --- | --- |
| optional reference (`typeId`, `returnTypeId`) | `null` |
| `defaultValue` | `null` (the empty string is a real default value) |
| tagged value (`values`) | key absent (the empty string is a real value) |
| relationship `name` | `""` (unnamed) |
| `documentation` | `""` |
| `extensions`, `style`, `values` | `{}` |
| `points`, `metaclasses` | `[]` |

Writing every field means an ordinary property edit is a one-line change, and adding a
value never rewrites a neighbouring line just to insert a comma.

### Field order and merge behaviour

Git's text merge reports a conflict when both sides change the same or *adjacent* lines,
and merges edits separated by at least one unchanged line (verified by the Phase 1 Git
suite). Field order is therefore chosen so that immutable fields separate the fields that
change most often: `ownerId` (moves) sits between `id` and `kind`, and `name` (renames)
follows `kind`. A move and a rename of the same element merge cleanly. Fields that remain
adjacent (for example `name` and `visibility`) conflict when both are edited on different
branches; Phase 6 semantic merge resolves such disjoint property edits.

## 3. Identity, ownership and ordering

- IDs are random (v4) UUIDs generated once; they never change and are never reused.
  IDs are unique across all elements, diagrams, views and association ends.
- Each element except the root stores exactly one `ownerId`. Children lists are derived,
  never stored. The containment tree is a projection of `ownerId`, not of directories.
- Every relationship is owned by its source and refers to its target by ID
  ([ADR 0009](adr/0009-relationships-owned-by-their-source.md)), so the containment tree shows
  each relationship under the element it starts from. Where UML needs another owner (a package,
  an activity, a region, a component, an interaction), that owner is derived, not stored.
- Ordered members (`Attribute`, `Operation`, `Parameter`, `Message`, `CombinedFragment`,
  `InteractionOperand`) store an `order` key that is local to their owner and to their kind;
  messages and combined fragments are ordered together, as the fragments of an interaction or
  operand: a combined fragment's owner, a message's `enclosingId`. Keys are non-empty strings over `0-9A-Za-z` (compared by ASCII
  value) that do not end in `0`, so a key can always be generated between two others
  without touching siblings. Equal keys are legal (for example after two branches
  insert at the same position) and are broken by ID; the validator reports them as
  `DUPLICATE_ORDER_KEY` warnings. Rebalancing keys is an explicit operation because it
  rewrites many files.
- Unordered collections are not stored as lists in v1; association ends are a fixed,
  ordered pair.

## 4. Record schemas

Types: `uuid` (lowercase canonical UUID string), `uuid?` (uuid or `null`), `name`
(non-blank string without U+0000–U+001F or U+007F), `text` (string without CR),
`decimal` (section 2 rule 6), `visibility` (`public`, `protected`, `package`,
`private`), `multiplicity` (`L` or `L..U` where `L` is a non-negative integer and `U` is
an integer ≥ `L` or `*`; `L..L` is written `L`; examples `1`, `0..1`, `0..*`, `1..*`),
`order` (section 3), `extensions` (section 5).

### Manifest — `architect-model.json`

| Field | Type | Notes |
| --- | --- | --- |
| `format` | `"architect-model"` | file type marker |
| `formatVersion` | integer | `1`; a larger value opens read-only with no records interpreted |
| `modelId` | uuid | also the ID of the single `Model` element (the containment root) |

### Elements — `elements/xx/<id>.json`

All element records begin with `id`, then `ownerId` (absent only on `Model`), then
`order` (ordered kinds only), then `kind`, and end with `documentation` (text) and
`extensions`. The table lists the fields between `kind` and `documentation`, in order.

| `kind` | Fields after `kind` | Allowed owner kinds |
| --- | --- | --- |
| `Model` | `name` | none (root) |
| `Package` | `name`, `visibility` | Model, Package |
| `Class` | `name`, `visibility`, `isAbstract` (bool) | Model, Package, Component |
| `Interface` | `name`, `visibility` | Model, Package, Component |
| `PrimitiveType` | `name`, `visibility` | Model, Package |
| `DataType` | `name`, `visibility` | Model, Package |
| `Component` | `name`, `visibility`, `isAbstract` (bool) | Model, Package, Component |
| `Attribute` *(ordered)* | `name`, `visibility`, `typeId` (uuid?), `multiplicity`, `isStatic` (bool), `defaultValue` (text or `null`) | Class, Interface, DataType, Stereotype (a tag definition) |
| `Operation` *(ordered)* | `name`, `visibility`, `returnTypeId` (uuid?), `isAbstract`, `isStatic` (bool) | Class, Interface, DataType |
| `Parameter` *(ordered)* | `name`, `direction` (`in`, `out`, `inout`), `typeId` (uuid?), `multiplicity` | Operation |
| `Port` | `name`, `visibility`, `typeId` (uuid?), `multiplicity` | Component |
| `Generalization` | `generalId` (uuid) | Class, Interface, Component (the specific classifier) |
| `InterfaceRealization` | `contractId` (uuid) | Class, Component (the implementing classifier) |
| `Dependency` | `name` (string, `""` = unnamed), `supplierId` (uuid) | the client: any kind a dependency may join (see `supplierId` below) |
| `Association` | `name` (string), `ends` (array of exactly two end objects; end 0 MUST be typed by the owner, `ASSOCIATION_END_NOT_OWNER`) | the type of end 0: Class, Interface, Component, Actor, UseCase, Node, Device, ExecutionEnvironment, Artifact |
| `Usage` | `supplierId` (uuid) | Class, Component (the client, which requires the interface) |
| `Connector` | `name` (string, `""` = unnamed), `targetId` (uuid) | Component, Port (the source end) |
| `Actor` | `name`, `visibility`, `isAbstract` (bool) | Model, Package |
| `UseCase` | `name`, `visibility`, `isAbstract` (bool) | Model, Package, Class, Component (the use case's subject) |
| `ExtensionPoint` | `name` | UseCase |
| `Include` | `additionId` (uuid) | UseCase (the including case) |
| `Extend` | `extendedCaseId` (uuid), `extensionPointId` (uuid?), `condition` (text, `""` = unconditional) | UseCase (the extension) |
| `Profile` | `name`, `visibility` | Model, Package |
| `Stereotype` | `name`, `metaclasses` (array of element kind names) | Profile |
| `StereotypeApplication` | `stereotypeId` (uuid), `values` (object: tag definition uuid → text) | any kind except Profile, Stereotype and StereotypeApplication (the stereotyped element) |
| `PackageImport` | `importedPackageId` (uuid), `visibility` (`public` or `private` only) | Model, Package (the importing namespace) |
| `PackageMerge` | `mergedPackageId` (uuid) | Model, Package (the receiving package) |
| `Node`, `Device`, `ExecutionEnvironment` | `name`, `visibility`, `isAbstract` | Model, Package, Node, Device, ExecutionEnvironment (nested nodes) |
| `Artifact` | `name`, `visibility`, `fileName` (string, `""` = none) | Model, Package |
| `Deployment` | `locationId` (uuid) | Artifact (the deployed artifact) |
| `Manifestation` | `utilizedElementId` (uuid) | Artifact (the manifesting artifact) |
| `CommunicationPath` | `name` (string, `""` = unnamed), `targetId` (uuid) | Node, Device, ExecutionEnvironment (the source end) |
| `Activity` | `name`, `visibility` | Model, Package, Class, Component, UseCase (whose behavior it is), Activity (a nested activity) |
| `ActivityPartition` (legacy) | `name` | Activity, ActivityPartition (a subpartition) |
| `OpaqueAction` | `name`, `partitionId` (uuid?), `responsibleId` (optional uuid, written only when set) | Activity, Model, Package, Class, Component, UseCase |
| `CallBehaviorAction` | `name`, `behaviorId` (uuid?), `partitionId` (uuid?), `responsibleId` (as above) | Activity, Model, Package, Class, Component, UseCase |
| `CallOperationAction` | `name`, `operationId` (uuid?), `partitionId` (uuid?), `responsibleId` (as above) | Activity, Model, Package, Class, Component, UseCase |
| `InitialNode`, `ActivityFinalNode`, `FlowFinalNode`, `DecisionNode`, `MergeNode`, `ForkNode`, `JoinNode` | `name` (string, `""` = unnamed), `partitionId` (uuid?), `responsibleId` (as above) | Activity, Model, Package, Class, Component, UseCase |
| `CentralBufferNode`, `DataStoreNode` | `name`, `typeId` (uuid?), `partitionId` (uuid?), `responsibleId` (as above) | Activity, Model, Package, Class, Component, UseCase |
| `ControlFlow`, `ObjectFlow` | `name` (string, `""` = unnamed), `targetId` (uuid), `guard` (text, `""` = none) | any action, control node, object node or activity (the source) |
| `StateMachine` | `name`, `visibility` | Model, Package, Class, Component, UseCase (whose behavior it is) |
| `Region` | `name` (string, `""` = unnamed) | StateMachine, State (which is then composite) |
| `State` | `name`, `entry`, `doActivity`, `exit` (text each, `""` = none) | Region |
| `FinalState` | `name` (string, `""` = unnamed) | Region |
| `Pseudostate` | `name` (string, `""` = unnamed), `pseudostateKind` (`initial`, `deepHistory`, `shallowHistory`, `join`, `fork`, `junction`, `choice`, `terminate`) | Region |
| `Transition` | `name` (string, `""` = unnamed), `targetId` (uuid), `trigger`, `guard`, `effect` (text each, `""` = none) | State, FinalState, Pseudostate (the source vertex) |
| `Interaction` | `name`, `visibility` | Model, Package, Class, Component, UseCase (whose behavior it is) |
| `Lifeline` | `name` (string, `""` = unnamed), `typeId` (uuid?), `instanceId` (optional uuid, written only when set) | Interaction |
| `Message` *(ordered)* | `name` (string, `""` = unnamed), `messageSort` (`synchCall`, `asynchCall`, `asynchSignal`, `reply`, `createMessage`, `deleteMessage`), `enclosingId` (uuid), `targetId` (uuid) | Lifeline (the sending lifeline) |
| `CombinedFragment` *(ordered)* | `interactionOperator` (`alt`, `opt`, `loop`, `break`, `par`, `strict`, `seq`, `critical`, `neg`, `assert`) | Interaction, InteractionOperand |
| `InteractionOperand` *(ordered)* | `guard` (text, `""` = none) | CombinedFragment |
| `InstanceSpecification` | `name` (string, `""` = anonymous), `classifierId` (uuid?) | Model, Package |
| `Slot` | `definingFeatureId` (uuid), `value` (text, `""` = none) | InstanceSpecification |
| `Link` | `name` (string, `""` = unnamed), `associationId` (uuid?), `targetId` (uuid) | InstanceSpecification (the source object) |

Association end object fields, in order: `id` (uuid), `typeId` (uuid), `name` (string,
`""` = unnamed), `multiplicity`, `aggregation` (`none`, `shared`, `composite`),
`navigable` (bool).

Reference targets checked by the validator:

| Reference | Allowed target kinds |
| --- | --- |
| `typeId`, `returnTypeId` (Attribute, Operation, Parameter) | Class, Interface, Component, PrimitiveType, DataType |
| Port `typeId` | Class, Interface, Component |
| Association end `typeId` | Class, Interface, Component, Actor, UseCase, Node, Device, ExecutionEnvironment, Artifact |
| Generalization `generalId` | same kind as the owner (owners: Class, Interface, Component, Actor, UseCase, Node, Device, ExecutionEnvironment, Artifact) |
| InterfaceRealization `contractId` | Interface |
| Dependency `supplierId` (and its owner, the client) | Package, Class, Interface, PrimitiveType, DataType, Component, Attribute, Operation, Port, Actor, UseCase, Node, Device, ExecutionEnvironment, Artifact, Activity, StateMachine, Interaction, InstanceSpecification |
| Usage `supplierId` | Interface |
| Connector `targetId` | Component, Port; the owner (source) and the target MUST lie in one component's internal structure: each a port of it, a component it owns (a *part*) or a port of a part; the ends differ and are not both ports of that component (`CONNECTOR_END_OUT_OF_SCOPE`, `INVALID_CONNECTOR`) |
| Include `additionId`, Extend `extendedCaseId` | UseCase |
| Extend `extensionPointId` | ExtensionPoint, which MUST be owned by the extend's `extendedCaseId` (`EXTENSION_POINT_OUT_OF_SCOPE`) |
| Attribute `typeId` of a tag definition (owned by a Stereotype) | PrimitiveType |
| StereotypeApplication `stereotypeId` | Stereotype |
| StereotypeApplication `values` keys | Attribute, which MUST be owned by the applied stereotype (`TAG_DEFINITION_OUT_OF_SCOPE`) |
| PackageImport `importedPackageId`, PackageMerge `mergedPackageId` | Package |
| Deployment `locationId` | Node, Device, ExecutionEnvironment |
| Manifestation `utilizedElementId` | Package, Class, Interface, PrimitiveType, DataType, Component |
| CommunicationPath `targetId` | Node, Device, ExecutionEnvironment |
| `partitionId` (actions, control and object nodes) | ActivityPartition, which MUST belong to the node's activity, directly or through enclosing partitions; a node outside activities has none (`PARTITION_OUT_OF_SCOPE`) |
| `responsibleId` (actions, control and object nodes) | Class, Component, InstanceSpecification, Actor |
| CallBehaviorAction `behaviorId` | Activity |
| CallOperationAction `operationId` | Operation |
| CentralBufferNode, DataStoreNode `typeId` | Class, Interface, Component, PrimitiveType, DataType |
| ControlFlow, ObjectFlow `targetId` | any action, control node, object node or activity, which MUST be owned by the activity of the flow's source, or, when the source is outside activities, outside activities too (`ACTIVITY_EDGE_OUT_OF_SCOPE`) |
| Transition `targetId` | State, FinalState, Pseudostate, which MUST belong to the state machine of the transition's source vertex, directly or through composite states (`TRANSITION_OUT_OF_SCOPE`) |
| Lifeline `typeId`, InstanceSpecification `classifierId` | Class, Interface, Component, Actor, Node, Device, ExecutionEnvironment, Artifact |
| Lifeline `instanceId`, Link `targetId` | InstanceSpecification |
| Slot `definingFeatureId` | Attribute |
| Link `associationId` | Association |
| Message `enclosingId` | Interaction, InteractionOperand |
| Message `targetId` (and its owner, the source) | Lifeline, which MUST be owned by the message's interaction (its `enclosingId`, or the interaction of that operand's combined fragment, through enclosing fragments) (`MESSAGE_OUT_OF_SCOPE`) |

`metaclasses` is an unordered set: its kind names are distinct, written sorted by code point
(another order is `NON_CANONICAL`), and each is a kind other than `Profile`, `Stereotype` and
`StereotypeApplication`. `values` keys are written sorted by code point like extension keys;
each value is `text`. A tagged value names its tag definition by ID, so renaming a tag rewrites
only the tag definition's record.

`Usage` and `Connector` were added to the draft in Phase 5 ([ADR 0006](adr/0006-component-modeling.md));
readers of earlier drafts report them as `UNKNOWN_KIND` and open such models read-only.
Provided and required interfaces are derived, never stored: a class or component provides the
contracts of its interface realizations and requires the suppliers of its usages (including
inherited ones), a port provides its interface type or what its class/component type provides
and requires, and a component also provides and requires what its ports do. A connector is a
*delegation* when one end is a port of the component whose structure it joins, otherwise an
*assembly*.

`Actor`, `UseCase`, `ExtensionPoint`, `Include` and `Extend` were added to the draft in Phase 7
([ADR 0008](adr/0008-broader-uml-and-interchange.md)), with the same compatibility rule. A use
case's subject is its owner when that is a class or component. Deleting an extension point sets
`extensionPointId` of extends naming it to `null`; deleting either use case of an include or
extend deletes the relationship.

`Profile`, `Stereotype` and `StereotypeApplication` were added in slice 7.2 (ADR 0008 §5), with
the same compatibility rule; tag definitions are ordinary `Attribute` records owned by a
stereotype. An application is owned by the element it stereotypes, so applying, removing or
editing tagged values never rewrites that element's record. Deleting a stereotype deletes its
applications; deleting a tag definition removes its key from every application's `values`.
Profiles, stereotypes and applications are user model content, not extensions (section 5).

`PackageImport` and `PackageMerge` were added in slice 7.3 (ADR 0008 §7), with the same
compatibility rule. A package import's `visibility` other than `public` or `private` is
`INVALID_VALUE`; a private import is UML's «access». Deleting either package of an import or merge
deletes the relationship.

`Node`, `Device`, `ExecutionEnvironment`, `Artifact`, `Deployment`, `Manifestation` and
`CommunicationPath` were added in slice 7.4 (ADR 0008 §8), with the same compatibility rule. An
artifact's `fileName` is a name or empty (no line breaks). Deployments and manifestations have no
`name`. A deployment is owned by its artifact and names its target by `locationId`; a
communication path is owned by one of its nodes. Deleting either end of a deployment,
manifestation or communication path deletes it.

`Activity`, `ActivityPartition`, `OpaqueAction`, `CallBehaviorAction`, the seven control node
kinds, `CentralBufferNode`, `DataStoreNode`, `ControlFlow` and `ObjectFlow` were added in slice
7.5 (ADR 0008 §9), with the same compatibility rule. An activity owns its nodes and top-level
partitions, and each flow is owned by its source node (ADR 0009); a node names the partition it is in by `partitionId` (at most one), the
partition does not own it. Control nodes may be unnamed; actions, object nodes and partitions
need a name. Deleting either end of a flow deletes it; deleting a partition or a called activity
sets the references to it to `null`.

Since slice 7.11 (ADR 0008 §14) a node's `responsibleId` names the object, class, component or
actor that executes it, shown as a swimlane (a node view of that element) on activity diagrams;
`null` deletes the field, and deleting the element removes it. Nodes without `responsibleId` keep
their bytes; readers of earlier drafts report `UNKNOWN_FIELD` for it and open the model read-only.
Actions, control and object nodes may also be owned by the model, a package, a class, a
component or a use case (top-level activity content); a flow's two nodes are then both outside
activities. `ActivityPartition` is kept for existing models and XMI; writers no longer
create it.

Since ADR 0010 an activity may also be either end of a control or object flow, as a step that
runs its workflow: a flow joins two ends owned by one activity, or both outside activities, so an
activity is joined to the steps next to it, never to the nodes inside it. Models without such
flows are unchanged.

`StateMachine`, `Region`, `State`, `FinalState`, `Pseudostate` and `Transition` were added in
slice 7.6 (ADR 0008 §10), with the same compatibility rule. A state machine owns its regions; a
region owns states, final states and pseudostates; a state that owns regions is composite. A
transition is owned by its source vertex (ADR 0009) and may connect vertices of different regions
of one state machine (into or out of a composite state); its region, the innermost one containing
both, is derived. Regions,
final states, pseudostates and transitions may be unnamed; states and state machines need a name.
Entry and exit point pseudostates are not supported (`INVALID_VALUE`). Deleting either end of a
transition deletes it.

`Interaction`, `Lifeline`, `Message`, `CombinedFragment` and `InteractionOperand` were added in
slice 7.7 (ADR 0008 §11), with the same compatibility rule. An interaction owns its lifelines and,
in order, its combined fragments; a combined fragment owns its operands, in order; an operand
owns, in order, the combined fragments inside it. A message is owned by its sending lifeline (ADR
0009) and is a fragment of its `enclosingId`, the interaction or operand it appears in. The
messages and combined fragments of one interaction or operand share one order: their keys are
compared together, and equal keys among them are `DUPLICATE_ORDER_KEY`. A message connects two lifelines (possibly the same one) of its
interaction. Lifelines and messages may be unnamed; combined fragments and operands have no name.
The `ignore` and `consider` operators are not supported (`INVALID_VALUE`). Deleting either
lifeline of a message, or its enclosing interaction or operand, deletes it. Which lifelines a fragment covers and where activations start
and end are derived from the messages, not stored.

`DataType` and `CallOperationAction` were added in slice 7.9 (ADR 0008 §12), with the same
compatibility rule. A data type owns attributes and operations, in order, like a class, and
types attributes, operation results, parameters and object nodes; it does not generalize, end
associations or type ports and lifelines, and tag definitions stay typed by primitive types. A
call operation action names the operation it calls by `operationId`, which may be an operation of
any class, interface or data type; the action does not own it. Deleting the operation (or its
owner) sets `operationId` to `null`.

`InstanceSpecification`, `Slot` and `Link` were added in slice 7.10 (ADR 0008 §13), with the same
compatibility rule; the desktop calls an instance specification an *object*. An object is an
instance of at most one classifier (`classifierId`, `null` when unclassified) and may be
anonymous. It owns its slots; a slot gives the text `value` of one attribute (`definingFeatureId`),
which should be an attribute of the object's classifier or of a classifier it specializes
(`SLOT_FEATURE_NOT_IN_CLASSIFIER`, a warning), with at most one slot per attribute
(`DUPLICATE_SLOT`, an error); slots have no `name` and no order (they are shown in the order of
their attributes). A link is owned by its source object, joins it to `targetId` and may name the
association it is an instance of;
its source plays the end its classifier conforms to, end 0 unless only the reversed assignment
fits (`LINK_NOT_CONFORMING`, a warning, when neither does). Deleting an attribute deletes its
slots; deleting either object of a link deletes the link; deleting the classifier or the
association sets `classifierId` or `associationId` to `null`. A lifeline's `instanceId` names the
object it represents (`null` deletes the field); the lifeline then shows the object's name and
classifier unless it has its own (`LIFELINE_TYPE_MISMATCH`, a warning, when its `typeId` names
another classifier). Deleting the object removes `instanceId`. Lifelines without `instanceId`
keep their bytes; readers of earlier drafts report `UNKNOWN_FIELD` for it and open the model
read-only.

### Diagrams — `diagrams/<id>/diagram.json`

Fields: `id`, `ownerId` (Model, Package, Class, Component, Activity, StateMachine or
Interaction), `kind` (`ClassDiagram`, `ComponentDiagram`, `UseCaseDiagram`, `PackageDiagram`,
`DeploymentDiagram`, `ActivityDiagram`, `StateMachineDiagram`, `SequenceDiagram`, `ObjectDiagram`), `name`, `documentation`, `extensions`. A diagram is shown in the tree
under its owner. Deleting a diagram deletes its directory and never deletes elements.

### Node views — `diagrams/<diagramId>/nodes/<id>.json`

Fields: `id`, `elementId` (uuid of a Package, Class, Interface, PrimitiveType, DataType, Component,
Port, Actor, UseCase, Node, Device, ExecutionEnvironment, Artifact, Activity, ActivityPartition,
any action, control node or object node, StateMachine, Region, State, FinalState, Pseudostate,
Interaction, Lifeline, CombinedFragment or InstanceSpecification), `parentId` (optional uuid), `x`, `y`, `width`,
`height` (decimals; width and height > 0), `style`, `extensions`. The owning diagram is the
containing directory. An element may have any number of views on any number of diagrams.

`parentId`, written only when set, names the node view of the same diagram this view is drawn
inside; its `x` and `y` are then relative to the parent view's top-left corner, so moving a parent
rewrites only the parent's record. The parent must exist on the same diagram and nesting must not
form a cycle (`VIEW_PARENT_MISSING`, `VIEW_NESTING_CYCLE`, structural errors). The parent's element
should contain the view's element: an owner, directly or through enclosing owners, or for an
activity node the element responsible for it (its lane), its partition or an enclosing partition
(`VIEW_NOT_CONTAINED`, a warning). Ports are
never nested; a port view shares its component view's `parentId`. Sequence diagram views have no
parent. Views without `parentId` use diagram coordinates; readers of earlier drafts report
`UNKNOWN_FIELD` for `parentId` and open the model read-only. On a `SequenceDiagram` the vertical
layout is derived from the order of messages and fragments (ADR 0008 §11): a lifeline view's `x`
and `width` place its column and its `y` its head (the stored `height` is not used), and the
bounds of interaction and combined fragment views are recomputed, not read.

### Edge views — `diagrams/<diagramId>/edges/<id>.json`

Fields: `id`, `elementId` (uuid of a relationship), `sourceId`, `targetId` (node view IDs
in the same diagram), `points` (ordered bend points, each `{"x": decimal, "y": decimal}`),
`style`, `extensions`. On a `SequenceDiagram` a message edge's route is derived from its row and
its `points` are not used. Source/target follow the relationship direction: specific →
general, implementer → contract, client → supplier (dependencies and usages), importing →
imported and receiving → merged package, artifact → deployment target (deployments), artifact →
manifested element, association end 0 → end 1, connector, communication path, flow, transition and
message source → target (either direction is accepted for associations, connectors and communication paths).

### Style

`style` is an object whose keys are a subset of `fillColor`, `lineColor`, `textColor`,
written in that order, with values `#rrggbb` (lowercase hex). Styles are
theme-independent. Layout is never regenerated implicitly by opening or saving.

## 5. Extensions

`extensions` maps namespaced keys to arbitrary JSON values. A key is
`<namespace>:<name>` where the namespace is lowercase dot/hyphen-separated
(`[a-z0-9]+([.-][a-z0-9]+)*`, for example `com.example`) and the name is
`[A-Za-z0-9_.-]+`. Values are preserved as data: strings, booleans, `null`, arrays (order
preserved) and objects (keys re-sorted by code point). Numbers inside extensions keep
their original JSON spelling. Unknown extensions are always round-tripped unchanged.

Architect's own namespace `architect` is reserved. `architect:interchange` holds the external
identity of an element imported from XMI ([ADR 0008 §6](adr/0008-broader-uml-and-interchange.md)):
an object with `id` (the `xmi:id`) and `source` (a stable document key), and when present `uuid`
(`xmi:uuid`), `ends` (the XMI IDs of an association's or communication path's two member ends,
in end order) and `uri` (a profile's namespace URI). Imported standard primitives instead keep
`href` (the external resource URI); it is not an XML ID. Matching uses `(source, id)` or `href`.
CLI and desktop source keys are normalized absolute file URIs. Architect exports carry these
identities in their own extensions so exported copies preserve their origins across file paths.
Native UUID identities in an Architect export need no source key. Legacy unscoped non-native IDs
are retained as data but are not automatically matched to a scoped import.
Duplicating an element drops the identity. Native elements are exported under `_` followed by
their UUID; every XML element and helper ID is checked for collisions.

## 6. Diagnostics

Every finding has a severity, a stable code, a model-relative path and the affected IDs.
`architect validate` fails on any error; `architect check` fails on any error or
`NON_CANONICAL` warning.

| Source | Errors | Warnings |
| --- | --- | --- |
| Reading (`check`, `validate`, opening) | `NOT_A_MODEL`, `MISSING_MANIFEST`, `UNSUPPORTED_FORMAT_VERSION`, `RECOVERY_PENDING`, `INVALID_JSON`, `GIT_CONFLICT_MARKERS`, `MISSING_FIELD`, `UNKNOWN_FIELD`, `INVALID_VALUE`, `UNKNOWN_KIND`, `ID_PATH_MISMATCH`, `UNEXPECTED_FILE`, `SYMLINK_NOT_ALLOWED`, `RECORD_TOO_LARGE`, `DUPLICATE_ID`, `MISSING_DIAGRAM_METADATA`, `ASSET_HASH_MISMATCH`, `IO_ERROR` | `NON_CANONICAL`, `UNEXPECTED_ENTRY` (model root) |
| Validation (`validate`) | `DUPLICATE_ID`, `MISSING_ROOT`, `MULTIPLE_ROOTS`, `MISSING_OWNER`, `INVALID_OWNER_KIND`, `OWNERSHIP_CYCLE`, `DANGLING_REFERENCE`, `INVALID_REFERENCE_KIND`, `ASSOCIATION_END_NOT_OWNER`, `GENERALIZATION_CYCLE`, `DUPLICATE_PARAMETER_NAME`, `VIEW_OF_MISSING_ELEMENT`, `INVALID_VIEW_KIND`, `EDGE_ENDPOINT_MISSING`, `EDGE_ENDPOINT_MISMATCH`, `CONNECTOR_END_OUT_OF_SCOPE`, `INVALID_CONNECTOR`, `EXTENSION_POINT_OUT_OF_SCOPE`, `INCLUDE_CYCLE`, `SELF_EXTEND`, `TAG_DEFINITION_OUT_OF_SCOPE`, `STEREOTYPE_NOT_APPLICABLE`, `DUPLICATE_STEREOTYPE_APPLICATION`, `INVALID_TAG_VALUE`, `DUPLICATE_SLOT` | `DUPLICATE_ORDER_KEY`, `DUPLICATE_NAME` (same kind and name under one owner), `CONNECTOR_INTERFACE_MISMATCH`, `REDUNDANT_INTERFACE`, `INVALID_ACTOR_ASSOCIATION`, `SLOT_FEATURE_NOT_IN_CLASSIFIER`, `LINK_NOT_CONFORMING`, `LIFELINE_TYPE_MISMATCH` |

Any reading error makes the model read-only; readable records stay available for
diagnosis. Validation errors do not block opening, because a merge result must be
editable in order to be repaired.

Validation codes are also classified for editing (see
[ADR 0003](adr/0003-domain-model-and-command-engine.md)): `GENERALIZATION_CYCLE`,
`DUPLICATE_PARAMETER_NAME`, `DUPLICATE_ORDER_KEY`, `DUPLICATE_NAME`,
`CONNECTOR_INTERFACE_MISMATCH`, `REDUNDANT_INTERFACE`, `INCLUDE_CYCLE`, `SELF_EXTEND`,
`INVALID_ACTOR_ASSOCIATION`, `STEREOTYPE_NOT_APPLICABLE`, `DUPLICATE_STEREOTYPE_APPLICATION`,
`INVALID_TAG_VALUE`, `SLOT_FEATURE_NOT_IN_CLASSIFIER`, `DUPLICATE_SLOT`, `LINK_NOT_CONFORMING`
and `LIFELINE_TYPE_MISMATCH` are *semantic* and never block an edit; all other validation codes are *structural*, and an edit that would
introduce a new structural finding is rejected. The classification does not change
severities or the CLI exit codes.

## 7. Saving, locking and recovery

- Opening a model for editing takes an exclusive lock on `.architect-local/lock`. A
  second writer fails with guidance; read-only loading needs no lock.
- Opening never writes model files. A save writes only records whose content changed and
  deletes only records that were removed; an unchanged model produces no writes.
- Before a save, every file it will replace or delete must still have the bytes that
  were loaded (SHA-256), and every file it will create must not exist. Otherwise the
  save fails with `EXTERNAL_CHANGE` before writing model files. These checks repeat
  after staging and before each replacement or deletion. An edit detected during
  application stops the save and retains the journal; earlier operations may already
  have been applied. The conflicting external bytes are preserved.
- Encoded records must pass the reader's schema, nesting-depth and 1 MiB limits before
  staging begins. This also applies to canonicalization; invalid initial model names
  are rejected before creating the directory.
- A failed journaled save invalidates the open store, even if automatic recovery
  succeeded. Close it, run recovery if necessary, and reopen to establish a new baseline.
  Closed stores reject all save and canonicalization calls, including no-ops.
- A save is a journaled transaction under `.architect-local/journal/<txid>/`:
  1. stage new bytes and back up current bytes, flushing each file;
  2. write and flush the temporary journal (operations, paths, old/new SHA-256),
     flush the staging/backup directories and transaction ancestors through the model
     root, then recheck target hashes;
  3. atomically rename the journal — this is the commit point — and flush its directory;
  4. atomically move each staged file over its target, delete removed files and prune
     empty record directories; flush affected directories and ancestors, deepest first;
  5. delete the transaction directory and flush the journal parent.
  Recovery uses the same target-directory barriers; restored backup bytes are flushed
  before replacement. Directory-flush failures propagate on Unix. The Windows Java
  provider cannot flush directory handles, so Windows currently has process-crash
  recovery but **no equivalent power-loss durability guarantee**.
- A model with any transaction directory is reported as `RECOVERY_PENDING` and cannot be
  opened for editing. `architect recover` (or `Journal.recover`) resolves it
  deterministically: an uncommitted transaction is discarded (the model is unchanged);
  a committed one is rolled forward; if staged bytes are damaged it is rolled back from
  backups. If a target holds bytes that are neither the old nor the new version (an
  external edit after the crash), recovery stops, changes nothing and keeps the journal.
- Recovery checks all transaction files and target ancestors for links or redirected
  paths before touching model records. Unsafe paths block recovery and preserve the
  journal. Duplicate view IDs across diagrams are reading errors, with both paths
  reported, rather than silently overwriting a snapshot entry.
- The lock coordinates Architect writers. A non-cooperating external writer can still
  race the final hash/path check and filesystem operation; callers must avoid editing
  or redirecting the model concurrently with save/recovery. These checks are not an
  operating-system sandbox against a hostile process.
- Saving never creates a Git commit.

## 8. Compatibility policy

- `formatVersion` changes only for changes that older readers would misinterpret.
  Readers reject records of a newer version: the model opens read-only and nothing is
  rewritten. Adding a field or a `kind` is a format version change.
- New versions are adopted only through an explicit, previewed migration that is
  committed separately from model edits. Upgrading Architect never migrates silently.
- Extensions are the supported way to attach tool-specific data without a format change.

## 9. Git configuration

`architect init` writes `.gitattributes` (`*.json text eol=lf`) and `.gitignore`
(`.architect-local/`). Architect never installs global Git configuration or hooks. Use
`java -jar architect.jar check <model>` and `validate <model>` in CI; optional local hooks
may run the same commands.
