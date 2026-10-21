# Requirements and test traceability

Status is implementation evidence, not an assertion that a whole plan phase is done.
P0 IDs cover this prototype. MVP IDs define the proposed scope for subsequent phases.

## Phase 0 functions

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P0-01 | A Java 25 checkout builds an executable artifact with bundled resources and no test libraries | `PackagedJarIT.standaloneJarLaunchesAndContainsResourcesAndNoTests`; CI build matrix |
| P0-02 | Help/version work headlessly; unsupported commands fail with exit code 2 | `ArchitectTest.helpVersionAndInvalidArgumentsHaveExplicitExitCodes`; packaged CLI tests |
| P0-03 | Sample identities, ownership, Unicode and immutable snapshots survive repeated reads | `SampleModelTest`; `PrototypeSessionTest` |
| P0-04 | Tree/property rename updates the same sample, rejects blank names, preserves IDs, and increments revision only on changes | `PrototypeSessionTest`; `PrototypePanelTest.treeAndPropertiesRenameTheSharedSession` |
| P0-05 | Java2D canvas paints and supports bounded 25–200% zoom | `PrototypePanelTest.zoomIsBoundedAndCanvasPaints`; packaged GUI smoke |
| P0-06 | Stdio initializes, discovers and queries the sample from the single JAR; mutation calls are rejected | `PackagedJarIT.packagedStdioNegotiatesListsCallsAndRejectsMutations` |
| P0-07 | Authenticated HTTP reads current desktop session, without modifying it; invalid arguments and forged mutations fail | `LocalAttachmentTest.protocolReadsLiveSessionWithoutMutationAndDeniesForgedTools`; packaged GUI smoke |
| P0-08 | HTTP checks credential, Host and Origin before dispatch on GET, POST and DELETE | `LocalAttachmentTest.authenticationOriginAndHostAreCheckedBeforeProtocol` |
| P0-09 | Closing the HTTP prototype stops its listener and permits the JVM to exit | `PackagedJarIT.packagedHttpTerminatesAfterClose`; packaged GUI smoke |
| P0-10 | Same release JAR launches on target OSes and without writing next to itself | CI packaged-artifact matrix; `scripts/verify-artifact.py` |
| P0-11 | Clean rebuilds produce identical bytes | `scripts/reproducible-build.py`; reproducibility CI job |
| P0-12 | Native UI supports keyboard rename and desktop attachment without exposing a second writable session | `scripts/PackagedSmoke.java --ui`; Linux UI CI job |

## Phase 1 functions

Format rules are in [format-v1.md](format-v1.md). Classes are under `src/test/java` of the
named module.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P1-01 | Strict JSON: BOM, invalid UTF-8, duplicate keys, unpaired surrogates, comments, trailing commas, NaN and deep nesting are rejected with line/column | storage `StrictJsonTest` |
| P1-02 | Records are decoded against a strict per-kind schema; unknown, missing and mistyped fields, non-canonical IDs, multiplicities, decimals and names are rejected | storage `RecordCodecTest` |
| P1-03 | The Orders fixture (nesting, ordered members, all relationship kinds, shared views, extensions, Unicode) writes exactly the committed golden bytes and loads back to an equal snapshot | storage `GoldenFilesTest`; CI `check` of the golden model on Windows/macOS/Linux |
| P1-04 | Loading or opening never writes; saving an unchanged model writes nothing | storage `ModelStoreTest.loadingAndOpeningNeverWriteModelFiles` |
| P1-05 | Rename writes one record; package move writes one record; node move writes one presentation record; addition writes only its own file | storage `ModelStoreTest`; git `GitMergeScenariosTest` commit paths |
| P1-06 | Deletions remove records and empty record directories; deleting a diagram removes its views only | storage `ModelStoreTest.deletingRecordsRemovesFilesAndEmptyDirectories` |
| P1-07 | Layout errors, conflict markers, ID/path mismatches, duplicate view IDs, symlinks, oversized records and bad assets are diagnosed per file; the model becomes read-only | storage `ModelStoreTest`, `ReviewRegressionTest` |
| P1-08 | Newer format versions open read-only without interpreting or rewriting records | storage `ModelStoreTest.newerFormatVersionsOpenReadOnlyWithoutInterpretation` |
| P1-09 | One writer at a time; closed/failed stores refuse saves; external edits are checked before staging, after staging and during application, preserving conflicting bytes | storage `ModelStoreTest`, `ReviewRegressionTest` |
| P1-10 | A crash at every journal step recovers to exactly the old or new content; damaged staging rolls back; foreign edits block recovery without change; journals cannot name arbitrary paths or follow links; directory flush barriers precede commit and cleanup | storage `JournalTest` |
| P1-11 | Structural validation: root, owners, owner kinds, ownership and inheritance cycles, references and kinds, unique IDs, order-key and name collisions, view integrity | validation `ModelValidatorTest` |
| P1-12 | `init`, `validate`, `check`, `canonicalize`, `recover` with documented exit codes, headless and from the release JAR without loading AWT/Swing | cli `ModelCommandsTest`, `ArchitectTest`, `PackagedJarIT.packagedModelCommandsRunHeadlessWithoutLoadingTheDesktopToolkit` |
| P1-13 | Real Git: independent additions, rename/edit, move/edit, package move, view moves, ordered insertions merge cleanly; same-property, adjacent-field, same-view and delete/edit cases conflict visibly; clean merges creating cycles or dangling references fail validation; rebase behaves the same | git `GitMergeScenariosTest` |
| P1-14 | Storage benchmark at 1k/10k/100k elements | git `StorageBenchmark` (opt-in); [results](storage-benchmark.md) |

## Proposed MVP support matrix

Nothing in this table claims complete UML conformance. Apart from the sample display,
these are **planned**, not implemented. Concrete validity rules will be approved with
the domain model in Phase 2; native format v1 schemas are drafted in [format-v1.md](format-v1.md).

| Construct | Proposed scope and constraints | Target phase |
| --- | --- | --- |
| Model / Package | One model root; acyclic single ownership; nested packages | 1–3 |
| Class / Interface | Name, visibility, abstract flag, documentation; stable UUID | 2–4 |
| Attribute | Class-owned, typed reference, multiplicity, visibility; meaningful ordering | 2–4 |
| Operation / Parameter | Class/interface-owned operation; parameter direction and type; ordered parameters | 2–4 |
| Generalization | Class-to-class or interface-to-interface; no inheritance cycles | 2–4 |
| Interface realization | Class/component implements interface | 2–5 |
| Dependency | Directed named-element references | 2–5 |
| Association | Initially binary; endpoint types and multiplicities; aggregation/composition constraints explicitly specified before implementation | 2–4 |
| Component / Port | Component ownership; typed boundary ports; provided/required interfaces | 2–5 |
| Assembly / Delegation connector | Only supported component/port patterns with explicit validity rules | 5 |
| Class / Component diagram | Owned resources; multiple independent views of semantic elements; geometry separate from semantics | 4–5 |
| Other UML diagram families, profiles, XMI | Explicitly deferred; no implicit import or conformance claims | 7+ |

## Representative acceptance workflows

| ID | Workflow and expected result | Evidence planned |
| --- | --- | --- |
| MVP-01 | Create Orders package, Order and LineItem classes; rename and move; undo/redo | Phase 2 command suite + Phase 3 UI |
| MVP-02 | Save/reopen nested Unicode model with unchanged IDs and identical canonical bytes | P1-03/P1-04 (done for storage) |
| MVP-03 | Show Order on two diagrams; moving/removing a view does not duplicate/delete Order | Phase 4 semantic/presentation suite |
| MVP-04 | Two contributors add independent elements on branches, merge, validate, reopen | P1-13 (storage level); UI in Phase 3 |
| MVP-05 | Delete/edit conflict or clean textual merge introducing a cycle is reported without losing inputs | Phase 1 diagnostics; Phase 6 semantic merge |
| MVP-06 | Read-only agent analysis changes no model state/files; write-enabled edits are atomic and revision checked | Phase 2A protocol and authorization suite |
| MVP-07 | Interrupt a multi-file save; reopen and recover without silent loss | P1-10 (process crash and I/O failure injection); power-loss testing pending |
| MVP-08 | Keyboard-only navigation/rename/reference selection, diagnostics and focus handling | Phase 3 UI + accessibility review |

## Operating assumptions to validate with pilots

- Target Windows 11 x64, current supported macOS on arm64 and x64, and Ubuntu 24.04 LTS x64. Local evidence is macOS arm64; other targets remain CI/pilot gates. No native toolkit dependencies.
- JDK 25 for builds; desktop-capable Java 25+ for GUI runtime. Headless CLI/MCP must not create windows. Runtime compatibility beyond Java 25 is not yet certified.
- Typical models: 1,000–10,000 semantic elements and up to 200 visible diagram nodes. Explore 100,000 elements without promising performance support.
- Collaboration: asynchronous Git branches and external clients; one writable model session; no network collaboration service. Shared files exclude local preferences, locks and credentials.
- Accessibility: accessible names and labels, keyboard navigation/actions, visible focus, no color-only meaning, scalable fonts and high DPI. Screen-reader verification (VoiceOver/NVDA/Orca), contrast, and 200% desktop scaling remain acceptance work; the prototype is not an accessibility certification.
