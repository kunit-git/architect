# Requirements and test traceability

Status is implementation evidence, not an assertion that a whole plan phase is done.
P0 IDs cover this prototype. MVP IDs define the proposed scope for subsequent phases.

## Phase 0 functions

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P0-01 | A Java 25 checkout builds an executable artifact with bundled resources and no test libraries | `PackagedJarIT.standaloneJarLaunchesAndContainsResourcesAndNoTests`; CI build matrix |
| P0-02 | Help/version work headlessly; unsupported commands fail with exit code 2 | `ArchitectTest.helpVersionAndInvalidArgumentsHaveExplicitExitCodes`; packaged CLI tests |
| P0-03 | Sample identities, ownership, Unicode and immutable snapshots survive repeated reads | `SampleModelTest`; `PrototypeSessionTest` |
| P0-04 | Tree/property rename updates the same sample, rejects blank names, preserves IDs, and increments revision only on changes | `PrototypeSessionTest` (the Phase 0 panel was replaced by the Phase 3 editor; see P3-04/P3-07) |
| P0-05 | Java2D canvas paints and supports bounded 25–200% zoom | Superseded by the Phase 4 editor: P4-11 (zoom 25–400%), P4-15 (painting) |
| P0-06 | Stdio initializes, discovers and queries the sample from the single JAR; mutation calls are rejected | Superseded by the production server: P2A-01, `PackagedJarIT.packagedStdioServesBothModesFromTheReleaseJar` |
| P0-07 | Authenticated HTTP reads current desktop session, without modifying it; invalid arguments and forged mutations fail | Superseded: P2A-07, P2A-08 (`LocalEndpointTest`); packaged smoke |
| P0-08 | HTTP checks credential, Host and Origin before dispatch on GET, POST and DELETE | `LocalEndpointTest.authenticationOriginAndHostAreCheckedBeforeTheProtocol` |
| P0-09 | Closing the HTTP prototype stops its listener and permits the JVM to exit | `PackagedJarIT.packagedHttpTerminatesAfterClose`; packaged GUI smoke |
| P0-10 | Same release JAR launches on target OSes and without writing next to itself | CI packaged-artifact matrix; `scripts/verify-artifact.py` |
| P0-11 | Clean rebuilds produce identical bytes | `scripts/reproducible-build.py`; reproducibility CI job |
| P0-12 | Native UI supports keyboard rename and desktop attachment without exposing a second writable session | Desktop attachment: P3-18 (`AgentPanelTest`); keyboard workflow: P3-14 |

## Phase 1 functions

Format rules are in [format-v1.md](format-v1.md). Classes are under `src/test/java` of the
named module.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P1-01 | Strict JSON: BOM, invalid UTF-8, duplicate keys, unpaired surrogates, comments, trailing commas, NaN and deep nesting are rejected with line/column | storage `StrictJsonTest` |
| P1-02 | Records are decoded against a strict per-kind schema; unknown, missing and mistyped fields, non-canonical IDs, multiplicities, decimals and names are rejected | storage `RecordCodecTest` |
| P1-03 | The Orders fixture (nesting, ordered members, every Phase 1 relationship kind, shared views, extensions, Unicode; usages and connectors are covered by the sample project, P5-03) writes exactly the committed golden bytes and loads back to an equal snapshot | storage `GoldenFilesTest`; CI `check` of the golden model on Windows/macOS/Linux |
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

## Phase 2 functions

Design: [ADR 0003](adr/0003-domain-model-and-command-engine.md). Classes are under
`src/test/java` of the named module.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P2-01 | One rule table defines owners, reference targets, view kinds and name/text rules; every kind's editable properties are typed, readable and writable; identity, owner, order and extensions are not properties | model `ElementPropertiesTest`; validation `ModelValidatorTest` (unchanged behaviour) |
| P2-02 | Every supported kind can be created with documented defaults; owners, required properties, value rules, reference targets, IDs and placement are checked with specific codes | commands `CommandsTest.everySupportedKindCanBeCreatedWithDefaults`, `creationChecksOwnersPropertiesReferencesAndIds` |
| P2-03 | Rename and property edits change one record; diagrams can be renamed and documented; no-op edits produce no transaction | commands `CommandsTest.renameAndPropertyEditsChangeOneRecord` |
| P2-04 | Moves check owner kinds and cycles and rewrite only the moved record; ordered members are placed and reordered; colliding keys require an explicit rebalance | commands `CommandsTest.movesCheckOwnerKindsAndCyclesAndTouchOnlyTheMovedRecord`, `orderedMembersArePlacedReorderedAndRebalancedExplicitly` |
| P2-05 | Relationship ends are retargeted with kind checks; a generalization's or realization's source is its owner; edge views that no longer match are removed at the end of the transaction | commands `CommandsTest.relationshipEndsAreRetargetedAndStaleEdgeViewsRemoved` |
| P2-06 | Duplication follows the documented copy rules: new IDs (including association ends and views), internal references remapped, external ones kept, unique copy names, owned diagrams copied; cyclic source subtrees are rejected | commands `CommandsTest.duplicating*` |
| P2-07 | Deletion previews and removes descendants, connected relationships, owned diagrams and affected views, clears optional references, never deletes elements for a diagram or view deletion, and refuses the root | commands `CommandsTest.deletion*`, `deletingAPackage*` |
| P2-08 | Extensions are set and removed individually; unknown extensions survive | commands `CommandsTest.extensionsAreSetAndRemovedWithoutTouchingOthers` |
| P2-09 | Composite transactions are atomic: a rejected transaction leaves the same state object, no event, no undo entry | commands `ModelEditorTest.aTransactionAppliesAllCommandsOrNone`, `CommandsTest` (`rejection` helper) |
| P2-10 | Undo/redo restore exact record values, are linear and bounded; command/inverse sequences restore equivalent states; deletions and duplication preserve reference integrity | commands `ModelEditorTest.undoAndRedo*`, `historyIsBounded`, `randomCommandSequencesAndTheirInversesRestoreEquivalentStates` (12 seeds × 60 random commands) |
| P2-11 | Containment, name, incoming-reference, diagram-usage and association-end indexes are updated incrementally and always equal a full rebuild | commands `IndexAndDeltaTest`, `ModelEditorTest.randomCommandSequences…` |
| P2-12 | Structural findings block only new errors; existing ones stay editable; semantic findings never block | validation `ModelValidatorTest.structuralAndSemanticFindingsAreSeparated`; commands `ModelEditorTest.newStructuralErrorsAreRejected…`, `CommandsTest.multipleBrokenRelationshipReferencesCanBeRepairedAtomically` |
| P2-13 | Revisions, stale-revision rejection, previews without side effects, ordered change events; listeners cannot edit, save, reload or close the session from a callback, or roll back a change | commands `ModelEditorTest.staleRevisionsAreRejected`, `previewsComputeResultsWithoutChangingTheState`, `listenersCannotEdit…`; commands `ModelSessionTest.savingFromAListener…`, `reloadingOrClosingFromAListener…` |
| P2-14 | Dirty state follows the saved state through undo/redo; saving writes only changed records, never commits, and keeps undo history; save/close/reopen keeps identities and canonical bytes | commands `ModelEditorTest.dirtyState…`, `ModelSessionTest.editsSaveAndReopen…`, `aRenameSavesExactlyOneFile…` |
| P2-15 | One editing session per model; invalid session options leave no lock or created files; closed sessions refuse edits and saves | commands `ModelSessionTest.onlyOneSessionCanEditAModel`, `invalidSessionOptionsDoNotKeepTheModelLockedOrCreateFiles` |
| P2-16 | Saves never overwrite external changes; external changes are detected by hash, merged record by record with unsaved edits, and conflicts or unreadable content change nothing; unsaved work can be saved as a copy | commands `ModelSessionTest.savingNeverOverwrites…`, `reloadMerges…`, `conflictingExternalChanges…`, `unreadableDiskContent…` |
| P2-17 | A failed save blocks editing until recovery; recovery completes or rolls back the journal and keeps unsaved edits; a model with an interrupted save must be recovered before opening | commands `ModelSessionTest.aCrashAfterTheCommitPoint…`, `aCrashBeforeTheCommitPoint…`, `aModelWithAnInterruptedSave…` |
| P2-18 | A file watcher reports verified external changes and not the session's own saves | commands `ModelSessionTest.theWatcherReports…` |
| P2-19 | Edit latency at 1k/10k/100k elements | commands `EditBenchmark` (opt-in); [results](edit-benchmark.md) |

## Phase 3 functions

Classes are under `architect-desktop/src/test/java` unless named otherwise. Tests run headless
(and under a display in CI on macOS/Windows); the packaged smoke drives a real display.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P3-01 | Create, open, close and reopen a model from the UI; recent locations are remembered and missing ones removed; identities, containment, names and order survive save/reopen | `ModelActionsTest.aModelIsCreatedOrganizedEditedValidatedSavedAndReopened`, `closingAskedAboutUnsavedChanges`, `openingExplainsLocks…` |
| P3-02 | Closing or switching models commits pending fields before asking about unsaved changes (save, discard, cancel); invalid fields block closing; cancel keeps the model open; the dirty state is shown in the title and status bar and follows undo | `ModelActionsTest.closingAskedAboutUnsavedChanges`; `ArchitectPanelTest.closeAndWindowExitPromptForUncommittedFields`, `saveCopyAndModelSwitchAlsoCommitPendingFields`, `invalidDraftsBlockSaveAndExitWithoutLosingOtherDrafts`, `inlineRenameInTheTreeIsOneUndoableCommand` |
| P3-03 | Locked models, missing folders and storage errors are explained; an interrupted save is offered for recovery before opening | `ModelActionsTest.openingExplainsLocksMissingFoldersAndStorageErrors`, `anInterruptedSaveIsRecoveredBeforeOpening` |
| P3-04 | The containment tree is a lazy projection of ownership with diagrams under their semantic owners; ordered members keep their persisted order; edits refresh only affected parents and keep expansion and selection | `ModelTreeModelTest`; `ArchitectPanelTest.theTreeShowsTheModelAndFollowsSelectionInTheProperties` |
| P3-05 | Inline rename (F2) is one undoable command; Save finishes an active rename; unnamed relationships cannot be renamed inline | `ArchitectPanelTest.inlineRenameInTheTreeIsOneUndoableCommand`, `saveFinishesAnActiveInlineRename` |
| P3-06 | Context menu and Element menu create elements, relationships (including self-associations) and diagrams allowed by the ownership rules; Duplicate, Delete (with impact preview and confirmation), Move to…, Move up/down | `ArchitectPanelTest.contextMenuAndMenusOfferKeyboardAccessibleCommands`; `ModelActionsTest.deletionShowsItsImpact…`, `duplicateAndMoveTo…`, `associationPickerAllowsTheOnlyClassToReferenceItself` |
| P3-07 | Schema-aware property forms commit each value as one `SetProperty` command; Save commits pending text atomically; invalid values are explained and retained; refresh preserves editors and other drafts; optional text distinguishes null from empty; a late focus-loss commit applies to the element it was typed for | `ArchitectPanelTest.propertyEditorsCommitThroughCommands…`, `aLateFocusLossCommit…`, `saveCommitsAllTextDraftsWithoutRequiringEnterOrFocusLoss`, `invalidDraftsBlockSaveAndExitWithoutLosingOtherDrafts`, `propertyCommitsKeepEditorsAndOtherPendingInputInPlace` |
| P3-08 | Reference pickers offer only kinds the reference may target; Clear and Go to work; breadcrumbs navigate to owners | `ArchitectPanelTest.propertyEditorsCommitThroughCommands…`, `theTreeShowsTheModel…` |
| P3-09 | Invalid containment moves (owner kind, cycle, root, diagrams) are explained before execution; engine rejections are explained too; nothing changes | `MoveCheckTest`; `ModelActionsTest.invalidMovesAndRejectedEditsAreExplainedAndChangeNothing` |
| P3-10 | Filter finds elements and diagrams by name and selects the match in the tree | `ArchitectPanelTest.filterFindsElementsAndSelectsThemInTheTree` |
| P3-11 | Validation and live problems view with navigation to affected elements; usages (references and diagrams) with navigation | `ArchitectPanelTest.problemsAndUsagesNavigateToElements`; `ModelActionsTest` (validate) |
| P3-12 | Saves never overwrite external changes; external changes show a banner and reload merges them; conflicts offer save-a-copy then load-from-disk and never pick a side silently | `ModelActionsTest.savingNeverOverwritesExternalChangesAndOffersReload`; `ArchitectPanelTest.externalChangesShowABannerAndReloadMergesThem` |
| P3-13 | Tree, property and background-thread edits share one session, command engine and undo history; UI listeners run on the event dispatch thread | `WorkspaceTest`; `ArchitectPanelTest.propertyEditorsCommitThroughCommands…` |
| P3-14 | Keyboard workflow on a real display: context menu (Shift+F10) creation, F2 rename, Ctrl+S save, Ctrl+Q exit releasing the lock; menus have mnemonics and core commands accelerators | `scripts/PackagedSmoke.java --ui` (Linux CI, Xvfb); `ArchitectPanelTest.contextMenuAndMenusOffer…` |
| P3-15 | Window bounds, split positions and recent models are stored in a per-user settings file outside model directories, atomically and without timestamps | `UserSettingsTest` |
| P3-16 | `open <dir>` launches the editor with a model; without a display the GUI commands exit 2 with guidance | cli `ArchitectTest` |
| P3-17 | Tree/property edit latency at 1k/10k elements | `DesktopBenchmark` (opt-in); [results](desktop-benchmark.md) |
| P3-18 | Agent access controls: enable/disable the local endpoint for the open model, add clients with a mode and one-time credential plus connection instructions, change mode and revoke with immediate effect (selection kept), activity history, undo of an agent change from the desktop; attached agents see unsaved edits and their edits appear in the shared undo history; closing the model stops the endpoint | `AgentPanelTest` |

## Phase 2A functions

MCP server ([contract](mcp.md), [ADR 0004](adr/0004-mcp-server.md)). Classes are under
`architect-mcp/src/test/java` unless named otherwise; every tool runs against real sessions,
storage and files, never mocked responses.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P2A-01 | `mcp --model <dir> [--mode read-only\|read-write]` serves stdio from the release JAR; read-only lists no write tools and rejects them; read-write creates, saves and releases the lock on exit; bad options exit 2; unreadable or locked models exit 1 with guidance to attach to the desktop | cli `PackagedJarIT.packagedStdioServesBothModesFromTheReleaseJar`, `ArchitectTest.helpVersionAndInvalidArgumentsHaveExplicitExitCodes`, `mcpExplainsUnreadableAndLockedModels` |
| P2A-02 | Read-only analysis (info, children, elements, search, relationships, usages, diagram, validate, preview) changes no file, timestamp or lock; write tools are denied for read-only clients and on read-only servers; unexpected arguments such as paths are refused | `ModelToolsTest.readOnlyAnalysisChangesNothingAndMutationsAreDenied` |
| P2A-03 | Disk snapshots are adopted only when consistent, follow saved changes, and exclude unsaved desktop edits | `ModelToolsTest.diskSnapshotsFollowSavedChangesButNotUnsavedOnes` |
| P2A-04 | Paged results stay on their revision while the model changes; a cursor cannot be reused for another query; an expired revision reports `REVISION_CHANGED` | `ModelToolsTest.pagesStayConsistentWhileTheModelChangesUntilTheirStateExpires` |
| P2A-05 | Change sets apply atomically as one labelled undo entry, resolve aliases to server IDs, require the current revision, and leave no partial edit when stale, malformed or rejected; retries with the same idempotency key return the recorded result without re-applying; the same key for another request is refused; rejected keys may be retried | `ModelToolsTest.changeSetsApplyAtomicallyWithAliasesRevisionsAndIdempotency` |
| P2A-06 | Deleting change sets need the preview token of the same operations at the same revision; previews list the full deletion consequences | `ModelToolsTest.deletionsNeedAMatchingPreview` |
| P2A-07 | Downgrade and revocation apply to the next call; discovery follows the grant | `ModelToolsTest.downgradeAndRevocationApplyToTheNextCall`; `LocalEndpointTest.clientsShareTheLiveSessionWithPerClientModes` |
| P2A-08 | HTTP clients share the live session (unsaved edits visible; agent edits in the desktop undo history), with per-client modes; forged calls to hidden tools are rejected by the server; credential, Host and Origin are checked first; sessions per client are bounded; closing stops listening | `LocalEndpointTest` |
| P2A-09 | Agents undo only their own change sets, only when no later edit touched the same records; other edits are kept | `ModelToolsTest.agentsUndoOnlyTheirOwnChangeSetsAndOnlyWhenSafe`; commands `ModelEditorTest.aSpecificEarlierTransactionIsUndoneOnlyWhenItsRecordsAreUnchanged`, `undoingAnEarlierCreationIsRejectedWhenLaterEditsDependOnIt` |
| P2A-10 | Save lists and persists every pending change (desktop and agent), never commits, is idempotent by key, and refuses to overwrite external changes; agent edits produce the same files as equivalent desktop commands and reopen equal | `ModelToolsTest.savingPersistsEveryPendingChange…`, `saveConflictsAreReportedWithoutOverwritingDiskChanges` |
| P2A-11 | The HTTP endpoint and a live read work from the release JAR | `scripts/PackagedSmoke.java` (`PackagedJarIT.packagedHttpTerminatesAfterClose`) |

## Phase 4 functions

Diagram framework and class diagrams ([ADR 0005](adr/0005-diagram-framework.md),
[status](phase-4.md)). Classes are under `src/test/java` of the named module; desktop tests run
headless and under a display.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P4-01 | Node views show existing node-kind elements on a diagram without changing them, any number of times; edge views connect two node views of the same diagram showing the relationship's ends in its direction (associations either way); wrong kinds, diagrams, endpoints and IDs are rejected with specific codes | commands `DiagramCommandsTest.nodesShowExistingElements…`, `edgesConnectNodesShowingTheRelationshipEnds…` |
| P4-02 | Moving views rewrites only the moved nodes, plus bend points of edges that are listed or have both ends moved; a manual route with one moving end is kept; resize, route and style change one record; zero moves are no transaction; out-of-range geometry is rejected; command/inverse sequences including view commands restore equivalent states | commands `DiagramCommandsTest.movingNodesRewritesOnlyTheirRecords…`, `oneGestureIsOneUndoStep…`; `ModelEditorTest.randomCommandSequences…` |
| P4-03 | Removing a view (and its attached edges) never deletes the element; deleting an element removes all its views; deleting a diagram closes its tab and keeps its elements | commands `DiagramCommandsTest.removingAViewNeverDeletes…`; desktop `DiagramEditorTest.keyboardSelectsMovesRemovesAndDeletes`, `diagramsOpenFromTheTree…` |
| P4-04 | Saving a node move writes exactly its presentation record (a group move also the edges whose bend points moved); reopening restores the same layout | commands `DiagramCommandsTest.movingANodeSavesOnlyItsPresentationRecord`; desktop `DiagramEditorTest.layoutSavesAsPresentationRecords…` |
| P4-05 | Class, interface, primitive type, component, package and port notation with keywords, abstract/static styling and ordered member compartments; relationship lines and decorations (generalization, realization, dependency, association with aggregation, navigability, names and end labels); deterministic, font-independent default sizes | diagrams `NotationTest` |
| P4-06 | Edge end points derive from node bounds and follow moves; stored bend points are kept; parallel straight edges fan out and self-loops stack deterministically; hit testing returns the topmost view; marquee selects contained views; paint order is deterministic | diagrams `DiagramSceneTest` |
| P4-07 | Grid snapping keeps groups together, alignment uses the selection's bounding box and changes only positions, new shapes are placed in free space | diagrams `ArrangeTest`; desktop `DiagramEditorTest.aDragIsOneUndoableMove…`, `alignmentAndStylesChangeOnlyPresentation`, `existingElementsAreAdded…` |
| P4-08 | Adding elements to a diagram also draws their relationships to elements already shown, once, as one transaction; elements already shown are selected rather than duplicated; non-node elements are explained | diagrams `ConnectionsTest`; desktop `DiagramEditorTest.existingElementsAreAddedWithTheirRelationships…` |
| P4-09 | Diagrams open in tabs from the tree (Enter, double-click, menu), are retitled on rename and closed on deletion, by Ctrl+F4 and when the model closes | desktop `DiagramEditorTest.diagramsOpenFromTheTreeInTabsThatFollowTheModel` |
| P4-10 | Palette tools create an element with its view, or a relationship with its edge, as one undo step, with the owner (diagram owner or nearest package; relationship rules as in the tree) named; invalid connections and cancelled names change nothing | desktop `DiagramEditorTest.paletteToolsCreateElementsAndViewsInOneUndoStep…` |
| P4-11 | Pointer gestures preview without changing the model and commit one command at release: snapped drag (Alt free), marquee and Shift/Ctrl selection, corner-handle resize with a minimum size, bend points added, moved and removed; real mouse events, middle-button pan and Ctrl+wheel zoom | desktop `DiagramEditorTest.aDragIsOneUndoableMove…`, `marqueeAndExtendedSelection…`, `resizeHandlesAndBendPoints…`, `mouseEventsDriveTheSameGestures`, `gestureReleaseUsesTheFinalPositionAndModifiersInOneUndoStep`, `addingABendToAGeneratedLoopPreservesItsRouteAndIsUndoable` |
| P4-12 | Keyboard: Tab/Shift+Tab cycle views, arrows and Shift+arrows move, Delete removes views, Shift+Delete deletes elements after confirmation, Ctrl+A, Escape, F2 rename, Enter shows properties; context menu creates elements and connections with pickers | desktop `DiagramEditorTest.keyboardSelectsMovesRemovesAndDeletes`, `keyboardCreationAndConnectionUseTheContextMenu`, `treeDiagramAndProperties…` |
| P4-13 | Tree, diagram and property selection stay synchronized without feedback loops; property edits and edits from other threads (agents) appear on open diagrams | desktop `DiagramEditorTest.treeDiagramAndPropertiesShareOneSelection`, `agentEditsFromAnotherThreadAppearOnTheOpenDiagram`, `tabChangesSynchronizeTheActiveSelectionWithTreeAndProperties` |
| P4-14 | Alignment and fill/line styles change only presentation records, one undo step each; Default style resets | desktop `DiagramEditorTest.alignmentAndStylesChangeOnlyPresentation` |
| P4-15 | SVG export is well-formed, deterministic, escaped, includes styles and negative coordinates; PNG export renders the same painter; nothing is written unless a file is chosen; the canvas paints headless | diagrams `SvgExportTest`; desktop `DiagramEditorTest.diagramsExportAsSvgAndPng…` |
| P4-16 | MCP change sets add, move, resize, route and style views and remove them via `delete` (with the preview token), producing the same files as equivalent desktop commands; malformed geometry, colors and points are `INVALID_ARGUMENT`, engine rejections `REJECTED`, with no change; read-only clients may preview but not apply | mcp `DiagramToolsTest` |
| P4-17 | Drag frame and commit timings for a 200-node diagram | desktop `DiagramBenchmark` (opt-in); [results](diagram-benchmark.md) |

## Phase 5 functions

Component modeling and the first usable release ([ADR 0006](adr/0006-component-modeling.md),
[status](phase-5.md), [release notes](release.md)). Classes are under `src/test/java` of the
named module.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P5-01 | Provided and required interfaces are derived for classes, components and ports (realizations, usages, port types, generalizations, component ports); a specialized interface satisfies its generals | model `ComponentRulesTest.portsAndClassifiersDeriveTheirInterfaces`, `interfacesAreInheritedFromGeneralClassifiers`, `aSpecializedInterfaceSatisfiesItsGenerals`, `componentTypedPortsIncludeInterfacesFromTheTypesPorts`, `componentPortTypesAreCycleSafeWithoutDroppingReachableInterfaces`, `specializedComponentsIncludeTheirGeneralsPortInterfaces` |
| P5-02 | Connector ends are scoped to the owner's ports, parts and parts' ports; the kind (assembly, delegation) and the owner of a new connector are derived; interface mismatches are explained | model `ComponentRulesTest.connectorEndsAreScoped…`, `theConnectorOwnerIs…`, `interfaceMismatchesAreExplained` |
| P5-03 | `Usage` and `Connector` records encode canonically and decode strictly; the sample project is written byte for byte and loads without diagnostics | storage `RecordCodecTest.usagesAndConnectorsRoundTripAndAreStrict`, `SampleProjectTest` |
| P5-04 | Validation: out-of-scope and invalid connectors are structural errors (also after a clean merge); interface mismatches and redundant interfaces are semantic warnings; usage and connector owners and targets are checked; connector edges may be drawn either way | validation `ComponentValidationTest` |
| P5-05 | Commands create usages (owned by the client) and connectors with scope checks; moves and retargeting that break a connector are rejected; deleting a port or part deletes its connectors and edges; duplicating a component remaps its connectors; a connector saves as one file | commands `ComponentCommandsTest` |
| P5-06 | Attached ports move with their component, keep their side and relative position on resize, and default-sized ports are placed on the component's boundary, for the desktop and agents alike | commands `ComponentCommandsTest.movingAComponent…`, `resizingAComponent…`, `aDefaultSizedPort…`; diagrams `ComponentNotationTest.portsAttachToTheirComponentsBoundary`; mcp `ComponentToolsTest.agentsCreate…LikeTheDesktop` |
| P5-07 | Component notation: «provided/required interfaces» compartments, port labels with types, balls and sockets outside the port, «use», «delegate» with an arrow to the inner end, ball-and-socket on fitting assemblies, component icon; deterministic SVG with the same glyphs | diagrams `ComponentNotationTest` |
| P5-08 | Desktop component editing: Port tool on a component (error elsewhere), **New port…** in the next free slot, port sliding by mouse and keys, component moves carry ports, connector and usage tools with derived owners and explained refusals, adding a component shows its ports and their existing connectors in the same undo step | desktop `ComponentDiagramTest` |
| P5-09 | The property form shows derived Provides/Requires and the connector kind and follows edits; Find usages lists who provides and requires an interface | desktop `ComponentDiagramTest.theFormShowsDerived…`, `findUsagesLists…` |
| P5-10 | Copy/Cut/Paste in the tree duplicate into the nearest valid owner or move, one undo step each, with explained refusals; diagram paste duplicates with the copied layout; Paste as views shows the same elements; diagram paste after Cut keeps the clipboard and explains that moving requires tree paste | desktop `EditingConveniencesTest.copyAndPasteInTheTree…`, `pastingOnADiagram…`, `cutPasteWithDiagramFocus…`; commands `ComponentCommandsTest.duplicatingAComponent…` (copy IDs) |
| P5-11 | Scoped search in names and documentation, by kind and subtree, sorted, following edits, with navigation; MCP search takes the same options | model `ModelSearchTest`; desktop `EditingConveniencesTest.scopedSearch…`; mcp `ComponentToolsTest.readOnlyAgents…` |
| P5-12 | The documentation view applies one command, keeps invalid drafts bound to the original item until applied or reverted, and commits valid drafts before save and selection changes; shapes show documentation tooltips | desktop `EditingConveniencesTest.theDocumentationView…`, `rejectedDocumentationDraftKeepsItsTargetUntilAppliedOrReverted`, `documentationDraftCannotLeakAfterItsTargetIsDeletedOrModelIsClosed`, `DiagramEditorTest.mouseEventsDriveTheSameGestures` |
| P5-13 | One problems view combines storage, structural and semantic findings with category and severity filters | desktop `EditingConveniencesTest.theProblemsViewCombines…`, `ArchitectPanelTest.problemsAndUsagesNavigateToElements` |
| P5-14 | Empty states: no model, no diagram, empty diagram | desktop `EditingConveniencesTest.emptyStatesExplainWhatToDo` |
| P5-15 | `export` writes a diagram's SVG by name or ID headlessly with the desktop's bytes, lists diagrams when not found, refuses unreadable models and never writes the model; the release JAR validates, checks and exports the sample offline | cli `ModelCommandsTest.exportWritesADiagramAsSvg…`, `PackagedJarIT.packagedModelCommandsRunHeadless…`; `scripts/verify-artifact.py` |
| P5-16 | Pilot workflows with two contributors and real Git: independent component edits merge and reopen; rebase equals merge; conflicts are visible and resolved in a Git client; a clean merge that breaks a connector fails validation and is repaired | git `PilotWorkflowTest` |

## Phase 6 functions

Semantic review, three-way merge and Git integration
([ADR 0007](adr/0007-semantic-review-and-git.md), [status](phase-6.md)). Classes are under
`src/test/java` of the named module.

| ID | Observable requirement | Automated evidence |
| --- | --- | --- |
| P6-01 | Semantic diff by ID lists added, deleted and modified records with each changed field (old and new value, references by name), marks moves, renames and reorders, and keeps presentation changes apart; text and JSON output | git `SemanticMergeTest.diffListsAddedDeletedAndChangedFieldsByName`; cli `GitCommandsTest.diffPrintsChangesByElementAsTextAndJson` |
| P6-02 | Three-way merge by record field: disjoint field changes of one record (adjacent lines for Git) merge, independent additions and one-sided changes are kept, identical changes are kept once, extensions merge per key; inputs are never modified | git `SemanticMergeTest.disjointFieldChangesOfOneElementMerge`, `independentAdditionsAndOneSidedChangesArePreserved`, `bothSidesMakingTheSameChangeIsNoConflict`, `extensionsMergePerKey`, `deletingAnUnchangedDiagramOnOneSideApplies` |
| P6-03 | Conflicts are typed (property, owner, order, delete/edit, diagram delete/edit including its views, add/add) with base, ours and theirs values and affected elements; no merged model exists until every conflict has a decision; missing, unknown and invalid decisions are rejected; findings the merge introduced (for example an ownership cycle from two clean moves) are reported | git `SemanticMergeTest.sameFieldChangedDifferently…`, `resolutionsMustBeCompleteKnownAndValid`, `competingMovesAndOrderChangesAreTypedConflicts`, `deleteVersusEditIsAConflict…`, `deletingADiagramWhileTheOtherSideEditsItsViews…`, `cleanRecordMergesThatBreakTheModel…`, `addingTheSameIdWithDifferentContent…`, `differentModelsAreRefused` |
| P6-04 | The installed Git (2.30 or later) is found for a model in a nested directory; older Git and directories outside a work tree are refused with an explanation | git `GitIntegrationTest.opensTheRepositoryOfANestedModelDirectory` |
| P6-05 | Repository status maps each changed model file to its element, diagram or view and lists other files of a mixed repository separately | git `GitIntegrationTest.statusMapsModelFilesToRecordsAndKeepsOtherFilesApart` |
| P6-06 | The model of any commit is read without touching the work tree or index; a resolved model replaces a conflicted directory in one journaled transaction (unreadable records replaced, extra records deleted, other files kept, lock and pending recovery respected) | git `GitIntegrationTest.readsTheModelOfAnyCommitWithoutTouchingTheWorkTree`; storage `ModelStoreReplaceTest` |
| P6-07 | Commits contain exactly the staged files that were shown; a changed index, a blank message, remaining conflicts or a rebase in progress refuse the commit; unrelated files keep their changes | git `GitIntegrationTest.commitsExactlyTheStagedModelFilesAndPreservesOtherChanges`, `rebaseConflictNamesTheReplayedCommitTheirs…` |
| P6-08 | Stopped merges and rebases are resolved from the three commits with base/ours/theirs explained; drafts resume; cancelling or invalid decisions change nothing; applying backs up the work tree, writes, stages and leaves finishing to Git; invalid results need consent; local changes that would be lost block applying | git `GitIntegrationTest.conflictingMergeIsResolvedSemanticallyFromTheThreeCommits`, `deleteEditConflictFromGit…`, `invalidResolutionsNeedExplicitConsentAndLocalChangesBlockApplying`, `rebaseConflictNamesTheReplayedCommitTheirsAndContinuesInGit`, `noOperationMeansNothingToResolve` |
| P6-09 | CLI `diff`, `review` (revision to revision or to the work tree) and `git-status` report by element, headless | cli `GitCommandsTest.diffPrintsChanges…`, `reviewStatusConflictsAndResolveWorkWithARealRepository` |
| P6-10 | CLI `merge` of directories writes only conflict-free results and fails (and `validate` fails) on clean but invalid merges; `conflicts` and `resolve` (`--take`, `--choices`) resolve a real Git merge; usage errors explain the syntax | cli `GitCommandsTest.mergeOfDirectoriesWritesOnlyConflictFreeResultsAndFailsInvalidOnes`, `reviewStatusConflictsAndResolve…`, `usageErrorsExplainTheSyntax` |
| P6-11 | The optional, repository-local merge driver merges adjacent field changes that line-based Git cannot, writes canonical bytes, and leaves real conflicts marked; `git-setup` changes nothing tracked; Git itself runs the release JAR as the driver | git `GitIntegrationTest.recordDriverMergesAdjacentFieldsThatGitCannot`; cli `PackagedJarIT.packagedMergeDriverMergesAdjacentFieldsThroughRealGit` |
| P6-12 | The desktop Review view compares the in-memory state (unsaved edits included) with a revision, follows edits and navigates to changed elements | desktop `GitWorkflowTest.reviewShowsUnsavedEditsAgainstHeadAndNavigates` |
| P6-13 | The desktop Git view lists changed files by element, navigates, stages only model files and commits exactly the shown files; unsaved edits are saved first or left out explicitly | desktop `GitWorkflowTest.gitViewListsChangedElementsAndCommitsExactlyWhatWasShown` |
| P6-14 | The desktop conflict resolver (opened when a conflicted model is opened, or from the banner while it is open) shows all three values, validates after each decision, saves drafts, changes nothing on cancel or undecided apply, asks before applying an invalid result, keeps unsaved edits as a copy, and opens the resolved model | desktop `GitWorkflowTest.openingAConflictedModelOffersTheResolverAndOpensTheResult`, `cancellingOrUndecidedResolutionChangesNothingAndInvalidResultsNeedConsent`, `conflictsArrivingWhileTheModelIsOpenAreResolvedAfterKeepingUnsavedEdits` |

## Proposed MVP support matrix

Nothing in this table claims complete UML conformance. Every construct below is implemented
in the model, commands, storage, validation, desktop and MCP; the release notes list the
constraints and known limitations ([release.md](release.md)). Native format v1 schemas are
drafted in [format-v1.md](format-v1.md).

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
| Component / Port | Component ownership (nested components are parts); typed boundary ports; provided/required interfaces derived from realizations, usages and port types (P5-01) | 2–5 |
| Usage (required interface) | Owned by the requiring class or component; supplier is an interface (P5-03…P5-05) | 5 |
| Assembly / Delegation connector | Owned by a component; joins its ports, parts and parts' ports; kind derived; interface fit checked (P5-02, P5-04) | 5 |
| Class / Component diagram | Owned resources; multiple independent views of semantic elements; geometry separate from semantics. Class diagrams (P4-01…P4-16); component notation and ports on boundaries (P5-06…P5-08) | 4–5 |
| Other UML diagram families, profiles, XMI | Explicitly deferred; no implicit import or conformance claims | 7+ |

## Representative acceptance workflows

| ID | Workflow and expected result | Evidence planned |
| --- | --- | --- |
| MVP-01 | Create Orders package, Order and LineItem classes; rename and move; undo/redo | P2-02…P2-10 (headless); P3-01…P3-06 (UI) |
| MVP-02 | Save/reopen nested Unicode model with unchanged IDs and identical canonical bytes | P1-03/P1-04 (done for storage) |
| MVP-03 | Show Order on two diagrams; moving/removing a view does not duplicate/delete Order | P4-01…P4-04 (commands, desktop) |
| MVP-04 | Two contributors add independent elements on branches, merge, validate, reopen | P1-13 (storage level); P5-16 (component model edited through the command engine, merge, rebase, conflict, repair) |
| MVP-05 | Delete/edit conflict or clean textual merge introducing a cycle is reported without losing inputs | Phase 1 diagnostics; P6-03, P6-08, P6-14 |
| MVP-06 | Read-only agent analysis changes no model state/files; write-enabled edits are atomic and revision checked | Phase 2A protocol and authorization suite |
| MVP-07 | Interrupt a multi-file save; reopen and recover without silent loss | P1-10 (process crash and I/O failure injection); power-loss testing pending |
| MVP-08 | Keyboard-only navigation/rename/reference selection, diagnostics and focus handling | P3-05…P3-11, P3-14 automated; screen-reader and accessibility review pending |

## Operating assumptions to validate with pilots

- Target Windows 11 x64, current supported macOS on arm64 and x64, and Ubuntu 24.04 LTS x64. Local evidence is macOS arm64; other targets remain CI/pilot gates. No native toolkit dependencies.
- JDK 25 for builds; desktop-capable Java 25+ for GUI runtime. Headless CLI/MCP must not create windows. Runtime compatibility beyond Java 25 is not yet certified.
- Typical models: 1,000–10,000 semantic elements and up to 200 visible diagram nodes. Explore 100,000 elements without promising performance support.
- Collaboration: asynchronous Git branches and external clients; one writable model session; no network collaboration service. Shared files exclude local preferences, locks and credentials.
- Accessibility: accessible names and labels, keyboard navigation/actions, visible focus, no color-only meaning, scalable fonts and high DPI. Screen-reader verification (VoiceOver/NVDA/Orca), contrast, and 200% desktop scaling remain acceptance work; the prototype is not an accessibility certification.
