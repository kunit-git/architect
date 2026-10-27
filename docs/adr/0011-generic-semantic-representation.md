# ADR 0011: Generic semantic representation

Status: proposed with profile milestone 0; subject to owner review at that milestone's exit gate.
Date: 2026-10-27. On acceptance it supersedes the one-Java-record-per-kind model of
[ADR 0003](0003-domain-model-and-command-engine.md) and the closed `ElementKind` and `DiagramKind`
enums; it keeps ADR 0003's command engine, snapshots and transactions. Plan:
[PLAN_PROFILE.md](../../PLAN_PROFILE.md) §5–§6.

## Context

Architect's semantic model is a sealed interface of 63 UML records with a closed `ElementKind`
enum (format-v1.md §4). Adding a kind means a new record, enum constant, codec branch, rule table
entry, property table entry, notation branch and desktop switch. The profile plan requires
file-defined stereotypes to take part in every generic operation without any of those
([PLAN_PROFILE.md](../../PLAN_PROFILE.md) §6.1), while keeping what the current model gets right:
typed values checked on every edit, references the engine can find, narrow per-record diffs, and
the ownership rules of ADR 0009.

Milestone 0 inventoried the current representation against UML 2.5.1
([docs/standards/README.md](../standards/README.md)): 62 of 242 metaclasses have a native kind,
48 of 622 metamodel properties have a native field, and 23 native fields have no UML property of
the same meaning (owner-derived relationship ends, `responsibleId`, `enclosingId`, link ends, a
lifeline's type). Full UML, SysML 2 and BPMN need, beyond that: multi-valued and structured
properties, members with their own identity (association ends, BPMN lanes' flow node refs,
KerML memberships), relationships with more than two ends and relationships between
relationships, exact decimals, and derived values.

## Decision

### 1. One generic item record, typed by a stereotype

A semantic record is an **item**: `id`, `ownerId`, `stereotype` (a qualified
`StereotypeId`, for example `org.architect.uml:Class`), an optional `ownerRole`, an optional
`order` key, `properties` (typed values by key) and `extensions`. The meaning of every property
comes from the compiled profile ([ADR 0012](0012-profile-definition-contract.md)); the record
itself has no kind-specific fields. Bundled languages may generate typed Java facades over items
for their services; a facade is a view, never a second mutable model.

`ownerRole` names the owner's containment role when the owner's stereotype has more than one role
that can hold the item's stereotype: a UML constraint owned by an operation may be its
`precondition`, `postcondition` or `bodyCondition`, while an attribute owned by a class can only be
its `ownedAttribute`.
The compiler decides per (owner, child) stereotype pair whether the role is derivable; when it is,
storing it is an error, so there is one spelling per fact, as in format v1.

### 2. Typed values, not a map of objects

Property values are `Text`, `Bool`, `Int` (arbitrary precision), `Decimal` (exact, scale kept,
so `1.50` stays `1.50`; the two-decimal rule applies to geometry only), enumeration `Literal`,
`Ref` (a reference by UUID), `Many` (the values of a multi-valued property, in stored order) and
`Struct` (fields by key, with a member ID when its type is *identified*). An absent value is an
absent key; there is no null value.

A reference is a different type from a text that contains a UUID. Values are decoded against the
compiled descriptors, so the stored JSON stays a plain string while the decoded value is a `Ref`
or a `Text`, and one descriptor-driven traversal finds every reference at any depth, with its path
and its declared deletion policy. Indexing, usages, delete previews, copy remapping, validation and
interchange all use that traversal.

Prototype evidence: PM0-01 (`TypedReferencesTest`) shows nested references found by path, text
holding a UUID ignored by deletion and copying, and canonical JSON round-tripping exactly.

### 3. Members with identity

Structured values whose type is identified carry a stable member ID (an association end, a
connector end, a KerML membership's owned feature when it is stored structurally). Merges match
members by that ID, not by list position; copying gives members new IDs; references can address
an end. A member ID is unique across items, like every other ID.

### 4. Connections are items with roles

There are no built-in `sourceId` or `targetId` fields. A connection stereotype declares roles,
each bound to one of: the storage owner (ADR 0009: a relationship is owned by its source, so the
source is not stored twice), a single reference property, or the members of a list of identified
ends (with the first end optionally bound to the owner, as an association's end 0 is). Roles drive
endpoint checks, the usages index, copy and delete policy, palette availability and interchange.

Two resolved ends project to one edge; one or more than two project to a hub view with one spoke
per end, and every spoke keeps its role and member ID. Retargeting an owner-bound source is a
move: no stored property changes. Relationships between relationships (an association class's
link to its association, a SysML connection whose end is a connection) are references whose target
is a connection item.

Prototype evidence: PM0-03 (`ConnectionsTest`).

### 5. Ownership, membership, order and visual nesting stay separate

- **Ownership** is one acyclic storage tree (`ownerId`), unchanged from format v1 and ADR 0009.
- **Membership** that is not ownership (a message's enclosing interaction or operand, an activity
  node's responsible element, a BPMN flow node's lane, a SysML import) is a reference property
  whose descriptor declares its copy and delete policy.
- **Order scope** is declared per stereotype: by owner (attributes), by owner and role, or by a
  membership reference (a message's `enclosingId`, shared with combined fragments). Placement,
  reordering, rebalancing and the `DUPLICATE_ORDER_KEY` check use the declared scope.
- **Visual nesting and attachment** are presentation only ([ADR 0014](0014-language-runtime-services.md)
  §4); drawing inside or on another shape changes an element's owner or membership only through an
  explicit creation recipe.

### 6. Derived values are computed, never stored

A property declared derived (UML `isDerived`, a SysML inherited feature, an inverse reference) is
computed from stored values by a declarative rule or a registered capability and cached against
the snapshot revision and the profile environment digest. Storing one is a structural error
(`DERIVED_STORED`). Owner-derived ends are a special case of this rule.

### 7. Library elements are resolved, not copied

Standard library elements (UML primitive types and standard profile, the KerML and SysML model
libraries) are read-only items supplied by the pinned profile packages, addressed by stable IDs.
Model items reference them like any other item; they are never written to `elements/`. Library
identity across installations is part of [ADR 0016](0016-sysml-semantic-backend.md)'s evaluation.

### 8. Presentation records stay generic

Diagrams are typed by a qualified `DiagramTypeId`. Node views gain an optional presentation ID
(which of a stereotype's notations is used) and an optional attachment (host view, side, offset)
in place of `parentId` for boundary-attached shapes; edge views may end on node views or on other
edge views and bind each end to a role and member ID. Label positions are added only if the
notation inventory requires them.

## Rejected

- **`Map<String, Object>` properties.** Loses the type distinctions (reference versus text,
  integer versus decimal), so every consumer re-guesses types.
- **Tagging references in JSON (`{"$ref": …}`).** Decoding against descriptors already
  distinguishes them, and the tag would make every reference a nested object, widening diffs.
- **Keeping one Java record per stereotype and generating code from profiles.** Requires
  compiling Java for custom profiles, which the confirmed scope rules out.
- **Making every relationship binary with `sourceId`/`targetId`.** Cannot represent n-ary
  associations, SysML connections with more than two ends or BPMN conversation links faithfully,
  and stores the source twice for owner-bound relationships (rejected in ADR 0009).

## Consequences

- Every kind-specific branch in commands, storage, validation, diagrams, desktop and MCP is
  replaced by descriptor lookups or registered capabilities (PLAN_PROFILE.md §3). The UML
  inventory's 23 `native-only` rows each need a recorded mapping or extension decision in
  milestone 4.
- Edits keep narrow diffs: a property edit rewrites one item file; a profile upgrade that adds an
  optional property rewrites nothing (absent values are absent keys).
- Property display order in prototype inheritance is own-first, then ancestors in qualified-name
  order; milestone 1 must define a linearization (C3 or declared order) so forms are stable and
  intuitive. *Resolved in milestone 1:* stereotypes are C3-linearized; properties are listed most
  general declarer first, each in declaration order, and a redeclaration keeps the place of what
  it overrides ([profile-definition.md](../profile-definition.md) §6).
- Merge identity for structured members is explicit; Git semantic merge (ADR 0007) gains member
  IDs as a third identity level after items and views.
