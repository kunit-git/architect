---
name: run-architect
description: Build, run, launch, drive and screenshot the Architect desktop editor (Swing) and CLI — open a model, open diagrams/tables/matrices from the tree, click buttons and menus, toggle matrix cells, answer dialogs, read table contents, take PNG screenshots. Use to confirm a desktop or CLI change works in the real app.
---

# Run Architect

Architect is one fat JAR (`architect-cli/target/architect.jar`): no arguments opens the
Swing desktop editor, subcommands are the CLI. The agent path is **`Drive.java`**, a
single-file Java driver that starts the editor *inside its own JVM* and executes line
commands (tree, tabs, table, cell, button, menu, dialog, ss…). Screenshots are painted from
the Swing component tree, so they need no screen-capture or Accessibility permission.

All paths below are relative to the repo root. Verified on macOS (Darwin, JDK 25.0.4.1).

## Prerequisites

JDK 25 on `PATH` (`java -version` → 25). Maven comes from `./mvnw`; with a populated
`~/.m2` it builds offline (`-o`).

## Build

```sh
./mvnw -o -q install -DskipTests -Djacoco.skip=true -pl architect-cli -am   # ~10 s incremental
```

If you changed Java sources, run `./mvnw -o -q spotless:apply -pl <module>` first: the
build fails on formatting.

## Run (agent path): the driver

1. Make a throwaway model inside a project (never drive `samples/` in place; the editor
   saves into the model directory on `menu File/Save`). The desktop opens models only from
   projects: a model folder outside one gets an "import into a project" dialog instead.

```sh
S=<scratch dir>; J=architect-cli/target/architect.jar
# a bundled sample, imported into a project (the model is then $S/p/models/shop) …
java -jar $J project init $S/p
java -jar $J project import $S/p samples/shop
# … or a SysML v1 model with requirements, blocks, Satisfy links,
#   a Requirements table and a Satisfy matrix
java -jar $J project init $S/p   # skip if the project exists already
java -jar $J project new $S/p --name Vehicle --profile org.architect.sysml1
java -cp $J .claude/skills/run-architect/Seed.java $S/p/models/vehicle
java -jar $J validate $S/p/models/vehicle # 0 error(s), 0 warning(s)
```

2. Drive it with a script file (or pipe the same lines into stdin):

```sh
cat > $S/flow.txt <<EOF
expand
tree
open Satisfaction
table
cell 0 2
cell 0 1
buttons
dialog OK
menu Edit/Undo
table
ss $S/matrix.png
tab Requirements
table
ss $S/table.png
quit
EOF
java -cp $J .claude/skills/run-architect/Drive.java $S/p/models/vehicle $S/flow.txt 2>&1 | grep -v WARNING
```

Output echoes each command (`> cell 0 2`) followed by its result; `table` prints rows as
`| a | b |`; `ss` prints `wrote <abs path>`. **Read the PNG** to check it.

Commands (full list in the `Drive.java` header):

| Command | Does |
|---|---|
| `tree` / `expand` | print visible tree rows (`Name  —  Type`) / expand all |
| `select NAME` / `open NAME` | select / double-click a tree row (exact name first, else contains) — `open` opens diagrams, tables, matrices |
| `tabs` / `tab TEXT` | list (selected marked `*`) / switch editor tabs |
| `table` | dump the largest visible JTable (table editor, matrix — column 0 is row labels) |
| `cell R C` | select cell and press Space (toggles a matrix relationship) |
| `editcell R C` | start editing a cell, as a double-click does (then `ss` shows the editor) |
| `click R C` / `rownum R` | select one cell / click a table's `#` row number (whole row); prints the selection |
| `popup R C` / `pick TEXT` | right-click a cell (`C` = `#` for the row number) and print the context menu / choose an item of it |
| `button TEXT` / `menu File/Save` | press by text or tooltip / menu path |
| `windows` / `buttons` / `dialog OK` / `type TEXT` | inspect and answer modal dialogs |
| `text` / `edit OLD => NEW` | print / edit the visible text view (`\n` for a line break); then `button Apply` |
| `status` | status-bar texts (rejections and "Created …" messages land here) |
| `ss FILE` / `ssall PREFIX` | paint main window / every window (dialogs too) to PNG |
| `wait MS` / `quit` | sleep / exit **without saving** |

## Run (human path)

```sh
java -jar architect-cli/target/architect.jar open <model-dir>
```

A window opens; nothing is scriptable. `scripts/PackagedSmoke.java --ui` exists but uses
real keyboard automation and `screencapture`, which need macOS Accessibility and
Screen-Recording permissions an agent session does not have.

## CLI checks (no window)

```sh
java -jar $J validate $S/p/models/vehicle
java -jar $J export $S/p/models/vehicle --diagram Requirements --output $S/req.csv   # tables/matrices → CSV
java -jar $J export $S/p/models/shop --diagram Checkout --output $S/checkout.svg     # diagrams → SVG
```

## Test

```sh
./mvnw -o -q install                                      # everything, ~minutes
./mvnw -o -q test -pl architect-desktop -Dtest=ViewEditorsTest -Djacoco.skip=true
```

## Gotchas

- **Pass a model folder inside a project** (`$S/p/models/<name>`) to open it directly. Passing
  the project folder opens the project with no model (its models are in the **Project** tab of
  the primary panel); a folder outside a project shows the import dialog (`windows`/`buttons`).

- **Opening a model opens its first diagram/view in a tab** (here the Requirements table),
  so `tabs` shows one before any `open`. Only the root's children are visible at launch:
  `expand` before `select`/`open` of anything deeper. (`.architect-local/` holds the lock,
  the save journal — staged files and backups for recovering an interrupted save — and any saved
  merge-resolution draft; do not delete it while a save is pending recovery or a draft is wanted.)
- **Tree rows open on double-click only** — there is no Enter binding. `open` synthesizes a
  double-click; `select` alone does not open anything.
- **Text views** are created from **Model › New Element…**: `select` the owner, then
  `menu Model/New Element…`, `type Text view`, `dialog OK`, `type <name>`, `dialog OK`.
  A SysML v2 model to try it on: `project new $S/p --name Cars --profile org.architect.sysml2`,
  then `import $S/p/models/cars <file.sysml> --format sysml-text`.
- **Names collide**: "Requirements" is contained in "Vehicle requirements". `select`/`open`
  try the exact name (text before `  —  `) first; use exact names.
- **Key presses and clicks are dispatched asynchronously** (`invokeLater`) because a modal
  dialog (e.g. "Delete Relationship") runs a nested event loop; a synchronous dispatch would
  hang the driver. After a command that may open a dialog, run `windows` / `buttons`.
- **Confirm dialogs say OK/Cancel**, not Yes/No.
- **Nothing is saved** unless you `menu File/Save`; each run of the same model starts from
  disk. A matrix cell that you emptied in one run is full again in the next.
- **Screenshots have a black band at the top**: `Frame.paint` does not draw the native title
  bar. Content below is exact.
- `screencapture` fails in agent sessions ("could not create image from display"), and
  there is no `timeout` binary on macOS — hence the in-process painting.
- `--enable-native-access`/`sun.misc.Unsafe` **WARNING** lines on stderr are noise; filter them
  with `grep -v WARNING`.

## Troubleshooting

- `error: no tree row X (try expand)` → the row is collapsed; run `expand` first.
- `error: no dialog showing` → the action did not open one (e.g. toggling an *empty*
  matrix cell creates the relationship without asking; only deleting asks).
- Driver prints `ready:` but `table` says `no table showing` → the active tab is a diagram
  canvas; `tab` to the table/matrix.
