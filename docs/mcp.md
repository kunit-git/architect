# MCP server: setup, tools and error semantics

Architect serves a model, or the models of a [project](projects.md), to AI agents through the
Model Context Protocol. The server is
bundled in `architect.jar`; Architect needs no language model, provider or API key. Contract
version **`architect.mcp.profiles/1`**, MCP protocol **2025-11-25** (Java SDK 2.2.0). Decisions
are recorded in [ADR 0004](adr/0004-mcp-server.md); the contract change of profile milestone 4b
is under [Migration from `architect.mcp/1`](#migration-from-architectmcp1).

Every model is native format 2 and selects an Architect profile; UML is the bundled profile
`org.architect.uml`. The tools are the same for every profile: the profile catalog in
`get_model_info` tells an agent which stereotypes, properties, connections, diagram types and
palette tools exist. A format-1 model is refused with `UNSUPPORTED_FORMAT_VERSION` and never
modified.

## Connections

| Connection | Start | Sees | Lock |
| --- | --- | --- | --- |
| stdio, read-only | `java -jar architect.jar mcp --model <dir>` or `--project <dir>` (or `--mode read-only`) | Verified disk snapshots; **not** unsaved desktop edits | None |
| stdio, read-write | `java -jar architect.jar mcp --model <dir>` or `--project <dir>`, with `--mode read-write` | Its own editing sessions | Takes each open model's writer lock; opening one the desktop (or another server) has open fails |
| Desktop, HTTP | In the desktop: **Model › Agent access…**, then **Add client…** | The window's live sessions, including unsaved edits; shares their undo histories | The desktop's |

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

Codex: `codex mcp add architect -- java -jar /path/architect.jar mcp --model /path/model`.

### Projects

`mcp --project /path/project` serves a [project](projects.md) with no model open;
`--model <model ID, folder or name>` opens one at startup, and `mcp --model <dir>` of a model
inside a project serves its project with that model open. The agent then works with
[the project tools](#project-tools): `list_models`, `open_model`, `create_model` (read-write) and
`close_model`, and the profile library's `list_profiles`, `get_profile` and `create_profile`
(read-write). Every other tool takes an optional `model` argument (a model ID, folder name or
model name) naming the open model it acts on; it may be left out while exactly one model is open;
left out with no model open it is `MODEL_NOT_OPEN`, and with several open `MODEL_REQUIRED`. Results of model tools carry `modelId`. Each open model keeps
its own sessions, revisions, preview tokens, cursors and idempotency receipts.

A model sees the project's other models as saved: saving one makes its new elements visible to
the others (to reference or show them). A standalone model (outside any project) is served alone,
without the project tools or the `model` argument.

Desktop attachment: **Add client…** asks for a name and a mode, then shows the endpoint URL,
the credential (once) and ready-made configurations, for example:

```sh
claude mcp add --transport http architect http://127.0.0.1:<port>/mcp \
  --header "Authorization: Bearer arch_…"
```

```toml
# Codex: ~/.codex/config.toml
[mcp_servers.architect]
url = "http://127.0.0.1:<port>/mcp"
http_headers = { Authorization = "Bearer arch_…" }
```

```json
{ "mcpServers": { "architect": {
    "type": "http", "url": "http://127.0.0.1:<port>/mcp",
    "headers": { "Authorization": "Bearer arch_…" } } } }
```

The endpoint binds `127.0.0.1` only, requires the exact `Host` `127.0.0.1:<port>`, refuses
other browser `Origin`s, and accepts at most 8 open protocol sessions per client (end one with
HTTP DELETE). Credentials are kept only as SHA-256 hashes and never written to model files,
settings or logs. Inside a project the endpoint serves the project: agents open, create and close
its models, which appear in the window's tree without changing the user's active model, and
closing a model keeps access.

**A project keeps its agents** ([ADR 0020](adr/0020-project-agent-access.md)). Its clients
(name, mode, active or not, credential hash) and its port are kept in your own settings folder
(`~/Library/Application Support/Architect/agents/` on macOS, `%APPDATA%\Architect\agents\` on
Windows, `~/.config/architect/agents/` elsewhere), one file per project, for that project's
folder and ID. Nothing is stored in the project, so a project copied or cloned from someone
else brings no grants with it, and grants made for one project never apply to another.
Configure an agent once and it reconnects whenever the project is open with agent access on:

- **The port is fixed.** The first **Enable agent access** asks for a loopback port (a free one is
  suggested); it then stays the same. If another program holds it, enabling fails and says so.
  **Change port…** (only while access is off) picks another one; configured agents then need the
  new URL.
- **On or off is remembered.** Access left on starts again when the project is opened; access
  turned off stays off. Closing the project or the window stops the endpoint without changing
  either.
- **Unconfirmed settings are reviewed first.** Settings that may be meant for the project but
  that you have not confirmed for it are never applied by themselves. The Agents view says so,
  and **Review agent settings…** shows their port and clients and offers to use them, discard
  them or decide later. This covers settings an earlier version left in the project's
  `.architect-local/agents.json` (import them once per project; they are then deleted there),
  your settings for this folder made for a different project that was there before, and your
  settings for this project in a folder that no longer holds it (the project moved). A clone or
  worktree of a project you configured starts with no agents: the original still holds it.

A standalone model's credentials live only in memory, on any free port, and stop working when
access is disabled or the model is closed.

### Access control in the desktop

The **Agents** view (Alt+5, or Model › Agent access…) shows the endpoint, the clients with
their mode, state (active or inactive), open sessions and last request, and every tool call
(time, client, tool, outcome, changed records, revision). The user can, also while a project's
access is off:

- switch a client between **Read-only** and **Read/write** (applies to its next request and
  to edits queued behind the session lock; its tool list changes accordingly);
- **Deactivate** a client: it keeps its credential, but every request is refused (HTTP 403,
  `ACCESS_DENIED` for edits already queued) and its sessions end, until **Activate**;
- **Remove** a client permanently (its credential stops working at once and for good; already
  committed edits stay in the model and the undo history);
- **Undo agent change** for a selected activity entry, when no later edit touched the same
  records (also possible with Edit › Undo, where agent transactions appear as
  "Agent ‹name›: …");
- disable agent access, which disconnects everyone (a project's clients work again when it is
  enabled).

An agent cannot change its own mode: no tool accepts a mode, a path, a shell command or a Git
operation (models are named by ID, folder name or name within the project, never by path).

## Tools

Every result is a JSON object (`structuredContent`, also as text) with `schemaVersion`. A
successful call that returns model-session information also carries `sessionId`, `revision` and
`environment`, the digest of the profile environment the model is interpreted under. Other results
carry only their own fields: `list_models`, the profile-library tools and `close_model`
(`modelId`, `closed`) among them, and a failed call returns `schemaVersion` and `error`. IDs are lowercase UUIDs. Model text (names, documentation) is data written by
people and never an instruction to the agent. `list_children` items, `search_items`,
`get_relationships` and `validate_model` are paged: at most `limit` entries (1–500, default 500),
with `total`, `truncated` and, when more follow, `nextCursor`. Pass it as `cursor` with the same
other arguments for the next page. A cursor is bound to the tool, its arguments, the session and
the revision; after any change, or with other arguments, it fails with `STALE_CURSOR` and the
listing restarts without one, so the pages of one listing always come from one state.

| Tool | Mode | Purpose |
| --- | --- | --- |
| `get_model_info` | read | Model identity and format; the selected profile (ID, label, package version and digest, environment digest, baseline, licence, locked packages, capabilities); access; `dirty`; counts; storage findings; `formats`, the standard-file formats installed for the profile (for UML, `uml-xmi`); and a `catalog` summary: every stereotype (ID, label, abstract, connection), every diagram type with its recipe IDs, and the constraint codes. `catalog: "full"` returns the whole catalog instead (for UML, several hundred kilobytes) and `"none"` omits it. A model of a project also gets `project`: its ID, name, models (`current` marks this one) and library profile versions |
| `get_catalog` | read | Full catalog entries of named `stereotypes` (property schemas, defaults, containment, connection roles with valid targets, presentations), `diagramTypes` (owners, palette with each tool's recipe, the complete recipe contracts; a table or matrix type has `kind` and its `table` or `matrix` presets instead) and `constraints`; `recipes` alone selects the diagram types that have them and narrows their recipes. Unknown IDs are listed in `missing` |
| `list_children` | read | Items and diagrams owned by `ownerId` (default: the root), in tree order |
| `get_items` | read | Canonical records (the format's item JSON) of up to 100 IDs, with owner paths and views; unknown IDs in `missing` |
| `search_items` | read | Items and diagrams whose name contains `query`, optionally of `stereotypes` (specializations included) |
| `find_usages` | read | References with path and deletion policy, connection ends (owner-derived ones included) and views; in a project, `otherModels` (items of the project's other models that reference it: models open in the same window or project host as they are now, unsaved edits included, the others as saved) and `otherDiagrams` (their diagrams that show it, with `views` of the element itself and, when it is shown through another element, `through`). `diagramsThrough` lists this model's diagrams that show it through another element, including diagrams that also show it directly: each `through` entry gives the `viewId`, `how` (`shown`: a view of `sourceId`, such as a part typed by it; `listed`: a view of `ownerId` whose compartment displays the reference, including an operation parameter type) and the `property` of the source that refers to it. Also accepts an element of another model that this model references or shows: `fromModel` names its model, and the other-model results include that model's own usages |
| `get_relationships` | read | Connections with an end at item `id` (`direction`: `both`, `outgoing` for the first end, `incoming` for the others), each with its ends by role, item and member |
| `get_diagram` | read | Node views (stored bounds, `drawnAt`, label), edge views (ends by view, role and member; points or hub) and what the scene could not draw |
| `export_diagram_svg` | read | The diagram as SVG, the same bytes as the desktop and `export` |
| `export_model` | read | The model as a standard file of `format` (default: the first listed in `get_model_info.formats`), as deterministic `content` with the `report` of what the format cannot carry; `encoding` is `utf-8`, or `base64` for a binary file (`kpar`) |
| `validate_model` | read | Findings with `category` (`value`, `structural`, `semantic`), severity, code, message and IDs, filterable by `severity` |
| `preview_change_set` | read | Evaluates operations in isolation: `changes`, `newFindings`, or `outcome: rejected` with `problems`; returns a `previewToken` |
| `preview_import` | read | Plans importing a standard file (`content`, at most 8 MiB, `base64` when `encoding` says so, `format`, a stable document key `source` of at most 4096 characters) into the root or the package `targetId` without changing anything: `created`, `updated`, `unchanged`, the `diagrams` and `views` the file's diagram interchange would create or change, `changes` (`create`/`update` with `id`, `stereotype`, `name`, `ownerId`; new IDs are illustrative) and the `report`. Use the normalized absolute file URI as `source` to match CLI or desktop imports. Importing is done in the desktop or with `architect import-xmi` (UML) |
| `apply_change_set` | write | Applies operations atomically as one undoable transaction |
| `get_text` | read | The members of `scopeId` (default: the root) in the profile's textual notation (SysML, KerML) as `text`, deterministic for a revision, with `elements`: the character range each element was printed at. `UNSUPPORTED` for profiles without a text notation |
| `preview_text_edit` | read | Reads an edited `text` of `scopeId` (the whole scope, as `get_text` returned it and edited) at the expected revision without changing anything: `diagnostics` (ranged), `notes`, `deletions` (what the text no longer holds), `changes` and `newFindings`; `outcome` is `invalid`, `valid`, `unchanged` or `rejected`. A rename in the text keeps the element's ID. Returns a `previewToken` |
| `apply_text_edit` | write | Applies an edited `text` of `scopeId` as one undoable transaction, guarded like a change set (`expectedSessionId`, `expectedRevision`, `idempotencyKey`); `TEXT_INVALID` with the `diagnostics` when the text has errors, and a text that deletes needs the `previewToken` of a matching `preview_text_edit`. The server reprints the scope at the expected revision and reads the text against it. Does not save |
| `save_model` | write | Journaled save of all pending changes (`dryRun` lists them); never a Git commit |
| `get_operation_status` | write | Recorded outcome of an earlier mutation by `idempotencyKey` or `operationId` |
| `undo_change_set` | write | Reverts one of this client's change sets if no later edit touched its records |
| `plan_profile_upgrade` | read | Previews moving the model to another version of its profile (`version`, default the newest bundled one), or with `profile` (an ID, bundled or in the project library) to a profile that extends the model's or that the model's extends, with an optional `mapping`: `from`, `to`, `impact` (`presentation`, `additive`, `breaking`), the classified `changes`, `ok`, the `blocking` problems with the `affected` IDs, the effective `mapping` and the installed record `migration` it uses, if any (its mapping comes first and `mapping` is applied on top). `UP_TO_DATE` when there is nothing newer |
| `apply_profile_upgrade` | write | Applies that upgrade with the same `profile`, `version` and `mapping` as one undoable transaction, guarded like a change set (`expectedSessionId`, `expectedRevision`, `idempotencyKey`); `UPGRADE_BLOCKED` with the plan as details while any record would be invalid. Does not save |
| `edit_profile` | write | Edits a custom profile of the project library into its next version and adds that version to the library ([profile editing](profile-editing.md)): `edits` as in an edit file, optional `profile` (default: the model's), `from`, `version` (default: raised by the impact) and `dryRun`. Returns `version`, `impact`, `changes`, `problems`, `ok` and `added`; nothing is added with errors or `dryRun`. `NOT_IN_PROJECT` outside a project. The model is not changed: move it with `plan_profile_upgrade` / `apply_profile_upgrade` |

### Project tools

Served for a project (see [Projects](#projects)); every other tool above also takes `model`.

| Tool | Mode | Purpose |
| --- | --- | --- |
| `list_models` | read | `schemaVersion`, the `project` (`id`, `name`) and its `models`: `id`, `name`, `path`, `profile`, `open` and `dirty` |
| `open_model` | read | Opens `model` (ID, folder or name) and returns it with its `sessionId`, `revision` and `environment`; an open model is returned as it is. Read-only servers open disk snapshots, read-write ones editing sessions with the model's lock (`MODEL_IN_USE` when another process holds it) |
| `create_model` | write | Creates a model `name` selecting `profile` (an ID: the newest version in the project's library, else the newest bundled one), saved, and opens it |
| `close_model` | read | Closes `model`; `UNSAVED_CHANGES` while it has unsaved changes (call `save_model`, or undo them). `closed: false` when it was not open |
| `list_profiles` | read | Every profile version of the project's library (`bundled: false`) and every bundled one (`bundled: true`), ascending by version, with `id`, `version`, `label`, `description`, `dependencies` (`id@version`; a custom profile depending on a bundled one extends it) and `digest`; `problems` lists library folders that did not load |
| `get_profile` | read | One package as written: `profile` (ID) and `version` (default: the newest; the library first, then the bundled profiles). Returns the summary as above, the `manifest`, the `definitions` (`kind`, `id`, `path`) and `assets`; with `paths` (at most 50), `files` holds those files (JSON as objects, SVG as text) and `missing` the paths the package does not have. Use it to read a definition before a `put` edit; `get_catalog` gives the compiled view of a model's profile |
| `create_profile` | write | Starts a custom profile that **extends** `base` (an ID, bundled or in the library; `baseVersion`, default the newest) and adds its version 1.0.0 to the library ([profile editing](profile-editing.md#new-profiles)): `profile` (the new ID), `label`, optional `description`, `license` (SPDX, default `NOASSERTION`), `edits` as in `edit_profile`, and `dryRun`. Returns `profile`, `version`, `base` (`id@version`), `ok`, `problems` (`PROFILE_EXISTS` when the library or Architect has the ID), `definitions` and `added`; nothing is added with errors or `dryRun`. An `org.architect` ID is `INVALID_EDIT`. Models select it with `create_model`, or move to it with `plan_profile_upgrade` / `apply_profile_upgrade` and `profile` |

Read-only clients do not see write tools in `tools/list`, and calling one anyway returns
`ACCESS_DENIED`; a read-only stdio server does not register them at all. Each call reads one
immutable state of the session (or, for a read-only stdio server, one verified disk snapshot:
the server adopts a state only after two identical consecutive reads with no save in progress,
and reports `SNAPSHOT_UNAVAILABLE` instead of mixing records from before and after a save).

### Change sets

`operations` is an array (1–200) of typed operations applied in order. Operations name
stereotypes, diagram types and presentations by their qualified profile IDs (for example
`org.architect.uml:Class`). Recipe IDs are local to their diagram type and are passed as the
catalog lists them (`class`, not `org.architect.uml:class`); an unknown one is rejected with
`UNKNOWN_RECIPE`, whose message lists the diagram type's recipes. Values are the canonical item JSON listed in the
catalog: references are UUID strings, structured members objects (identified members get member
IDs), enumerations their literal. An ID, also inside a value, may be `"$alias"` of an earlier
create.

| Op | Fields |
| --- | --- |
| `create` | `alias?`, `stereotype`, `ownerId`, `ownerRole?`, `values?` |
| `connect` | `alias?`, `stereotype`, `endpoints: {role: [ids]}`, `ownerId?`, `values?`; an owner-bound role makes its endpoint the owner |
| `run_recipe` | `diagramId`, `recipe`, `inputs: {inputId: id}` (a list of IDs for an input whose `count` allows more than one), `existing?: {step: id}`, `x?`, `y?`, `parentId?`: a palette tool, its shapes inside `parentId` (coordinates relative to it) when the nesting allows; `existing` gives an item a `reuse` step (named by its `as`) uses instead of creating one |

A recipe contract in `get_catalog` lists its `inputs` (`id`, `label`, accepted stereotype
`targets`, `context` when a palette binds it from the click, and `count`, such as `1` or
`2..*`) and its `steps`: `create` steps with `as`, the stereotype, `owner` (`{"$input": …}` or
`{"$step": …}`), `ownerRole`, `reuse` and `match`, and `place` steps with the presentation.
Recipes outside the palette (for UML, `attribute` and `operation`) are listed too.
| `set` | `id`, `path` (`key`, `key[i]`, `key[i].field`), `value` or `null` to remove |
| `move` | `id`, `ownerId`, `ownerRole?` |
| `retype` | `id`, `stereotype`: a concrete specialization or generalization of the item's stereotype. Keeps the ID, owner, references and views (a view switches to a presentation of the new type where needed); values the new type does not declare or does not accept are dropped, and `preview_change_set` lists them as `droppedValues` |
| `delete` / `duplicate` | `ids` / `ids`, `ownerId?` |
| `create_diagram` / `rename_diagram` | `alias?`, `diagramType`, `ownerId`, `name` / `id`, `name` |
| `add_node` / `add_edge` | `alias?`, `diagramId`, `itemId`, `presentation?`, and for nodes `parentId?`, `x`, `y`, `width?`, `height?` |
| `show_with_contents` | `diagramId`, `itemId`, `x`, `y`: the item with what it owns nested inside (as the diagram type's nesting rules allow) and the lines of the relationships whose ends are all drawn; an element of another model of the project comes with its contents and relationships from that model, read-only |
| `place_node` | `id`, `parentId?`, `x`, `y`, `width`, `height`: a drop; nesting follows the diagram type and may re-own the item |
| `set_route` / `remove_views` | `id`, `points?`, `hub?` / `ids` (never deletes items) |
| `add_library` | `library` (an ID of the catalog's `libraries`, such as `org.architect.uml:PrimitiveTypes`), `ownerId`: adds the library's items under the owner with their stable IDs; adding it twice is `DUPLICATE_ID`, and its items cannot be edited (`LIBRARY_ITEM_CHANGED`) |
| `set_label` | `id`, `label` (a line's `label`, or an end's `end0`, `end1`, …; a node's `outside`, its text drawn outside the shape), `offset` `{x, y}` from where it is drawn by default, or `null` to put it back; `get_diagram` lists a view's moved `labels` |

Geometry is any JSON number, rounded half-even to 0.01, with magnitude at most 1,000,000;
`points` are up to 200 `{"x": …, "y": …}` objects. Edge end points are not stored: they follow
the end nodes. On a UML sequence diagram only lifeline views need coordinates; fragments and
message routes are laid out from the order of the messages.

`apply_change_set` requires `expectedSessionId`, `expectedRevision` and an `idempotencyKey`
(1–128 of `A-Z a-z 0-9 . _ : -`), and accepts `expectedEnvironment` and `label`. Revisions start
over whenever the model is reopened or the server restarts, so a revision alone could match an
unrelated later state: a change set from an earlier session is refused with `STALE_SESSION`.
`preview_change_set`, `save_model` and `undo_change_set` check `expectedSessionId` when given. A change set made for
another profile version is refused with `STALE_ENVIRONMENT`. A change set that deletes anything
also needs the `previewToken` of a `preview_change_set` call with the same operations at the
same revision and environment, so the deleted scope cannot silently grow. The result lists
`operationId`, `transactionId`, `ids`, `created`, `changes`, `newFindings` and `dirty`. The edit
appears in the desktop and its undo history as "Agent ‹client›: ‹label›" and is not saved until
`save_model`.

Example (UML profile):

```json
{
  "operations": [
    {"op": "create", "alias": "billing", "stereotype": "org.architect.uml:Package",
     "ownerId": "<model id>", "values": {"name": "Billing"}},
    {"op": "create", "alias": "invoice", "stereotype": "org.architect.uml:Class",
     "ownerId": "$billing", "values": {"name": "Invoice"}},
    {"op": "create", "stereotype": "org.architect.uml:Property", "ownerId": "$invoice",
     "values": {"name": "total", "multiplicity": "0..1", "visibility": "private"}},
    {"op": "add_node", "alias": "invoiceShape", "diagramId": "<diagram id>",
     "itemId": "$invoice", "x": 400, "y": 120}
  ],
  "expectedSessionId": "<sessionId of the last result>",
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
| `ACCESS_DENIED` | Mode, deactivation or removal forbids the tool, or another client's change set | No |
| `NOT_FOUND` | Unknown item or diagram ID | No |
| `STALE_SESSION` | `expectedSessionId` is not the current session (the model was reopened or the server restarted); details carry the current one | No |
| `STALE_REVISION` | `expectedRevision` is not current; details carry the current value | No |
| `STALE_CURSOR` | The `cursor` belongs to another query, revision or session; list again without it | No |
| `STALE_ENVIRONMENT` | `expectedEnvironment` names another profile environment | No |
| `PREVIEW_REQUIRED` / `PREVIEW_MISMATCH` | A deleting change set lacks a matching `previewToken` | No |
| `IDEMPOTENCY_CONFLICT` / `IN_PROGRESS` | See retries | No |
| `REJECTED` | The edit was refused; `problems` lists finding codes and IDs (`FOREIGN_READ_ONLY` for an element of another model of the project, which is edited only in its own model) | No |
| `UNSUPPORTED_FORMAT` | No standard-file format of that ID is installed for the model's profile | No |
| `UNDO_UNAVAILABLE` / `UNDO_CONFLICT` | The change set cannot be reverted alone | No |
| `EXTERNAL_CHANGE` | Files changed on disk; the user must reload | No (session stays dirty) |
| `RECOVERY_REQUIRED` / `SAVE_FAILED` | The journaled save failed; recovery may be needed | Files: see message |
| `SESSION_CLOSED` | The model was closed | No |
| `MODEL_REQUIRED` | Several models are open; pass `model` (details list `openModels`) | No |
| `MODEL_NOT_OPEN` | The model is not open; call `open_model` | No |
| `MODEL_IN_USE` | Another window or process is editing the model `open_model` asked for | No |
| `UNSAVED_CHANGES` | `close_model` of a model with unsaved changes | No |
| `NOT_IN_PROJECT` | A project tool or `edit_profile` outside a project | No |
| `MODEL_UNREADABLE` / `SNAPSHOT_UNAVAILABLE` | A disk snapshot could not be read consistently | No |

A stdio server started on a format-1 model exits with status 1 and `UNSUPPORTED_FORMAT_VERSION`
on stderr; it never opens or changes the model.

Mutation errors also carry `operationId`, whose status is `rejected` (or `failed`).

## Workflows

**Analysis (read-only).** `get_model_info` → `list_children`/`search_items` → `get_items` →
`get_relationships`/`find_usages`/`get_diagram` → `validate_model`. Nothing in the model
directory, its undo history or dirty state changes.

**Component modeling (UML).** A component *provides* an interface through an
`InterfaceRealization` (owned by the component, `contract`) and *requires* one through a `Usage`
(owned by the component, `supplier`). Ports are typed by an interface (provided) or by a
class/component (whatever it provides and requires). Inside a component, `Connector`s owned by it
join its ports, the components it owns (its parts) and their ports; `validate_model` warns with
`CONNECTOR_INTERFACE_MISMATCH` when the interfaces do not fit. Rules:
[ADR 0006](adr/0006-component-modeling.md).

**Editing (read-write).** `get_model_info` (note `sessionId`, `revision` and `environment`;
`get_catalog` for the stereotypes and diagram types to use) →
`preview_change_set` (review `changes` and `newFindings`) → `apply_change_set` with
`expectedSessionId`, `expectedRevision`, a fresh `idempotencyKey` and, for deletions, the
`previewToken` → repeat with the returned `revision` → `save_model` (`dryRun` first in a shared
desktop session). On `STALE_REVISION` or `STALE_SESSION`, re-read and rebuild the change set
rather than retrying it unchanged.

## Migration from `architect.mcp/1`

Profile milestone 4b removed the format-1 UML stack and with it the UML tool contract
`architect.mcp/1`. Its tools map to the profile tools as follows:

| `architect.mcp/1` | `architect.mcp.profiles/1` |
| --- | --- |
| `get_model_info` (`supported` kinds) | `get_model_info` (profile `catalog`, `formats`) |
| `get_elements` | `get_items` (canonical item JSON; derived interface and connector facts are read from `get_relationships` and the catalog) |
| `search_elements` | `search_items` (names; `stereotypes` instead of `kinds`; no documentation search or `scopeId`) |
| `get_relationships`, `find_usages`, `get_diagram`, `validate_model` | Same names; findings carry `category` instead of `structural` |
| `preview_xmi_import` / `export_xmi` | `preview_import` / `export_model` with `format: "uml-xmi"` (`content` instead of `xmi`) |
| `preview_change_set`, `apply_change_set`, `save_model`, `get_operation_status`, `undo_change_set` | Same names and receipts |
| Paged results (`limit`, `nextCursor`, `REVISION_CHANGED`) | Same paging; `STALE_CURSOR` |
| `expectedSessionId`, `SESSION_MISMATCH` | `expectedSessionId`, `STALE_SESSION`; also `expectedEnvironment`, `STALE_ENVIRONMENT` |

Change-set operations name stereotypes instead of element kinds: `create` takes `stereotype` and
`values` (`kind` and `properties` before); `rename` and `update` are `set` on `name` or another
value path; `change_end` is `set` on the connection's end value; `create_diagram` takes a
`diagramType` (`org.architect.uml:ClassDiagram`); `add_node` and `add_edge` take `itemId` (edges
find their end views from the item's ends); `move_views`, `set_bounds` and `set_parent` are
`place_node`; `set_style`, `set_extension` and `rebalance_order` have no counterpart yet.
