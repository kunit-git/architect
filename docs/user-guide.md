# Architect user guide

Architect is a UML modeling application for class and component models that live in Git. This
guide covers installation, launching, everyday editing, component modeling and working with Git.
What is supported (and what is not) is listed in the [release notes](release.md).

## 1. Install and launch

Architect is one file, `architect.jar`, for Windows, macOS and Linux. Install a desktop-capable
**Java 25 runtime** (for example Eclipse Temurin 25 JRE or JDK) and check it:

```sh
java -version
```

Verify the download against its checksum file (`architect.jar.sha256`):

```sh
shasum -a 256 -c architect.jar.sha256            # macOS, Linux
certutil -hashfile architect.jar SHA256          # Windows: compare with the file's first word
```

Launch:

| What | Command |
| --- | --- |
| Desktop editor | `java -jar architect.jar` |
| Desktop editor with a model | `java -jar architect.jar open my-model` |
| Command-line help | `java -Djava.awt.headless=true -jar architect.jar --help` |

The JAR needs no installation, no network access and no other files; it may live in a read-only
directory. Preferences (window layout, recent models) are stored per user outside models:
`%APPDATA%\Architect`, `~/Library/Application Support/Architect` or `~/.config/architect`.
Updating means replacing the JAR.

### Command-line tools

All of these run without a display and never create Git commits. Exit codes: `0` success,
`1` problems found or failure, `2` usage error.

| Command | Purpose |
| --- | --- |
| `init <dir> [--name <name>]` | Create a model (also writes `.gitattributes` and `.gitignore`) |
| `validate <dir>` | Storage and model diagnostics; fails on errors |
| `check <dir>` | File layout, schema and canonical bytes; fails on errors or non-canonical files |
| `canonicalize <dir>` | Rewrite non-canonical files (journaled) |
| `recover <dir>` | Finish or undo an interrupted save |
| `export <dir> --diagram <id or name> --output <file.svg>` | Write a diagram as SVG |
| `mcp --model <dir> [--mode read-only\|read-write]` | Serve the model to an AI agent ([agent guide](agent-guide.md)) |

## 2. The sample project

`samples/shop` is a complete component model: interfaces, components that provide and require
them, a `Shop` component whose parts are wired by assembly and delegation connectors, and three
diagrams. Copy it somewhere and open it with **File › Open model…** (or
`java -jar architect.jar open shop`). It is a good place to try every feature below.

## 3. The window

| Area | Shortcut | Contents |
| --- | --- | --- |
| Containment tree | Alt+1 | Packages, elements and their members; diagrams under the element that owns them |
| Diagram tabs | Alt+6 | Open diagrams with their palette |
| Properties | Alt+2 | The selected item's properties; derived information (interfaces, connector kind) |
| Problems | Alt+3 | All findings: storage, structural and semantic, with filters |
| Usages | Alt+4 | Where the selected element is used |
| Agents | Alt+5 | AI agent access and activity |
| Documentation | Alt+7 | A larger editor for the selected item's documentation |
| Search | Alt+8, Ctrl+Shift+F | Scoped search in names and documentation |

Without a model, the diagram area offers **New model…** and **Open model…**; without an open
diagram, it explains how to open or create one. An empty diagram explains how to add elements.

## 4. Editing

Every edit is one undoable step (Ctrl+Z / Ctrl+Shift+Z; on Windows also Ctrl+Y) and is shared
by the tree, the diagrams, the property form and attached agents. **Save** (Ctrl+S) writes only
changed files.

- **Create** elements, relationships and diagrams from an element's context menu (Shift+F10 or
  right click) or the **Element** menu; on a diagram from the palette or **New on diagram**.
- **Rename** with F2; edit properties in the form (Enter or leaving a field applies it; invalid
  values are explained and kept for correction).
- **Documentation**: in the form, or in the Documentation view (Alt+7): Ctrl+Enter applies,
  Escape reverts; a draft is applied before saving or switching models. Diagram shapes show the
  first documentation line as a tooltip. A rejected draft stays attached to its original item
  until you apply or revert it, even if you select another item.
- **Cut, copy and paste** (Ctrl+X, Ctrl+C, Ctrl+V; Edit menu and context menus). In the tree,
  paste duplicates the copied elements, with everything they own, into the selected element (or
  the nearest owner that can hold them); after Cut it moves them. On a diagram, paste creates
  copies with shapes at the copied layout; **Paste as views** (Ctrl+Alt+V) shows the same
  elements instead. Element names are also put on the system clipboard as text.
- **Move** elements with drag and drop in the tree or **Move to…** (Ctrl+M); invalid moves are
  explained before anything changes.
- **Delete** (Delete) shows everything the deletion affects and asks first. On a diagram,
  Delete removes the shape only; Shift+Delete deletes the element from the model.
- **Find usages** (Alt+F7) lists references, the classes, components and ports that provide or
  require an interface, and the diagrams showing the element.
- **Search** (Ctrl+Shift+F): type text and press Enter. Choose the scope (whole model or the
  element selected when the search started), a kind, and whether to search documentation.
  Results update as the model changes; Enter opens a result.
- **Problems** (Alt+3) follow every edit. Filter by severity and category: *Storage* (file
  problems found when reading), *Structural* (integrity errors; edits may not add them) and
  *Semantic* (modeling issues you may resolve later). Enter opens the affected element.

Diagram mouse and keyboard controls are listed in [phase-4.md](phase-4.md#using-the-diagram-editor).

## 5. Component modeling

| To model | Do |
| --- | --- |
| A component provides an interface | **New relationship › Interface realization to…** from the component, or the palette's *Interface realization* from the component to the interface |
| A component requires an interface | **New relationship › Usage (required interface) to…**, or the palette's *Usage (requires)* |
| A port | Palette *Port*, then click on a component shape (the port is created on its boundary); or select the component and choose **New port…** in the diagram context menu; or **New › Port…** in the tree |
| What a port offers | Set its type: an interface (provided), or a class/component (whatever that type provides and requires) |
| Parts | Components owned by a component (create them under it in the tree, or drag them inside) |
| Connectors | Palette *Connector* between two shapes inside a component, or **New relationship › Connector to…** |

Provided and required interfaces are derived: the property form shows them under **Provides**
and **Requires** for classes, components and ports. A connector between the component's own
port and a part (or a part's port) is a **delegation**; between two parts (or their ports) an
**assembly**. Connectors outside one component's structure are refused with an explanation;
interfaces that do not fit are reported as warnings (`CONNECTOR_INTERFACE_MISMATCH`).

Ports stay on their component's boundary: dragging a port slides it along the edge, moving a
component moves its ports, and resizing keeps each port on its side. Balls (provided) and
sockets (required) are drawn outside the port; an assembly whose ends fit shows a
ball-and-socket in the middle.

## 6. Working with Git

A model is a directory of small JSON files designed for Git. Use any Git client for history:
Architect never merges, rebases, pulls or pushes by itself. It reviews changes by element,
resolves conflicts by element, and stages and commits model files when you ask. Git 2.30 or
later must be on the `PATH` for the Git features (or named by the `ARCHITECT_GIT` variable);
everything else works without it.

1. **Start**: `java -jar architect.jar init my-model`, then `git init`, `git add -A` and
   commit. `init` writes `.gitattributes` (LF line endings for model files) and `.gitignore`
   (the local lock, save journal and merge drafts).
2. **Branch and edit**: create a branch, edit in Architect, **Save**. Typical edits change few
   files: a rename one file, a new element one file, a moved shape one file.
3. **Review by element**: the **Review** view (Alt+0, *Model › Review changes*) compares the
   model as it is now — including unsaved edits — with `HEAD` or any revision you type (a
   branch, tag or commit). It lists added, deleted and changed elements with each changed
   property (old → new, references by name), marks moves, renames and reorders, and lists
   diagram changes separately. Enter shows the element. From the command line:
   `architect review my-model` (HEAD to the files on disk), `architect review my-model main
   feature`, or `architect diff old-copy new-copy`; add `--json` for tools.
4. **Status and commit**: the **Git** view (Alt+9) shows the branch, an operation in progress
   and every changed file with the element or diagram it stores (Enter shows it). Files outside
   the model are listed apart. **Stage model changes** stages only model files; **Commit…**
   shows exactly the files the commit will contain and refuses if that list changed meanwhile.
   Unsaved edits are not on disk: save first, or commit without them. `architect git-status
   my-model` prints the same.
5. **Merge or rebase** with Git as usual. Independent edits merge cleanly.
   *Optional:* `architect git-setup my-model` installs a field-level merge driver for this
   repository only (`.git/config` and `.git/info/attributes`; nothing tracked or global;
   `--remove` undoes it). With it, edits to different properties of one element merge even
   when they are adjacent lines (for example a rename and a visibility change).
6. **Conflicts**: when Git stops with conflicts, opening the model (or the banner, if it is
   open) offers **Resolve conflicts…**. The resolver reads base, ours and theirs from Git's
   commits and says what they are — in a merge *ours* is your branch; in a rebase *ours* is the
   upstream branch and *theirs* is your commit being replayed. Each row is one conflicting
   property (or a whole element or diagram, for delete-versus-edit) with the three values;
   choose with **O**, **T**, **B** or enter a new value with **V**. After each decision the merged
   model is validated; findings the merge itself caused are marked `[merge]`.
   **Apply and stage** writes the model (the previous files are copied to
   `.architect-local/merge/backup/`) and stages it; then commit (Git view) or run `git rebase
   --continue`. **Save draft** keeps your decisions for later; **Cancel** changes nothing.
   Headless: `architect conflicts my-model` lists them; `architect resolve my-model --choices
   decisions.json` or `--take ours|theirs|base` applies them.
7. **Validate after every merge**: `architect validate my-model`. A clean text merge can still
   produce an invalid model (a containment cycle, a reference to an element deleted on the
   other branch, a broken connector). Such a model opens for repair; the Problems view lists
   what to fix. `architect merge base ours theirs --output merged` merges three copies of a
   model directly and fails on conflicts or such problems.
8. **While Architect is open**: when files change on disk (for example after `git pull`), a
   banner offers **Reload**, which merges the disk changes with your unsaved edits record by
   record. Saving never overwrites files changed on disk.

### Continuous integration

Check every pull request that touches a model; the review step prints what changed by element
(a GitHub Actions example is in [ci/architect-review.yml](ci/architect-review.yml)):

```sh
java -Djava.awt.headless=true -jar architect.jar check my-model
java -Djava.awt.headless=true -jar architect.jar validate my-model
java -Djava.awt.headless=true -jar architect.jar review my-model origin/main HEAD
```

## 7. Recovery

Saves are journaled. If Architect or the computer stops during a save, the next open offers to
recover (or run `java -jar architect.jar recover my-model`): the save is either completed or
undone, never half applied. If a save fails while editing, editing is blocked until you recover;
**Save a copy…** keeps your unsaved work in another directory.
