# Native model format, version 2

Status: current native model format. All models, including bundled UML, select an Architect
profile. Format 2 retains format 1's storage properties (one file per record, canonical bytes,
no shared index, journaled atomic saves and unchanged saves writing nothing), with semantic
items typed by profile stereotypes. `GenericReader` and `GenericStore` in `architect-storage`
read and write it. Format-1 models are rejected without modification.
Design: [ADR 0013](adr/0013-native-format-v2.md).

## 1. Directory layout

```text
<model>/
  architect-model.json                  manifest: format 2, model ID, the selected profile
  profiles/lock.json                    the resolved packages and capabilities
  profiles/packages/<hex>.zip           immutable copy of a bundled package, one archive each
  profiles/packages/<hex>/…             immutable copy of any other package, one directory each
  elements/<id[0..1]>/<id>.json          items
  diagrams/<id>/diagram.json             diagram metadata
  diagrams/<id>/nodes/<viewId>.json      node views
  diagrams/<id>/edges/<viewId>.json      edge views
  assets/<sha256>.<ext>                  model assets (reserved; not written yet)
  .architect-local/…                     writer lock, save journal (Git-ignored)
  .gitattributes, .gitignore             written on creation (.gitattributes: LF for *.json,
                                         *.zip binary); .gitignore also lists OS files
                                         (.DS_Store, ._*, Thumbs.db…), which readers skip
```

`<hex>` is the hexadecimal part of the package digest (`sha256:<hex>`), so a package copy's name
is its identity and a copy can be verified without anything outside the model. A copy contains
exactly the package files: `profile.json` and the files it enumerates, at their package-relative
paths.

A **bundled** package (the reserved `org.architect` namespace) is copied as one archive: the
canonical archive Architect ships, which the build packs from the package's source folder
(`PackageArchive`). Bundled packages are immutable for users and are added to a model's history
once, so one binary file costs nothing in review and makes creating a model one file write instead
of hundreds. The archive is canonical: one stored (uncompressed) ZIP entry per file, sorted by
path, timestamp 1980-01-01 00:00, no directory entries, so the same package has the same bytes on
every platform. Its digest is still that of the files inside, never of the archive bytes. Any
other package (a custom profile) is copied as a directory, file by file, so it stays reviewable.
A bundled package stored as a directory, as models written before archives were introduced, is
still read; a full rewrite (`GenericStore.replace`) stores it as its archive.

A copy in the reserved namespace is trusted only when its digest is that of a package this
Architect bundles (`UNKNOWN_BUNDLED_PACKAGE` otherwise). Architect bundles the current version of
each profile **and every released version** (`BundledReleases`: frozen archives listed in each
profile module's `released/index.txt`), so a model pinned to an earlier release opens unchanged.
A released version is never changed; bundled content that differs gets a new `packageVersion`.

## 2. Canonical text

As format 1 ([format-v1.md §2](format-v1.md#2-canonical-text)): UTF-8 without BOM, two-space
indentation, LF line ends and a final newline, strict JSON. Two rules differ:

- **Absent values are absent keys.** No record contains `null`. An optional value that is not set
  has no key at all; an empty object (`style`, `extensions`) is not written. Each value therefore
  has exactly one spelling, and a profile version that adds an optional property rewrites no item.
- **Decimals keep their lexical form** in item properties: a `decimal` property stored as `2.50`
  stays `2.50`. Geometry keeps format 1's rule (at most two fractional digits, trailing zeros
  removed, magnitude at most 10⁶).

Package files are written byte for byte as they are in the package; their digest covers those
bytes.

## 3. Records

### Manifest — `architect-model.json`

```json
{
  "format": "architect-model",
  "formatVersion": 2,
  "modelId": "81552f4b-1e99-4a21-879d-c708f83a1e12",
  "profile": {
    "id": "com.example.services",
    "version": "1.0.0",
    "digest": "sha256:72bf…39f7"
  }
}
```

The model ID is also the root item's ID. `profile` is the one selected root profile
([ADR 0015](adr/0015-one-profile-per-model.md)), pinned by ID, package version and the digest
of the root package.

### Lock — `profiles/lock.json`

The canonical `ProfileLock` (profile-definition.md §5): the root, every package of the dependency
closure with version, digest and direct dependencies, sorted by ID, and every required capability
with its contract version. Its SHA-256 is the **environment digest** that transactions, previews
and change sets are checked against. The lock's root must be the manifest's profile, version and
digest (`LOCK_MISMATCH`).

### Items — `elements/xx/<id>.json`

```json
{
  "id": "291f2793-56ab-4e55-924b-7db8c6064518",
  "ownerId": "6653792c-06ef-433a-b8c5-f10ce201f1b6",
  "stereotype": "com.example.services:Service",
  "properties": {
    "consumes": ["7ff9a812-6843-4806-945c-94e47730729a"],
    "endpoints": [
      {"$id": "857de911-2763-4df4-aca8-6f6327e73b52", "path": "/bills", "port": 8080, "protocol": "http", "timeout": 2.50}
    ],
    "name": "Billing",
    "onCall": "6653792c-06ef-433a-b8c5-f10ce201f1b6",
    "tier": "core"
  }
}
```

(Shown compacted; the file is indented.) Fields, in this order:

| Field | Presence | Meaning |
| --- | --- | --- |
| `id` | always | Lowercase canonical UUID, equal to the file name |
| `ownerId` | all but the root | The storage owner; for a connection with an owner-bound role, its source (ADR 0009) |
| `order` | ordered stereotypes | Order key ([format-v1.md §3](format-v1.md#3-identity-ownership-and-ordering) syntax) compared within the stereotype's order group (§4) |
| `stereotype` | always | Qualified stereotype ID |
| `ownerRole` | only when not derivable | The owner's containment role, when the owner offers more than one for this stereotype |
| `properties` | always | Values by property key in code-point order |
| `extensions` | when not empty | Namespaced opaque values, as in format 1 |

The root item's extension `architect:references` lists the items of other models of the
project that the model references ([projects](projects.md#references-between-models)):
`{"<item id>": {"model": "<model id>", "name": "<last known name>", "stereotype": "<id>"}}`. A
reference to an item listed there that cannot be resolved is a warning, not a dangling reference.

Property values are decoded against the compiled descriptors (ADR 0011 §2): `text` and
enumeration literals are strings, `boolean` is a JSON Boolean, `integer` and `decimal` are numbers
without exponent, references are UUID strings, multi-valued properties are arrays in stored order,
and structures are objects with their fields in code-point order, preceded by `$id` when the
structure is identified. A reference and a text that happens to hold a UUID have the same JSON
shape but different types. Owner-derived values (an association's end 0 type) and derived
properties are never stored.

### Diagrams — `diagrams/<id>/diagram.json`

`id`, `ownerId`, `type` (qualified diagram type ID), `name`, then `extensions` when not empty.

A table or matrix (a diagram type of kind `table` or `matrix`, see the
[profile reference](profile-definition.md#tables-and-matrices)) has no views. Its configuration is
an extension:

- `architect:table` is `{scope?, recursive, rowTypes, columns, cells?}`.
  - `scope` is the ID of the element whose contents are rows. It is absent when the scope is the
    diagram's owner.
  - `rowTypes` holds qualified stereotype IDs.
  - `columns` uses the profile's column shape, with qualified relationship IDs.
  - `cells` maps a row element's ID to `{columnId: text}` for custom columns. Empty text is never
    stored.
- `architect:matrix` is `{rows, columns, relationships}`.
  - `rows` and `columns` are each `{scope?, recursive, types}`.
  - `relationships` lists qualified stereotype IDs, in order; the first is the one a new cell
    creates.

Copying a diagram together with its elements maps `scope` and the cell keys to the copies. A
malformed or outdated configuration is reported as a warning and shown as far as possible.

### Node views — `diagrams/<diagramId>/nodes/<id>.json`

`id`, `itemId`, `presentation` (qualified presentation ID), `parentId` (only when nested), `x`,
`y`, `width`, `height`, then `labels`, `style` and `extensions` when not empty. Coordinates are
relative to the parent view when there is one. Nesting is presentation only. `labels` keeps the
text moved by hand, as for edge views; its only key is `outside`, the text the presentation draws
outside the shape (a port's or a decision node's name), which moves as one block and follows its
node.

A node showing an item declared in `architect:references` may use the built-in
`org.architect:ForeignReference` presentation on a graphical diagram. This stores the
same node fields and the existing reference-table entry. Earlier application versions
do not recognize this presentation when they resolve the foreign item.

### Edge views — `diagrams/<diagramId>/edges/<id>.json`

`id`, `itemId`, `presentation`, `ends`, then `points` (when there are bend points), `hub` (for a
hub), `labels`, `style` and `extensions` when not empty. `labels` keeps the labels moved by hand,
by key, as their offset `{"x", "y"}` from where they are drawn by default: `label` for the line's
or hub's own label and `end0`, `end1`, … for the label at each end, by position in `ends` (a
reader refuses a key naming no end). A view whose labels are all where they are drawn by default
stores none, so files written before stay byte-identical. Each end is `{"viewId", "role"}` plus `memberId`
for an end of an identified ends role. An end may be attached to a node view or to another edge
view of the same diagram. A line has two ends, from the presentation's source role to its target
role; a hub (`"hub": {"x", "y"}`) has one spoke per end and no bend points.

### Style

`fillColor`, `lineColor`, `textColor` as in format 1, each only when set.

## 4. Ownership, membership and order

Items form one acyclic storage tree through `ownerId`. Memberships that are not ownership (a
message's enclosing fragment, a service's on-call team) are reference properties with declared
deletion and copy policies. An ordered item's group is declared by its stereotype: its owner, its
owner and containment role, or the target of a membership reference. Items of different
stereotypes share a group when they resolve to the same holder (a message enclosed by an operand
is ordered among the fragments the operand owns). Order keys are unique within a group
(`DUPLICATE_ORDER_KEY`).

## 5. Loading

`GenericReader.load` reads in stages and stops at the first failing stage with no snapshot, so
nothing is interpreted under a definition other than the pinned one:

1. **Manifest.** Missing (`MISSING_MANIFEST`), invalid, or a version other than 2
   (`UNSUPPORTED_FORMAT_VERSION`). A format-1 model is reported, not interpreted, and never
   modified; there is no conversion.
2. **Lock.** Missing (`MISSING_LOCK`), invalid (`INVALID_LOCK`), or not matching the manifest
   (`LOCK_MISMATCH`).
3. **Packages.** Each archive or directory is read with the package limits and checks of profile
   milestone 1 and must hash to its name (`PACKAGE_DIGEST_MISMATCH`); the lock is verified against
   the copies (`MISSING_PACKAGE`, `DIGEST_MISMATCH`, `LOCK_INCONSISTENT`). A copy the lock does not
   name is a warning (`UNLOCKED_PACKAGE`) and is never written. An archive must be a ZIP within the
   limits (`INVALID_ARCHIVE`, `PACKAGE_TOO_LARGE`, `FILE_TOO_LARGE`, `DUPLICATE_FILE`) and hold a
   bundled package (`UNEXPECTED_PACKAGE_ARCHIVE`); a package stored both ways is
   `DUPLICATE_PACKAGE`; a non-canonical archive is a `NON_CANONICAL` warning. Entry names are only
   keys of the package's file map, never file system paths. Nothing is taken from an installation,
   a cache or a newer bundled package.
4. **Environment.** The packages compile with the installed capabilities (`PROFILE_INVALID` and
   the compiler's codes otherwise).
5. **Records.** Items decode against the environment; an unknown stereotype (`UNKNOWN_STEREOTYPE`),
   property (`UNKNOWN_PROPERTY`) or field (`UNKNOWN_FIELD`) and a misshapen value
   (`INVALID_VALUE`) are errors at the file. Diagrams and views decode as in format 1
   (`ID_PATH_MISMATCH`, `DUPLICATE_ID`, `MISSING_DIAGRAM_METADATA`, `UNEXPECTED_FILE`,
   `SYMLINK_NOT_ALLOWED`, `GIT_CONFLICT_MARKERS`); non-canonical bytes are `NON_CANONICAL`
   warnings.

Any error makes the model read-only; raw files are preserved and unknown values are never
dropped. Validation (`SnapshotValidator`) is separate: the profile's conformance and rules for
every item, the root, order groups, and diagram types, presentations, nesting and edge ends for
diagrams and views.

## 6. Saving, locking and recovery

Locking, external-change detection, the journal and recovery are those of format 1
([format-v1.md §7](format-v1.md#7-saving-locking-and-recovery)). In addition:

- An ordinary edit writes only the changed record files; it never rewrites the manifest, the lock
  or a package file.
- Before writing, saves check the manifest and lock against the loaded baseline even when those
  files are unchanged locally. An external binding change must be reconciled before records can
  be saved under it.
- A change of the profile binding writes the new package copies, the lock and the manifest, deletes
  the package copies no longer locked (in either form), and writes the changed records, all in
  **one journaled transaction**. Recovery therefore completes or undoes the profile change and its record changes
  together.
- Upgrading to another version of the root profile is `ProfileMigration`: `ChangeProfile` plus a
  `MigrateRecords` mapping in one transaction, applied only when no record becomes invalid. A model
  pinned to a bundled version this Architect does not bundle (`UNKNOWN_BUNDLED_PACKAGE`, an
  unreleased development build's) can be read with `GenericReader.loadLegacy` only to migrate it
  (`LEGACY_BUNDLED_PACKAGE` warning); it is never edited under the legacy profile.
- The journal accepts the lock, package archive and package file paths besides record paths;
  pruning stops at `profiles/packages/`.
- A save refuses an item whose values its stereotype does not declare instead of dropping them.

## 7. Git

The merge driver (`architect git-setup`) is configured for the manifest, `profiles/lock.json`,
`elements/**` and `diagrams/**`. Format-2 records merge property by property and structured
members by `$id`; competing changes to one value, or two different lock changes, leave conflict
markers. Package copies are immutable and merge as ordinary files; a bundled package's archive
is binary and has the same bytes wherever it is written, so two branches adding it agree. Opening the merged model
validates it under its profile; a clean file merge is not evidence of a valid model.
`GenericMerge` merges whole snapshots, including the binding, and validates the result.
