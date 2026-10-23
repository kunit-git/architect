# ADR 0008: Broader UML support and interchange (Phase 7)

Status: proposed with the first Phase 7 slice (use case modeling); subject to owner review at
that slice's exit gate. Date: 2026-10-22. Decision 5 implemented as slice 7.2, decision 7 as
slice 7.3, decision 8 as slice 7.4 and decision 9 as slice 7.5 on 2026-10-23, decision 10 as slice
7.6, decision 11 as slice 7.7 and decision 6 as slice 7.8 on 2026-10-24.

## Context

Phase 7 of the plan ([ARCHITECT_PLAN.md](../../ARCHITECT_PLAN.md)) widens the UML subset beyond
the MVP's classes and components and adds interchange with other tools. It is explicitly
incremental (6–12+ weeks): each diagram family is a vertical slice that ships on its own, and
the exit gate applies *per feature*: supported constructs survive native save/reload, editing,
comparison and tested interchange without silent loss, and unsupported constructs produce
actionable reports.

There is no pilot feedback yet to order the slices by, so the order below is chosen by
dependency and risk and is expected to be revisited when pilots report.

What earlier phases give every slice for free, and what each slice must therefore *not*
re-invent:

- **Format**: one record per element; new kinds are new `kind` values with their own field
  lists. The format is still the Phase 1 draft (format-v1.md, status line), so kinds are added
  without a version change, as Phase 5 did; older readers report `UNKNOWN_KIND` and open such
  models read-only, never rewriting them. Once v1 is frozen, new kinds require a version bump and
  a migration (Phase 8).
- **Commands** are generic over `ElementProperties` (create, set, move, duplicate, delete,
  change end); a kind needs defaults and, for relationships, its end mapping.
- **Validation** is driven by one rule table (`UmlRules`: owners, reference targets, node kinds)
  plus kind-specific structural and semantic checks.
- **Diagrams** are generic over node content (shape, keywords, compartments) and edge notation;
  the Java2D painter and the SVG export share one layout.
- **Git**: semantic diff and the three-way merge work on canonical record fields
  ([ADR 0007](0007-semantic-review-and-git.md)); they need no per-kind code.
- **MCP**: tools are generic over kinds and properties; `get_model_info` publishes the rule
  table, so agents discover new kinds without a schema change.

## Decisions

### 1. Each slice has the same definition of done

A slice is complete when every item applies or is explicitly marked not applicable in its status
page:

1. Metamodel records and `UmlRules` entries (owners, references, node kinds).
2. Format: schema rows in format-v1.md, codec, golden or sample bytes.
3. Commands: creation defaults, end mapping, any kind-specific transaction rule; undo/redo.
4. Validation: structural rules the engine enforces, semantic rules it reports.
5. Notation and the diagram kind's palette; SVG export.
6. Desktop: tree creation and relationship menus, property editors, labels and icons.
7. MCP exposure (generic) and any derived fields agents need.
8. Merge cases: at least one real-Git scenario per new structural rule, proving that a clean
   textual merge breaking it fails validation.
9. Requirement IDs and automated tests (traceability matrix), user guide, support matrix.

### 2. Slice order

| Slice | Content | Why here |
| --- | --- | --- |
| **7.1 Use cases** (this ADR, implemented) | Actor, UseCase, ExtensionPoint, Include, Extend; associations and generalizations of actors and use cases; subject; use case diagrams | Small metamodel, reuses the class-diagram framework entirely; the most requested diagram after class/component in comparable tools |
| **7.2 Profiles** (implemented) | Profile, Stereotype, tag definitions, stereotype applications with tagged values (decision 5) | Cross-cutting: deployment («device», «artifact» variants), interchange (tool profiles) and user customization depend on it |
| **7.3 Package diagrams** (implemented) | PackageImport, PackageMerge; package diagram kind (decision 7) | Mostly existing kinds; small |
| **7.4 Deployment** (implemented) | Node, Device, ExecutionEnvironment, Artifact, Manifestation, Deployment, CommunicationPath; deployment diagram kind (decision 8) | Builds on components and profiles |
| **7.5 Activities** (implemented) | Activity, actions, control/object nodes, flows, partitions; activity diagram kind (decision 9) | First behavior family; needs ordered and graph-shaped content |
| **7.6 State machines** (implemented) | StateMachine, regions, states, pseudostates, transitions; state machine diagram kind (decision 10) | Shares behavior ownership with 7.5 |
| **7.7 Sequence diagrams** (implemented) | Interaction, lifelines, messages, combined fragments and operands; sequence diagram kind (decision 11) | Budgeted separately (plan): ordered occurrences and fragment nesting need their own ordering and layout rules and their own merge study |
| **7.8 Interchange** (implemented) | XMI import into staging, export, loss reports (decision 6) | Needs a stable subset and profiles; fixtures from target tools must be collected before any tool dialect is claimed |

Interchange design work (decision 6) starts now because it constrains how every slice stores
external IDs, but the importer ships after the subset it maps is stable.

### 3. Use case modeling (slice 7.1)

#### Five new kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `Actor` | `name`, `visibility`, `isAbstract` | Model, Package | — |
| `UseCase` | `name`, `visibility`, `isAbstract` | Model, Package, Class, Component (the *subject*) | — |
| `ExtensionPoint` | `name` | UseCase | — |
| `Include` | `additionId` (uuid) | UseCase (the including case) | `additionId` → UseCase |
| `Extend` | `extendedCaseId` (uuid), `extensionPointId` (uuid?), `condition` (text, `""` = none) | UseCase (the extension) | `extendedCaseId` → UseCase; `extensionPointId` → ExtensionPoint of the extended case |

`Include` and `Extend` are relationships: owned by their source (as UML specifies, and as
generalizations are), drawn as edges, deleted with either end, listed in usages, retargeted with
`ChangeEnd`, and unnamed (`hasName` is false, like generalizations).

Existing kinds widen:

- **Associations** may join any *classifier*: Class, Interface, Component, Actor, UseCase
  (`UmlRules.CLASSIFIERS`). Port types stay the structured classifiers.
- **Generalizations** may be owned by any classifier; the general must still have the owner's
  kind (actor → actor, use case → use case).
- **Dependencies** may join actors and use cases.

#### The subject is the owner

UML gives a use case a set of `subject` classifiers that is independent of its owner, though
models nearly always draw use cases inside the boundary of the classifier that owns them. Architect
stores **one subject, as ownership**: a use case owned by a Class or Component has that classifier
as its subject; one owned by a package has none. Rejected: a separate `subjectIds` list. It would
be the format's first unordered reference list, duplicate what the tree already shows, and allow
the owner and the subject to disagree after a merge. A use case with several subjects is a
documented limitation; interchange reports it (decision 6).

Consequences: drawing a use case inside a subject's shape on a use case diagram creates it owned by
that subject; dragging it to another subject in the tree is an ordinary `Move`; MCP
`get_elements` reports a derived `subjectId`.

#### Extension points are scoped to the extended case

Following UML (`Extend::extension_points`), the extension point an extend names must belong to the
extended use case. This is a **structural** rule (`EXTENSION_POINT_OUT_OF_SCOPE`): the command
engine rejects edits that break it (for example moving an extension point to another use case
while an extend names it), and a clean Git merge that breaks it fails `validate`. To keep editing
fluid:

- Deleting an extension point clears the reference (it is optional), as deleting a type clears an
  attribute's type.
- `ChangeEnd` of an extend's target clears an extension point that belongs to the previous case
  in the same transaction.
- The property editor offers only the extended case's extension points.

UML allows several extension locations per extend; Architect stores at most one. An extend
without one is legal (extension anywhere), which many tools also allow.

#### Semantic rules (never block editing)

| Code | Severity | Rule |
| --- | --- | --- |
| `INCLUDE_CYCLE` | error | A use case must not include itself directly or indirectly (UML `Include` constraint) |
| `SELF_EXTEND` | error | A use case must not extend itself |
| `INVALID_ACTOR_ASSOCIATION` | warning | An actor may only be associated with use cases, classes and components (UML `Actor::associations`) |

They are errors where UML says *must*, but semantic, so they behave like
`GENERALIZATION_CYCLE`: reported in the problems view and by `architect validate`, never a
reason to refuse an edit that a user may be in the middle of repairing.

#### Notation

| Element | Notation |
| --- | --- |
| Actor | Stick figure (head, body, arms, legs) with the name centred below; no outline; italic when abstract |
| Use case | Ellipse with the name centred; when it has extension points, a separator chord and an «extension points» compartment listing them, centred; italic when abstract |
| Subject | The owning class or component's ordinary shape; its use cases are drawn inside it |
| Include | Dashed line, open arrowhead at the addition, «include» |
| Extend | Dashed line, open arrowhead at the extended case, «extend», then `(extension point)` and `[condition first line]` when present |
| Actor–use case association | Ordinary association line |

Edges ending at a use case end on its **ellipse**, not its bounding box: the route is computed as
before and its end points are moved to where the final segment enters the ellipse
(`Routing.ontoEllipse`). Default sizes follow the existing character-count estimate; a use case
ellipse is √2 larger than its text block so the text fits the inscribed rectangle. The stick
figure is a derived glyph list, so the painter and the SVG export draw identical figures.

#### Desktop

A **Use case diagram** kind with the palette: Actor, Use case, Component (as subject), Package,
Association, Include, Extend, Generalization, Dependency. The tree offers Actor, Use case and
Extension point under valid owners, and Include/Extend under "New relationship" of a use case.

### 4. MCP and Git need no slice-specific code

The rule table drives `get_model_info`, creation, property editing and relationship queries for
agents; `get_elements` adds `subjectId` for use cases. Semantic diff, three-way merge and the merge
driver work on record fields, so actor/use case records diff and merge like any other; the new
structural rule makes semantically invalid clean merges fail validation.

### 5. Profiles, stereotypes and tagged values (slice 7.2, implemented)

Requirements from the plan: stable identities, explicit schema and namespace rules, narrow diffs.

#### Three new kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `Profile` | `name`, `visibility` | Model, Package | — |
| `Stereotype` | `name`, `metaclasses` (sorted array of kind names) | Profile | — |
| `StereotypeApplication` | `stereotypeId` (uuid), `values` (object: tag definition uuid → text) | the stereotyped element: any kind except profile content and applications (`UmlRules.STEREOTYPABLE`) | `stereotypeId` → Stereotype; each `values` key → Attribute of that stereotype |

- `metaclasses` is the set of element kinds the stereotype may extend, persisted as a sorted
  array (an unordered set, format rule 5). Profile, Stereotype and StereotypeApplication cannot
  be extended. A new stereotype extends nothing until its metaclasses are set.
- **Tag definitions are `Attribute` records owned by a stereotype** (attributes gain Stereotype as
  an owner kind). They are ordered like other attributes, typed by **primitive types only**
  (`INVALID_REFERENCE_KIND` otherwise; the rule depends on the owner's kind, as a
  generalization's does) and may carry a `defaultValue` as documentation of the default.
- **Applying a stereotype creates a `StereotypeApplication` record owned by the stereotyped
  element.** Applying, removing or editing tags never rewrites the stereotyped element's record,
  and two branches applying different stereotypes to the same element merge cleanly as two new
  files. `values` is keyed by tag definition ID in canonical (code point) order; a missing key
  means "no value". Values are strings; multi-valued tags are not supported.
- Applications are unnamed (`hasName` is false) and are not relationships: they are not drawn
  as edges and do not count as duplicate names.

#### Editing tagged values

Each tagged value is one optional text property `values[<tagId>]` (`ElementProperties`): set it to
a string, or to null to remove it. Commands, the desktop property form and MCP use the same
property, so no command is specific to profiles. It is also the reference field of the key
(`Element.references()`), so usages, deletion and duplication treat it like any other reference:

- Deleting a **stereotype** deletes its applications (`UmlRules.deletedWith`), previewed like
  incident relationships; deleting a **profile** deletes its stereotypes and so their
  applications. Deleting the stereotyped element deletes its applications as owned children.
- Deleting a **tag definition** removes its key from every application (the optional reference
  is cleared).
- **Duplicating** keeps references to stereotypes outside the copy and remaps stereotypes and tag
  keys inside it (`ElementProperties.withReference` moves a value to the copied tag's key).

#### Validation

| Code | Category | Severity | Rule |
| --- | --- | --- | --- |
| `DANGLING_REFERENCE`, `INVALID_REFERENCE_KIND` | structural | error | A missing or wrong-kind stereotype or tag definition |
| `TAG_DEFINITION_OUT_OF_SCOPE` | structural | error | A tagged value's key is a tag definition of the applied stereotype (as `EXTENSION_POINT_OUT_OF_SCOPE`): the engine refuses moving a valued tag definition to another stereotype or switching a valued application's stereotype; a clean merge that does so fails `validate` |
| `STEREOTYPE_NOT_APPLICABLE` | semantic | error | The stereotyped element's kind is one of the stereotype's metaclasses |
| `DUPLICATE_STEREOTYPE_APPLICATION` | semantic | error | A stereotype is applied at most once per element |
| `INVALID_TAG_VALUE` | semantic | error | A value matches its tag's type, checked for the UML primitive type names: `Boolean` (`true`/`false`), `Integer`, `UnlimitedNatural` (whole number ≥ 0 or `*`) and `Real` (decimal); other types accept any text |

The three semantic rules never block an edit, so a user can widen metaclasses, remove a
duplicate or fix a value in any order; the desktop and agents still offer only applicable
stereotypes.

#### Notation

- Applied stereotypes are one **«A, B»** keyword line (stereotype names, sorted) above the name,
  after any built-in keyword (`«interface»`, `«component»`); for actors between the figure and
  the name, for packages above the name in the body, for ports in front of the port label, and
  for edges in front of the label (`«Key» «include»`).
- Classifiers and use cases list tagged values that are set in a last compartment of
  `{tag=value}` lines (first line of the value), in stereotype then tag definition order.
  Default sizes grow accordingly; existing views keep their size and clip.
- Applications whose stereotype is missing are not drawn.

#### Desktop and MCP

- The tree offers **Profile** under packages and the model, **Stereotype** under profiles and
  **Attribute** (tag definition) under stereotypes; every stereotypable element has **Apply
  stereotype…**, which offers only stereotypes that extend its kind and are not applied yet.
  Applications appear in the tree as `«Entity» {table=orders}`.
- A stereotype's metaclasses are edited as comma-separated kind names; an application's form has
  one optional text field per tag definition ("Tag table"); a stereotyped element shows its
  stereotypes as a derived row.
- `get_model_info` lists the new kinds, `values[<tagDefinitionId>]` and the metaclass names;
  `get_elements` adds `appliedStereotypes` (application, stereotype, name and values by tag
  name). In a change set, `values[$alias]` names a tag definition created earlier in the batch.

#### Namespaces

Extensions (format section 5) remain for tool-private data; profiles are user model content
and diff, merge and interchange as such. Profiles are not "applied" to packages as in UML
(`ProfileApplication`): their stereotypes may be applied anywhere in the model.

### 6. Interchange (slice 7.8, implemented)

#### Dialect and support claim

- **OMG XMI 2.5.1 of UML 2.5.1** (`http://www.omg.org/spec/XMI/20131001`,
  `http://www.omg.org/spec/UML/20161101`), restricted to the supported subset. Earlier OMG UML and
  XMI namespaces are read on a best-effort basis and reported (`UNTESTED_DIALECT`).
- **No tool dialect is claimed.** The fixtures are hand-written to the specifications (their
  provenance is recorded in each file) and use serialization patterns common in tool output.
  Enterprise Architect, MagicDraw/Cameo, Papyrus (Eclipse UML2 namespaces are not read) and
  Umbrello are supported only once a fixture exported by that tool, with its tool name, version
  and export options recorded, passes in the suite; the support matrix then lists it.
- Diagrams are not interchanged: export writes no UML DI, and import reports UML DI and tool
  diagram extensions (`DIAGRAM_NOT_IMPORTED`, `TOOL_EXTENSION_NOT_IMPORTED`).

#### Identity

- XMI IDs are local to a document. Each imported element keeps its `xmi:id` and a stable
  **source key** in `extensions["architect:interchange"]`. Matching uses `(source, id)`;
  unrelated documents can reuse the same ID without overwriting each other, even in the same
  target package. CLI and desktop use the normalized absolute file URI; MCP callers supply
  `source` (use that URI to preview a disk import). A renamed third-party file is a new source.
- The extension may also hold `uuid` (`xmi:uuid`), `ends` (association or communication-path
  member end IDs), `uri` (profile namespace), and `href` (an external primitive resource URI).
  Resource URIs are never written as XML IDs: imported primitives get stable local export IDs
  derived from the URI. Native UUIDs are never derived from external identities.
- Architect exports identify themselves with `xmi:Documentation exporter="Architect"` and
  carry source identities in per-element Architect extensions. Thus an exported copy retains
  its original source identity when re-imported from a different path. Native elements use
  `_<uuid>`; only an Architect document may match those globally by native ID. UUID-shaped
  IDs in ordinary third-party documents remain source-scoped. Legacy unscoped non-native IDs
  do not match a newly scoped import automatically.
- All emitted XML IDs, including generated helpers and member ends, share one registry.
  Collisions get deterministic suffixes; duplicate element IDs are reported
  (`DUPLICATE_EXTERNAL_ID`). Two records with the same source and ID (for example after the
  same file was imported on two branches) are reported on import (`AMBIGUOUS_EXTERNAL_ID`,
  the first is updated). Duplicating an element drops its external identity.
- Import never deletes. Elements no longer in the file stay, so content added in Architect is
  never lost to a re-import.

#### Staged import

1. **Parse** with DTDs refused (no entity expansion, no external resource is read).
2. **Allocate** each XMI element to a native kind and owner, or to a report entry. The root model
   or package's *content* goes into the target (the model root or a chosen package); other
   top-level UML elements (a profile, say) become its children; top-level elements of a profile's
   namespace are stereotype applications.
3. **Match** against the model by source and external ID (or the explicit Architect export identity), else assign fresh UUIDs.
4. **Build** native records, resolving references; standard primitive types referenced by `href`
   are found by name in the model or created once in the target.
5. **Repair**: an element whose owner or required reference was not imported is left out; an
   optional reference to such an element is cleared; then the staged result is checked by the
   command engine and every element that would add a structural error is left out
   (`INVALID_IN_TARGET`), until it is sound. Semantic findings are listed but do not block.
6. **Review** the plan: counts of created, updated and unchanged elements, the report and the new
   diagnostics. **Apply** it as one `ImportElements` transaction (one undo step, one save);
   cancelling leaves the model untouched. A plan is computed against one revision; the desktop
   and CLI apply it only at that revision.

#### Mapping notes (beyond one metaclass per kind)

| Native | XMI |
| --- | --- |
| Documentation | `ownedComment` annotating the element; comments annotating one other imported element are attached to it; several are joined (`VALUES_JOINED`) |
| Attribute | `Property` (`ownedAttribute`); multiplicity as `lowerValue`/`upperValue` (omitted for 1); default as `OpaqueExpression` (literals are read) |
| Operation return type | an `ownedParameter` with `direction="return"` (`-return`) |
| Association ends | owned ends in `memberEnd` order; ends owned by classes are read as navigable; a whole's aggregation is written on the part's property, the opposite end, as UML defines it; n-ary associations are reported |
| Usage, interface realization | owned by the client; a usage owned by a class is written in the nearest package; a `Realization` of an interface by a classifier is read as an interface realization (`METACLASS_CHANGED`), other abstractions as dependencies (`METACLASS_GENERALIZED`) |
| Connector ends | ports by `role`; a part (a nested component) by a generated composite `-part` property; `partWithPort` for ports of parts |
| Use case subject | an owned use case (`ownedUseCase`) with `subject`; a packaged use case with one class or component subject moves to it; several subjects are reported |
| Packageable elements in owners that cannot hold them | moved to the nearest enclosing owner that can (`RELOCATED`), for example nested classes |
| Activity partitions | `group` (also `partition`); membership by `inPartition` or the partition's `node` |
| State behaviors, effects | `OpaqueBehavior` bodies; other behaviors are reduced to their name (`BEHAVIOR_AS_TEXT`) |
| Transition guard, trigger | `ownedRule` constraint named by `guard` (a `guard` child is read too); `Trigger` names (or their event's name) |
| Lifeline type | a generated `-represents` property of the interaction typed by the classifier |
| Message order and owner | `-send`/`-receive` `MessageOccurrenceSpecification`s (a `DestructionOccurrenceSpecification` for delete messages) in the owner's fragments; the send event's position and container give the order and the owning operand; execution specifications are not read (activations are derived) |
| Profiles, stereotypes | `Profile` with `URI` (default `http://architect.dev/xmi/profiles/<xmi:id>`), `metaclassReference`s, `base_<Metaclass>` properties and `Extension`s; abstract metaclasses such as `Element` or `Classifier` are read as the kinds they cover (`METACLASS_EXPANDED`) |
| Stereotype applications (including the model root, mapped to the import target) | `<prefix:Stereotype base_<Metaclass>="…" tag="value"/>` after the model; names are encoded with `_x<hex>_` for unsafe characters and escaped escape prefixes, so distinct names stay distinct; the original names remain in the profile definitions |
| Other extension values | an `xmi:Extension extender="Architect"` of `extension key="…"` JSON values; other tools' extensions are reported |

Generated helper elements carry IDs derived from their element's XMI ID (`-comment`, `-lower`,
`-upper`, `-default`, `-return`, `-part`, `-represents`, `-send`, `-receive`, `-guard`, …), so the
export stays deterministic and a re-import recognizes them. These are preferred IDs, reserved
through the same collision-checked registry as every element and member end.

#### Reports and surfaces

- Report entries are `Loss(code, externalId, metaclass, message)`, sorted by code. Unused XMI
  attributes and children of imported elements are reported generically
  (`PROPERTY_NOT_IMPORTED`, `UNSUPPORTED_ELEMENT`) unless they hold UML's default value or are
  derived opposites (`incoming`, `coveredBy`, …), so nothing is dropped silently. Non-default `isReentrant="false"` is reported; it is not a
  derived opposite.
- **CLI**: `architect export-xmi <dir> --output <file.xmi>` (read-only, like the SVG export) and
  `architect import-xmi <dir> <file.xmi> [--into <package>] [--dry-run] [--json]`; a dry run takes
  no lock and writes nothing.
- **Desktop**: File › Import XMI… (into the selected package or the model root) shows the review
  table before applying; File › Export model as XMI… shows the complete export loss report.
- **MCP**: read-only `preview_xmi_import` (required `source` and `xmi`) and `export_xmi`; agents do not apply imports.
- Export is derived output: it never changes native files.

### 7. Package imports and merges (slice 7.3, implemented)

#### Two new kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `PackageImport` | `importedPackageId` (uuid), `visibility` (`public` or `private`) | Model, Package (the importing namespace) | `importedPackageId` → Package |
| `PackageMerge` | `mergedPackageId` (uuid) | Model, Package (the receiving package) | `mergedPackageId` → Package |

Both are relationships owned by their source, as UML specifies and as includes are: drawn as
edges, deleted with either end, listed in usages, retargeted with `ChangeEnd` (changing the source
moves them) and unnamed. The model root may import and merge, since a UML model is a package, but
cannot be imported or merged (it has no node view, and every package already sees it).

- **Visibility** follows UML `PackageImport::public_or_private`: a public import makes the
  imported names visible to importers of the importer, a private one (drawn «access») does not.
  The constraint is a value rule like a name's: the record constructor, the codec
  (`INVALID_VALUE`), commands, MCP and the desktop editor (which offers only the two values)
  reject `protected` and `package`. Rejected: a separate `isAccess` flag, which would not map
  to UML or XMI one to one.
- **Element imports** (`ElementImport`, importing one element with an alias) are not supported;
  interchange reports them as losses (decision 6).

#### Semantic rules (never block editing)

| Code | Severity | Rule |
| --- | --- | --- |
| `REDUNDANT_PACKAGE_IMPORT` | warning | A package imports itself, a package that encloses it (whose names it already sees) or the same package twice |
| `PACKAGE_MERGE_CYCLE` | error | Merges must not form a cycle, including a package merging itself |
| `INVALID_PACKAGE_MERGE` | error | A package must not merge a package that contains it or that it contains (UML `PackageMerge` rules) |

They are semantic because containment changes with ordinary moves: a user nesting a package
should not be refused because of a merge they are about to delete. The rules are checked only for
imports and merges between packages; wrong-kind ends are structural (`INVALID_REFERENCE_KIND`). No
new structural rule is needed, so the merge cases prove that clean Git merges that strand an import
(`DANGLING_REFERENCE`), create a merge cycle or nest a merged package fail `validate`.

The merge result (the merged package's contents as seen by the receiving one) is not computed: a
merge is recorded and drawn, not applied, like generalization inheritance, which is also not
flattened.

#### Notation and desktop

| Element | Notation |
| --- | --- |
| Package import | Dashed line, open arrowhead at the imported package, «import» (public) or «access» (private) |
| Package merge | Dashed line, open arrowhead at the merged package, «merge» |

A **Package diagram** kind with the palette: Package, Class, Interface, Component, Package import,
Package access (a private import), Package merge, Dependency. An element drawn inside a package's
shape on a package diagram is owned by that package (the topmost one containing the point), as a
use case drawn inside a subject belongs to it; elsewhere it belongs to the diagram's owner. The
tree offers Package import and Package merge under "New relationship" of packages and the model.
MCP needs no specific code: `create_diagram` accepts `PackageDiagram` and the rule table publishes
the kinds.

### 8. Deployment (slice 7.4, implemented)

#### Seven new kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `Node` | `name`, `visibility`, `isAbstract` | Model, Package, Node, Device, ExecutionEnvironment | — |
| `Device` | as Node | as Node | — |
| `ExecutionEnvironment` | as Node | as Node | — |
| `Artifact` | `name`, `visibility`, `fileName` (name or `""`) | Model, Package | — |
| `Deployment` | `deployedArtifactId` (uuid) | Node, Device, ExecutionEnvironment (the target) | `deployedArtifactId` → Artifact |
| `Manifestation` | `utilizedElementId` (uuid) | Artifact | `utilizedElementId` → Package, Class, Interface, PrimitiveType, Component (`UmlRules.MANIFESTABLE`) |
| `CommunicationPath` | `name` (optional), `sourceId`, `targetId` (uuid) | Model, Package | both → Node, Device, ExecutionEnvironment (`UmlRules.DEPLOYMENT_TARGETS`) |

- **Three node kinds, not one with a flag.** UML has `Device` and `ExecutionEnvironment` as
  metaclasses specializing `Node`, and XMI names them so; separate kinds map one to one, and
  stereotypes can extend each. Any of them may nest any other (UML `Node::nestedNode`); the
  usual device ⊃ execution environment layering is a convention, not a rule. Nodes and artifacts
  join `UmlRules.CLASSIFIERS` (generalizations, associations) and dependency ends; a
  generalization still requires the same kind on both ends.
- **A deployment is owned by its target**, as UML specifies (`DeploymentTarget::deployment`),
  and drawn from the artifact to the target («deploy»). Its ends are {artifact, target}, so its
  *target* is the owner: `ChangeEnd` of the target moves it, of the source sets
  `deployedArtifactId`. Two branches deploying artifacts to one node write two new files.
  Deployment is **type level**: artifacts are deployed to nodes, not to instance specifications,
  and there are no deployment specifications. Rejected: deployments owned by the artifact, which
  would make "what runs on this node" a search instead of the node's children and would not map
  to UML/XMI ownership.
- A **manifestation** is owned by its artifact (UML `Artifact::manifestation`) and targets a
  packageable element of the subset.
- A **communication path** is a separate, undirected relationship owned by a package, like an
  association, but with plain `sourceId`/`targetId` ends: no end names, multiplicities or
  navigability (rejected: reusing `Association` with node-typed ends, which would let association
  rules and end properties apply to it and blur the kind for interchange).
- Deployments and manifestations are unnamed (`hasName` false); communication paths may be named
  (the protocol, for example *JDBC*). All three are deleted with either end.

#### Semantic rules (never block editing)

| Code | Severity | Rule |
| --- | --- | --- |
| `REDUNDANT_DEPLOYMENT` | warning | An artifact is deployed to the same target more than once |
| `REDUNDANT_MANIFESTATION` | warning | An artifact manifests the same element more than once |

No new structural rule is needed: owners and reference targets come from the rule table. The
merge cases prove that clean Git merges that strand a deployment (`DANGLING_REFERENCE`) or nest
two nodes in each other (`OWNERSHIP_CYCLE`) fail `validate`, and that the same deployment added
on two branches is reported as redundant.

#### Notation

| Element | Notation |
| --- | --- |
| Node | Three-dimensional box: the front face holds keywords, the bold name and compartments (tagged values); the top and right faces are derived glyphs, so the painter and the SVG export draw identical boxes |
| Device, execution environment | As node, with «device» or «executionEnvironment» |
| Artifact | Classifier rectangle with «artifact» and a document icon (a sheet with a folded corner) |
| Deployment | Dashed line, open arrowhead at the target, «deploy» |
| Manifestation | Dashed line, open arrowhead at the manifested element, «manifest» |
| Communication path | Solid line with its name |

The box depth is 12 units (less on small nodes); edges end on the node's bounding box.

#### Desktop and MCP

A **Deployment diagram** kind with the palette: Node, Device, Execution environment, Artifact,
Component, Communication path, Deployment, Manifestation, Dependency, Generalization. On a
deployment diagram a node drawn inside a node's shape is nested in it (the topmost one containing
the point); an artifact drawn there is created in the diagram's package **and deployed to that
node in the same transaction** (one undo step), which is how UML usually draws deployment. This
is decided when the artifact is drawn; moving its shape later changes nothing in the model. The
tree offers Deployment and Manifestation under "New relationship" of artifacts and Communication
path under nodes. MCP needs no specific code: `create_diagram` accepts `DeploymentDiagram` and the
rule table publishes the kinds.

### 9. Activities (slice 7.5, implemented)

#### Fifteen new kinds, five records

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `Activity` | `name`, `visibility` | Model, Package, Class, Component, UseCase | — |
| `ActivityPartition` | `name` | Activity, ActivityPartition | — |
| `OpaqueAction` | `name`, `partitionId` (uuid?) | Activity | `partitionId` → ActivityPartition of the same activity |
| `CallBehaviorAction` | `name`, `behaviorId` (uuid?), `partitionId` (uuid?) | Activity | `behaviorId` → Activity; `partitionId` as above |
| `InitialNode`, `ActivityFinalNode`, `FlowFinalNode`, `DecisionNode`, `MergeNode`, `ForkNode`, `JoinNode` | `name` (optional), `partitionId` (uuid?) | Activity | `partitionId` as above |
| `CentralBufferNode`, `DataStoreNode` | `name`, `typeId` (uuid?), `partitionId` (uuid?) | Activity | `typeId` → a type; `partitionId` as above |
| `ControlFlow`, `ObjectFlow` | `name` (optional), `sourceId`, `targetId` (uuid), `guard` (text, `""` = none) | Activity | both ends → activity nodes of the same activity |

- **Kinds follow the UML metaclasses one to one**, as in decision 8: XMI names `uml:DecisionNode`
  and `uml:ForkNode`, stereotypes can extend each kind, and the format needs no flag that changes
  what a record means. Kinds with the same fields share one Java record that carries its kind
  (`ControlNode`, `ObjectNode`, `ActivityEdge`), so the codec, commands and notation handle a
  family in one branch. Concrete metaclasses only: `OpaqueAction` is the plain action and
  `CentralBufferNode` the plain object node (both abstract `Action` and `ObjectNode` would not map
  back).
- **Nodes and flows are owned by their activity**, as UML specifies (`Activity::node`,
  `Activity::edge`), so an activity is a flat graph: adding a node or flow writes one new file,
  and two branches adding nodes merge cleanly. Flows are relationships (drawn as edges, deleted
  with either end, retargeted with `ChangeEnd`, listed in usages) but, unlike every earlier
  relationship, owned by neither end; their activity stays their owner when an end changes.
- **A node names its partition** (`partitionId`), at most one. UML partitions reference their
  nodes (`ActivityPartition::node`, non-composite) and allow a node in several partitions
  (multidimensional swimlanes); Architect stores the one partition a node is drawn in, on the
  node, so moving a node to another lane rewrites one field of one record. Rejected: nodes owned
  by partitions, which would not map to XMI ownership and would make deleting a lane delete its
  work. Partitions nest (subpartitions) by ownership.
- **The scopes are structural**, like an extension point's (decision 3): a flow's ends are nodes
  of the flow's activity (`ACTIVITY_EDGE_OUT_OF_SCOPE`) and a node's partition belongs to the
  node's activity (`PARTITION_OUT_OF_SCOPE`). The engine refuses edits that break them, for
  example moving a connected action to another activity, and clean Git merges that break them fail
  `validate`.
- **A call behavior action may call no activity yet** (`behaviorId` null), so it can be drawn
  before its behavior exists and survives the deletion of that behavior (the reference is cleared,
  as an optional type is); the missing behavior is reported.
- **Control nodes may be unnamed**, like relationships: they label themselves by kind ("Decision
  node") and are created without asking for a name. Activity nodes do not count as duplicate
  names: they are not namespace members in UML, and two actions called *Notify* are normal.
- **Activities may own diagrams** (`UmlRules.DIAGRAM_OWNERS`), so an activity diagram can live
  under the activity it shows, which is where the tree and most tools put it.

#### Semantic rules (never block editing)

| Code | Severity | Rule |
| --- | --- | --- |
| `INITIAL_NODE_INCOMING` | error | An initial node has no incoming flows (UML `InitialNode`) |
| `FINAL_NODE_OUTGOING` | error | Activity and flow final nodes have no outgoing flows (UML `FinalNode`) |
| `INVALID_CONTROL_NODE_EDGES` | error | Decision and fork nodes have at most one incoming flow, merge and join nodes at most one outgoing flow |
| `INVALID_CONTROL_FLOW` | error | A control flow does not end at an object node (UML `ControlFlow`) |
| `OBJECT_FLOW_WITHOUT_OBJECT_NODE` | warning | An object flow has an object node at one end; without pins it cannot carry an object between two actions |
| `UNBOUND_CALL_BEHAVIOR_ACTION` | warning | A call behavior action calls an activity |

UML requires *exactly* one incoming or outgoing flow on decision, fork, merge and join nodes; a
node with none is incomplete, not wrong, while the diagram is drawn, so only extra flows are
reported. Reachability, token semantics, decision input behaviors and weights are not checked.

#### Notation

| Element | Notation |
| --- | --- |
| Activity | Rounded frame with the bold name at the top left |
| Partition | Swimlane: a rectangle with the bold name in a header band |
| Action | Rounded rectangle with the name centred; a call behavior action adds the rake (a trident) at the bottom right |
| Initial node | Filled circle |
| Activity final node | Circle around a filled circle |
| Flow final node | Circle with a cross |
| Decision, merge node | Diamond |
| Fork, join node | Filled bar, at most 8 units thick, along the longer side of its bounds |
| Central buffer, data store node | Rectangle with «centralBuffer» or «datastore» and `name : Type` |
| Control flow, object flow | Solid line, open arrowhead at the target, `name [guard]` (first line) |

Control nodes are glyphs (filled discs and bars join the glyph set), labelled below the shape, so
the painter and the SVG export draw identical figures. Flows end on the drawn outline: the circle
of an initial or final node, the diamond, the bar (`Routing.ontoPolygon`), as use case edges end on
their ellipse; routes are still computed on bounding boxes.

#### Desktop and MCP

An **Activity diagram** kind with the palette: Activity, Partition, Action, Call behavior action,
the seven control nodes, Object node, Data store, Control flow, Object flow. On an activity
diagram an activity node created inside a partition's shape belongs to that partition's activity
and is in the partition; inside an activity's shape it belongs to that activity; elsewhere it
belongs to the diagram's owner when that is an activity, and is refused (explained) otherwise. A
partition drawn inside a partition is its subpartition. Flows are created between nodes of one
activity and owned by it. The tree offers the content under activities, Activity under packages,
classes, components and use cases, Control flow and Object flow under "New relationship" of
nodes (offering nodes of the same activity only); the partition picker offers the node's
activity's partitions. MCP needs no specific code: `create_diagram` accepts `ActivityDiagram` and
the rule table publishes the kinds.

### 10. State machines (slice 7.6, implemented)

#### Six new kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `StateMachine` | `name`, `visibility` | Model, Package, Class, Component, UseCase | — |
| `Region` | `name` (optional) | StateMachine, State | — |
| `State` | `name`, `entry`, `doActivity`, `exit` (text, `""` = none) | Region | — |
| `FinalState` | `name` (optional) | Region | — |
| `Pseudostate` | `name` (optional), `pseudostateKind` | Region | — |
| `Transition` | `name` (optional), `sourceId`, `targetId` (uuid), `trigger`, `guard`, `effect` (text, `""` = none) | Region | both ends → vertices (states, final states, pseudostates) of the same state machine |

- **Kinds follow the UML metaclasses one to one**, as in decisions 8 and 9. UML has one
  `Pseudostate` metaclass whose `kind` attribute (`PseudostateKind`) says whether it is an initial,
  history, fork, join, junction, choice or terminate pseudostate, and XMI writes it that way
  (`uml:Pseudostate kind="choice"`); so the format has one `Pseudostate` kind with a
  `pseudostateKind` field, unlike activities, whose control nodes are separate metaclasses.
  Stereotypes extend `Pseudostate` as a whole. Changing a pseudostate's kind is an ordinary
  property edit; the rules that depend on it are semantic. `FinalState` is its own metaclass in
  UML and here. Entry and exit points are pseudostate kinds too, but they are connection points
  owned by a state machine or state rather than region members; they are not supported, and a
  record naming them is rejected (`INVALID_VALUE`).
- **Content is owned as in UML.** A state machine owns its regions (`StateMachine::region`), a
  region its vertices and transitions (`Region::subvertex`, `Region::transition`), a state its
  regions (`State::region`). A state is composite exactly when it owns a region, so there is no
  `isComposite` flag to keep consistent, and making a state composite writes one new region file.
  Adding a state or transition writes one new file; two branches adding states merge cleanly.
- **Transitions are relationships owned by a region**, like flows (decision 9): drawn as edges,
  deleted with either end, retargeted with `ChangeEnd` without moving. UML lets a transition cross
  region and composite state boundaries (into a substate, out of a composite state), so its scope
  is the state machine, not the region: both ends belong to the state machine of the transition's
  region (`TRANSITION_OUT_OF_SCOPE`, structural). The desktop puts a new transition in the
  innermost region containing both vertices (`StateMachines.transitionOwner`), which is where UML
  places it; that choice is not enforced, so retargeting never moves a transition.
- **Triggers, guards, effects and state behaviors are text.** UML triggers reference events, and
  effects and entry, do and exit behaviors are behaviors; Architect stores what is written on the
  diagram (`pay`, `total > 0`, `send receipt`), as it stores activity guards. Typed events and
  behavior references can be added later as optional references without changing these fields.
- **Regions, final states and pseudostates may be unnamed**, like control nodes, and label
  themselves by kind ("Region", "Final state", "Choice"); they are not compared for duplicate
  names. States are namespace members of their region, so two states named *Paid* in one region
  are reported (`DUPLICATE_NAME`).
- **State machines may own diagrams** (`UmlRules.DIAGRAM_OWNERS`) and be dependency ends, like
  activities.

#### Semantic rules (never block editing)

| Code | Severity | Rule |
| --- | --- | --- |
| `MULTIPLE_INITIAL_PSEUDOSTATES` | error | A region has at most one initial pseudostate (UML `Region`) |
| `INVALID_INITIAL_PSEUDOSTATE` | error | An initial pseudostate has no incoming transitions and at most one outgoing transition, without a guard (UML `Pseudostate`) |
| `FINAL_STATE_OUTGOING` | error | A final state has no outgoing transitions (UML `FinalState`) |
| `INVALID_PSEUDOSTATE_TRANSITIONS` | error | A fork has at most one incoming transition; a join and a history pseudostate at most one outgoing transition |
| `TRIGGER_ON_PSEUDOSTATE_TRANSITION` | error | Transitions leaving a pseudostate have no trigger (UML `Transition`) |
| `INVALID_JOIN_TRANSITION` | error | Transitions entering a join pseudostate have neither trigger nor guard (UML `Transition::join_segment_guards`) |
| `STATE_MACHINE_WITHOUT_REGION` | warning | A state machine has at least one region (UML multiplicity 1..*) |

As for activities, only *extra* transitions are reported: a fork or join being drawn is
incomplete, not wrong. UML's rules on fork and join targets (states in different regions of one
composite state), choice completeness, reachability and run-to-completion semantics are not
checked.

#### Notation

| Element | Notation |
| --- | --- |
| State machine | Frame with the bold name at the top left |
| Region | Dashed rectangle with its name, if any, at the top left |
| State | Rounded rectangle; the name centred when simple without behaviors, otherwise at the top over a compartment of `entry / …`, `do / …`, `exit / …` lines (first lines); a composite state ends with an empty compartment where its regions and substates are drawn |
| Final state | Circle around a filled circle |
| Initial, junction | Filled circle (a junction is smaller) |
| Choice | Diamond |
| Fork, join | Filled bar |
| Shallow, deep history | Circle with H or H* |
| Terminate | Cross |
| Transition | Solid line, open arrowhead at the target, `trigger [guard] / effect` (first lines; the name when all are empty) |

Final states and pseudostates reuse the control node glyphs of decision 9 (and add the history
and terminate figures), so they are labelled below the shape and transitions end on their drawn
outline, including the strokes of a terminate cross. Transitions between a composite state and a
vertex drawn inside it attach to both boundaries; concentric shapes use the right side. Manual
bend points remain unchanged. Substates are separate node views drawn inside their composite
state's shape, as activity nodes are drawn in a partition; nothing moves them together.

#### Desktop and MCP

A **State machine diagram** kind with the palette: State machine, Region, State, Final state, the
eight pseudostate kinds (each tool presets `pseudostateKind`) and Transition. On a state machine
diagram a vertex drawn inside a region's shape belongs to that region; inside a state's or state
machine's shape it belongs to that element's first region, which is created in the same undo step
when there is none (drawing inside a simple state makes it composite); elsewhere it belongs to the
diagram owner's first region when the owner is a state machine, and is refused (explained)
otherwise. A region drawn inside a state or state machine belongs to it. Single regions are not
given a view: the state machine's or composite state's shape stands for them. The tree offers
State machine under packages, classes, components and use cases, Region under state machines and
states, the vertices under regions (one item per pseudostate kind) and Transition under "New
relationship" of vertices, offering the state machine's vertices only. MCP needs no specific code
beyond the new value type: `create_diagram` accepts `StateMachineDiagram`, `get_model_info` lists
the pseudostate kinds under `values`, and the rule table publishes the kinds.

### 11. Interactions (slice 7.7, implemented)

#### Five new kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `Interaction` | `name`, `visibility` | Model, Package, Class, Component, UseCase | — |
| `Lifeline` | `name` (optional), `typeId` (uuid?) | Interaction | `typeId` → Class, Interface, Component, Actor, Node, Device, ExecutionEnvironment, Artifact |
| `Message` *(ordered)* | `name` (optional), `messageSort`, `sourceId`, `targetId` (uuid) | Interaction, InteractionOperand | both ends → lifelines of the message's interaction |
| `CombinedFragment` *(ordered)* | `interactionOperator` | Interaction, InteractionOperand | — |
| `InteractionOperand` *(ordered)* | `guard` (text, `""` = none) | CombinedFragment | — |

- **Order is the model; the vertical layout is derived.** UML orders an interaction's fragments
  (`Interaction::fragment`, `InteractionOperand::fragment`, both `{ordered}`) and a fragment's
  operands. Messages and combined fragments therefore carry the format's existing `order` key
  (section 3), and the two kinds share one order among the fragments of their owner
  (`UmlRules.orderGroup`): placing a message before a fragment, reordering across kinds, rebalancing
  and the `DUPLICATE_ORDER_KEY` warning all treat them as one sibling group. A diagram stores only
  each lifeline head's position and width; message rows, lifeline lengths, activation bars,
  fragment and frame bounds are computed from the order on every paint
  (`SequenceLayout`). Inserting, deleting or reordering a message therefore writes only that
  message's file, never a view, and two branches inserting messages merge without geometry
  conflicts. Two inserts at the same place get the same key, as for attributes: both are kept,
  ordered by ID, and reported until the keys are rebalanced.
- **A message is one atomic step.** UML gives each message a send and a receive occurrence
  specification, ordered on their lifelines, which allows lost, found and overtaking messages.
  Architect stores a message as one ordered record whose ends are lifelines, which is what the
  diagram draws; occurrence specifications, gates, lost and found messages and general orderings are
  not supported. Execution specifications are derived: a synchronous call opens an activation on
  its receiver, closed by the first reply back to the caller (inner calls first); interchange
  (slice 7.8) can generate occurrence and execution specifications from this order.
- **Messages are relationships owned by their interaction or operand.** They are drawn as edges,
  deleted with either lifeline and retargeted by `ChangeEnd` without moving; their scope is the
  interaction (`MESSAGE_OUT_OF_SCOPE`, structural), so a message inside a fragment may connect any
  of the interaction's lifelines. Moving a message into an operand changes its owner and gives it a
  key among that operand's fragments.
- **Covered lifelines are derived.** UML lists the lifelines a combined fragment covers; Architect
  draws a fragment over the lifelines its messages connect (all of its interaction's lifelines
  when it has none), so the list can never disagree with the messages after a merge.
- **Operators and guards.** `interactionOperator` is UML's `InteractionOperatorKind` without
  `ignore` and `consider`, which need message lists (`INVALID_VALUE`). Operand guards are text, as
  are activity and transition guards; loop bounds are written in the guard (`[1, 3]`).
- **Lifelines may be anonymous** (`:Order`) and label themselves `name : Type`; they are not
  compared for duplicate names. UML lifelines represent a connectable element (a property or
  parameter of the interaction's context); Architect types them by a classifier instead, which is
  what diagrams show. `represents` can be added later as an optional reference.
- **Interactions may own diagrams** (`UmlRules.DIAGRAM_OWNERS`) and be dependency ends, like
  activities and state machines.

#### Semantic rules (never block editing)

| Code | Severity | Rule |
| --- | --- | --- |
| `COMBINED_FRAGMENT_WITHOUT_OPERAND` | warning | A combined fragment has at least one operand (UML 1..*) |
| `INVALID_OPERAND_COUNT` | error | An opt, loop, break, neg or assert fragment has exactly one operand (UML `CombinedFragment`) |
| `MESSAGE_BEFORE_CREATION` | error | A lifeline created by a create message takes part in no message before it, and does not create itself |
| `MULTIPLE_CREATE_MESSAGES` | error | A lifeline is created once |
| `MESSAGE_AFTER_DESTRUCTION` | error | A lifeline deleted by a delete message takes part in no later message (UML `DestructionOccurrenceSpecification`) |
| `REPLY_WITHOUT_CALL` | warning | A reply answers an earlier, unanswered synchronous call from its target to its source |

Creation and deletion use conservative path information: the operands of alt, opt, loop, break
and neg fragments are checked as alternatives that may also all be skipped, without interpreting
guards or loop bounds. Parallel operands start from the same incoming state, with possible
creations from their siblings; no ordering is inferred between operands. Their definite creations
and deletions unite at the join, since every operand runs. Other operators preserve operand order
for these checks. A lifeline counts as possibly created once a create message may have reached it
and as definitely deleted only when a delete message reaches it on every path. Errors are reported
only when certain; this is not exhaustive trace enumeration.

Replies use possible outstanding call counts per caller/receiver pair. Each alternative starts
with the same incoming counts, and its outgoing counts join by maximum (including the skipped
path). A reply consumes one matching call on that path, so success and failure replies in separate
operands do not consume each other's calls. Parallel operands also admit calls from their siblings;
the join retains an upper bound on outstanding calls. A warning means no possible matching call
remains; uncertain concurrent matches are not diagnosed. Message signatures, argument types and
operations named by messages are not checked.

#### Notation

| Element | Notation |
| --- | --- |
| Interaction | Frame with `sd` and the name in a pentagon at the top left, around its lifelines and fragments |
| Lifeline | Head rectangle with `name : Type` (or `:Type`) over a dashed line down to below the last message; a created lifeline's head sits at its create message; each deletion shows a cross, while conditional deletion leaves the line available to surviving paths |
| Activation | Narrow rectangle on the receiver of a synchronous call, from the call to its reply; nested calls shift right |
| Message | Horizontal line at its row: synchronous call solid with a filled arrowhead; asynchronous call and signal solid with an open arrowhead; reply and create message dashed with an open arrowhead; delete message solid; a message to its own lifeline loops to the right; labelled with its name (an unnamed create or delete message «create» or «destroy») |
| Combined fragment | Frame with the operator in a pentagon; operands separated by dashed lines, each guard `[guard]` at its top |

Fragments and frames are drawn with outlines only (no fill), so the lifelines and messages under
them stay visible. Messages, fragments and frames have no stored geometry to edit: they cannot be
moved, resized or given bend points, and lifelines can be moved but not resized. Activation stacks
are copied for alternatives and parallel operands; a shared incoming activation is drawn once over
its combined extent. Only definite destruction truncates the line, and its extent still includes
all visible messages (including messages in other parallel operands or incomplete edits). Activation
rectangles always have positive height.

#### Desktop and MCP

A **Sequence diagram** kind with the palette: Interaction, Lifeline, Alt, Opt, Loop, Par and Break
fragments (each presets `interactionOperator`) and Synchronous, Asynchronous, Reply, Create and
Delete messages (each presets `messageSort`). A lifeline drawn inside an interaction's frame belongs
to that interaction, elsewhere to the diagram's interaction (or the only one shown), and is refused
(explained) otherwise; its head is placed level with the others. A message is drawn from lifeline
to lifeline (also under a fragment's frame) and placed where it is drawn: in the innermost operand
band at the press height, after the shown fragments above it (`SequenceLayout.insertionAt`); a
fragment drawn with a fragment tool goes there too, with its first operand, in one undo step.
Hiding a fragment frame removes its decoration but preserves insertion bands for its visible operand
content; outside those bands, its enclosing order uses the fragment itself as the insertion anchor.
The tree offers Interaction under packages, classes, components and use cases, Lifeline under
interactions, Combined fragment (with its first operand) under interactions and operands,
Interaction operand under fragments, Message under "New relationship" of lifelines (offering the interaction's lifelines),
and Move up / Move down across messages and fragments. MCP needs no specific code beyond the two
value types: `create_diagram` accepts `SequenceDiagram`, `get_model_info` lists `messageSort` and
`interactionOperator` under `values` and marks messages and combined fragments `orderedWith` each
other, and `create`/`move` take a `placement` among the fragments.

## Limitations of slices 7.1–7.8 (in the support matrix)

- One subject per use case, expressed by ownership.
- At most one extension location per extend; conditions are plain text, not expressions with a
  language.
- Actors are owned by packages only and have no attributes or operations; use cases may own
  activities (slice 7.5) but no interactions until slice 7.7.
- Extension points are unordered (listed by name).
- Profiles: no profile diagrams; no stereotype generalization, abstract stereotypes, required
  extensions, icons or profile application to packages; one string value per tag (no
  multi-valued or element-typed tags); defaults are documented by `defaultValue` but not
  displayed on applications.
- Packages: no element imports or import aliases; package merges are recorded and drawn but their
  result is not computed; imported names are not used to resolve anything (references are by ID).
- Deployment: type level only (no instance specifications or deployment specifications);
  artifacts do not nest and are not owned by nodes; communication paths have no end properties;
  a node may generalize only a node of the same kind.
- Activities: no pins, activity parameter nodes, interruptible regions, expansion regions,
  structured nodes, exception handlers or other action kinds (send/accept signal, call operation);
  a node is in at most one partition and partitions do not represent elements; guards and opaque
  action bodies are plain text; no token semantics, weights or decision input behaviors; an
  activity's diagram does not draw the activity frame around its content.
- State machines: no entry or exit points, submachine states, internal or local transitions,
  deferrable triggers, protocol state machines or state invariants; triggers, guards, effects and
  state behaviors are plain text; fork and join targets, choice completeness and reachability are
  not checked; the region a vertex belongs to is decided when it is drawn, not by where its shape
  is later moved.
- Interactions: messages are atomic (no occurrence specifications, gates, lost, found or
  overtaking messages, general orderings or duration and time constraints); no interaction uses
  (`ref`), state invariants, continuations or `ignore`/`consider` fragments; lifelines are typed by
  a classifier rather than representing a property, and do not decompose; covered lifelines and
  activations are derived, not stored; operand guards and message signatures are plain text; the
  interaction a lifeline belongs to and the operand a message belongs to are decided where they are
  drawn, not by later moves; lifeline heads cannot be resized on the canvas.
- Interchange: OMG XMI 2.5.1 only, tested with hand-written fixtures; no tool dialect, no diagram
  interchange; import never deletes; everything outside the subset is reported, not imported;
  comment IDs and multiple comments per element are not preserved; text guards, triggers and
  behaviors are written as opaque expressions and opaque behaviors.

## Consequences

- Five kinds join the draft format; the sample project gains a use case diagram and its golden
  bytes change with it.
- Use case edits keep narrow diffs: adding an extension point, include or extend writes one new
  file; moving a use case into another subject rewrites only its `ownerId`.
- `UmlRules.CLASSIFIERS` replaces the structured classifiers wherever associations and
  generalizations are concerned; port typing is unchanged.
- Slice 7.2 adds three kinds and a third owner kind for attributes; the sample project gains a
  persistence profile with «Entity» applied to Order (and the Order view grows to fit it).
- Stereotyping keeps narrow diffs: applying a stereotype writes one new file, a tagged value edit
  rewrites only the application, and the stereotyped element's record never changes.
- Slice 7.3 adds two kinds and a diagram kind; the sample project gains a package diagram with
  two imports and one access. Adding an import or merge writes one new file; changing its
  visibility rewrites only its record.
- Slice 7.4 adds seven kinds, a diagram kind and a node shape (`NodeContent.Shape.NODE`) whose
  faces are polygon glyphs (`Glyph.Polygon`, drawn by the painter and the SVG export); the
  sample project gains a *Deployment* package with a deployment diagram. Deploying an artifact
  writes one new file under the target node; renaming an artifact's file rewrites only its record.
- Slice 7.5 adds fifteen kinds in five records, a diagram kind, two structural scope rules and
  control node shapes (filled `Glyph.Disc` and `Glyph.Bar`); activities may own diagrams. The
  sample project gains the *Place order* activity, owned by the use case, with a two-lane
  diagram. Adding a node or flow writes one new file; moving a node to another lane rewrites
  only its `partitionId`.
- Slice 7.6 adds six kinds, a diagram kind, a structural scope rule, a property value type
  (`PSEUDOSTATE_KIND`), region and state shapes and the junction, history and terminate figures;
  state machines may own diagrams. The sample project gains the *Order lifecycle* state machine,
  owned by `Order`, with a composite *Shipping* state and its diagram. Adding a state or
  transition writes one new file; making a state composite writes one region file.
- Slice 7.7 adds five kinds, a diagram kind, a structural scope rule, two property value types
  (`MESSAGE_SORT`, `INTERACTION_OPERATOR`), the first ordered kinds since Phase 1 and the first
  order shared by two kinds (`UmlRules.orderGroup`, used by placements, rebalancing, reordering,
  the tree and `DUPLICATE_ORDER_KEY`), a derived vertical layout (`SequenceLayout`), a filled
  arrowhead (`EdgeNotation.Decoration.FILLED_ARROW`) and a dashed glyph (`Glyph.Dashed`);
  interactions may own diagrams. The sample project gains the *Checkout* interaction, owned by the
  *Place order* use case, with an alt fragment and its sequence diagram. Adding, deleting or
  reordering a message writes one file and no view; views of fragments and frames keep the bounds
  they were created with, which the layout ignores.
- `ElementProperties` gains its first dynamic property family (`values[<tagId>]`) and a set-valued
  type (`METACLASSES`); clients that switch over property types handle both.
- Slice 7.8 adds the `architect:interchange` extension (reserved namespace `architect`), the
  `ImportElements` command, the interchange module's export and staged import, CLI commands,
  desktop File menu actions and two read-only MCP tools. No native kind changes; duplicating an
  imported element no longer copies its external identity.
