# ADR 0003: Domain model rules and command engine

Date: 2026-10-21. Status: proposed with the Phase 2 implementation; subject to owner review at
the Phase 2 exit gate.

## Context

Phase 1 delivered immutable typed records, a snapshot, canonical storage and a validator.
Phase 2 must make the model editable: commands for every supported edit, composite
transactions with undo/redo, incremental indexes, a structural/semantic split of validation,
and a save/reload lifecycle that never overwrites external changes. The same engine will
serve the desktop (Phase 3) and MCP agents (Phase 2A), so it must be headless, thread-safe,
revision-aware and deterministic under test.

## Decisions

### One rule table

`UmlRules` (architect-model) holds the supported subset's structural rules: allowed owners
per kind, reference targets per field, node-view kinds, diagram owners, and the format's name
and text value rules. The validator and the commands both use it, so an edit is judged by
exactly the rules applied to a model after a Git merge.

### Typed records, named properties

Records stay typed and immutable (ADR 0001). `ElementProperties` exposes their editable
fields by their persisted names (`name`, `typeId`, `ends[1].multiplicity`, …) with a value
type each, for property editors and the agent interface. It validates Java types and format
value rules. Identity, ownership, order keys and extensions are not properties; they change
only through `Move`, `RebalanceOrder` and `SetExtension`. This is an access layer, not a
property bag: storage and the domain still use the typed records.

### Commands are data; deltas are history

A command is a record naming targets by ID (`CreateElement`, `CreateDiagram`, `SetProperty`,
`Rename`, `Move`, `ChangeEnd`, `Duplicate`, `Delete`, `SetExtension`, `RebalanceOrder`).
Commands run against an `EditContext`: a working copy over the committed state whose index
queries combine the committed index with the transaction's own changes, so cost follows the
size of the edit. A transaction (one or more commands) yields a `ModelDelta`: for each changed
element, diagram or view, its value before and after.

Undo applies the inverse delta and redo the delta; commands are never re-executed, so ID
generation and preconditions cannot diverge on redo. Applying a delta first checks that every
record still has its "before" value. History is linear and bounded (1,000 entries by default);
a new transaction discards the redo branch. Undoing an arbitrary older transaction (needed for
agent `undo_change_set`) is possible with the same check but is deferred to Phase 2A.

Rejected alternative: storing whole snapshots per undo step. Deltas are smaller, make "what
changed" explicit for events, dirty tracking and agents, and support the stale-check above.

### Atomicity and validation

A transaction is applied only if every command succeeds and the result adds no
**structural** finding (identity, containment, reference targets, view integrity). Findings
present before the edit (for example a containment cycle from a clean textual merge) do not
block editing; the model must stay repairable. **Semantic** findings (inheritance cycles,
duplicate names or parameter names, colliding order keys) are reported and never block.
Commands check their own preconditions with specific codes; the structural comparison is a
backstop. Rejections are `CommandException`s with stable codes and affected IDs; the state is
untouched and no event is sent.

### Explicit consequences

- **Delete** computes a `DeletionImpact` first: owned descendants, every relationship whose
  end is deleted, diagrams owned by deleted elements, views of deleted elements, views on
  deleted diagrams and edges attached to removed nodes. Optional references from surviving
  elements (attribute, parameter and port types, operation results) are cleared to null.
  Deleting a diagram or view never deletes elements. The preview and the command share code.
- **Relationship changes** (`ChangeEnd`, or `SetProperty`/`Move` of an end) remove edge views
  that no longer show the relationship's ends, once the whole transaction is done, so a
  transaction may swap both ends.
- **Duplicate** copies the source subtree with owned diagrams and their views, assigns new
  IDs to every record and association end, remaps references inside the copy set, keeps
  references outside it, does not copy relationships owned outside the copy set, and drops
  copied edges that would no longer match. The copy's root gets "name copy", "name copy 2", …
  if a sibling of the same kind has its name.
- **Ordering**: new and moved ordered members get a fractional key for their placement.
  Inserting between equal keys (left by a merge) is rejected with
  `ORDER_KEYS_NEED_REBALANCE`; `RebalanceOrder` rewrites one sibling group's keys explicitly.

### IDs

New IDs come from an injected generator: random v4 UUIDs in production, a seeded sequence in
tests. Generated IDs that are already used by an element, association end, diagram or view
are skipped. Callers may supply IDs for creations (agents will map request aliases to them).

### States, revisions and events

Each committed state is an immutable `ModelState` (session ID, revision, snapshot, index,
lazily cached diagnostics), so readers get a consistent view however long they take. The
revision increases with every execute, undo, redo and reload. `execute` accepts an expected
revision and rejects stale transactions. Listeners receive `ModelChange` events synchronously,
in order, after the state changed; they may not edit from the callback, and their exceptions
go to the thread's uncaught-exception handler instead of undoing the change.

### Sessions and storage

`ModelSession` binds a `ModelEditor` to a locked `ModelStore`:

- dirty state is the composed delta since the last clean state, so undoing to the saved state
  is clean again and `pendingChanges()` lists exactly what a save will write;
- saving is the Phase 1 journaled transaction; it never creates a Git commit;
- `checkDisk()` compares the files' SHA-256 with the session's baseline; `reload()` merges
  record by record (one side changed → take it, same change → keep, both differ → conflict)
  and changes nothing on conflict or unreadable content (for example Git conflict markers);
  `saveCopy` and `reloadDiscardingChanges` resolve a conflict without data loss;
- a reload clears undo history because external changes may invalidate stored deltas;
- a save that fails in its journaled transaction blocks editing (`RECOVERY_REQUIRED`) until
  `recover()` completes or rolls back the journal and reconciles the in-memory edits with the
  recovered files the same way;
- `ExternalChangeWatcher` turns file-system events into the same hash verification. Events are
  hints; saves verify the files again regardless.

## Consequences

- Each commit copies the snapshot maps and re-runs structural validation: linear cost, about
  10 ms at 10,000 elements and 0.2 s at 100,000 ([edit-benchmark.md](../edit-benchmark.md)).
  Persistent maps and incremental structural checks are the known optimizations.
- `architect-commands` now depends on `architect-storage` and `architect-validation`; all
  three remain free of UI types.
- The reflective record copy behind `ElementProperties` relies on record component names
  matching persisted field names; `ElementPropertiesTest` covers every kind.
