# ADR 0007: Semantic review, three-way merge and Git integration

Status: proposed with the Phase 6 implementation; subject to owner review at the Phase 6 exit
gate. Date: 2026-10-22.

## Context

Phase 1 showed that one-file-per-record keeps ordinary Git merges clean for most independent
changes, and listed what it leaves to Phase 6 ([format v1](../format-v1.md)):
adjacent fields of one record conflict textually, delete/edit decisions need a person, and
three kinds of clean-but-invalid merges (ownership cycle, generalization cycle, dangling
reference) are caught only by validation. Users also need to review a branch by element rather
than by JSON line, and a repository status that says which elements changed.

The plan ([architecture](../architecture.md), Phase 6 and section 3) requires a pure,
headless merge service over supplied directories, a conflict model that never selects a winner
silently, explanations of base/ours/theirs, a resolver that preserves every input when cancelled
or failing, a Git library chosen through a compatibility assessment, staging and commits only
with explicit file lists, and delegating history-changing operations to external Git while the
lifecycle is incomplete.

## Decisions

### 1. Compare and merge by record field, on the canonical JSON

The unit of comparison is a **record field** of the canonical encoding (`RecordCodec`), not a
Java property or a text line:

- Every record (manifest, element, diagram, node, edge) is flattened to an ordered map of field
  paths: `name`, `ownerId`, `order`, `ends[1].multiplicity`, `style.fillColor`,
  `extensions["vendor:key"].nested`. The ID is identity, not a field. Bend point lists and other
  arrays are one value (merging points one by one produces nonsense routes).
- The three-way rule per record, then per field: equal on both sides, or changed on one side
  only, merges; changed differently on both sides is a conflict.
- A merged field map is decoded strictly by the same codec that reads files. A combination that
  is not a valid record becomes an `INVALID_COMBINATION` conflict rather than a guess.

Rejected: comparing `ElementProperties` (it deliberately excludes owner, order and extensions,
which must merge too); merging text lines (the Phase 1 problem); a structural JSON diff library
(no new runtime dependency is needed for flat records).

Consequence: every kind present and future is covered without per-kind merge code, and the
merged files are byte-identical to what the editor writes.

### 2. A typed conflict model; nothing is chosen silently

| Kind | When | Choices |
| --- | --- | --- |
| `PROPERTY` | Same field changed differently | base, ours, theirs, or a new value |
| `OWNER` | Competing moves (`ownerId`) | same |
| `ORDER` | Competing positions in an ordered list (`order`) | same |
| `DELETE_EDIT` | One side deleted a record the other changed | base, ours, theirs (whole record) |
| `DIAGRAM_DELETE_EDIT` | One side deleted a diagram; the other changed it **or any of its views** | the side's diagram with all its views |
| `ADD_ADD` | Same new ID with different content | whole record |
| `INVALID_COMBINATION` | Field merges decode to an invalid record | whole record |

Each `Conflict` carries the three values (raw JSON and display text with references shown by
name), a stable ID (`<record path>#<field>`), a label, and the affected elements. A merge with
conflicts produces **no** model until every conflict has a `Resolution`; incomplete, unknown or
invalid decisions are rejected without a partial result.

Grouping a diagram with its views is deliberate: keeping a moved node of a deleted diagram, or
deleting a diagram whose new node the other side added, are the same decision.

### 3. Validate the merged model and mark what the merge introduced

`MergeResult.resolve` runs the full validator on the merged snapshot and reports, separately,
findings that neither input had. This is how semantic conflicts invisible per record surface
(two moves forming a cycle, a new reference to an element deleted on the other side, a broken
connector). The CLI `merge` exits 1 and the resolver asks for explicit consent before applying
an invalid result; the user then repairs it by editing, as after a clean Git merge.

Rejected: auto-repair (for example deleting dangling relationships), which would be a silent
decision.

### 4. Installed Git through its command line (no Java Git library)

Compatibility assessment:

| Criterion | Installed `git` (chosen) | JGit 7.x |
| --- | --- | --- |
| Single-JAR, no native parts | Yes: no dependency at all | Yes, but ~3 MB plus transitive dependencies to inventory |
| Same behaviour as the user's own client (config, attributes, hooks, credential helpers, LFS, worktrees, sparse checkout, `merge.conflictStyle`) | Exactly the same program | Partial: no hooks by default, no LFS, differences in attributes and newer index formats |
| Merge/rebase state written by the user's client (`MERGE_HEAD`, `REBASE_HEAD`, `rebase-merge/`) | Read with the same plumbing that wrote it | Must interpret the other implementation's state files |
| Stable machine-readable output | Plumbing and `--porcelain=v2 -z`, documented as stable | API |
| Offline core features | Git is optional: modeling, validation, `diff` and `merge` of directories work without it | Same |
| Risk | Git must be installed (≥ 2.30); output parsing | Divergence from the user's client; license and update burden |

Architect already requires users to use Git for collaboration (section 1 of the plan), and the
tests run the real installed Git. The adapter (`Git`) runs without a shell, with argument lists,
`--literal-pathspecs`, `-z` output, `GIT_TERMINAL_PROMPT=0`, a timeout, and
`GIT_OPTIONAL_LOCKS=0` for status. It refuses Git older than 2.30. `ARCHITECT_GIT` names another
executable. Revisions are read with `ls-tree` and `cat-file --batch` into a temporary directory
outside the model and loaded by the normal reader, so a commit's model is checked exactly like a
working copy.

### 5. Resolution of a stopped Git operation reads the three commits, not the work tree

`ConflictSession` derives base/ours/theirs from Git's state and explains them:

| Operation | Base | Ours | Theirs |
| --- | --- | --- | --- |
| merge | `merge-base HEAD MERGE_HEAD` | your branch (HEAD) | the incoming branch (`MERGE_HEAD`) |
| rebase | parent of `REBASE_HEAD` | upstream with the commits replayed so far (HEAD) | your commit being replayed |
| cherry-pick | parent of the picked commit | your branch | the picked commit |
| revert | the reverted commit | your branch | its parent |

The rebase row is the classic surprise ("ours" is upstream), so every surface shows these
labels, not just the words. Octopus merges and criss-cross bases beyond Git's first merge base
are not interpreted; the user resolves them in Git.

Because inputs come from commits, a cancelled or failed resolution cannot lose them. Applying:

1. refuses if the three revisions changed since the conflicts were read, or if model files have
   local changes that are not part of the operation (they would be replaced);
2. copies the work tree's model files to `.architect-local/merge/backup/`;
3. writes the resolved model with `ModelStore.replace`, one journaled storage transaction that
   also replaces unreadable files (conflict markers) and deletes records the result does not
   have; files outside the record layout are untouched;
4. stages the written, deleted and previously unmerged model paths (`git add -A -- …`).

Finishing the operation (commit, or `rebase --continue`) stays with the user. Decisions can be
saved as a draft in `.architect-local/merge/draft.json`, keyed by the three commit IDs, and are
ignored for any other revisions.

### 6. Staging and commits: explicit, exact, model-scoped

The desktop stages only model files ("Stage"); other files of a mixed repository
are listed apart and never staged by Architect unless the user selects them. Inside a project
([ADR 0017](0017-projects.md)) the scope is the project: all its models, its project file and its
library, whichever models are open (docs/projects.md, Git). A commit shows the exact staged path list and
is refused if the index changed since it was shown, if conflicts remain, or during a rebase,
cherry-pick or revert (continue those in Git). Hooks run as usual. A commit never includes
unsaved editor state: the user saves first or commits without it.

### 7. Optional field-level merge driver, repository-local only

`architect git-setup <model>` configures a Git merge driver (`merge-driver %O %A %B %L %P`)
in the repository's `.git/config` and `.git/info/attributes` for the model's record files
(`git-setup <project>`: every `models/*/` folder and the project file, which the driver merges
by model). Installing for several models of one repository keeps each one's patterns.
Nothing global, nothing tracked, no hooks; `--remove` undoes it. The driver merges one record
field by field (Decision 1), so a rename and a visibility change of one class merge cleanly.
On a real conflict it writes the whole record from both sides (and base) between conflict
markers and fails, so the model stays read-only exactly as without the driver. Deletions and
additions of files stay Git's decision. Collaborators without the driver get Git's line merge,
which is safe, only more conflict-prone.

Rejected: shipping `merge=architect` in the model's tracked `.gitattributes` (it would refer to
a driver that may not be configured, and changes every collaborator's behaviour silently).

### 8. Desktop coordination

- A conflicted model cannot be opened (unchanged since Phase 1). Opening offers **Resolve
  conflicts…**; after applying, the resolved model opens.
- If a merge stops while the model is open, the external-change banner offers the resolver.
  The model is closed first; unsaved edits can be saved as a copy.
- The **Review** view compares the in-memory state (including unsaved edits) with a revision
  (default HEAD) and follows every edit; the **Git** view lists changed files with the element
  each stores and navigates to it.
- Git calls run on the event thread; they are short plumbing commands. Long histories or slow
  file systems may make this noticeable (see "Limitations").

## Limitations

- Ordered lists merge by order key: concurrent inserts at one position merge and are flagged
  `DUPLICATE_ORDER_KEY` (Phase 1); a competing reorder of one member is an `ORDER` conflict. There
  is no list-level reorder detection beyond that.
- Bend point lists are atomic values.
- Octopus merges and multiple merge bases use Git's first merge base or are left to Git.
- History-changing operations (merge, rebase, checkout, pull, push, stash) are not run by
  Architect; the external-change watcher reloads after them.
- Git operations in the desktop are synchronous.

## Consequences

- No new runtime dependency; the release JAR inventory is unchanged.
- Semantic diff/merge are pure functions over snapshots, usable by the CLI, desktop, CI and,
  later, MCP tools.
- `ModelStore.replace` is a new storage entry point; it uses the existing journal and lock.
