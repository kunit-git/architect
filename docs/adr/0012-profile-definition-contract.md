# ADR 0012: Profile definition contract

Status: proposed with profile milestone 0; subject to owner review at that milestone's exit gate.
Date: 2026-10-27. Plan: [PLAN_PROFILE.md](../../PLAN_PROFILE.md) §2, §5, §11.

## Context

An **Architect profile** is a versioned language package that Architect interprets: it defines
stereotypes (the types of model items, connections included), diagram types, rules, notation and
creation recipes. Bundled UML, SysML and BPMN are profiles; users write their own as files
without Java. A **UML Profile** is something else: a UML model construct whose UML stereotypes
are applied to UML elements (format-v1.md `Profile`, `Stereotype`, `StereotypeApplication`). The
two must never share APIs, storage or menus.

## Decision

### 1. Terminology

- *Profile* in Architect's APIs, files, CLI and UI means an Architect profile. UML's construct is
  always *UML profile* and its types *UML stereotypes*.
- *Stereotype* means an Architect stereotype. `org.architect.uml:Class` is the stereotype of class
  items; applying the UML stereotype «Service» to such an item creates a UML stereotype
  application item, and choosing an item's Architect stereotype never does.
- Property value types and diagram types are separate concepts from stereotypes.

### 2. Identity

- A profile ID is a lowercase reverse-DNS namespace (`org.architect.uml`, `com.example.services`).
  The `org.architect` namespace is reserved for bundled profiles.
- A stereotype ID is `<profile namespace>:<Name>`, a diagram type ID likewise. IDs are independent
  of the package version; the model's lock decides which version gives them meaning.
- A filename never confers identity: every descriptor states its ID and the manifest enumerates
  the files.

### 3. Package layout and format

Canonical JSON (format-v1.md §2 rules), validated by a published JSON Schema and then by the
compiler:

```text
profile.json                  manifest: id, label, packageVersion, schemaVersion, baseline,
                              license, dependencies, rootStereotype, capabilities, files
stereotypes/<name>.json       stereotypes, connection stereotypes included
diagrams/<name>.json          diagram types: owners, palettes, recipes, layout, nesting
rules/<name>.json             constraints in the bounded rule language
notation/<name>.json          shapes, compartments, decorations, symbols
libraries/…                   library content (for SysML: the pinned .kpar packages)
assets/…                      static symbols (no scripts, no external references)
examples/…                    sample models for preview
```

A stereotype declares: ID, label, abstract flag, `specializes`, properties (key, label, type,
multiplicity, ordering, default, derived flag, editor hints), containment roles it offers,
connection roles (owner, property or ends bindings, [ADR 0011](0011-generic-semantic-representation.md)
§4), order scope and presentations. Property types are `text`, `boolean`, `integer`, `decimal`,
`{"enum": […]}`, `{"reference": […], "onDelete": restrict|cascade|clear}` and
`{"structure": …, "identified": …, "fields": […]}`. Constraints, notation and recipes follow
PLAN_PROFILE.md §5.1; their schemas are written in milestone 1 (see
[profile-definition.md](../profile-definition.md) and the published
`profile-definition-1.schema.json`).

### 4. The compiler decides, never declaration order

Compilation resolves `specializes` and the dependency closure and rejects: duplicate IDs,
unknown names, inheritance cycles, a property inherited from two unrelated declarations
(`AMBIGUOUS_PROPERTY`), a redeclaration that changes type or cardinality
(`INCOMPATIBLE_OVERRIDE`), roles bound to unsuitable properties (`INVALID_ROLE`), unknown or
version-incompatible capabilities, and asset or path violations. A redeclaration in a more
specific stereotype wins over a more general one (diamonds resolve to one declaration). Every
problem has a stable code and the path of the offending definition.

Prototype evidence: PM0-02 (`CatalogTest`) loads two file-defined profiles (an independent
services language and a UML sketch with an association class inheriting from both `Association`
and `Class`) and checks each rejection.

### 5. Five independent versions

The native format version, the profile-definition schema version, the profile package version,
the language standard baseline (UML 2.5.1, SysML 2.0/KerML 1.0, BPMN 2.0.2) and the runtime
capability versions are recorded separately. Changing one never changes another implicitly.

### 6. Data, not code

Profiles are data. Complex semantics that the declarative facilities cannot express are
**capabilities**: reviewed Java services shipped with Architect and referenced by stable ID and
version ([ADR 0014](0014-language-runtime-services.md)). A profile that requires an unavailable
capability fails to compile; nothing is silently skipped. Profiles cannot load classes, scripts,
external URLs or executable SVG.

## Rejected

- **YAML definitions.** A second syntax beside the canonical JSON the application already
  writes, parses strictly and merges.
- **UML profiles as the definition mechanism.** They can only extend UML metaclasses; SysML 2 is
  built on KerML, not UML, and BPMN is not a UML extension.
- **Ecore/EMF metamodels as the definition format.** Adds the EMF runtime to every installation
  and does not express notation, recipes or the bounded rule language.

## Consequences

- The milestone 1 compiler implements the prototype's checks (`Catalog`) with the full schema.
- Existing `UmlProfile`, `UmlStereotype` and `StereotypeApplication` records move into the UML
  profile as ordinary stereotypes (`org.architect.uml:Profile` and so on).
- Desktop, MCP and CLI discovery are generated from the compiled catalog; the prototype's
  `Forms` (PM0-05) shows one property form serving every stereotype.
