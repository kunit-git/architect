# Architect

A portable Java UML modeling application. Phase 0 (technical prototype), Phase 1 (native
storage format, persistence library and merge proof), Phase 2 (headless domain model,
command engine and save/reload lifecycle) and Phase 3 (desktop shell, containment tree and
property editors) are implemented. The roadmap is in [ARCHITECT_PLAN.md](ARCHITECT_PLAN.md);
evidence and remaining gates are in [docs/phase-0.md](docs/phase-0.md),
[docs/phase-1.md](docs/phase-1.md), [docs/phase-2.md](docs/phase-2.md) and
[docs/phase-3.md](docs/phase-3.md).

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
records are never overwritten silently. Graphical diagram editing arrives in Phase 4.

Window size, split positions and recent models are per-user preferences stored outside
models (`%APPDATA%\Architect`, `~/Library/Application Support/Architect` or
`~/.config/architect`; override with `-Darchitect.config.dir=<dir>`).

## Native models (headless)

A model is a directory of canonical JSON records designed for Git: one file per element,
diagram and diagram view, named by UUID. The normative rules are in
[docs/format-v1.md](docs/format-v1.md) (format version 1, draft until the Phase 1 exit
gate is accepted).

```sh
java -jar architect.jar init my-model --name "Shop"   # new model with .gitattributes/.gitignore
java -jar architect.jar validate my-model             # storage + structural diagnostics
java -jar architect.jar check my-model                # layout, schema and canonical bytes
java -jar architect.jar canonicalize my-model         # rewrite non-canonical files (journaled)
java -jar architect.jar recover my-model              # finish or undo an interrupted save
```

Exit codes: `0` success, `1` diagnostics or operation failure, `2` usage error. These
commands never load the desktop toolkit and never commit to Git. Use `check` and
`validate` in CI after merges: a clean Git merge can still produce, for example, a
containment cycle. Models are edited in the desktop editor or through the headless Java API
(`ModelSession` in `architect-commands`, see below).
A sample model is in
[architect-storage/src/test/resources/golden/orders](architect-storage/src/test/resources/golden/orders).

## Editing API (headless)

`ModelSession` opens a model directory with its writer lock and edits it through typed
commands (`CreateElement`, `Rename`, `SetProperty`, `Move`, `ChangeEnd`, `Duplicate`,
`Delete`, …). Each `execute` call is one atomic, undoable transaction; a transaction that
fails or would add a structural error changes nothing. `save()` writes only changed records
through the journaled storage transaction and never commits to Git; it refuses to overwrite
files changed on disk, which `reload()` merges record by record with unsaved edits. Rules,
copy/delete semantics and recovery are in [ADR 0003](docs/adr/0003-domain-model-and-command-engine.md);
an example is in [docs/phase-2.md](docs/phase-2.md).

## MCP transport prototype

```sh
java -jar architect-cli/target/architect.jar mcp --prototype
```

This starts a read-only stdio server for the bundled sample. Only `get_model_info`
is exposed. No filesystem path, access-mode switch, or model-editing tool is accepted.
Stdout is reserved for MCP JSON-RPC messages. Example client launch configuration:

```json
{
  "mcpServers": {
    "architect-prototype": {
      "command": "java",
      "args": ["-jar", "/absolute/path/architect.jar", "mcp", "--prototype"]
    }
  }
}
```

The Phase 0 desktop attachment (a Streamable HTTP endpoint serving the disposable sample)
was removed from the window together with the sample in Phase 3. Its transport code
(`LocalAttachment`: loopback only, random bearer credential, Host/Origin checks) remains
tested headlessly; desktop MCP controls on the real model arrive with Phase 2A.

Compatibility baseline: Java MCP SDK 2.1.0 / MCP 2025-11-25. SDK clients and a raw HTTP
security harness are tested. A real external agent-client acceptance run is pending.
Production `mcp --model … --mode …` commands belong to Phase 2A.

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
prototype HTTP transport, then a keyboard-only editor workflow (create a package from the
context menu, F2 rename, save, exit) whose saved files it verifies.

The desktop benchmark is opt-in and writes `architect-desktop/target/desktop-benchmark.md`
([last results](docs/desktop-benchmark.md)):

```sh
./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=DesktopBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

The storage benchmark is opt-in and writes `architect-git/target/storage-benchmark.md`:

```sh
./mvnw -pl architect-git -am test -Djacoco.skip=true -Dtest=StorageBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

The edit benchmark is opt-in too and writes `architect-commands/target/edit-benchmark.md`
([last results](docs/edit-benchmark.md)):

```sh
./mvnw -pl architect-commands -am test -Djacoco.skip=true -Dtest=EditBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

Regenerate golden files only for a deliberate format change, then review the diff:
`./mvnw -pl architect-storage -am test -Dtest=GoldenFilesTest -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.updateGolden=$PWD/architect-storage/src/test/resources/golden/orders`.
The Git scenario suite needs `git` on the `PATH`; it isolates itself from user and system
Git configuration.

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
