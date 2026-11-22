# Project benchmark results

Baseline for [PERFORMANCE_PLAN.md](../PERFORMANCE_PLAN.md), measured before any of its fixes. It
comes from the opt-in `ProjectBenchmark` (architect-desktop): a project of 8 generated UML models
shaped like the reference project, which all reference one hub model, all open in one window and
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

### Load-count tests

`ProjectLoadCountTest` (standard suite) pins the same behaviour on a 3-model project, by reason:

| Action | Loads today |
| --- | --- |
| Open 3 models | GenericStore.open 3, ProjectModels.index 4 |
| Find Usages | ProjectReferences.incoming 2, ProjectReferences.shown 2, ProjectModels.index 2 |
| Git view refresh | Project.name 3 |
| Save one edit, other models show A1 on open diagrams | ProjectModels.index 4 (during the save) |
| Same, without foreign views: the first edit in another model afterwards | ProjectModels.index 2 |
| Review compare | Git.loadGeneric 1 |

Each improvement lowers its expected count in the same change.

To see who asked for each load in a running application, use `-Darchitect.trace.loads=true`. It
prints the stack of every load. `-Darchitect.trace=true` logs each load with its reason, and one
line per menu action with its time and loads.
