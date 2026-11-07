# ADR 0002: Native format version 1 and save protocol

Date: 2026-10-20. Status: proposed for the Phase 1 exit gate. Normative rules are in
[format-v1.md](../format-v1.md); evidence is in [format v1](../format-v1.md).

## Own strict JSON reader and canonical writer

`architect-storage` contains a ~300-line RFC 8259 parser and the single canonical writer
instead of using Jackson (already shipped for MCP). Reasons: the format needs rejection of
duplicate keys and unpaired surrogates, preserved number spelling inside extensions,
line/column diagnostics, and byte-exact output that does not depend on a library's
pretty-printer defaults or future releases. Keeping storage dependency-free also keeps
the core model/storage/validation path independent of the MCP stack. Cost: we own the
parser's correctness; it is covered by strict-syntax and round-trip tests.

## Every field is explicit; field order separates frequently edited lines

Real Git merges (Phase 1 suite) conflict when both sides change the same or adjacent
lines. Two consequences shaped the record layout:

- No optional field is omitted. If a default were omitted, adding the value would insert
  a line and rewrite the previous line's trailing comma, conflicting with edits to that
  neighbour. Explicit `null`, `""`, `{}` and `[]` also give each "absent" exactly one
  spelling (plan rule 8).
- Immutable fields sit between mutable ones: `id`, `ownerId`, `kind`, `name`. A move
  (`ownerId`) and a rename (`name`) of the same element therefore merge cleanly. Fields
  that remain adjacent (`name`/`visibility`) still conflict; Phase 6 semantic merge is
  the planned remedy, not further format tricks.

Generated records average about 310 bytes, slightly larger than with omitted defaults.

## Typed records in `architect-model`

Each format v1 kind is an immutable Java record behind a sealed `Element` interface,
continuing ADR 0001's "custom typed subset" decision. Snapshots may hold invalid
states (dangling references, cycles) so that merged models can be loaded and diagnosed
instead of rejected. Semantic validity lives in `architect-validation`; the storage
layer enforces only per-record schema and layout. Association ends are embedded in the
association with their own IDs rather than stored as separate files; they are always
edited together and are never shared.

## Ordering keys

Ordered members carry owner-local fractional keys (`0-9A-Za-z`, never ending in `0`).
Inserting between two members writes only the new record. Concurrent inserts at the
same position on two branches deterministically produce the same key; the merged result
is valid, ordered by ID as a tie-break, and flagged with a warning. Rebalancing is an
explicit multi-file operation reserved for a later command.

## Journaled saves: roll forward first, roll back as fallback

A save stages new bytes and backs up replaced bytes inside `.architect-local`, flushes
them and their directory hierarchy, then commits by atomically renaming the journal. Staged files are moved (not
copied) over their targets, so each target is atomically either old or new even after
a process crash. Target directories are flushed before journal cleanup on Unix; Windows
Java lacks directory flushing, so equivalent power-loss durability is not claimed there.
Recovery rolls a committed transaction forward, falls back to restoring
backups if staged bytes are damaged, and stops without changing anything if a file has
content matching neither version. Opening a model with a pending journal is refused; the
user (or the CLI `recover` command) resolves it explicitly.

The following measurements predate the review's additional directory flushes and
record validation; they must be rerun before save integration. Each written record costs one flush, and each replaced or deleted record one more for its
backup. On the reference Mac a flush takes about 7 ms (`force(true)` and `force(false)`
cost the same; parallel flushing saves about 25%). A ten-record save has a ~160 ms median,
but flush stalls pushed the 10k p95 to 1.8 s, and bulk writes of tens of thousands of
files take minutes.
Options if bulk import becomes a requirement: pack backups into one flushed file, and a
documented bulk mode for writing into an empty directory where no prior content can be
lost. Neither is implemented; both keep the per-record file layout.

## Read-only diagnosis

`ModelReader` never writes or locks and turns every problem into a diagnostic with a
model-relative path. Non-canonical but valid files are warnings so that a model edited by
hand or by a merge tool remains editable; `check` and CI treat them as failures and
`canonicalize` repairs them through the same journal. A newer `formatVersion` yields no
snapshot at all, so nothing can be rewritten in an older format.
