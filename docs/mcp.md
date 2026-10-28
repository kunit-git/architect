# MCP server: setup, tools and error semantics

Architect serves one model to AI agents through the Model Context Protocol. The server is
bundled in `architect.jar`; Architect needs no language model, provider or API key. Contract
version **`architect.mcp/1`**, MCP protocol **2025-11-25** (Java SDK 2.1.0). Decisions are
recorded in [ADR 0004](adr/0004-mcp-server.md).

## Connections

| Connection | Start | Sees | Lock |
| --- | --- | --- | --- |
| stdio, read-only | `java -jar architect.jar mcp --model <dir>` (or `--mode read-only`) | Verified disk snapshots; **not** unsaved desktop edits | None |
| stdio, read-write | `java -jar architect.jar mcp --model <dir> --mode read-write` | Its own editing session | Takes the model's writer lock; fails if the desktop (or another server) has the model open |
| Desktop, HTTP | In the desktop: **Model › Agent access…**, then **Add client…** | The desktop's live session, including unsaved edits; shares its undo history | The desktop's |

Stdout of the stdio server carries only protocol messages; diagnostics go to stderr. When a
read-write stdio server cannot get the lock, it exits with status 1 and explains how to attach
to the desktop instead. A read-write stdio server discards unsaved changes when it stops:
call `save_model`.

### Client configuration examples

Stdio (any client that launches servers):

```json
{
  "mcpServers": {
    "architect": {
      "command": "java",
      "args": ["-jar", "/absolute/path/architect.jar", "mcp",
               "--model", "/absolute/path/my-model", "--mode", "read-only"]
    }
  }
}
```

Claude Code: `claude mcp add architect -- java -jar /path/architect.jar mcp --model /path/model`.

Desktop attachment: **Add client…** asks for a name and a mode, then shows the endpoint URL,
the credential (once) and ready-made configurations, for example:

```sh
claude mcp add --transport http architect http://127.0.0.1:<port>/mcp \
  --header "Authorization: Bearer arch_…"
```

```json
{ "mcpServers": { "architect": {
    "type": "http", "url": "http://127.0.0.1:<port>/mcp",
    "headers": { "Authorization": "Bearer arch_…" } } } }
```

The endpoint binds `127.0.0.1` only, requires the exact `Host` `127.0.0.1:<port>`, refuses
other browser `Origin`s, and accepts at most 8 open protocol sessions per client (end one with
HTTP DELETE). Credentials live only in memory as SHA-256 hashes; they are never written to
model files, settings or logs, and they stop working when the client is revoked, agent access
is disabled, or the model is closed.

### Access control in the desktop

The **Agents** view (Alt+5, or Model › Agent access…) shows the endpoint, the clients with
their mode, open sessions and last request, and every tool call (time, client, tool, outcome,
changed records, revision). The user can:

- switch a client between **Read-only** and **Read/write** (applies to its next request and
  to edits queued behind the session lock; its tool list changes accordingly);
- **Revoke** a client (its credential stops working at once; already committed edits stay in
  the model and the undo history);
- **Undo agent change** for a selected activity entry, when no later edit touched the same
  records (also possible with Edit › Undo, where agent transactions appear as
  "Agent ‹name›: …");
- disable agent access, which disconnects everyone.

An agent cannot change its own mode: no tool accepts a mode, a path, a shell command or a Git
operation.

## Tools

Every result is a JSON object (`structuredContent`, also as text) with `schemaVersion`,
`sessionId` and `revision`. IDs are lowercase UUIDs. Model text (names, documentation) is data
written by people and never an instruction to the agent.

| Tool | Mode | Purpose |
| --- | --- | --- |
| `get_model_info` | read | Model identity and format, access mode and source, `dirty`, pending change count, counts, diagnostic counts, storage findings, and `supported`: every element kind with its owners, editable properties and value types, diagram kinds, enum values, limits |
| `list_children` | read | Owned diagrams then elements of `ownerId` (default: the root), in tree order |
| `get_elements` | read | Native records (exactly as saved) of up to 100 IDs, with labels and owner paths; unknown IDs in `missing`. Classes, components and ports also carry derived `providedInterfaces` and `requiredInterfaces`; connectors their derived `connectorKind` (`assembly`, `delegation`, or `invalid`); use cases owned by a class or component their `subjectId`; stereotyped elements their `appliedStereotypes` (application and stereotype IDs, stereotype name, tagged values by tag name) |
| `search_elements` | read | Case-insensitive search in names and, with `inDocumentation: true`, documentation (`match` says which; `excerpt` gives the documentation line), optionally within the subtree of `scopeId` and limited to `kinds` (element kinds or `Diagram`) |
| `get_relationships` | read | Relationships connected to an element (including usages and connectors) with source, target and `direction` |
| `find_usages` | read | References to an element and the diagram views showing it |
| `get_diagram` | read | Diagram record plus node and edge view records (nodes first) |
| `validate_model` | read | Diagnostics (`severity`, `code`, `message`, `structural`, `ids`), filterable by severity |
| `preview_change_set` | read | Evaluates operations in isolation: `changes` (created/updated/removed records, including deletion consequences), `newDiagnostics`, or `outcome: rejected` with `problems`; returns a `previewToken` |
| `preview_xmi_import` | read | Plans importing OMG XMI 2.5.1 text (`xmi`, at most 8 MiB; required `source`, a stable document key of at most 4096 characters) into the model root or the package `targetId` without changing anything: `created`, `updated`, `unchanged`, `changes` (`create`/`update` with `id`, `kind`, `label`, `ownerId`, `xmiId`; IDs of new elements are illustrative), `report` (`code`, `xmiId`, `metaclass`, `message`) and `newDiagnostics`; lists are cut at 500 entries (`truncated`). Use the normalized absolute file URI as `source` to match CLI or desktop imports. Importing is done in the desktop or with `architect import-xmi` (ADR 0008 §6) |
| `export_xmi` | read | The model as deterministic XMI text (`xmi`) and the report of omitted content and changed XML identities |
| `apply_change_set` | write | Applies operations atomically as one undoable transaction |
| `save_model` | write | Journaled save of all pending changes (`dryRun` lists them); never a Git commit |
| `get_operation_status` | write | Recorded outcome of an earlier mutation by `idempotencyKey` or `operationId` |
| `undo_change_set` | write | Reverts one of this client's change sets if no later edit touched its records |

Read-only clients do not see write tools in `tools/list`, and calling one anyway returns
`ACCESS_DENIED`; a read-only stdio server does not register them at all.

### Profile models (native format 2)

A model of native format 2 selects an Architect profile, and `mcp --model <dir>` serves it with
the profile tools (contract `architect.mcp.profiles/1`, profile milestone 3) instead of the UML
tools above. Access modes, transports, idempotency keys and delete preview tokens work as above.
Every result also carries `environment`, the digest of the profile environment the model is
interpreted under; pass it as `expectedEnvironment` and a change set made for another profile
version is refused with `STALE_ENVIRONMENT`. Preview tokens are bound to it.

| Tool | Mode | Purpose |
| --- | --- | --- |
| `get_model_info` | read | Model identity and format; the selected profile (ID, label, package version and digest, environment digest, baseline, licence, locked packages, capabilities); access; `dirty`; counts; storage findings; and the profile `catalog` (stereotypes with property schemas, defaults, containment and connection roles with valid targets, presentations; diagram types with palettes and recipe inputs; constraints). `catalog: false` omits it |
| `list_children` | read | Items and diagrams owned by `ownerId` (default: the root), in tree order |
| `get_items` | read | Canonical records (the format's item JSON) of up to 100 IDs, with owner paths and views |
| `search_items` | read | Items and diagrams whose name contains `query`, optionally of `stereotypes` (specializations included) |
| `find_usages` | read | References with path and deletion policy, connection ends (owner-derived ones included) and views |
| `get_diagram` | read | Node views (stored bounds, `drawnAt`, label), edge views (ends by view, role and member; points or hub) and what the scene could not draw |
| `export_diagram_svg` | read | The diagram as SVG, the same bytes as the desktop and `export` |
| `validate_model` | read | Findings with `category` (`value`, `structural`, `semantic`), severity, code, message and IDs |
| `preview_change_set` | read | As above, with `newFindings` |
| `apply_change_set` | write | As above |
| `save_model` | write | As above |

Operations name stereotypes, diagram types, recipes, presentations and roles by their qualified
profile IDs. Values are the canonical item JSON listed in the catalog: references are UUID
strings, structured members objects (identified members get member IDs), enumerations their
literal. An ID, also inside a value, may be `"$alias"` of an earlier create.

| Op | Fields |
| --- | --- |
| `create` | `alias?`, `stereotype`, `ownerId`, `ownerRole?`, `values?` |
| `connect` | `alias?`, `stereotype`, `endpoints: {role: [ids]}`, `ownerId?`, `values?`; an owner-bound role makes its endpoint the owner |
| `run_recipe` | `diagramId`, `recipe`, `inputs: {inputId: id}`, `x?`, `y?`, `parentId?`: a palette tool, its shapes inside `parentId` (coordinates relative to it) when the nesting allows |
| `set` | `id`, `path` (`key`, `key[i]`, `key[i].field`), `value` or `null` to remove |
| `move` | `id`, `ownerId`, `ownerRole?` |
| `delete` / `duplicate` | `ids` / `ids`, `ownerId?` |
| `create_diagram` / `rename_diagram` | `alias?`, `diagramType`, `ownerId`, `name` / `id`, `name` |
| `add_node` / `add_edge` | `alias?`, `diagramId`, `itemId`, `presentation?`, and for nodes `parentId?`, `x`, `y`, `width?`, `height?` |
| `place_node` | `id`, `parentId?`, `x`, `y`, `width`, `height`: a drop; nesting follows the diagram type and may re-own the item |
| `set_route` / `remove_views` | `id`, `points?`, `hub?` / `ids` (never deletes items) |

`undo_change_set` and `get_operation_status` are not yet offered for profile models, and the
desktop's agent access does not yet serve profile windows: run `mcp --model <dir> --mode
read-write` on a profile model that is not open in the desktop.

### Paging and consistency

Each call reads one immutable state. Paged tools accept `limit` (1–500, default 100) and
return `total` and `nextCursor`. A cursor is bound to its query and to the session and
revision of the first page; later pages read that same state while the server still holds it
(the 8 most recent states). Otherwise the call fails with `REVISION_CHANGED`, and the agent
restarts from the first page. `revision` reads a recent revision explicitly. Disk-snapshot
servers adopt a state only after two identical consecutive reads with no save in progress,
and report `SNAPSHOT_UNAVAILABLE` instead of mixing records from before and after a save.

### Change sets

`operations` is an array (1–200) of typed operations applied in order:

| `op` | Fields |
| --- | --- |
| `create` | `alias?`, `kind`, `ownerId`, `properties?`, `placement?` |
| `create_diagram` | `alias?`, `ownerId`, `diagramKind` (`ClassDiagram`, `ComponentDiagram`, `UseCaseDiagram`, `PackageDiagram`, `DeploymentDiagram`, `ActivityDiagram`, `StateMachineDiagram`, `SequenceDiagram`, `ObjectDiagram`), `name` |
| `update` | `id`, `properties` (one `SetProperty` per entry; diagrams accept `name`, `documentation`) |
| `rename` | `id`, `name` |
| `move` | `id`, `ownerId?`, `placement?` (new owner, reorder, or both) |
| `change_end` | `id`, `end` (`source`/`target`), `targetId` |
| `duplicate` | `id`, `ownerId?` (copy rules of ADR 0003) |
| `delete` | `ids` (descendants, connected relationships, owned diagrams and views go too) |
| `set_extension` | `id`, `key`, `value` (any JSON; `null` removes) |
| `rebalance_order` | `ownerId`, `kind` |
| `add_node` | `alias?`, `diagramId`, `elementId`, `parentId?`, `x`, `y`, `width?`, `height?` (both or neither; omitted: the notation's default size for the element's content, and a port is placed on the boundary of its component's view nearest to `x`, `y`). `parentId` draws the view inside a node view of an element that contains the element (an owner, or an activity node's partition); `x`, `y` are then relative to the parent's top-left corner |
| `add_edge` | `alias?`, `diagramId`, `relationshipId`, `sourceId`, `targetId` (node view IDs in the relationship's direction; associations and connectors either way), `points?` |
| `move_views` | `ids` (node and edge views), `dx`, `dy`: nodes move with the ports attached to them and the views nested in them; bend points move for listed edges and edges whose two ends move |
| `set_bounds` | `id` (node view), `x`, `y`, `width`, `height` (relative to the parent of a nested view); attached ports keep their side and relative position, nested views stay where they are drawn |
| `set_parent` | `id` (node view), `parentId` (node view, or `null` for top level): nests the view or moves it out, keeping where it is drawn |
| `set_route` | `id` (edge view), `points` (`[]` for a straight edge) |
| `set_style` | `id` (node or edge view), `fillColor?`, `lineColor?`, `textColor?` (`#rrggbb`; omitted means the notation default) |

Property values use the types listed by `get_model_info.supported`: strings, booleans,
`visibility` (`public`, …), `multiplicity` (`1`, `0..1`, `0..*`, `2..5`), `direction`,
`aggregation`, and references as IDs. `placement` is `{"anchor": "start"|"end"}` or
`{"anchor": "before"|"after", "siblingId": …}`. Kinds listed with `orderedWith` share one order:
a message's sibling may be a combined fragment and the reverse, and the vertical layout of a
sequence diagram follows that order, so placing a message is all an agent does to position it
(ADR 0008 §11). On a sequence diagram only lifeline views need coordinates; the bounds of
interaction and combined fragment views and the routes of messages are derived.

Diagram operations change only presentation records ([ADR 0005](adr/0005-diagram-framework.md)).
Geometry is any JSON number, rounded half-even to 0.01, with magnitude at most 1,000,000;
`points` are up to 100 `{"x": …, "y": …}` objects. Edge end points are not stored: they follow
the end nodes, and only bend points are given. Node kinds are listed in
`get_model_info.supported.nodeKinds`; `get_diagram` returns the view records. Removing views
uses `delete` with view IDs: attached edges go too, elements never do, and like every deletion
it needs a `previewToken`.

An operation that creates something may declare `alias`; later operations use `"$alias"`
wherever an ID is expected (owners, targets, siblings, delete IDs, reference properties, and
the tag of a tagged value property: `"values[$version]": "v1"` on a `StereotypeApplication`). The
server generates the real IDs and returns them in `ids`; preview IDs are illustrative only.

Stereotypes are ordinary elements: create a `Stereotype` with `"metaclasses": ["Class"]` (kind
names from `supported.values.metaclasses`), its tag definitions as primitive-typed `Attribute`s
of the stereotype, then a `StereotypeApplication` owned by the stereotyped element with
`stereotypeId` and any `values[<tagDefinitionId>]` (a string, or `null` to remove it).

`apply_change_set` requires `expectedRevision` and an `idempotencyKey` (1–128 of
`A-Z a-z 0-9 . _ : -`), and accepts `expectedSessionId` and `label`. A change set that
deletes anything also needs the `previewToken` of a `preview_change_set` call with the same
operations at the same revision, so the deleted scope cannot silently grow. The result lists
`operationId`, `transactionId`, `ids`, `created`, `changes`, `newDiagnostics` and `dirty`.
The edit appears in the desktop and its undo history as "Agent ‹client›: ‹label›" and is not
saved until `save_model`.

Example:

```json
{
  "operations": [
    {"op": "create", "alias": "billing", "kind": "Package", "ownerId": "<model id>",
     "properties": {"name": "Billing"}},
    {"op": "create", "alias": "invoice", "kind": "Class", "ownerId": "$billing",
     "properties": {"name": "Invoice"}},
    {"op": "create", "kind": "Attribute", "ownerId": "$invoice",
     "properties": {"name": "total", "multiplicity": "0..1", "visibility": "private"}},
    {"op": "add_node", "alias": "invoiceShape", "diagramId": "<diagram id>",
     "elementId": "$invoice", "x": 400, "y": 120}
  ],
  "expectedRevision": 7,
  "idempotencyKey": "add-billing-1"
}
```

### Retries

Receipts are kept per client in local memory (the latest 1,000). Repeating a request with the
same `idempotencyKey` returns the recorded result with `replayed: true` and changes nothing;
the same key with a different request fails with `IDEMPOTENCY_CONFLICT`; a key whose request is
still running returns `IN_PROGRESS`. Rejected requests changed nothing, so their key may be
reused. After a lost connection, call `get_operation_status`; `status: unknown` (expired
receipt or a restarted server) means: re-read the model before deciding to retry. A
disconnect never cancels a change that was already applied.

### Saving and undo

`save_model` writes the shared session's pending changes, **including the desktop user's**;
`pendingChanges` lists them all (`dryRun: true` lists without writing). It returns `written`,
`deleted` and `gitCommit: false`. It never overwrites files changed on disk
(`EXTERNAL_CHANGE`, with `paths`).

`undo_change_set` accepts only `operationId`s of this client's applied change sets. The latest
transaction is undone normally; an earlier one is reverted as a new transaction ("Undo …")
only if no later edit changed the same records (`UNDO_CONFLICT`) and the result stays
structurally valid. Other edits are never undone.

## Errors

A failed tool call returns `isError: true` and `{"schemaVersion": …, "error": {"code",
"message", …details}}`. Unknown tools and malformed protocol messages are protocol errors.

| Code | Meaning | Model changed? |
| --- | --- | --- |
| `INVALID_ARGUMENT` | Malformed arguments: unknown fields, bad IDs, undeclared aliases, wrong value types | No |
| `ACCESS_DENIED` | Mode or revocation forbids the tool, or another client's change set | No |
| `NOT_FOUND` | Unknown element or diagram ID | No |
| `REVISION_CHANGED` | A cursor's or requested revision is no longer held | No |
| `STALE_REVISION` / `SESSION_MISMATCH` | `expectedRevision`/`expectedSessionId` is not current; details carry the current values | No |
| `PREVIEW_REQUIRED` / `PREVIEW_MISMATCH` | A deleting change set lacks a matching `previewToken` | No |
| `IDEMPOTENCY_CONFLICT` / `IN_PROGRESS` | See retries | No |
| `REJECTED` | The command engine refused the change set; `problems` lists codes (ADR 0003) and IDs | No |
| `UNDO_UNAVAILABLE` / `UNDO_CONFLICT` | The change set cannot be reverted alone | No |
| `EXTERNAL_CHANGE` | Files changed on disk; the user must reload | No (session stays dirty) |
| `RECOVERY_REQUIRED` / `SAVE_FAILED` | The journaled save failed; recovery may be needed | Files: see message |
| `SESSION_CLOSED` | The model was closed | No |
| `MODEL_UNREADABLE` / `SNAPSHOT_UNAVAILABLE` | A disk snapshot could not be read consistently | No |

Mutation errors also carry `operationId`, whose status is `rejected` (or `failed`).

## Workflows

**Analysis (read-only).** `get_model_info` → `list_children`/`search_elements` →
`get_elements` → `get_relationships`/`find_usages`/`get_diagram` → `validate_model`.
Nothing in the model directory, its undo history or dirty state changes.

**Component modeling.** A component *provides* an interface through an `InterfaceRealization`
(owned by the component, `contractId`) and *requires* one through a `Usage` (owned by the
component, `supplierId`). Ports are typed by an interface (provided) or by a class/component
(whatever it provides and requires). Inside a component, `Connector`s owned by it join its
ports, the components it owns (its parts) and their ports; `get_elements` reports whether a
connector is an assembly or a delegation, and `validate_model` warns with
`CONNECTOR_INTERFACE_MISMATCH` when the interfaces do not fit. Rules: [ADR 0006](adr/0006-component-modeling.md).

**Editing (read-write).** `get_model_info` (note `revision`) → `preview_change_set` (review
`changes` and `newDiagnostics`) → `apply_change_set` with `expectedRevision`, a fresh
`idempotencyKey` and, for deletions, the `previewToken` → repeat with the returned
`revision` → `save_model` (`dryRun` first in a shared desktop session). On `STALE_REVISION`,
re-read and rebuild the change set rather than retrying it unchanged.
