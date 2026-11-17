# ADR 0019: Profile definition schema 2

Status: accepted and implemented: §1 and diagram extension (§2), with
`samples/profiles/uml-services` 1.2.0 as the worked example; model-scoped uniqueness (§3), property
roles (§4) and expression derivations (§5), with `samples/profiles/tasks` as the worked example.
Date: 2026-11-17. Review: [FIX_ARCH.md](../../FIX_ARCH.md) D3, A1, A4 (work package P4).
Design reference: [profile definition](../profile-definition.md).

## Context

Schema 1 lets a package specialize a dependency's stereotypes but not add to its diagram types.
An extension of UML that wants its `Microservice` on UML's component diagram can only define a new
diagram type and restate every base tool it still needs: `samples/profiles/uml-services` restates
UML's package, interface, realization and usage recipes, and bundled SysML 1 restates ten UML
creations. Restated recipes drift when the base improves them (FIX_ARCH.md D3).

Two further gaps are declarative ones (A1, A4): a model-wide uniqueness rule can only be written as
a quadratic item rule over `items`; `name` and `documentation` are property keys the code assumes
rather than declares; and a derived value needs a Java capability even when it is a concatenation.

ADR 0012 keeps the schema version independent of the package and format versions, and ADR 0014
bounds what data can express: profiles stay inert, Java stays with reviewed capabilities. Both
still apply.

## Decision

### 1. One schema version per package; closures may mix

`schemaVersion` 2 is a superset of 1. The compiler reads 1 and 2 (`ProfileManifest.SCHEMA_VERSION`
is the maximum it reads); a package declaring a higher version is `UNSUPPORTED_SCHEMA_VERSION`.
A schema 2 key in a schema 1 package is `UNKNOWN_KEY`, as before, so content is never ignored. A
closure may mix versions: a schema 2 extension of bundled UML (schema 1) is the expected case.
Schema 1 packages compile to the same environment as before, byte for byte and finding for finding;
released packages are not rewritten. The JSON Schema is published per version
(`profile-definition-1.schema.json`, `-2.schema.json`), and a test keeps each equal to the keys the
reader accepts for that version.

### 2. Diagram extension (D3)

A diagram file of a schema 2 package is one of three forms:

- a **diagram type**, as in schema 1;
- an **extension** of a dependency's diagram type: `{"extend": <id>, …}` with any of
  `presentations`, `palette`, `recipes` and `nesting`;
- an **inheriting diagram type**: a diagram type with `"inherits": <id>`.

An extension only adds. Presentations and nestings are unioned; recipes are appended, and a recipe
ID already in the type is `DUPLICATE_ID`; a palette group whose label matches an existing group
appends its tools to it, otherwise it is appended as a new group, and a tool ID already in the
type is `DUPLICATE_ID`. The extended type keeps its ID, so stored diagrams, catalogs, palettes and
default presentations see the union with no change outside the compiler. The base package's bytes
and digest are untouched; the union exists only in environments whose closure holds the extension.

An inheriting type starts from its base's presentations, nestings, recipes, layout, frame,
subject and owners, and adds its own; it declares its own palette (tools are not inherited). Its
`layout`, `frame` and `owners`, when given, replace the base's. Only drawn diagrams extend or
inherit (`kind` `diagram`).

A palette tool may name a recipe of any visible diagram type as `<diagram type id>#<recipe id>`.
The referenced recipe is copied into the type under that qualified ID and checked against the
type like its own recipes, so a tool cannot place a presentation the type does not show. This
replaces restated recipes with references that follow the base.

**Order.** Contributions are applied per package in closure order, dependencies first; within a
package, extensions in file order, then inheriting types (a base declared in the same package is
resolved first; a cycle is `INVALID_DEFINITION`). An inheriting type therefore sees the extensions
of its own package and its dependencies, never those of packages that depend on it. The result is
deterministic and independent of declaration order across packages.

**Checks.** Each contribution is checked from its own package: a contributed presentation,
stereotype or recipe target must be in that package's visible closure (`UNKNOWN_PRESENTATION`,
`NOT_IN_CLOSURE`), the extended or inherited type must exist there (`UNKNOWN_DIAGRAM_TYPE`), and
an inherited layout capability is the base's, so the inheriting package need not declare it.

**Default presentations.** When several allowed presentations fit an item, the most specific
stereotype's is the default for a new view (already the rule of `AddNode`/`AddEdge`); stored views
keep their presentation.

**Change detection.** A compiled diagram type records the sources of its contributions, so
`ProfileDiff` sees a changed or removed contribution even when the base file is unchanged.

### 3. Model-scoped uniqueness (A1)

A constraint with `"scope": "model"` and `"modelRule": {"uniqueBy": e, "within": e}` groups the
targets by the pair of values, each evaluated once per item under the per-item budget, and reports
one finding per member of a group of two or more. `items`, `referrers` and `closure` are rejected
inside it, so the pass is linear. An item rule that uses `items` gets the warning
`RULE_SCANS_MODEL`. Acyclicity is not added until benchmarks (P0b) ask for it.

### 4. Property roles (A4)

A property may declare `"role"`: `name`, `label` or `documentation`. A property keyed `name` or
`documentation` keeps that role by default, so every schema 1 profile is unchanged. Generic code
asks the environment for the role's property instead of naming a key.

### 5. Expression derivations (A1)

A derivation is a capability reference (schema 1) or `{"expr": …}` over a bounded set of added
operators (`concat`, `join`, `reverse`, `first`, `if`, exact `add`/`sub`/`mul`). One budget covers
a top-level evaluation; the compiler rejects derivation cycles; a result that does not fit the
property is absent and reported, never stored.

§3 to §5 ship in schema 2. Details and diagnostics are in the profile definition reference (§6, §9).

## Rejected

- **Patching a base package's files.** Breaks the digest that pins it and makes bundled packages
  substitutable, which ADR 0012 and profile-definition §13 forbid.
- **Removing or replacing base content from an extension.** A model of the base would then render
  differently from the same model in the extension; replacements also make the order of
  contributions observable. A different notation is a new presentation, chosen by specificity.
- **Inheriting tools.** A new type that wants a subset of the base palette would need removal;
  naming base recipes from its own palette is explicit and short.
- **Merging at load time in the desktop or catalog.** Every consumer would need to know about
  contributions; doing it in the compiler keeps `DiagramType` the single description.

## Consequences

- An extension's tools appear on base diagrams of models of the extension, in the desktop palette,
  `catalog` and MCP `get_catalog`, with no change to those surfaces.
- Dropping an extension (FIX_ARCH.md PX1) leaves the base diagram type, so its diagrams stay;
  views with contributed presentations are retyped or remapped first, as for any removed
  presentation.
- A base release that removes a recipe named by `<type>#<recipe>` or used by an inheriting type
  breaks extensions. `ProfileDiff` rates a changed recipe list additive, so the release
  compatibility test does not yet catch this; refining it is a follow-up.
- `samples/profiles/uml-services` moves to schema 2 as the worked example. SysML 1 replaces its
  restated UML recipes with references when its next package version is cut.
