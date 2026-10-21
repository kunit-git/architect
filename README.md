# Architect

A portable Java UML modeling application. Phase 0 (technical prototype), Phase 1 (native
storage format, persistence library and merge proof) and Phase 2 (headless domain model,
command engine and save/reload lifecycle) are implemented. The roadmap is in
[ARCHITECT_PLAN.md](ARCHITECT_PLAN.md); evidence and remaining gates are in
[docs/phase-0.md](docs/phase-0.md), [docs/phase-1.md](docs/phase-1.md) and
[docs/phase-2.md](docs/phase-2.md).

## Build and run

Install a **JDK 25** (the build is tested with Eclipse Temurin 25.0.4.1). The checked-in
Maven wrapper pins Maven 3.10.0 and verifies its distribution checksum. The first build
needs network access to Maven Central; subsequent builds can use the populated cache.

```sh
./mvnw verify
java -jar architect-cli/target/architect.jar
java -Djava.awt.headless=true -jar architect-cli/target/architect.jar --help
java -jar architect-cli/target/architect.jar --version
```

On Windows use `mvnw.cmd verify`. The application requires Java 25 or newer; GUI launch
requires `java.desktop` and a display. Distribute **only `architect.jar`** to run it:
Maven, a compiler, external libraries, native companion files, and network access are
not needed at runtime. The JAR may live in a read-only directory. Do not distribute
`original-architect.jar`, which is the intermediate unshaded artifact.

The shell contains a sample containment tree, property rename form, and zoomable
Java2D diagram. Its state is disposable: **the desktop UI does not open or save native
models yet** (Phase 3). Closing the window discards changes. The diagram's members and
association are illustrative notation, not semantic model records.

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
containment cycle. Models are edited through the headless Java API (`ModelSession` in
`architect-commands`, see below) until the desktop editor arrives in Phase 3.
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

For the desktop sample, click **Enable read-only MCP attachment**. Use the displayed
Streamable HTTP URL and `Authorization: Bearer …` header in a compatible client.
The endpoint binds only to `127.0.0.1` on an automatically allocated port and reads the
same in-memory session, including unsaved sample renames. The credential is random,
kept in memory, and displayed only in the trusted local UI. Disable the endpoint to
revoke it; re-enabling creates a new credential. Absent Origin headers are accepted;
present Origins and Host headers must match the bound address and port exactly.
Do not share screenshots of enabled connection details.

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
for the optional screenshot. Linux CI uses Xvfb. It tests the exact release JAR,
keyboard rename, zoom, authenticated desktop attachment, revocation, and shutdown.
The screenshot is taken only after credentials have been revoked and cleared.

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
