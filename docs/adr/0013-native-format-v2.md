# ADR 0013: Native format version 2

Status: proposed with profile milestone 0; subject to owner review at that milestone's exit gate.
Date: 2026-10-27. On acceptance it supersedes [ADR 0002](0002-native-format-v1.md) and
[format-v1.md](../format-v1.md) for new models. The byte-level specification is
[format-v2.md](../format-v2.md) (milestone 2). Plan: [PLAN_PROFILE.md](../../PLAN_PROFILE.md) §6.2.

## Context

Format v1 hard-codes UML kinds and has no profile binding. The owner confirmed that existing
Architect models need no backward compatibility, so v2 is a new format rather than a migration.
Its storage properties stay: one file per record, canonical bytes, no shared index, journaled
atomic saves, unchanged saves writing nothing, and narrow diffs for renames and moves.

## Decision

### 1. Layout

```text
<model>/
  architect-model.json                  manifest: format 2, model ID, the selected profile
  profiles/lock.json                    resolved packages and capabilities
  profiles/packages/<digest>/…          immutable package contents, one directory per package
  elements/<id[0..1]>/<id>.json          items
  diagrams/<id>/diagram.json             diagram metadata
  diagrams/<id>/nodes/<viewId>.json      node views
  diagrams/<id>/edges/<viewId>.json      edge views
  assets/<sha256>.<ext>                  model assets
  .architect-local/…                     lock, journal, caches (Git-ignored)
```

### 2. Manifest and lock

The manifest names exactly one root profile with its ID, package version and digest
([ADR 0015](0015-one-profile-per-model.md)). `profiles/lock.json` lists every package of the
dependency closure (ID, version, digest, direct dependencies) and every capability with its
version. One version per profile namespace; conflicting requirements are a load error, never
resolved by picking the newest.

A package digest is the SHA-256 of a canonical package index listing each file's path and
SHA-256, so verification reports the exact file that differs. Package directories are immutable;
a cache may supply them, but a checked-out model always contains every package it needs, so it
opens offline and is reviewable in Git.

*Amendment (2026-11-01).* A bundled package is copied as one canonical archive,
`profiles/packages/<hex>.zip`, the archive Architect ships (the build packs it from the source
folder). Bundled packages cannot be changed by users and enter a model's history once, so a binary
file loses no review value, while creating a model writes one durable file instead of one per
package file (hundreds for UML, several seconds of flushes). Custom packages stay directories so
their definitions remain reviewable. See [format-v2.md §1](../format-v2.md#1-directory-layout).

### 3. Item records

Fields in this order: `id`, `ownerId` (absent only on the root), `order` (stereotypes with an
order scope only), `stereotype`, `ownerRole` (only when not derivable), `properties`,
`extensions`. As in v1, `ownerId` separates `id` and `stereotype` and a rename changes one line.
`properties` is an object sorted by key (code point); structured members are objects with their
member ID under `$id` followed by their fields sorted by key; multi-valued properties are arrays
in stored order.

Unlike v1, an absent optional value is an absent key, not `null` or `""`: a profile upgrade that
adds an optional property must not rewrite every instance, and "written only when set" is already
v1's rule for `responsibleId`, `parentId` and lifeline objects. Each property has exactly one
spelling of "no value". Decimals keep their lexical form; geometry keeps v1's two-decimal rule.

### 4. Old models

A v1 manifest (`formatVersion` 1) is detected and reported as `UNSUPPORTED_FORMAT_VERSION`; the
model opens in a non-writing inspection state and nothing is rewritten. There is no v1 reader for
records and no automatic conversion. Fixtures and the sample project are rebuilt as v2
development assets.

### 5. Staged load

1. Read and check the manifest and lock.
2. Resolve each package from the model (or a verified cache), verifying digests.
3. Compile the environment (ADR 0012 compiler); its digest identifies it.
4. Decode records against the compiled descriptors.
5. Validate the model.

A missing or invalid package, an unavailable capability or an unknown stereotype stops at its
stage with a diagnostic naming the file; the model is then non-writing and raw files are
preserved. Unknown stereotypes are never reinterpreted as UML and unknown properties are never
dropped on save.

### 6. Saving

Profile files and lock changes are written in the same journaled transaction as the records an
upgrade touches. An ordinary edit never rewrites the lock or any package file. `SafePaths`,
`ModelLayout`, `DirtyRecords`, `ModelStore` and journal recovery are extended together, with
failure injection at every journal step across package, lock and record writes.

## Rejected

- **Referencing profiles only by ID and version from an installation-wide registry.** A model
  would not open offline or on another installation, and review could not show what a definition
  change did.
- **A single profile bundle file (zip) in the model.** Git cannot diff or merge it; per-file
  packages keep reviews readable.
- **Keeping v1's "every field written" rule for dynamic properties.** Every optional property
  added by a profile version would rewrite every instance.

## Consequences

- Custom-profile golden files, storage fixtures and the services sample use v2 in milestone 2.
  The existing UML fixtures and shop sample move to v2 with the UML profile in milestone 4
  (see the sequencing note in PLAN_PROFILE.md §13).
- `NON_CANONICAL`, `UNKNOWN_FIELD` and the other v1 diagnostics carry over with descriptor-based
  meaning; new codes cover packages, the lock and capabilities.
- The storage benchmark is re-run for v2 against the budgets in
  [profile-performance.md](../profile-performance.md).
