# Native model format, version 1

Status: **draft for the Phase 1 exit gate.** The normative rules below are implemented by
`architect-storage` (parser, canonical writer, reader, journaled saves) and
`architect-validation` (structural/semantic checks). The format is not frozen until the
Phase 1 exit gate is accepted; until then a change to these rules updates this document,
the golden files and the tests together.

The key words MUST, MUST NOT, SHOULD and MAY are normative.

## 1. Directory layout

```text
<model>/
  architect-model.json                      manifest
  elements/<id[0..1]>/<id>.json             one semantic element per file
  diagrams/<diagramId>/diagram.json         diagram metadata
  diagrams/<diagramId>/nodes/<viewId>.json  one node view per file
  diagrams/<diagramId>/edges/<viewId>.json  one edge view per file
  assets/<sha256>.<ext>                     optional binary attachments
  .architect-local/                         local only: lock, save journal (Git-ignored)
  .gitattributes                            written by `init`: LF for *.json
  .gitignore                                written by `init`: ignores .architect-local/
```

- `<id>` is the record's lowercase canonical UUID (`8-4-4-4-12` hex). Element files are
  sharded by the first two characters of the ID. The file name MUST equal the `id` field.
- Paths never contain names or package hierarchy. Renaming or moving an element rewrites
  only its own file.
- There is no global element index. Records are discovered from `elements/` and
  `diagrams/`; concurrent additions therefore never touch a shared file.
- Inside `elements/`, `diagrams/` and `assets/` every entry MUST match the layout above.
  Anything else (editor backups, `*.orig` merge leftovers, symbolic links, upper-case
  IDs, wrong shard) is an error, because silently ignoring a file there can lose data.
  Unknown entries at the model root are reported as warnings and otherwise ignored, so a
  model may live at a repository root beside `.git`, a README or build files.
- Asset file names are the lowercase SHA-256 of the content plus a lowercase extension
  (`[a-z0-9]{1,10}`); a hash mismatch is an error. No record references assets in v1.
- A record file larger than 1 MiB is rejected.

## 2. Canonical text

Every JSON file in the model MUST be byte-identical to the canonical writer's output for
the record it contains. `architect check` reports any other bytes as `NON_CANONICAL`;
`architect canonicalize` rewrites them through a journaled save.

1. UTF-8 without BOM. LF line endings. Exactly one terminal LF. No trailing whitespace.
2. Two-space indentation. Each object member and array element is on its own line;
   members use `"key": value`. Empty objects and arrays are written `{}` and `[]`.
3. Object keys appear in the schema order given in section 4. Extension maps (and every
   object nested inside an extension value) are sorted by Unicode code point.
4. Strings are escaped by one writer: `\"`, `\\`, `\b`, `\f`, `\n`, `\r`, `\t`, other
   U+0000–U+001F as `\u00xx` (lowercase hex). All other characters, including non-ASCII
   and `/`, are written literally. Unpaired surrogates are invalid.
5. Text is never Unicode-normalized; user-authored names and documentation are preserved
   exactly. `documentation` and `defaultValue` MUST NOT contain CR (use LF).
6. Numbers outside extensions are either integers (`formatVersion`) or geometry decimals:
   plain notation, no exponent, no leading `+`, no leading zeros, no trailing fractional
   zeros, no `-0`, at most two fractional digits, magnitude at most 1,000,000. NaN and
   infinity cannot be represented. Producers round to 0.01 using round-half-even.
7. No timestamps, authors, absolute paths, host names, UI selection, viewport, caches or
   last-opened state are stored in model files.

The parser is strict RFC 8259 JSON with these additions: duplicate keys, nesting deeper
than 64 levels, unknown fields, missing fields, wrong value types and invalid values are
errors. Git conflict markers are reported as `GIT_CONFLICT_MARKERS` rather than a generic
syntax error. Non-canonical but otherwise valid JSON (different key order, CRLF,
`10.0` instead of `10`) parses and is reported as a `NON_CANONICAL` warning.

### Absent values

Every field listed for a record type is always written; there are no omitted defaults.
"Nothing" has exactly one spelling per field:

| Field type | Absent value |
| --- | --- |
| optional reference (`typeId`, `returnTypeId`) | `null` |
| `defaultValue` | `null` (the empty string is a real default value) |
| relationship `name` | `""` (unnamed) |
| `documentation` | `""` |
| `extensions`, `style` | `{}` |
| `points` | `[]` |

Writing every field means an ordinary property edit is a one-line change, and adding a
value never rewrites a neighbouring line just to insert a comma.

### Field order and merge behaviour

Git's text merge reports a conflict when both sides change the same or *adjacent* lines,
and merges edits separated by at least one unchanged line (verified by the Phase 1 Git
suite). Field order is therefore chosen so that immutable fields separate the fields that
change most often: `ownerId` (moves) sits between `id` and `kind`, and `name` (renames)
follows `kind`. A move and a rename of the same element merge cleanly. Fields that remain
adjacent (for example `name` and `visibility`) conflict when both are edited on different
branches; Phase 6 semantic merge resolves such disjoint property edits.

## 3. Identity, ownership and ordering

- IDs are random (v4) UUIDs generated once; they never change and are never reused.
  IDs are unique across all elements, diagrams, views and association ends.
- Each element except the root stores exactly one `ownerId`. Children lists are derived,
  never stored. The containment tree is a projection of `ownerId`, not of directories.
- Relationships use the ownership policy in section 4 and refer to endpoints by ID.
- Ordered members (`Attribute`, `Operation`, `Parameter`) store an `order` key that is
  local to their owner. Keys are non-empty strings over `0-9A-Za-z` (compared by ASCII
  value) that do not end in `0`, so a key can always be generated between two others
  without touching siblings. Equal keys are legal (for example after two branches
  insert at the same position) and are broken by ID; the validator reports them as
  `DUPLICATE_ORDER_KEY` warnings. Rebalancing keys is an explicit operation because it
  rewrites many files.
- Unordered collections are not stored as lists in v1; association ends are a fixed,
  ordered pair.

## 4. Record schemas

Types: `uuid` (lowercase canonical UUID string), `uuid?` (uuid or `null`), `name`
(non-blank string without U+0000–U+001F or U+007F), `text` (string without CR),
`decimal` (section 2 rule 6), `visibility` (`public`, `protected`, `package`,
`private`), `multiplicity` (`L` or `L..U` where `L` is a non-negative integer and `U` is
an integer ≥ `L` or `*`; `L..L` is written `L`; examples `1`, `0..1`, `0..*`, `1..*`),
`order` (section 3), `extensions` (section 5).

### Manifest — `architect-model.json`

| Field | Type | Notes |
| --- | --- | --- |
| `format` | `"architect-model"` | file type marker |
| `formatVersion` | integer | `1`; a larger value opens read-only with no records interpreted |
| `modelId` | uuid | also the ID of the single `Model` element (the containment root) |

### Elements — `elements/xx/<id>.json`

All element records begin with `id`, then `ownerId` (absent only on `Model`), then
`order` (ordered kinds only), then `kind`, and end with `documentation` (text) and
`extensions`. The table lists the fields between `kind` and `documentation`, in order.

| `kind` | Fields after `kind` | Allowed owner kinds |
| --- | --- | --- |
| `Model` | `name` | none (root) |
| `Package` | `name`, `visibility` | Model, Package |
| `Class` | `name`, `visibility`, `isAbstract` (bool) | Model, Package, Component |
| `Interface` | `name`, `visibility` | Model, Package, Component |
| `PrimitiveType` | `name`, `visibility` | Model, Package |
| `Component` | `name`, `visibility`, `isAbstract` (bool) | Model, Package, Component |
| `Attribute` *(ordered)* | `name`, `visibility`, `typeId` (uuid?), `multiplicity`, `isStatic` (bool), `defaultValue` (text or `null`) | Class, Interface |
| `Operation` *(ordered)* | `name`, `visibility`, `returnTypeId` (uuid?), `isAbstract`, `isStatic` (bool) | Class, Interface |
| `Parameter` *(ordered)* | `name`, `direction` (`in`, `out`, `inout`), `typeId` (uuid?), `multiplicity` | Operation |
| `Port` | `name`, `visibility`, `typeId` (uuid?), `multiplicity` | Component |
| `Generalization` | `generalId` (uuid) | Class, Interface, Component (the specific classifier) |
| `InterfaceRealization` | `contractId` (uuid) | Class, Component (the implementing classifier) |
| `Dependency` | `name` (string, `""` = unnamed), `clientId`, `supplierId` (uuid) | Model, Package |
| `Association` | `name` (string), `ends` (array of exactly two end objects) | Model, Package |
| `Usage` | `supplierId` (uuid) | Class, Component (the client, which requires the interface) |
| `Connector` | `name` (string, `""` = unnamed), `sourceId`, `targetId` (uuid) | Component (whose internal structure it belongs to) |

Association end object fields, in order: `id` (uuid), `typeId` (uuid), `name` (string,
`""` = unnamed), `multiplicity`, `aggregation` (`none`, `shared`, `composite`),
`navigable` (bool).

Reference targets checked by the validator:

| Reference | Allowed target kinds |
| --- | --- |
| `typeId`, `returnTypeId` (Attribute, Operation, Parameter) | Class, Interface, Component, PrimitiveType |
| Port `typeId`, association end `typeId` | Class, Interface, Component |
| Generalization `generalId` | same kind as the owner |
| InterfaceRealization `contractId` | Interface |
| Dependency `clientId`, `supplierId` | Package, Class, Interface, PrimitiveType, Component, Attribute, Operation, Port |
| Usage `supplierId` | Interface |
| Connector `sourceId`, `targetId` | Component, Port; each MUST be a port of the owning component, a component it owns (a *part*) or a port of a part; the ends differ and are not both ports of the owner |

`Usage` and `Connector` were added to the draft in Phase 5 ([ADR 0006](adr/0006-component-modeling.md));
readers of earlier drafts report them as `UNKNOWN_KIND` and open such models read-only.
Provided and required interfaces are derived, never stored: a class or component provides the
contracts of its interface realizations and requires the suppliers of its usages (including
inherited ones), a port provides its interface type or what its class/component type provides
and requires, and a component also provides and requires what its ports do. A connector is a
*delegation* when one end is a port of its owner, otherwise an *assembly*.

### Diagrams — `diagrams/<id>/diagram.json`

Fields: `id`, `ownerId` (Model, Package, Class or Component), `kind` (`ClassDiagram`,
`ComponentDiagram`), `name`, `documentation`, `extensions`. A diagram is shown in the tree
under its owner. Deleting a diagram deletes its directory and never deletes elements.

### Node views — `diagrams/<diagramId>/nodes/<id>.json`

Fields: `id`, `elementId` (uuid of a Package, Class, Interface, PrimitiveType, Component
or Port), `x`, `y`, `width`, `height` (decimals; width and height > 0), `style`,
`extensions`. The owning diagram is the containing directory. An element may have any
number of views on any number of diagrams.

### Edge views — `diagrams/<diagramId>/edges/<id>.json`

Fields: `id`, `elementId` (uuid of a relationship), `sourceId`, `targetId` (node view IDs
in the same diagram), `points` (ordered bend points, each `{"x": decimal, "y": decimal}`),
`style`, `extensions`. Source/target follow the relationship direction: specific →
general, implementer → contract, client → supplier (dependencies and usages), association
end 0 → end 1, connector source → target (either direction is accepted for associations and
connectors).

### Style

`style` is an object whose keys are a subset of `fillColor`, `lineColor`, `textColor`,
written in that order, with values `#rrggbb` (lowercase hex). Styles are
theme-independent. Layout is never regenerated implicitly by opening or saving.

## 5. Extensions

`extensions` maps namespaced keys to arbitrary JSON values. A key is
`<namespace>:<name>` where the namespace is lowercase dot/hyphen-separated
(`[a-z0-9]+([.-][a-z0-9]+)*`, for example `com.example`) and the name is
`[A-Za-z0-9_.-]+`. Values are preserved as data: strings, booleans, `null`, arrays (order
preserved) and objects (keys re-sorted by code point). Numbers inside extensions keep
their original JSON spelling. Unknown extensions are always round-tripped unchanged.

## 6. Diagnostics

Every finding has a severity, a stable code, a model-relative path and the affected IDs.
`architect validate` fails on any error; `architect check` fails on any error or
`NON_CANONICAL` warning.

| Source | Errors | Warnings |
| --- | --- | --- |
| Reading (`check`, `validate`, opening) | `NOT_A_MODEL`, `MISSING_MANIFEST`, `UNSUPPORTED_FORMAT_VERSION`, `RECOVERY_PENDING`, `INVALID_JSON`, `GIT_CONFLICT_MARKERS`, `MISSING_FIELD`, `UNKNOWN_FIELD`, `INVALID_VALUE`, `UNKNOWN_KIND`, `ID_PATH_MISMATCH`, `UNEXPECTED_FILE`, `SYMLINK_NOT_ALLOWED`, `RECORD_TOO_LARGE`, `DUPLICATE_ID`, `MISSING_DIAGRAM_METADATA`, `ASSET_HASH_MISMATCH`, `IO_ERROR` | `NON_CANONICAL`, `UNEXPECTED_ENTRY` (model root) |
| Validation (`validate`) | `DUPLICATE_ID`, `MISSING_ROOT`, `MULTIPLE_ROOTS`, `MISSING_OWNER`, `INVALID_OWNER_KIND`, `OWNERSHIP_CYCLE`, `DANGLING_REFERENCE`, `INVALID_REFERENCE_KIND`, `GENERALIZATION_CYCLE`, `DUPLICATE_PARAMETER_NAME`, `VIEW_OF_MISSING_ELEMENT`, `INVALID_VIEW_KIND`, `EDGE_ENDPOINT_MISSING`, `EDGE_ENDPOINT_MISMATCH`, `CONNECTOR_END_OUT_OF_SCOPE`, `INVALID_CONNECTOR` | `DUPLICATE_ORDER_KEY`, `DUPLICATE_NAME` (same kind and name under one owner), `CONNECTOR_INTERFACE_MISMATCH`, `REDUNDANT_INTERFACE` |

Any reading error makes the model read-only; readable records stay available for
diagnosis. Validation errors do not block opening, because a merge result must be
editable in order to be repaired.

Validation codes are also classified for editing (see
[ADR 0003](adr/0003-domain-model-and-command-engine.md)): `GENERALIZATION_CYCLE`,
`DUPLICATE_PARAMETER_NAME`, `DUPLICATE_ORDER_KEY`, `DUPLICATE_NAME`,
`CONNECTOR_INTERFACE_MISMATCH` and `REDUNDANT_INTERFACE` are *semantic* and
never block an edit; all other validation codes are *structural*, and an edit that would
introduce a new structural finding is rejected. The classification does not change
severities or the CLI exit codes.

## 7. Saving, locking and recovery

- Opening a model for editing takes an exclusive lock on `.architect-local/lock`. A
  second writer fails with guidance; read-only loading needs no lock.
- Opening never writes model files. A save writes only records whose content changed and
  deletes only records that were removed; an unchanged model produces no writes.
- Before a save, every file it will replace or delete must still have the bytes that
  were loaded (SHA-256), and every file it will create must not exist. Otherwise the
  save fails with `EXTERNAL_CHANGE` before writing model files. These checks repeat
  after staging and before each replacement or deletion. An edit detected during
  application stops the save and retains the journal; earlier operations may already
  have been applied. The conflicting external bytes are preserved.
- Encoded records must pass the reader's schema, nesting-depth and 1 MiB limits before
  staging begins. This also applies to canonicalization; invalid initial model names
  are rejected before creating the directory.
- A failed journaled save invalidates the open store, even if automatic recovery
  succeeded. Close it, run recovery if necessary, and reopen to establish a new baseline.
  Closed stores reject all save and canonicalization calls, including no-ops.
- A save is a journaled transaction under `.architect-local/journal/<txid>/`:
  1. stage new bytes and back up current bytes, flushing each file;
  2. write and flush the temporary journal (operations, paths, old/new SHA-256),
     flush the staging/backup directories and transaction ancestors through the model
     root, then recheck target hashes;
  3. atomically rename the journal — this is the commit point — and flush its directory;
  4. atomically move each staged file over its target, delete removed files and prune
     empty record directories; flush affected directories and ancestors, deepest first;
  5. delete the transaction directory and flush the journal parent.
  Recovery uses the same target-directory barriers; restored backup bytes are flushed
  before replacement. Directory-flush failures propagate on Unix. The Windows Java
  provider cannot flush directory handles, so Windows currently has process-crash
  recovery but **no equivalent power-loss durability guarantee**.
- A model with any transaction directory is reported as `RECOVERY_PENDING` and cannot be
  opened for editing. `architect recover` (or `Journal.recover`) resolves it
  deterministically: an uncommitted transaction is discarded (the model is unchanged);
  a committed one is rolled forward; if staged bytes are damaged it is rolled back from
  backups. If a target holds bytes that are neither the old nor the new version (an
  external edit after the crash), recovery stops, changes nothing and keeps the journal.
- Recovery checks all transaction files and target ancestors for links or redirected
  paths before touching model records. Unsafe paths block recovery and preserve the
  journal. Duplicate view IDs across diagrams are reading errors, with both paths
  reported, rather than silently overwriting a snapshot entry.
- The lock coordinates Architect writers. A non-cooperating external writer can still
  race the final hash/path check and filesystem operation; callers must avoid editing
  or redirecting the model concurrently with save/recovery. These checks are not an
  operating-system sandbox against a hostile process.
- Saving never creates a Git commit.

## 8. Compatibility policy

- `formatVersion` changes only for changes that older readers would misinterpret.
  Readers reject records of a newer version: the model opens read-only and nothing is
  rewritten. Adding a field or a `kind` is a format version change.
- New versions are adopted only through an explicit, previewed migration that is
  committed separately from model edits. Upgrading Architect never migrates silently.
- Extensions are the supported way to attach tool-specific data without a format change.

## 9. Git configuration

`architect init` writes `.gitattributes` (`*.json text eol=lf`) and `.gitignore`
(`.architect-local/`). Architect never installs global Git configuration or hooks. Use
`java -jar architect.jar check <model>` and `validate <model>` in CI; optional local hooks
may run the same commands.
