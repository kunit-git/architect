# SysML representation and runtime decisions

Architect bundles two SysML profiles. Each model selects one of them, like any profile.

| Profile | Language | Module | Built on |
| --- | --- | --- | --- |
| `org.architect.sysml1` (*SysML v1*) | SysML 1.7 | `architect-profile-sysml1` | Derived from the bundled UML profile `org.architect.uml` |
| `org.architect.sysml2` (*SysML v2*) | SysML 2.0 with KerML 1.0 | `architect-profile-sysml2` | Independent: SysML 2 is built on KerML, not UML |

Both are data compiled and run by the generic engine, so the desktop, CLI and MCP offer them with
no SysML-specific code. `init --profile org.architect.sysml1` (or `org.architect.sysml2`) creates
a model. What they do not yet cover is listed in the roadmap for [SysML 1](roadmap.md#sysml-1)
and [SysML 2](roadmap.md#sysml-2-and-kerml).

## SysML v1

SysML 1.x is a UML profile, so `org.architect.sysml1` depends on `org.architect.uml` and its
stereotypes specialize UML's: UML's text (signatures, keywords), rules and layouts apply to them
unchanged, and UML's diagrams are reused where SysML 1 uses them as they are. The package folder is
`architect-profile-sysml1/src/main/resources/dev/architect/profile/sysml1/package`; the module has
no Java beyond loading it.

### Stereotypes

| SysML 1 | Specializes | Notes |
| --- | --- | --- |
| «block» `Block` | UML `Class` | Containment roles `parts`, `references`, `values`, `constraintProperties`, `flowProperties`, `bindingConnectors`; ports are UML's `ownedPorts`, operations `ownedOperations` |
| «interfaceBlock» `InterfaceBlock` | UML `Class` | Flow properties and values |
| «constraint» `ConstraintBlock` | UML `Class` | `constraints` (expression texts) and `parameters` (value properties) |
| «valueType» `ValueType` | UML `DataType` | `unit`, `quantityKind` as text |
| «requirement» `Requirement` | UML `Class` | `requirementId` (shown as `id`) and `text`; requirements nest in requirements. The tool numbers new and copied requirements `1`, `2`, … (sequence `{n}`); any other text may be entered, but no two requirements share an ID (`DUPLICATE_VALUE`) |
| Part, reference, value, constraint and flow properties | UML `Property` | Distinct stereotypes so each has its compartment; types narrowed (a part property is typed by a block, a value property by a value type or data type); a flow property has a `direction` |
| `FullPort`, `ProxyPort` | UML `Port` | Typed by a block and an interface block |
| «satisfy», «verify», «deriveReqt», «refine», «trace», «copy», «allocate» | UML `Abstraction` | Owned by the client (ADR 0009); satisfy, verify, deriveReqt and copy point at a requirement |
| «equal» `BindingConnector` | UML `Feature` | Not a UML connector: it binds nested properties (a constraint parameter of a constraint property), which UML's connector-end scope forbids. Ends are `role` and the optional `partWithPort` |

UML's text capability resolves a derived stereotype to its nearest UML metaclass
(`Uml.metaclass`), so a part property's signature is a property's.

### Diagrams

Every diagram has a frame headed by its SysML kind and name, such as `bdd Vehicle structure`.

| Diagram | Kind | Owners | Content |
| --- | --- | --- | --- |
| Block definition diagram | `bdd` | Packages, blocks | Blocks with parts, references, values, constraints, operations, ports and flow properties compartments; interface blocks, value types, enumerations, constraint blocks, actors; property, port, operation and parameter tools that add to a block's compartments; generalization, composition, aggregation, association, dependency, allocate |
| Internal block diagram | `ibd` | Blocks | The block, part, reference and value properties, ports on blocks and on parts (a part shows its type's ports), connectors as plain lines, binding connectors |
| Parametric diagram | `par` | Blocks, constraint blocks | Constraint properties with their parameters on the border, value and part properties, binding connectors |
| Requirements diagram | `req` | Packages, requirements | Requirements with id and text, blocks, use cases; satisfy, verify, deriveReqt, refine, trace, copy |
| Package, use case, activity, sequence and state machine diagrams | `pkg`, `uc`, `act`, `sd`, state machine frame | As in UML | UML's own diagram types, offered as SysML's |

SysML v1 also offers tables and matrices. These are tabular views of the containment tree that the
standard does not define ([profile reference](profile-definition.md#tables-and-matrices)).

| View | Owners | Content |
| --- | --- | --- |
| Requirements table | Packages, requirements | Requirements under the scope, nested ones included. Columns: Id, Name, Text, Derived from, Satisfied by, Verified by and a custom Notes column |
| Satisfy matrix | Packages | Blocks × requirements; a cell creates or deletes a satisfy |
| Derive requirement matrix | Packages | Requirements × requirements; a cell creates or deletes a deriveReqt from the row's requirement |
| Verify matrix | Packages | Behaviors and operations × requirements; a cell creates or deletes a verify |

UML's class table, component table and dependency matrix are offered too.

### Verification

`architect-profile-sysml1` tests that the package compiles on top of UML, offers the nine
diagrams, that every palette tool runs, and that a vehicle model drawn with the tools has no
findings, shows every diagram and matches its SVG baselines (`Sysml1VehicleTest`). `Sysml1ViewsTest`
checks the requirements table's rows and satisfied-by column and the satisfy matrix.

## SysML v2

`org.architect.sysml2` is in the package folder
`architect-profile-sysml2/src/main/resources/dev/architect/profile/sysml2/package`.

### Runtime integration

`Sysml2Profile.install` adds the bundled package and one capability, `org.architect.sysml2.text/1`
(`Sysml2Text`). The capability derives the texts the notation shows, because templates have no
conditionals:

| Property | Text |
| --- | --- |
| `displayName` (every element) | `<shortName> name`, either part alone when the other is absent |
| `declaration` (every usage) | `<short> name : Def1, ~Def2 [mult] :> subsetted :>> redefined ::> referenced = value`, in textual notation order; `default = v` for a default value, `:= v` for an initial one. Types are named as the KerML resolver finds them from the usage: a library type its imports make visible by its name, another by its qualified name |
| `inheritedPorts` (definitions and usages) | The declarations of the model's ports the element inherits and does not redefine, each prefixed with `^`, nearest generals first; shown in an `inherited ports` compartment after `ports` |
| `label` (transition) | `trigger [guard] / effect` |
| `docLines` (every element) | Documentation wrapped at word boundaries to 40 code points, shown in a requirement's `doc` compartment |

Every SysML view uses free layout except the sequence view, which uses the shared `sequence`
layout (below).

### Semantic representation decisions

The package uses the SysML/KerML metaclass names for the elements people author. KerML reifies
ownership and specialization as relationship elements. The native model folds those
relationships into storage ownership, containment roles and reference properties, so each
element people see is one item.

| KerML/SysML construct | Native representation |
| --- | --- |
| Root namespace | `RootNamespace` (the model root); `Namespace` is abstract, because a root stereotype cannot be specialized |
| `OwningMembership`, `FeatureMembership` | Storage ownership. The membership's `visibility`, `memberName` and `memberShortName` are the owned element's `visibility`, `name` and `shortName`; an absent visibility means the metaclass default |
| Specialized memberships (subject, actor, stakeholder, objective, required/assumed constraint, framed concern, entry/do/exit, enumerated value) | Containment roles of the owner: `subject`, `actors`, `stakeholders`, `objective`, `requiredConstraints`, `assumptions`, `framedConcerns`, `entryAction`, `doAction`, `exitAction`, `enumeratedValues`. The stored `ownerRole` is the membership kind wherever it is ambiguous |
| Feature kinds of a type (attributes, parts, ports, actions, …) | One containment role per kind on `Type`. The most specific target wins, so no role is stored for ordinary features; each role is a compartment |
| `FeatureTyping`, `ConjugatedPortTyping` | `definition` references (narrowed per usage kind: an attribute is defined by attribute definitions, a port by port definitions); `isConjugated` on a port |
| `Subsetting`, `Redefinition`, `ReferenceSubsetting` | `subsets`, `redefines` and `references` on the usage, drawn as links from it |
| `Subclassification` | A connection item owned by the specific definition (as ADR 0009), drawn as an edge with a hollow triangle |
| `Dependency` | A connection item owned by its single client namespace; `supplier` is multi-valued |
| `NamespaceImport`, `MembershipImport` | Connection items owned by the importing namespace. A membership import refers to the imported element, because memberships are folded |
| Alias `Membership` | Item `Membership` (labelled *Alias*) with `memberElement` |
| `Annotation`, `Documentation` | `Comment.about`, `MetadataUsage.about`; documentation is the element's `documentation` |
| Connectors (connection, interface, allocation, binding, flow) | Identified `ends`, each a `chain` of features (`engine.fuelInPort`), with an optional name and multiplicity; n-ary connections list more than two. Interface ends are port usages, `~P` typing sets `isConjugated` |
| `SuccessionAsUsage` | `first` and `then` references, so control-node rules can count incoming and outgoing successions |
| `TransitionUsage` | `source` and `target`; trigger (accept action), guard (Boolean expression) and effect (action) as owned items |
| `SatisfyRequirementUsage`, `IncludeUseCaseUsage` | Usages that are also connections: satisfier to requirement, includer to included use case |
| Requirement verification | `verifies` on verification case definitions and usages, drawn as «verify» links |
| View exposure | `MembershipExpose` and `NamespaceExpose` items owned by the view (imports, with recursion and filters), drawn as «expose» lines |
| Expressions (feature values, constraint and calculation bodies, multiplicities, action arguments) | Text (`value`, `expression`, `multiplicity`, `condition`, …). Expressions are not yet items |

Usages are ordered by owner, as KerML features are. `isReference` stands for KerML's
`isComposite = false` and keeps the `ref` keyword (`«ref part»`).

### Views

SysML 2 defines views rather than SysML 1's diagram types. Each view has a frame headed by the
view kind and the diagram's name. Every view can be created on the model root or a package; the
interconnection, action flow, state transition and sequence views also on the definitions they
show the inside of, and their palettes include a tool for that definition.

| View | Owners | Content |
| --- | --- | --- |
| General view | Any namespace | Packages, all definitions and usages (ports added to compartments), requirement and case members, specialization, dependency, import, connection, allocation, satisfy and include |
| Interconnection view | Root, packages, item, port and constraint definitions and usages | A part definition to draw inside; parts, items, ports on borders, attributes, references; connections, interfaces, flows, bindings; constraint definitions and usages with their `in` parameters on the border |
| Action flow view | Root, packages, action definitions and usages | An action definition to draw inside; actions, perform, accept, send, assign, if, loops, terminate, fork, join, decide, merge, in/out parameters on borders; the inherited `start` (a filled dot) and `done` (a bullseye); successions, conditional successions, flows, succession flows |
| State transition view | Root, packages, state definitions and usages | A state definition to draw inside; states, parallel states, the entry action (drawn as the initial dot), entry/do/exit actions, the inherited `done` (a bullseye), transitions |
| Sequence view | Root, packages, occurrence definitions (including part definitions) | Parts drawn as lifelines, event occurrences on them, and messages (flow usages) between lifelines or events |
| Browser view | Any namespace, a view usage | A table: the elements under the namespace, or the view's exposed elements, nested ones included, with their kind, qualified name and documentation |
| Grid view | Any namespace, a view usage | A matrix of definitions and usages and the dependencies and satisfactions between them |

The sequence view uses the shared `sequence` layout, the same one that draws UML sequence
diagrams: lifelines are drawn where they are placed horizontally, and each message is a row in the
order its owner holds it, so reordering messages redraws the diagram without moving any view.
SysML 2 has no combined fragments, execution occurrences or message sorts, so it uses neither
fragments nor activation bars. An event occurrence is drawn inside its part's lifeline, as a small
mark at the row of the message it sends or receives (in its own row when it has none); a message
between two events runs between their lifelines.

`start` and `done` are not elements of the model: they are the `Actions::Action` (and
`States::StateAction`) features every action and state inherits from the resident library. Their
palette tools place the library element on the diagram, once, without storing or changing it, so a
succession `first start then a` draws from the dot.

A view usage's **exposed elements** (`exposedElements`, derived) are what its `expose`
relationships import, filtered by the expose's conditions and the view's `filter` conditions: `@T`
for a metaclass (`@SysML::PartUsage`) or metadata (`@Safety`), combined with `and`, `or`, `xor`
and `not`. A condition Architect cannot decide (a metadata value) excludes nothing. A browser or
grid view on a view usage lists these elements; drawing them on the graphical views is not yet done.

Labels name what they refer to as the textual notation would from the element: by name, else by
the shortest qualified name that resolves (two definitions named `Engine` in different packages
are told apart), quoted where the notation must (`'Fuel Pump'`). A reference to a missing element
shows `(unresolved)` rather than being left out.

Definitions are rectangles headed by their keyword (`«part def»`) and usages are rounded
rectangles (`«part»`), following the SysML 2 graphical notation. Compartments list the owned
features by kind. The interconnection, action flow and state transition views draw containers
without feature compartments, because their features are drawn as nested shapes. A part owned
as an actor or stakeholder is drawn as a stick figure. Ports and parameters sit on their owner's
border. Ports of a part's definition can be shown on a part usage without moving them, as UML
shows a property's ports.

### Rules

`SPECIALIZATION_CYCLE`, `SELF_SPECIALIZATION`, `SUBSETTING_CYCLE`, `REDEFINITION_CYCLE`,
`PART_USAGE_PART_DEFINITION` (a defined part needs a part definition among its definitions),
`DISTINGUISHABLE_MEMBERS` (warning: two members of a namespace share a name),
`BINARY_CONNECTOR` (bindings and flows), `FORK_NODE_INCOMING`, `JOIN_NODE_OUTGOING`,
`DECISION_NODE_INCOMING`, `MERGE_NODE_OUTGOING` and `PORT_DEFINITION_NONCOMPOSITE`. All are
semantic and never block editing. Typing and role constraints are enforced structurally by the
descriptors.

### Verification

`architect-profile-sysml2` tests that:

- the package compiles without problems;
- every palette tool of every view runs (`Sysml2PreviewTest`);
- the derived texts are correct (`Sysml2TextTest`);
- each rule is both violated and satisfied (`Sysml2RulesTest`);
- a vehicle model drawn with the palette tools has no findings, shows every view, and matches its
  committed SVG baselines under `src/test/resources/visual` (`Sysml2VehicleTest`; rewrite them with
  `-Darchitect.updateBaselines=true`).

`ProfileModelCommandsTest` creates and validates a model of each SysML profile through the CLI.
