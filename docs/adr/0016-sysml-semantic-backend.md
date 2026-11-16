# ADR 0016: SysML 2 semantic backend

Status: accepted on 2026-11-15. The owner answered Q2 (keep the SysML 2.0 / KerML 1.0 baseline)
and Q3 (development and CI may download the checksum-pinned Pilot `2026-04` as a test-only oracle).
The hands-on fixture run (§Evidence) is part of the oracle suite. Date: 2026-10-27.
Unfinished work: [SysML roadmap](../roadmap.md#sysml-2-and-kerml).

Update 2026-11-15: [ADR 0018](0018-kerml-engine-and-text-notation.md) refines this decision. KerML
becomes its own bundled profile with an engine module, the capability of item 2 is renamed
`org.architect.kerml.semantics/1`, the libraries of item 3 are generated from the `.kpar` sources
by the engine's parser (not from the XMI, item 1), and JSON interchange is dropped from item 4.

Update 2026-11-08: the bundled profile was written as a native package rather than generated
one-to-one from the XMI (decision item 1). It folds KerML memberships and owned specializations
into ownership, containment roles and references ([SysML design](../sysml-design.md)). The
backend, library and interchange items below still apply to that representation. The profile is now
`org.architect.sysml2`; SysML 1.7 is bundled alongside as `org.architect.sysml1`, derived from UML,
which this ADR does not concern.

## Context

SysML 2.0 is built on KerML 1.0, not on UML. A complete SysML profile needs KerML semantics:
qualified-name resolution through memberships and imports, implicit specialization from the
standard libraries, redefinition and subsetting, inherited and derived features, and the 258
KerML and 365 SysML metamodel constraints ([inventory](../standards/inventory/summary.md)). It
also needs the pinned standard libraries (3 KerML and 7 SysML `.kpar` packages) and file
interchange: textual notation, the JSON schema, XMI and project interchange (`.kpar`). Profile JSON
alone does not supply this; the comparison below evaluates reuse against an in-house backend.

## Candidates

| Candidate | Licence | Shape | Fit |
| --- | --- | --- | --- |
| SysML v2 Pilot Implementation, release `2026-04` | EPL-2.0 | Java 21 bytecode; Xtext/EMF; distributed as a 130 MB Jupyter-kernel JAR (27,127 classes) | Reference implementation used by the OMG submission team; headless entry point `SysMLInteractive` (load library, parse, validate) |
| SysON (Obeo) | EPL-2.0 | Web application on Sirius Web (server + browser client) | Architecture mismatch: Architect is one portable desktop/headless JAR |
| MontiCore SysML v2 (RWTH) | MontiCore 3-Level License (level 2 BSD-3-based) | Java textual-notation parser and symbol tables (MontiCore generator) | Parser-centred; would still need KerML semantics and libraries; licence needs legal review |
| In-house | Architect's | KerML/SysML stereotypes generated from the pinned `KerML.xmi`/`SysML.xmi`, resolution and constraints as capabilities, a textual-notation reader/writer | Fits ADR 0011–0015; largest build effort |

## Evidence

### Static inspection of the Pilot release (done)

- `jupyter-sysml-kernel-0.59.0-all.jar`, SHA-256 `7d6f1f2d…01efbaf`, Build-Jdk-Spec 21. Its
  main class is the Jupyter kernel; `org.omg.sysml.interactive.SysMLInteractive` exposes
  `loadLibrary`, `process`, `parse`, `validate` and `resolve`.
- Bundled dependencies include Xtext (3,709 classes), PlantUML (2,884), Eclipse JDT (2,678),
  Guava, ICU4J, JNA with 26 native libraries for several platforms, Eclipse UML2, M2M, OCL,
  OSGi/Felix, JFace, Eclipse debug, and a Jupyter/ZeroMQ/OkHttp/Swagger client stack. Architect's
  release today is a single JAR with no native companion files and a reviewed dependency
  inventory ([dependencies.md](../dependencies.md)); embedding this would multiply its size
  roughly tenfold and bring native code and licences (PlantUML's among them) that need review.
- Release cadence: monthly. Releases after `2026-04` bundle `1.1.0-dev`/`2.1.0-dev` libraries
  that track the next OMG revision; `2026-04` is the last on the formal 1.0.0/2.0.0 libraries.
  Pinning a reused backend therefore means either freezing on an old release or following an
  unreleased standard (question Q2).

### Findings in the pinned OMG artifacts (done)

The published SysML 2.0 `.kpar` files are not fully self-consistent, which any backend must
handle with a diagnostic, not a crash:

- `Systems-Library.kpar`'s `.meta.json` indexes `AnalysisCases` as `AnalysisCase.sysml`; the
  archive contains `AnalysisCases.sysml`.
- `Requirement-Derivation-Domain-Library.kpar` indexes `RequirementsDerivation.sysml`; the
  archive contains `RequirementDerivation.sysml`.
- `Systems-Library.kpar` contains macOS `.DS_Store` and `__MACOSX/` entries.

The inventory records the two index rows with status `artifact-defect`.

### Hands-on fixture run (done 2026-11-16)

Run on macOS (JDK 25.0.4.1, Apple silicon) with the pinned `2026-04` release, twice in fresh
JVMs, as [scripts/sysml-study](../../scripts/sysml-study/README.md) describes:

- Library load 1.4 s; OMG's vehicle example 2.6 s (8,196 elements); the four small fixtures
  4–43 ms each. Peak resident memory 1.2 GB; 157 MB of heap after garbage collection.
- The library's element IDs are stable across runs (the digest of the library supertypes the
  fixtures use is identical); the IDs of model elements processed from text are random per run.
- No AWT or Swing class is loaded headlessly.
- The library folder must be passed as an absolute path ending in a slash: a relative one fails
  on the spaces in its folder names.
- The Pilot reports 7 errors in the normative vehicle example (four "Must reference an
  occurrence", two "Subject must be first parameter", one inaccessible feature), does not report
  the specialization cycle in `invalid.sysml`, and does not check units (Architect reports
  `velocity = 0 [m]` at line 1264 as a unit mismatch).

Q3 was answered on 2026-11-15; the comparison is now the oracle suite of ADR 0018 phase 8
(`PilotOracleTest`). The harness and fixtures are committed in
[scripts/sysml-study](../../scripts/sysml-study/README.md): OMG's vehicle example plus fixtures
for redefinition and subsetting, a three-end connection, flows and allocations, actions, states,
a requirement over quantities and units, a view definition, and an invalid model. The run records
library load time, per-fixture time and issues, peak memory, whether element IDs are identical
across two JVM runs, and whether AWT or native libraries load headlessly.

## Decision

**Build the SysML semantic backend in-house, and use the Pilot Implementation as a
development-time test oracle only.**

1. The SysML profile's stereotypes, properties and abstract syntax constraints are generated
   from the pinned `KerML.xmi` and `SysML.xmi` into Architect descriptors (ADR 0012), then audited
   against the specification text. Generation is a starting point, not evidence of completeness
   (see the [verification contract](../architecture.md#verification-contract)).
2. KerML name resolution, implicit specialization, redefinition, subsetting and derived features
   are an Architect capability (`org.architect.sysml.kerml-resolution`, ADR 0014) operating on
   generic items, with results cached by snapshot revision and environment digest.
3. The standard libraries are loaded from the pinned `.kpar` files into read-only library items
   (ADR 0011 §7), with library element IDs taken from the published artifacts where present and
   otherwise derived deterministically from the library and qualified name.
4. Textual notation, JSON and XMI readers and writers are interchange capabilities in Architect.
5. Test suites compare Architect's resolution and diagnostics with the Pilot's on the shared
   fixtures. The Pilot is never on the runtime class path and never shipped.

### Why

- **Packaging and distribution.** Architect ships one JAR with no native companion files and a
  reviewed dependency list. The Pilot brings 130 MB, native libraries, an OSGi/Jupyter stack and
  several licences, for which the owner has not decided distribution terms.
- **Representation.** The Pilot's EMF model is a second mutable model beside Architect's items;
  every edit, undo, merge and validation would need synchronization in both directions, which
  ADR 0011 rules out for facades.
- **Standard version control.** The Pilot follows the in-progress revision; Architect must pin
  SysML 2.0/KerML 1.0 and change baseline only by an explicit decision.
- **Independent evidence.** Using the reference implementation as an oracle gives the
  independent check that self-round-trip tests cannot (see the [verification contract](../architecture.md#verification-contract)).

### What would change this decision

If the hands-on run shows deterministic IDs, clean headless behaviour and acceptable cost, and
the owner accepts EPL-2.0 plus the transitive licences and the size, the Pilot could be
reconsidered as an embedded interchange parser (textual notation only) behind the interchange
capability contract. The semantic model would still be Architect's items.

## Consequences

- The SysML provider carries substantial unfinished work: KerML semantics over the 82
  KerML and 93 SysML metaclasses, their 623 constraints and the library resolution. Estimates
  must come from the inventories, not from the size of the profile JSON.
- A development-only download (the Pilot release, pinned by checksum) is needed for the oracle
  suite; whether CI may fetch it from GitHub releases is question Q3.
- The kpar loader must diagnose index/archive mismatches and ignore platform junk entries, with
  the two published defects as fixtures.
