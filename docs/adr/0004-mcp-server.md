# ADR 0004: MCP server and agent editing

Status: accepted for Phase 2A, pending owner review. Date: 2026-10-21.

## Context

The plan requires both MCP access modes in the MVP: read-only analysis that cannot alter
anything, and read/write editing through the same command engine, validation and canonical
storage as the desktop, over stdio from the release JAR and over an authenticated local HTTP
endpoint attached to the live desktop session. Phase 0 pinned the Java SDK 2.1.0 (MCP
2025-11-25) and proved both transports on a disposable sample. Phase 2 delivered
`ModelSession` (lock, revisions, atomic transactions, undo, journaled save).

## Decisions

1. **Stay on SDK 2.1.0 / protocol 2025-11-25.** It is the latest stable SDK; 2.2.0 (protocol
   2026-07-28) was a milestone when Phase 0 was evaluated. Nothing in the tool contract
   depends on newer protocol features; revisit when a stable 2.2 is released and a target
   client requires it. The SDK owns lifecycle, JSON-RPC and protocol errors; Architect does
   not implement its own.
2. **Transport-independent tools.** `ModelTools` implements the contract on plain maps and
   takes the calling `AgentClient` explicitly; `ArchitectMcp` binds it to the SDK. Tests call
   the tools directly against real sessions and files, and through SDK clients over HTTP and
   the packaged stdio process.
3. **Authorization at dispatch and at commit, not by discovery.** Every call checks the
   client's current grant; mutations check it again inside the session lock immediately
   before `execute`/`save`, so a downgrade or revocation also stops work queued behind a
   desktop edit. Discovery mirrors the grant (an SDK tool filter on the HTTP endpoint;
   unregistered tools on a read-only stdio server) but is never relied on.
4. **One HTTP endpoint, many clients.** The desktop issues a random 256-bit credential per
   client, keeps only its SHA-256 hash in memory, and maps each request to its client in a
   servlet filter before the protocol layer (Host, Origin, credential). The SDK's transport
   context carries the client into tool calls. A credential is scoped to the open model; it
   dies on revocation, on disabling, or when the model closes. Inside a project, clients, their
   hashes and a fixed port are kept with the project instead
   ([ADR 0020](0020-project-agent-access.md)).
5. **Bounded sessions instead of the SDK sweeper.** SDK 2.1.0's session sweeper leaks its
   scheduler thread on close (ADR 0001), so it stays disabled. The filter limits each client
   to 8 open protocol sessions (HTTP 429 beyond), clients to 32, and requests to 1 MiB;
   DELETE ends a session and stopping the endpoint ends all. Re-evaluate the sweeper with a
   newer SDK.
6. **Agents share the desktop session.** Agent change sets are ordinary transactions labelled
   "Agent ‹client›: …" in the one undo history; the desktop sees them through its existing
   cross-thread listener. `ModelSession`'s monitor is the single write queue.
7. **Safe non-linear undo.** `ModelEditor.undoTransaction` reverts one named transaction: the
   latest is undone normally; an earlier one only if every record it changed still has the
   value it produced, and only if the result adds no structural error. The reversal is a new
   undoable transaction and the original leaves the history. Agents may revert only their own
   receipts; the desktop may revert any eligible agent transaction.
8. **Request-local aliases** are resolved to server-generated IDs (passed as explicit IDs to
   `CreateElement`/`CreateDiagram`), so later operations can reference new elements and the
   engine's atomic transaction stays unchanged.
9. **Destructive change sets are bound to a preview.** `preview_change_set` returns an HMAC
   (per-server random key) of session, revision and the canonical operations. Applying a
   change set that deletes requires the matching token at the same revision; because the state
   at a revision is immutable and commands are deterministic, the deleted scope equals the
   previewed one.
10. **Idempotency receipts in memory.** Per model session and client, bounded to 1,000, keyed by
    the client's key and a SHA-256 fingerprint of the canonical request. Rejections are
    retryable; a lost receipt yields `unknown`, never a blind replay. Receipts are local
    application state, not model content.
11. **Consistent reads.** Each call works on one immutable `ModelState`. Cursors bind to
    session, revision and query; the 8 most recent states are retained. A read-only stdio
    server never takes the lock: it adopts a disk state only after two identical consecutive
    reads (record hashes) with no pending save journal, and reuses it while the files are
    unchanged.
12. **Native records as the data format.** Element and view details are the format v1 records
    (`RecordCodec`), so agents see exactly what is saved and agent edits produce the same bytes
    as equivalent desktop commands (tested).

## Consequences

- No embedded model, provider or credential is needed to serve a model; the server adds no
  dependency beyond Phase 0's SDK and Jetty.
- Receipts and activity do not survive a restart; the plan accepts an `unknown` outcome then.
- Read-only stdio servers re-read the files once per call (load median 0.27 s, p95 0.47 s at
  10,000 elements in the [storage benchmark](../storage-benchmark.md)); a file-watcher cache
  can follow if pilots need it.
- Diagram view commands (add/move/resize views) are not yet exposed: they arrive with the
  Phase 4 commands. `get_diagram` already returns view records.
- An external agent client acceptance run (beyond SDK clients) is still required for the exit
  gate.

## Addendum: projects (2026-11)

A server may serve a [project](../projects.md) instead of one model (`mcp --project`, or the
desktop endpoint of a window with a project). A router (`ProjectTools`) adds `list_models`,
`open_model`, `create_model` and `close_model`, and gives every model tool an optional `model`
argument. Each open model keeps its own tool instance, so decision 10 holds unchanged: receipts,
preview tokens and cursors stay per model session and client. `close_model` never discards
changes; it refuses with `UNSAVED_CHANGES`. Models are named by ID, folder name or model name
within the project, never by path.
