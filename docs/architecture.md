# Architecture and design contracts

Architect is a portable Java modeling application with a shared desktop, CLI and MCP editing
engine. UML 2.5.1, SysML 1.7 (derived from UML) and SysML 2.0 are the bundled languages;
independent and derived file-defined
profiles use the same runtime. The [release notes](release.md#boundaries-and-limitations) describe the current limits.

## Product boundaries

Each model selects exactly one Architect profile. A profile defines stereotypes, properties,
connections, rules, diagrams, notation and editing recipes. An Architect stereotype defines an
item's type; a UML stereotype is a UML model element applied to another UML element. They are
distinct concepts.

The confirmed language scope is full UML 2.5.1, SysML 1.x and 2.x and BPMN modeling and standard-file
interchange. Scope is not a claim that every language is implemented or certified. Modeling
execution-related constructs does not imply an execution or simulation engine. Custom profile
authoring is file-based; a graphical profile editor is outside the initial delivery. SysML and
KerML models can be edited as text as well as graphically, on the same items: text is a generated,
editable projection applied as one transaction ([ADR 0018](adr/0018-kerml-engine-and-text-notation.md)). No backward compatibility with format-1 models is required.

Models are local directories designed for asynchronous Git collaboration. There is one writer
per model, no shared network collaboration service, and no runtime download requirement.
User preferences, locks and agent credentials are not shared model content.

## Module boundaries

| Module | Responsibility |
| --- | --- |
| `architect-model` | Generic immutable records, IDs and typed values (`dev.architect.model.generic`) |
| `architect-profiles` | Descriptors, compiler, dependency resolution, environment-bound snapshots, indexes, deltas, rules and capability contracts |
| `architect-commands` | Transactions, previews, copy/delete policies, undo/redo and session lifecycle; no dependency on diagrams |
| `architect-storage` | Canonical records, pinned packages, locking, journaled saves and recovery |
| `architect-validation` | Shared validation entry points |
| `architect-diagrams` | Profile scenes, geometry, routing, layout contracts and SVG export |
| `architect-profile-uml` | UML definitions, semantics, notation services and standard libraries |
| `architect-profile-sysml1` | SysML 1 as a profile derived from UML; no code beyond loading it |
| `architect-profile-kerml` | KerML engine (ADR 0018): the KerML profile, resolver and item mapping, and the textual notation parser and canonical printer shared by KerML and the languages built on it. SysML's dialect stays in the shared parser by design; SysML's stereotypes reach the mapping through the `Language` the SysML module supplies, and the module names no SysML namespace (`ModuleBoundariesTest`) |
| `architect-profile-sysml2` | SysML 2 definitions, notation and its text capability |
| `architect-git` | Semantic comparison, merge, conflict resolution and installed-Git integration |
| `architect-interchange` | Import plans, language-independent interchange contracts and the shared XML writer |
| `architect-interchange-uml` | UML XMI and diagram interchange adapters |
| `architect-interchange-sysml` | SysML and KerML textual notation files (`sysml-text`, `kerml-text`), project archives (`kpar`) and XMI (`sysml-xmi`, `kerml-xmi`) |
| `architect-application` | `ApplicationRuntime` (capabilities, layouts, `FormatCatalog`), `ModelSessions` (the one way to open or create a model for editing, with its project's other models attached), whole-project upgrade and reference refresh, and the draft-profile preview |
| `architect-desktop` | Swing views, profile-driven tools and forms, shared selection and agent controls |
| `architect-mcp` | Profile-discovered tools, stdio and authenticated loopback transports |
| `architect-cli` | Composition root, bundled runtime and executable JAR |
| `architect-testkit` | Shared test fixtures; not a runtime language provider |

Generic modules do not depend on language implementation modules. The composition root builds
one `ApplicationRuntime` and passes it to the CLI commands, the desktop and the MCP servers;
nothing is installed process-wide, so two runtimes can coexist in one JVM. Each bundled language is
one `LanguageModule` that contributes, through one `Capabilities.Builder`, its capabilities with
their services (registered by capability ID, version and contract type: checks, derivations,
edit policies, text notations and layout services), its bundled packages with their released
versions (`BundledProfile`), form presentations and record migrations; a second service under one
key is an error, and a language built on another replaces a base service explicitly. Scene layouts
are the layout services of the capabilities. Capabilities travel with the compiled environment,
which resolves a service in the version its lock pins. `ModuleBoundariesTest`
checks the dependency boundary. Snapshot, delta and index live with profiles because their
meaning depends on connection ends, order scopes and defaults.

## Profiles and semantic state

The manifest pins the root profile's ID, version and digest. Its dependency closure supplies all
stereotypes and diagram types; dependencies are ingredients of one language, not independently
active profiles. Package versions, language standards, native format versions, definition-schema
versions and runtime capability versions are separate.

The compiler uses C3 linearization over `specializes`; the most specific declaration must
specialize every other declarer. Values are typed, references are distinguishable from strings,
and structured members have stable identities. There is no null value: absence is an empty
sequence in rule evaluation, and comparisons with it are false. Declarative evaluation is
bounded; custom files do not load arbitrary Java classes or scripts.

Storage ownership is acyclic. Semantic membership, reference scope, ordering and visual nesting
are separate. References declare deletion and copying policies (`onCopy` defaults to `keep`).
A connection that loses a required end is removed with that end. Removing a view keeps nested
views, lifting them to its parent without changing their absolute positions.

`ChangeProfile` validates every record against the new profile: another version of the root
profile, an extension of it (adopting the extension), or a profile it extends (dropping the
extension, refused with `PROFILE_IN_USE` while records still use what would be removed). Adopting or dropping
an extension also requires both profiles to have the same root stereotype. Any other change,
including to a related profile with a different root stereotype, is a conversion and is refused
(`PROFILE_CHANGE_UNSUPPORTED`). The [profile editing guide](profile-editing.md) describes upgrade and migration tools.

The normative contracts are [profile definitions](profile-definition.md),
[format 2](format-v2.md), and ADRs [0011](adr/0011-generic-semantic-representation.md),
[0013](adr/0013-native-format-v2.md) and [0015](adr/0015-one-profile-per-model.md).

## Editing and persistence

Desktop and agents edit through the same session and transaction engine. A compound recipe is
one atomic undo step. New structural findings reject an edit without partial changes; semantic
findings allow an incomplete model to be repaired. Previews and transactions carry revision and
environment digests so stale work cannot silently apply under changed semantics.

Undo history and agent receipts are session-local. Agents may undo their own earlier change set
only while its records remain unchanged and the result is structurally valid. Authorization is
checked at dispatch and again under the write lock. Read-only tools do not take a writer lock.
The [MCP contract](mcp.md) defines receipt bounds and failure behavior.

Saves write only dirty records through the storage journal. External changes are reconciled
record by record; conflicts are explicit. Git review, resolution, CLI and merge-driver paths
share canonical field merging. Ordered-member identities are not array positions; competing
order keys are conflicts rather than a reason to renumber silently. Conflict inputs come from
Git revisions, not from conflict-marker text in the working tree.

## Presentation and desktop

Views resolve IDs against immutable state; they do not own mutable semantic copies. UI updates
are dispatched onto Swing's event thread. Dialogs have an interface so recovery, conflict and
editing flows can be exercised with scripted answers. Pending field edits remain associated
with the item for which the editor was created. Installed language form presentations supply
common/advanced grouping and explanatory hover text through the compiled environment. This
presentation guidance does not change pinned profile packages or semantic state. File-defined
properties use generic help and remain visible by default. Derived properties of every profile
go to a separate Calculated section. The desktop remembers Advanced and Calculated expansion in
per-user settings.

The shared scene drives screen rendering, hit testing and export. Geometry is presentation
state; moving a shape does not rewrite semantics. Nesting is checked against the diagram type;
a recipe explicitly declares ownership or membership changes. Boundary attachment, lane
assignment and sequence layout are separate facilities; the sequence layout is shared, and a language
supplies only how its interactions map onto lifelines, messages and fragments. Static SVG symbols use the supported
subset documented in the profile reference; unsupported features fail validation.

Palette clicks bind recipe inputs to eligible items; keyboard actions bind the same inputs
from selection. Repeating inputs continue until Enter or double-click; Backspace removes the
last input and Escape cancels. Missing nonvisual content can be edited through tree and property
forms without requiring a canvas symbol for every metaclass.

The [UML design](uml-design.md) and [SysML design](sysml-design.md) record language-specific
representation decisions;
the [user guide](user-guide.md) describes controls.

## Verification contract

Every implemented function has automated verification of observable behavior, with stable
[requirement IDs](requirements.md). Tests cover invalid input, relevant boundaries and failure
outcomes; mutations also cover integrity, atomic rejection and undo/redo where applicable.
Equivalent desktop, CLI and MCP operations share domain expectations and canonical bytes.
Core tests are deterministic and isolated from live AI services and credentials.

Standards coverage traces each applicable construct through descriptors/services, editing,
validation, notation, interchange and positive/negative fixtures. Abstract, derived, nonvisual,
library and scope exclusions need explicit classifications. Generated descriptors and
self-round trips alone are not independent conformance evidence.

`./mvnw verify` runs the standard suite. The repository also contains packaged-JAR, dependency,
reproducibility, crash-recovery and performance checks. See the [build instructions](../README.md),
[standards inventory](standards/README.md) and [performance contract](performance.md).
