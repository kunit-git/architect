# Project benchmark results

Baseline for [PERFORMANCE_PLAN.md](../PERFORMANCE_PLAN.md), measured before any of its fixes,
then again after each phase. It
comes from the opt-in `ProjectBenchmark` (architect-desktop): a project of 8 generated UML models
shaped like the reference project (a real 8-model user project), which all reference one hub model, all open in one window and
committed to Git. Each step reports its time, the full model loads it caused (`GenericReader.load`,
by reason, from `Trace.Loads`) and the live heap after a full GC.

Run it with:

```sh
./mvnw -pl architect-desktop -am test -Djacoco.skip=true -Dtest=ProjectBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```

Optional: `-Darchitect.benchmark.scale=1.0` (model sizes relative to the reference project),
`-Darchitect.benchmark.iterations=10` and `-Darchitect.benchmark.warmups=3`. The report is
written to `architect-desktop/target/project-benchmark.md`. The run is headless, so painting is not
included.

The iteration count is below the 5 warmups + 30 iterations that docs/performance.md asks for.
The slow steps take seconds each; the spread over 10 iterations is already small.

## 2026-11-22, macOS, scale 1.0 (reference project size)

Java 25.0.4.1 (Eclipse Adoptium), Mac OS X aarch64, 16 CPUs, max heap 30,688 MiB, APFS, warm file
cache. Seed 20261122. 8 models, 10,948 records. Each model except A1 references 25 classes of A1
and of the previous model, and shows 10 classes of A1. Project generated and committed in 28.5 s.

Milliseconds are median / p95 / max over 10 iterations after 3 warmups, unless stated. Model loads
are counted during the last iteration, including background validation the step started.

| Model | Items | Diagrams | Shapes | Lines | Records |
| --- | ---: | ---: | ---: | ---: | ---: |
| A1 | 713 | 5 | 98 | 93 | 909 |
| A2 | 275 | 2 | 50 | 38 | 365 |
| A3 | 641 | 5 | 96 | 81 | 823 |
| A4 | 1,319 | 9 | 189 | 170 | 1,687 |
| A5 | 2,177 | 15 | 302 | 277 | 2,771 |
| A6 | 911 | 7 | 131 | 114 | 1,163 |
| A7 | 119 | 1 | 29 | 18 | 167 |
| A8 | 2,411 | 17 | 331 | 304 | 3,063 |

| Step | Time (ms) | Model loads |
| --- | ---: | --- |
| Open project and all models (cold, once) | 6067 | 57 (GenericStore.open 8, ProjectModels.index 49) |
| Find Usages (hub class, used by all other models) | 1257.4 / 1264.3 / 1264.3 | 14 (ProjectReferences.incoming 7, ProjectReferences.shown 7) |
| Git view refresh | 866.9 / 878.1 / 878.1 | 8 (Project.name 8) |
| Save one edit (A1, including refresh) | 5109.5 / 5353.1 / 5353.1 | 49 (ProjectModels.index 49) |
| Save All, 3 dirty models (A2, A4, A6) | 13074.1 / 13380.3 / 13380.3 | 126 (ProjectModels.index 126) |
| Disk check after a save (Session.checkDisk, A1) | 64.8 / 68.6 / 68.6 | 1 (Session.checkDisk 1) |
| Review compare with HEAD (A8) | 836.1 / 844.2 / 844.2 | 1 (Git.loadGeneric 1) |
| Edit in A8 (including refresh) | 212.3 / 219.0 / 219.0 | |
| Review diff after that edit (A8) | 2.2 / 2.5 / 2.5 | |

| Live heap after a full GC | MiB |
| --- | ---: |
| before opening | 11 |
| 1 model open | 17 |
| 4 models open | 134 |
| all 8 models open | 294 |
| after the saves | 326 |
| at the end | 300 |

### What it shows

- **A save is slow because of the other models, not because of writing.**
  - Saving one edit costs 5.1 s, and the save itself causes 49 full loads: each of the 7 other open
    models gets an empty view of the project, and its open diagrams, which show A1's classes, read
    all 7 of its neighbours again on the event dispatch thread.
  - Save All with 3 dirty models costs 13 s and 126 loads.
  - The disk check the file watcher runs after a save costs 65 ms (one load), small next to the
    above.
- **Find Usages** reads each other model twice: 14 loads, 1.3 s.
- **The Git view** loads every model to get its name: 8 loads, 0.9 s.
- **Review compare** of the largest model costs 0.8 s, writing and reading it in a temp folder.
  The diff after an edit is cheap (2 ms), so phase 4.4 of the plan (incremental diff) is low
  priority.
- **Opening** the 8 models costs 57 loads: 8 own loads plus 49 for each model's private copies of
  the other 7.
- **Memory grows faster than the model count.** The live heap is 17 MiB with one model open, 134
  MiB with 4 and 294 MiB with 8, for 10,948 records in all. Each open model holds its own copy of
  every other model, each with its own compiled profile environment: 8 own snapshots plus 49
  copies. The 585.6 MB "Memory used" reported for the reference project (garbage included) is consistent with
  this.
- **An ordinary edit is above the 100 ms target** with 8 models open: 212 ms in A8, because each
  refresh rebuilds the trees and views of all open models. docs/desktop-benchmark.md measured
  32 ms for a single 10,000-element model.

All of it was measured on APFS with a warm cache. On Windows (NTFS, Defender) each file read costs
more, so every load above costs more there. A Windows run is still to do.

## 2026-11-22, macOS, scale 1.0, after phase 1

Same machine, seed and project as the baseline above; only the changed steps are listed.

| Step | Baseline (ms) | After phase 1 (ms) | Model loads after phase 1 |
| --- | ---: | ---: | --- |
| Find Usages | 1257.4 / 1264.3 / 1264.3 | 656.7 / 730.8 / 730.8 | 7 (ProjectReferences.usages 7), was 14 |
| Git view refresh | 866.9 / 878.1 / 878.1 | 89.5 / 93.6 / 93.6 | 0, was 8; 3 git processes, was 12 |
| Save one edit (A1, including refresh) | 5109.5 / 5353.1 / 5353.1 | 4722.0 / 4864.5 / 4864.5 | 49 (ProjectModels.index 49), unchanged |
| Save All, 3 dirty models | 13074.1 / 13380.3 / 13380.3 | 5345.2 / 8509.4 / 8509.4 | 56 (ProjectModels.index 56), was 126 |

Open, the disk check, Review, the edit and the heap are within noise of the baseline.

- **Find Usages and the Git view** halve and drop by 90%, as planned.
- **Save one edit** still takes 4.7 s: the 49 reloads come from the other models' fresh, empty
  views (root cause 2), which only phase 2 removes. The single refresh saves about 0.4 s.
- **Save All** drops from 13.1 s to 5.3 s. With one refresh at the end, the other models'
  canvases reload their neighbours once rather than after each of the 3 saves: 56 loads instead
  of 126. The p95 of 8.5 s is one slow iteration; the max equals it.

## 2026-11-22, macOS, scale 1.0, after phase 2

Same machine, seed and project. Every model now sees the others through one shared `SavedModels`:
open models from memory, others read once.

| Step | Baseline (ms) | After phase 2 (ms) | Model loads after phase 2 |
| --- | ---: | ---: | --- |
| Open project and all models (cold, once) | 6067 | 1459 | 8 (GenericStore.open 8), was 57 |
| Find Usages | 1257.4 / 1264.3 / 1264.3 | 4.0 / 5.1 / 5.1 | 0, was 14 |
| Git view refresh | 866.9 / 878.1 / 878.1 | 87.5 / 99.1 / 99.1 | 0 |
| Save one edit (A1, including refresh) | 5109.5 / 5353.1 / 5353.1 | 201.2 / 202.7 / 202.7 | 0, was 49 |
| Save All, 3 dirty models | 13074.1 / 13380.3 / 13380.3 | 167.5 / 172.9 / 172.9 | 0, was 126 |
| Disk check after a save | 64.8 / 68.6 / 68.6 | 68.3 / 70.2 / 70.2 | 1 (Session.checkDisk 1) |
| Review compare with HEAD (A8) | 836.1 / 844.2 / 844.2 | 840.8 / 881.2 / 881.2 | 1 (Git.loadGeneric 1) |
| Edit in A8 (including refresh) | 212.3 / 219.0 / 219.0 | 222.7 / 226.2 / 226.2 | |
| Review diff after that edit (A8) | 2.2 / 2.5 / 2.5 | 2.3 / 2.6 / 2.6 | |

| Live heap after a full GC | Baseline (MiB) | After phase 2 (MiB) |
| --- | ---: | ---: |
| before opening | 11 | 11 |
| 1 model open | 17 | 17 |
| 4 models open | 134 | 32 |
| all 8 models open | 294 | 61 |
| after the saves | 326 | 62 |
| at the end | 300 | 68 |

- **No step reads another model from disk** when every model is open: open, Find Usages, save and
  Save All do one load per model opened and nothing else.
- **Save** meets its 1 s target (0.2 s, including the refresh). Save All is faster than one save
  was before: the dependents' refresh happens once, at the end.
- **Find Usages** (4 ms) meets its 100 ms target without the per-snapshot reverse index of plan
  step 2.7: only the models whose reference table lists the target are scanned, in memory.
- **Memory grows in line with the model count:** about 7.5 MiB per model at this size, one copy
  each. 61 MiB for 8 models, against 294 MiB before.
- **Unchanged:** the ordinary edit (still above its 100 ms target: the refresh rebuilds every open
  model's trees and views; phase 6.3), Review compare (phase 4) and the disk check (phase 3).

## 2026-11-22/23, the reference project on Windows, after phase 2

The reference project itself (8 models, 6,827 elements, 1,718 connections, 125 diagrams), on the user's
Windows 11 machine (28 processors, Oracle OpenJDK 27.0.1, heap limit 7.92 GB), with
`-Darchitect.stats=true` and the figures from Help ▸ About.

**Run 1:** open all 8 models, Find Usages, Git view, Review. The statistics were not reset after
opening.

| Operation | Count | Median ms | p95 / max ms | Loads |
| --- | ---: | ---: | ---: | --- |
| UI event ≥ 100 ms (stall) | 6 | 557.6 | 5477.5 | |
| model load (full) › GenericStore.open | 8 | 221.6 | 563.5 | 8 |
| model load (full) › SavedModels.load | 7 | 240.3 | 1118.6 | 7 |
| open model › session | 8 | 388.0 | 716.8 | |
| open model (after session) › first diagram | 8 | 19.2 | 1703.0 | |
| menu Find Usages | 1 | 6.0 | 6.0 | 0 |
| git view refresh | 2 | 2.4 | 1142.4 | 0 |
| review › read revision | 1 | 2193.9 | 2193.9 | 1 |
| review › diff | 1 | 6.5 | 6.5 | |
| refresh | 9 | 38.9 | 66.2 | |

Live heap after a full GC: 80.5 MB with all 8 models open. Before phase 2, About reported 585.6 MB
used, garbage included.

**Run 2:** statistics reset after opening, then edits (rename, form, shape moves, align), undo,
Save and Save All.

| Operation | Count | Median ms | p95 / max ms | Loads |
| --- | ---: | ---: | ---: | --- |
| edit (including refresh) | 16 | 151.7 | 238.3 | 0 |
| refresh | 23 | 80.7 | 88.0 / 89.6 | |
| refresh › canvases and views | 23 | 51.7 | 55.8 | |
| refresh › tree | 23 | 26.4 | 29.2 / 53.8 | |
| menu Save | 1 | 92.8 | 92.8 | 0 |
| menu Save All | 1 | 210.9 | 210.9 | 0 |
| save › write files | 3 | 42.7 | 81.2 | |
| disk check (file watcher) | 4 | 357.7 | 396.8 | 4 |
| validation (background) | 18 | 59.2 | 156.6 | 0 |
| diagram paint | 452 | 3.2 | 8.4 / 26.5 | |
| UI event ≥ 100 ms (stall) | 13 | 149.6 | 240.0 | |

Live heap: 107.5 MB.

What they show:

- **Phase 2 holds on Windows.** Find Usages takes 6 ms, saves take 93–211 ms, and no edit or save
  reads a model.
- **One full model load costs 220–240 ms here** (up to 1.1 s), against about 100 ms for a larger
  model on macOS. Every remaining load (open, Review, the disk check) is therefore 2–3× dearer.
- **Opening reads 7 models twice.** While a model opens, its validation and first diagram resolve
  references into models not open yet; those are read (`SavedModels.load`), then read again when
  they open (`GenericStore.open`). The benchmark project only references earlier models, so it
  never showed this. Open All is one 5.5 s event on the UI thread.
- **Review compare blocks the window for 2.2 s** (0.8 s on macOS): writing the revision to temp
  files and reading it back.
- **The disk check after a save costs 358 ms** on the watcher thread, holding the session lock
  (phase 3).
- **Edits are above target: 152 ms median, 238 ms p95.** The 13 stalls are all edits. About 80 ms
  is the refresh; most of the rest is the structural check before commit (see below).

## 2026-11-23, macOS, the edit broken down, and cached stereotype lookups

`ProjectBenchmark` with `-Darchitect.stats=true` now appends the statistics of its edit loop
(renames in A8, 2,411 items). New `command` stages split `Editor.execute`.

| Stage (median ms) | Before | After caching |
| --- | ---: | ---: |
| edit (including refresh) | 219.6 | 60.9 |
| command › apply edits | 0.8 | 0.8 |
| command › structural check | 163.3 | 19.5 |
| command › listeners (window refresh) | 55.7 | 40.4 |
| refresh › canvases and views | 32.0 | 27.3 |
| refresh › tree | 22.3 | 11.8 |
| validation (background) | 159.6 | 77.0 |

A Flight Recorder profile of the structural check showed 65% of it in
`ProfileEnvironment.constraints(id)`, which filters every constraint of the profile per item, and
49% in `isA`, a `List.contains` over the linearization. Neither answer changes once a profile is
compiled. `isA` now uses a cached ancestor set, and `constraints(id)`, `ownerRoles` and
`defaultRoles` are cached per stereotype (pair). The other steps after this change: save one edit
129 ms (was 201), Save All 158 ms (was 168), open 1.4 s.

### Load-count tests

`ProjectLoadCountTest` (standard suite) pins the same behaviour on a 3-model project, by reason:

| Action | Loads today |
| --- | --- |
| Open 3 models | GenericStore.open 3 (phase 2; was also ProjectModels.index 4) |
| Find Usages | none (phase 2; was incoming 2, shown 2, index 2) |
| Git view refresh | none, and 3 git processes (phase 1.1, 1.4; was Project.name 3) |
| Save one edit, other models show A1 on open diagrams | none (phase 2; was ProjectModels.index 4) |
| Same, without foreign views: the first edit in another model afterwards | none (phase 2; was ProjectModels.index 2) |
| Open A1 and A3 only: A2, which A3 references, is read once | GenericStore.open 2, SavedModels.load 1 |
| Then Find Usages, A2 unchanged / after its files changed | none / SavedModels.load 1 |
| Review compare | Git.loadGeneric 1 |

It also checks that a save and a Save All each send the window one workspace event (phase 1.3),
that other models are seen as saved (an unsaved reference or rename shows only after its save), and
that a save refreshes only the models that depend on the saved one.
Each improvement lowers its expected count in the same change.

To see who asked for each load in a running application, use `-Darchitect.trace.loads=true`. It
prints the stack of every load. `-Darchitect.trace=true` logs each load with its reason, and one
line per menu action with its time and loads.
