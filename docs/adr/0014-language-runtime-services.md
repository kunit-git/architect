# ADR 0014: Language runtime services

Status: proposed; original approval status retained.
Date: 2026-10-27. Design reference: [architecture](../architecture.md).

## Context

Much of each standard is expressible as data: properties, references, ownership, endpoint
targets, simple constraints, shapes and palettes. Some is not: KerML name resolution and
implicit specialization, UML's sequence-diagram layout, BPMN's context-sensitive flow rules,
XMI and BPMN XML mapping, and the current UML behaviours that must be preserved (ADR 0009 source
ownership, message enclosure and shared fragment order, responsible lanes, top-level activity
content, ADR 0010 activity-ended flows). Today all of it is spread through `UmlRules`,
`Activities`, `StateMachines`, `Interactions`, `ComponentRules`, `Notation`, `SequenceLayout`
and `XmiExport`, which the generic modules import directly.

## Decision

### 1. Declarative first, capabilities for the rest

Profiles express what the declarative facilities can: typed properties, references and their
policies, roles, order scopes, the bounded rule language (property predicates, stereotype
membership, reference traversal, containment scope, counts, uniqueness, reachability and cycle
checks, with defined null semantics and evaluation limits), notation descriptions and recipes.

Everything else is a **capability**: a Java service behind a small, versioned contract,
referenced from a profile by stable ID and version, for example
`org.architect.uml.interactions/1` (message enclosure and fragment order) or
`org.architect.sysml.kerml-resolution/1`. A capability's contract states its inputs (snapshot,
compiled environment), outputs (derived values, diagnostics with codes, layout) and its cache
key. Custom profiles may reference installed capabilities; they cannot add new ones.

### 2. Kinds of capability

| Kind | Examples |
| --- | --- |
| Derived semantics | KerML inherited features and implicit specializations; UML provided/required interfaces of ports |
| Constraints | UML OCL constraints not expressible in the rule language; BPMN sequence-flow scope across sub-processes |
| Edit policies | Association end 0 typed by the owner; message enclosure moves; lane assignment by `responsibleId` |
| Layout | Sequence-diagram vertical layout, swimlanes, interaction fragments, timing diagrams, boundary attachment |
| Interchange | UML XMI and UMLDI; BPMN XML and BPMN DI; SysML textual notation, JSON and XMI; KPAR |

### 3. Dependency direction

Contracts live inward: generic ones in `architect-profiles` (depending on `architect-model`
only), presentation contracts in `architect-diagrams`. Implementations live in
`architect-profile-uml`, `-sysml` and `-bpmn` (and interchange adapters beside them or in
`architect-interchange` submodules). Validation, commands, diagrams, storage and Git never import a
language module; the CLI composition root registers implementations. A test fails the build if a
generic module depends on a language module.

### 4. Presentation services

Shapes, compartments, text bindings, decorations, anchors and attachment are generic scene
vocabulary. A specialized layout provider (sequence, timing, lanes) implements the scene contract
and is used identically by painting, hit testing, sizing, SVG and PNG export. Attachment is
presentation only: a port or boundary event drawn on its host follows the host and never changes
ownership; lines may end on lines (association classes, hub spokes); missing hosts and attachment
cycles are diagnosed.

Prototype evidence: PM0-04 (`AttachmentsTest`).

### 5. Diagnostics carry metadata

Every rule and capability diagnostic declares its code, category (value/type, structural,
semantic), severity and affected paths. The validator's fixed list of structural codes is
replaced by this metadata, so "a commit must not introduce new structural problems" applies to
profile rules too. Expensive analysis may run incrementally in the background but always against
an identified snapshot and environment digest.

### 6. Preserved UML behaviours become UML capabilities

The behaviours inventoried in [docs/standards/uml-baseline.md](../standards/uml-baseline.md) move
into the UML profile as descriptors or capabilities with their existing tests as acceptance
evidence. ADR 0010's activity-ended flows stay an explicit Architect extension: the UML
interchange capability keeps exporting them with `FLOW_END_NOT_A_NODE` and counts them in
extension fixtures, not in standard-conformance evidence.

### 7. Contract versions (2026-11-17)

A capability's version names a contract, not an implementation. A fix that makes a check match its
documented constraint keeps the version; a change of intent is a new version or ID and a new
package version of the language that requires it. One capability that dispatches many constraint
codes (`org.architect.uml.rules`) is not split for this: each of its codes is pinned by a test
naming it, enforced by `CapabilityContractCoverageTest`. A closure uses one version of each
capability, and services are registered per capability, version and contract type
(`Capabilities.Builder`, FIX_ARCH.md A2).

## Rejected

- **Scripting (JavaScript, Groovy, OCL interpreters) in custom profiles.** Makes profile loading
  an executable-plugin mechanism with unbounded evaluation, which the architecture and profile design rules out.
- **Java plugins loaded from profiles.** Same reason; reviewed capabilities ship with Architect.
- **One monolithic language service per profile.** Small contracts let custom profiles reuse
  one capability (for example lanes) without taking a whole language.

## Consequences

- Each capability needs a contract document and positive and negative fixtures; the coverage
  inventories record which rows a capability implements.
- The rule language specification (milestone 1) must be strong enough for the common UML and
  BPMN constraints; the inventories' constraint rows (449 UML, 258 KerML, 365 SysML) are the
  measure, and anything left to a capability is listed.
