# ADR 0001: Phase 0 technical foundations

Date: 2026-10-20. Status: selected for the technical prototype; storage granularity,
UML validity rules and support commitments remain subject to the plan's exit gates.

## Runtime, build and packaging

Use Java 25 LTS, Maven 3.10.0 via checksum-pinned Wrapper 3.3.4, JUnit Jupiter 5.13.4,
Surefire/Failsafe, JaCoCo 0.8.14, and Spotless with Google Java Format 1.28.0.
Builds require Java 25 (no preview features). Compiler target is 25; the same artifact
runs with a compatible desktop-capable runtime. Pin the reference CI JDK patch to
Temurin 25.0.4.1 and review updates deliberately.

A Maven reactor provides the eleven module boundaries in the plan. Internal libraries
point inward toward `architect-model`. `architect-cli` is the composition/packaging
root and depends on the desktop module, but dispatches CLI and MCP before GUI loading.
Core model, commands, storage and validation do not depend on Swing. Empty modules
are explicit boundaries, not placeholder feature implementations. `architect-testkit`
is a development module and is not shipped.

The Shade plugin packages runtime dependencies and service providers. Multi-release
metadata is retained; signatures and module descriptors invalidated by shading are
excluded. Per-dependency notices are embedded under `META-INF/architect/licenses`.
Fixed archive timestamps and dependency versions support byte reproducibility.
Force JAR recreation before shading so an incremental build cannot re-shade its
previous fat JAR and change the archive contents.
No user state is written inside or alongside the JAR. The prototype writes no model
or preference files; later phases must locate those separately.

## Desktop toolkit

Use Swing and Java2D: included in Java, keyboard/accessibility infrastructure, no
per-platform JavaFX native artifacts, and no browser runtime. Prototype tree, property
form, scrolling and zoom before implementing rich diagrams. Domain objects contain
no toolkit types. A Swing UI stays on its event dispatch thread; HTTP start/stop runs
in a SwingWorker. The prototype's synchronized immutable snapshots allow the MCP
adapter to see unsaved sample edits without reading Swing controls or a second model.
This is not the production command queue or undo architecture.

## Metamodel comparison

| Criterion | Eclipse UML2 / EMF | Custom typed subset |
| --- | --- | --- |
| Coverage | Established UML 2.x metamodel, generated APIs and ecosystem | Only explicitly implemented UML constructs |
| Licensing | EPL-2.0 project; redistributed EMF/UML components need notice/source review | Architect code uses Apache-2.0. Bundled third-party material carries its upstream terms. |
| Dependencies | EMF resources/Ecore plus UML packages and standalone registry setup | Java records/sealed types and small explicit dependencies |
| API complexity | EObject/resource lifecycle, generated interfaces, reflective metadata | Product-specific types and explicit invariants |
| Stable IDs | Adapt resource/XMI identity to immutable native UUIDs | UUID is primary identity from inception |
| Persistence adapter | Map EMF ownership/references into canonical per-record JSON, preserving invariants | Direct mapping to the planned canonical format |
| Editing adapter | Reconcile EMF editing/notifications with transactions and undo | Implement transactions and integrity checks ourselves |
| Risk/cost | Broad semantics, but substantial adapter and dependency surface for MVP | Lower initial adapter cost; own semantic correctness and future interchange |

Decision: custom **typed** subset, not arbitrary property bags. Keep the fixture types
explicitly provisional. Phase 2 owns the real types, structural rules, indexes and
command engine. Revisit Eclipse UML2 as an interchange adapter in Phase 7 rather than
letting XMI/resource behavior define the native Git format. This is a documented API
assessment, not a completed UML2 integration or performance benchmark.

Primary references: [Eclipse UML2 project](https://projects.eclipse.org/projects/modeling.uml2),
[standalone setup](https://help.eclipse.org/latest/rtopic/org.eclipse.ocl.doc/help/Standalone.html).

## Storage, identity and granularity

Select strict JSON text, immutable UUID identity, semantic ownership stored on the
child, and separate semantic/presentation IDs. Prototype one semantic record per file,
UUID prefix sharding, and separate diagram node/edge records. Names and ownership paths
must not determine filenames. No global element list in the manifest.

The plan's UTF-8/LF, canonical ordering/decimals/defaults, extension preservation and
no-op-save rules are mandatory inputs to Phase 1. They are **not implemented** by the
Phase 0 TSV sample loader, which only exercises bundled resources. Do not label that
fixture a version 1 model. Phase 1 must compare file counts, branch conflicts,
round-trip bytes, and interrupted-save recovery before freezing the format.

## MCP baseline and transport evidence

Pin Java SDK **2.1.0**, whose stable protocol baseline is **2025-11-25**. The newer
2026-07-28 protocol has a 2.2.0-M1 SDK implementation; prefer the stable SDK for this
prototype and re-evaluate at Phase 2A. The SDK manages lifecycle, schemas and protocol
errors. Do not write a competing JSON-RPC implementation.

Use SDK stdio and Servlet Streamable HTTP transports with embedded pure-Java Jetty
12.1.14 (EE10). No Spring container or external server is needed. The HTTP prototype
requires a per-enable bearer credential and exact Host/Origin matching, binds only
IPv4 loopback, and has a 64 KiB request limit. Only the six-record sample is exposed.
There is no read/write mode until the real command and persistence services exist.

SDK 2.1.0's session sweeper creates a private scheduler whose thread survives
`closeGracefully()` in the packaged shutdown test. Disable `sessionSweepInterval`
for this disposable spike; sessions remain until client DELETE or endpoint shutdown.
The endpoint is unsuitable for long-running/unbounded client use until a bounded
session lifecycle is verified in Phase 2A. Do not suppress the process-exit test or
add `System.exit` to hide leaked background threads.

Evidence: SDK client negotiation/discovery/call over packaged stdio and HTTP, direct
forged-tool rejection, malformed arguments, Host/Origin/auth checks, desktop-live
read and clean shutdown. External-agent client acceptance is still pending.

Primary references: [SDK releases](https://github.com/modelcontextprotocol/java-sdk/releases),
[SDK server APIs](https://java.sdk.modelcontextprotocol.io/latest/server/),
[pinned transport specification](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports).
