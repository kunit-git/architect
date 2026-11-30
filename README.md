# Architect

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="architect-desktop/src/main/resources/dev/architect/desktop/brand/architect-logo-light.svg">
  <img alt="Architect logo" src="architect-desktop/src/main/resources/dev/architect/desktop/brand/architect-logo.svg" width="400">
</picture>

A portable Java modeling application with a desktop editor, command-line tools and an MCP
server for AI agents. UML 2.5.1 is bundled as a profile, with fourteen diagram families,
standard libraries and XMI/diagram interchange. Custom file-defined profiles use the same
editing, validation, storage and rendering runtime.

Models use canonical JSON records and pinned profile packages designed for Git. Desktop and
agents share atomic commands, undo/redo, validation and journaled saves. Semantic review and
merge explain changes by model element.

- [User guide](docs/user-guide.md) and [sample models](samples/README.md)
- [Agent setup](docs/agent-guide.md) and [MCP reference](docs/mcp.md)
- [Documentation index](docs/README.md), [architecture](docs/architecture.md) and
  [profile definitions](docs/profile-definition.md)
- [Release information](docs/release.md)

Architect was built using [Claude Code](https://claude.com/product/claude-code) and [Codex](https://openai.com/codex/).

## License

Architect's own code is licensed under the [Apache License 2.0](LICENSE).
The [model-library sources and notices](third-party/sysml-model-libraries/README.md)
and the [runtime dependency inventory](docs/dependencies.md) identify the terms for bundled material.
Sample profiles carry their own license declarations.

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

`./mvnw -Prelease verify` builds and tests everything, then writes the release package
`bin/architect-<version>.zip` (the JAR with its checksum, this README, `LICENSE`, `third-party/`, `docs/` and `samples/`)
and its `.sha256`. Pause IDE auto-builds while it runs: an IDE compiling into `target/`
races `clean` and can put its own class files into the JAR.

## Development and tests

```sh
./mvnw verify                         # formatting, unit/integration tests, coverage
./mvnw spotless:apply                 # Google Java Format 1.28.0
java -cp architect-cli/target/architect.jar scripts/PackagedSmoke.java
java -cp architect-cli/target/architect.jar scripts/PackagedSmoke.java --ui target/ui-smoke.png
./mvnw -Prelease verify               # tests, then bin/architect-<version>.zip and .sha256
./mvnw clean install -DskipTests -Darchitect.buildTime=reproducible
./mvnw clean verify artifact:compare -DskipTests -Darchitect.buildTime=reproducible
                                      # reproducibility: rebuild and compare with the reference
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
