# Architect

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="architect-desktop/src/main/resources/dev/architect/desktop/brand/architect-logo-light.svg">
  <img alt="Architect logo" src="architect-desktop/src/main/resources/dev/architect/desktop/brand/architect-logo.svg" width="400">
</picture>

A portable Java UML modeling application. Phase 0 (technical prototype), Phase 1 (native
storage format, persistence library and merge proof), Phase 2 (headless domain model,
command engine and save/reload lifecycle), Phase 2A (MCP server for AI agents, read-only and
read-write), Phase 3 (desktop shell, containment tree, property editors and agent access
controls), Phase 4 (diagram framework and class diagram editor), Phase 5 (component
modeling and the first usable release) and Phase 6 (semantic review, three-way merge and Git
integration) are implemented; Phase 7 (broader UML and interchange) is under way, with use case
modeling, profiles (stereotypes with tagged values), package, deployment, activity, state
machine, sequence and object diagrams and XMI 2.5.1 import and export as its slices.
The roadmap is in [ARCHITECT_PLAN.md](ARCHITECT_PLAN.md); evidence and remaining gates are in
[docs/phase-0.md](docs/phase-0.md), [docs/phase-1.md](docs/phase-1.md),
[docs/phase-2.md](docs/phase-2.md), [docs/phase-2a.md](docs/phase-2a.md),
[docs/phase-3.md](docs/phase-3.md), [docs/phase-4.md](docs/phase-4.md),
[docs/phase-5.md](docs/phase-5.md), [docs/phase-6.md](docs/phase-6.md) and
[docs/phase-7.md](docs/phase-7.md).
The profile architecture (UML, SysML 2 and BPMN as bundled profiles, custom file-defined
profiles) is planned in [PLAN_PROFILE.md](PLAN_PROFILE.md); milestone 0's design baseline and
open questions are in [docs/profile-milestone-0.md](docs/profile-milestone-0.md). Milestone 1
(profile contracts, compiler, lock resolution, rules, notation and recipes, with the
`profile validate` and `profile inspect` commands) is in
[docs/profile-milestone-1.md](docs/profile-milestone-1.md); profile files are described in
[docs/profile-definition.md](docs/profile-definition.md) and an example is
[samples/profiles/services](samples/profiles/services). Milestone 2 (the generic model, native
format 2 with the profile pinned inside the model, descriptor-driven commands, transactions,
validation and semantic Git merge) is in [docs/profile-milestone-2.md](docs/profile-milestone-2.md)
and [docs/format-v2.md](docs/format-v2.md), with the sample model
[samples/services-landscape](samples/services-landscape). Milestone 3 (profile-driven desktop
window, palettes, forms and notation; shared SVG export; `init --profile` and `profile preview`;
MCP tools generated from the selected profile) is in
[docs/profile-milestone-3.md](docs/profile-milestone-3.md).

**Using Architect:** [user guide](docs/user-guide.md) (install, launch, editing, component
modeling, Git workflows), [agent setup guide](docs/agent-guide.md), [release notes with the
supported UML subset and known limitations](docs/release.md), and the sample project
[samples/shop](samples/shop).

## Build and run

Install a **JDK 25** (the build is tested with Eclipse Temurin 25.0.4.1). The checked-in
Maven wrapper pins Maven 3.10.0 and verifies its distribution checksum. The first build
needs network access to Maven Central; subsequent builds can use the populated cache.

```sh
./mvnw verify
java -jar architect-cli/target/architect.jar
java -jar architect-cli/target/architect.jar open my-model
java -Djava.awt.headless=true -jar architect-cli/target/architect.jar --help
java -jar architect-cli/target/architect.jar --version
```

On Windows use `mvnw.cmd verify`. The application requires Java 25 or newer; GUI launch
requires `java.desktop` and a display. Distribute **only `architect.jar`** to run it:
Maven, a compiler, external libraries, native companion files, and network access are
not needed at runtime. The JAR may live in a read-only directory. Do not distribute
`original-architect.jar`, which is the intermediate unshaded artifact.

## Desktop editor

The desktop editor creates, opens and saves native models: a containment tree (with
diagrams under their owners), schema-aware property forms with reference pickers, problems
and usages views, undo/redo, filter, drag-and-drop moves and full keyboard access (shortcuts
in [docs/phase-3.md](docs/phase-3.md)). Every edit goes through the same command engine as the
headless API, so saves write only changed records and never create Git commits. Files changed
on disk (for example by `git pull`) are reported in a banner and merged on reload; conflicting
records are never overwritten silently.

The **Review** view compares the model, unsaved edits included, with any Git revision by
element: added, deleted and changed elements with each changed property, moves, renames and
diagram changes. The **Git** view lists changed files by element and stages and commits model
files explicitly. When a Git merge or rebase stops with conflicts, the conflict resolver shows
base, ours and theirs for each conflicting property, validates the result after every decision,
and writes and stages the resolved model; history operations stay with your Git client. The
same review and merge run headless (`diff`, `review`, `merge`, `conflicts`, `resolve`), and an
optional repository-local merge driver merges records field by field
([ADR 0007](docs/adr/0007-semantic-review-and-git.md)).

Diagrams open in tabs (Enter on a diagram in the tree). The class diagram editor draws
classes, interfaces, packages and their relationships in UML notation; shapes are created from
a palette or dragged in from the tree (their relationships to shapes already shown are drawn
too), moved, resized, aligned and snapped to a grid, and connectors are rerouted with bend
points. Every gesture is one undo step and writes only presentation records: moving a shape
changes one file. Tree, diagram and properties share one selection; Delete removes a view,
Shift+Delete deletes the element. Diagrams export as SVG or PNG. Mouse and keyboard controls
are in [docs/phase-4.md](docs/phase-4.md); design in
[ADR 0005](docs/adr/0005-diagram-framework.md).

Component diagrams add ports on component boundaries (they slide along the edge and move with
the component), provided and required interfaces (interface realizations and usages, derived
for ports from their type and drawn as balls and sockets), and assembly and delegation
connectors inside a component, with explicit validity rules ([ADR 0006](docs/adr/0006-component-modeling.md)).
Use case diagrams draw actors as stick figures and use cases as ellipses (with their extension
points) inside the component or class that is their subject, with «include» and «extend»
relationships ([ADR 0008](docs/adr/0008-broader-uml-and-interchange.md)). Profiles define
stereotypes with tagged values; applied stereotypes are shown as «keywords» and `{tag=value}`
compartments, and stored beside the element so that stereotyping never rewrites it. Package
diagrams show nested packages and their «import», «access» and «merge» relationships; deployment
diagrams show nodes, devices and execution environments as boxes, artifacts deployed to them and
the communication paths between them; activity diagrams show actions, decisions, forks and object
nodes connected by guarded flows in the swimlanes of the objects, classes, components and actors
that execute them; state machine diagrams show states with their entry,
do and exit behaviors, composite states, pseudostates and `trigger [guard] / effect` transitions;
sequence diagrams show lifelines exchanging calls, replies, create and delete messages, with
activation bars and alt, opt and loop fragments laid out from the order of the messages; object
diagrams show instances of classes with their slot values and the links between them, and
objects dropped on a sequence diagram become its lifelines.
Cut/copy/paste, scoped search (Ctrl+Shift+F), a documentation view (Alt+7) and one problems
view for storage, structural and semantic findings complete the editor. Models exchange with other
UML tools as OMG XMI 2.5.1: imports are reviewed with a report of everything not imported as is,
re-imports update the same elements, and exports are deterministic.

Window size, split positions and recent models are per-user preferences stored outside
models (`%APPDATA%\Architect`, `~/Library/Application Support/Architect` or
`~/.config/architect`; override with `-Darchitect.config.dir=<dir>`).

## Native models (headless)

A model is a directory of canonical JSON records designed for Git: one file per item,
diagram and diagram view, named by UUID, plus a pinned copy of the Architect profile that defines
its language (UML is the bundled profile `org.architect.uml`). The normative rules are in
[docs/format-v2.md](docs/format-v2.md); models of the earlier
[format 1](docs/format-v1.md) are reported as `UNSUPPORTED_FORMAT_VERSION` and never changed.

```sh
java -jar architect.jar init my-model --name "Shop"   # new UML model with .gitattributes/.gitignore
java -jar architect.jar validate my-model             # storage + structural diagnostics
java -jar architect.jar check my-model                # layout, schema and canonical bytes
java -jar architect.jar canonicalize my-model         # rewrite non-canonical files (journaled)
java -jar architect.jar recover my-model              # finish or undo an interrupted save
java -jar architect.jar export my-model --diagram "Overview" --output overview.svg
```

Exit codes: `0` success, `1` diagnostics or operation failure, `2` usage error. These
commands never load the desktop toolkit and never commit to Git. Use `check` and
`validate` in CI after merges: a clean Git merge can still produce, for example, a
containment cycle. Models are edited in the desktop editor or through the headless Java API
(`Session` in `architect-commands`, see below). A sample model is in [samples/shop](samples/shop).

## Editing API (headless)

`dev.architect.commands.generic.Session` opens a model directory with its writer lock and edits
it through typed edits (`CreateItem`, `SetValue`, `MoveItem`, `CreateConnection`,
`DuplicateItems`, `DeleteItems`, and for diagrams `CreateDiagram`, `AddNode`, `AddEdge`,
`PlaceNode`, `SetBounds`, `SetRoute`, `RunRecipe`, …) that work for every profile. Each `execute`
call is one atomic, undoable transaction; a transaction that fails or would add a structural
finding changes nothing. `save()` writes only changed records through the journaled storage
transaction and never commits to Git; it refuses to overwrite files changed on disk, which
`reload()` merges record by record with unsaved edits. Rules, copy/delete semantics and recovery
are in [ADR 0003](docs/adr/0003-domain-model-and-command-engine.md) and
[ADR 0014](docs/adr/0014-language-runtime-services.md).

## MCP server for AI agents

```sh
java -jar architect-cli/target/architect.jar mcp --model my-model                    # read-only
java -jar architect-cli/target/architect.jar mcp --model my-model --mode read-write
```

The bundled MCP server (protocol 2025-11-25) lets an external agent inspect, search, validate
and preview changes to one model, and in read-write mode apply change sets (including diagram
layout: adding, moving, resizing, routing and styling views), undo its own change sets and
save. Read-only serves verified disk snapshots without taking the model lock;
read-write takes the lock like the desktop and refuses to start if the model is open there.
Stdout is reserved for protocol messages.

To let agents work on the model open in the desktop (including unsaved edits, with their edits
in the same undo history), use **Model › Agent access…**: it starts a loopback-only endpoint,
issues a per-client credential with a read-only or read/write grant, shows connection
instructions, and lists every agent call. Modes can be changed or revoked at any time.

Tools, change-set operations, error codes, client configuration and workflows:
[docs/mcp.md](docs/mcp.md). Design: [ADR 0004](docs/adr/0004-mcp-server.md). Status:
[Phase 2A](docs/phase-2a.md).

## Development and tests

```sh
./mvnw verify                         # formatting, unit/integration tests, coverage
./mvnw spotless:apply                 # Google Java Format 1.28.0
java -cp architect-cli/target/architect.jar scripts/PackagedSmoke.java
java -cp architect-cli/target/architect.jar scripts/PackagedSmoke.java --ui target/ui-smoke.png
python3 scripts/reproducible-build.py # two clean builds; compare release JAR bytes
```

The smoke harness is development-only and needs JDK 25. Its GUI mode requires a real
display, keyboard automation access (Accessibility on macOS), and screen-capture access
for the optional screenshot. Linux CI uses Xvfb. It tests the exact release JAR: the
MCP HTTP endpoint on a live session, then a keyboard-only editor workflow (create a package from the
context menu, F2 rename, save, exit) whose saved files it verifies.

The desktop benchmark is opt-in and writes `architect-desktop/target/desktop-benchmark.md`
([last results](docs/desktop-benchmark.md)):

```sh
./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=DesktopBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

The diagram benchmark (drag frames and commits on a 200-shape diagram) is opt-in too and writes
`architect-desktop/target/diagram-benchmark.md` ([last results](docs/diagram-benchmark.md)):

```sh
./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=DiagramBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

The storage and edit benchmarks measure UML models on the profile runtime, are opt-in too, and
write `architect-profile-uml/target/storage-benchmark.md` and `edit-benchmark.md`
([last results](docs/storage-benchmark.md), [edit](docs/edit-benchmark.md)):

```sh
./mvnw -pl architect-profile-uml -am test -Djacoco.skip=true -Dtest='StorageBenchmark,EditBenchmark' \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

Regenerate golden files only for a deliberate format change, then review the diff:
`./mvnw -pl architect-storage -am test -Dtest=GenericStoreTest -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.updateGoldenV2=$PWD/architect-storage/src/test/resources/golden-v2/services`
(the XMI goldens: `-Dtest=XmiGoldenTest -Darchitect.updateXmi=…` in `architect-interchange-uml`).
The Git tests need `git` on the `PATH`; they isolate themselves from user and system Git
configuration. `ModuleBoundariesTest` (architect-cli) fails the build when a generic module
depends on a language module or declares UML records.

JUnit tests are beside their modules. `*Test` runs in Surefire and `*IT` runs after
packaging in Failsafe. Keep tests isolated and deterministic; cover requirements and
failure outcomes rather than implementation details. Every implemented feature must
update [the traceability matrix](docs/requirements.md). Test dependencies are excluded
from the application JAR. Reports appear under each module's `target/surefire-reports`,
`target/failsafe-reports`, and `target/site/jacoco`.

CI builds on Windows, macOS, and Linux, and separately downloads one Linux-built JAR
for the platform smoke matrix. Required CI jobs must be configured in repository
branch protection by a repository administrator. No CI execution is claimed by the
local build. See [architecture decisions](docs/adr/0001-foundations.md),
[dependency review](docs/dependencies.md), and [performance targets](docs/performance.md).
