# Release information

The build version is currently `0.1.1-SNAPSHOT`, a patch update to 0.1.0; the
[changelog](changelog.md) lists what changed. This page describes the repository's shipped
capabilities; it is not a claim that a final release or standards certification has occurred.

## Artifacts

| Artifact | Purpose |
| --- | --- |
| `architect.jar` | Desktop editor, CLI and MCP server for every supported platform |
| `architect.jar.sha256` | Checksum written by the `release` Maven profile |
| `bin/architect-<version>.zip` | The release build packages the JAR, its checksum, README, `LICENSE`, `third-party/`, `docs/` and `samples/`, and writes a `.sha256` beside the ZIP |
| [Samples](../samples/README.md) | UML model, independent services profile and derived UML profile |
| [User guide](user-guide.md), [agent guide](agent-guide.md), [MCP reference](mcp.md) | User and integration documentation |

Distribute `architect.jar`, not `original-architect.jar`. CI builds and smoke-tests the packaged
artifact; the reproducibility job rebuilds cleanly and incrementally and compares every module
artifact with `artifact:compare`. Builds record their time for Help ▸ About; the reproducibility
job pins it with `-Darchitect.buildTime=reproducible` (pass the same flag when comparing builds
locally). The
[dependency inventory](dependencies.md) documents bundled libraries and notices.

## Bundled profile releases

Models pin the exact bundled profile they were saved with. To keep them opening, each profile
module (`architect-profile-uml`, `-sysml1`, `-kerml`, `-sysml2`) keeps every released version as a frozen
archive in `src/main/resources/dev/architect/profile/<name>/released/`, listed in `index.txt`.
`<Name>ReleasesTest` fails when the package content differs from the released archive of its
version. To change a bundled profile:

1. Raise `packageVersion` in its `profile.json` and the profile class's `VERSION`, and the
   dependency version in profiles depending on it (SysML v1 and `samples/profiles/uml-services`
   on UML, SysML v2 on KerML).
2. Freeze it: `./mvnw test -pl architect-profile-<name> -Dtest=<Name>ReleasesTest
   -Darchitect.freezeBundled=true`, and commit the new archive and index line. Never edit or remove
   an existing one.
3. Rebundle the UML fixtures (`-Dtest=UmlSamplesTest -Darchitect.updateFixtures=true`).

The first frozen versions are UML, SysML v1 and SysML v2 1.1.0 and KerML 1.0.0. Models saved by development builds
before them pin unreleased UML, SysML v1 or SysML v2 `1.0.0` packages that are not retained; KerML's
`1.0.0` archive is retained.

## Runtime requirements

- Java **25 or newer**; the desktop editor needs a desktop-capable runtime (`java.desktop`) and a
  display. Headless commands (`validate`, `check`, `export`, `diff`, `merge`, `mcp`, …) run with
  `-Djava.awt.headless=true` and never load the desktop toolkit.
- Optional: Git 2.30 or later for the review, conflict resolution and commit features;
  modeling, validation and directory `diff`/`merge` work without it.
- Supported platforms: Windows 11 x64, macOS 15 (arm64 and x64), Ubuntu 24.04 x64. The same JAR
  runs on all of them; no native libraries, installer, launcher script or network access.
- Verified offline: `scripts/verify-artifact.py` runs the JAR from a read-only directory whose
  path contains spaces and Unicode, with an empty home directory, no Maven cache, no
  `CLASSPATH` and all HTTP(S) traffic sent to an unreachable proxy, and creates, validates,
  checks and exports models.

## Implemented capabilities

- UML modeling through the generic profile runtime, with class, object, package, component,
  composite structure, deployment, profile, use case, activity, state machine, sequence,
  communication, interaction overview and timing diagrams.
- SysML v1 modeling, derived from UML, with the block definition, internal block, parametric,
  requirements, package, use case, activity, sequence and state machine diagrams.
- SysML v2 modeling with the general, interconnection, action flow, state transition and
  sequence views; UML and SysML v2 sequence diagrams share one layout.
- Profile-driven tree/property editing, palettes, recipes, constraints, shared diagram
  rendering/export, connector routing and stored label positions.
- UML primitive types and standard-profile libraries; independent file-defined profiles and
  a derived UML services example.
- Native format 2 with pinned profile content, offline opening, atomic edits, undo/redo,
  journaled saves, semantic Git review and merge.
- Read-only and read/write MCP access through stdio or an authenticated desktop endpoint.
- UML XMI 2.5.1 and diagram interchange, staged import with reports, stable re-import identity
  and deterministic export. Independent Enterprise Architect fixtures exercise supported
  inputs; this is not blanket compatibility with every producer/version.

Use the [standards inventory](standards/README.md) and [UML design](uml-design.md) for exact
representation choices and evidence. Metamodel coverage totals alone do not establish full
notation, interchange or vendor conformance.

## Boundaries and limitations

- The [SysML design](sysml-design.md) describes the supported SysML 1 and SysML 2 views.
  [ADR 0018](adr/0018-kerml-engine-and-text-notation.md) records KerML library support,
  text editing and interchange. BPMN remains outside the bundled languages.
- Each model selects one root profile. Switching to an unrelated language requires an explicit
  conversion, which is not offered. Format-1 models are rejected without modification.
- Architect models behavior and provides no execution or simulation engine.
- XMI imports report unsupported constructs and extensions. Re-import never deletes elements
  missing from the file. Independently importing the same source on two branches can create
  duplicate external identities; import on one branch and merge that work.
- Git history operations remain in the user's Git client. Desktop Git calls may pause large
  repositories; bend-point lists merge as one value and complex merge topology stays with Git.
- Save journals cover process-crash recovery. Windows has no directory-flush power-loss
  guarantee; broader real-filesystem durability qualification remains open.
- Screen-reader, high-DPI and external pilot/client qualification remain open.

Release qualification must use current cross-platform CI, packaged-artifact, reproducibility
and performance evidence. Historical benchmark reports retain their original environments.
