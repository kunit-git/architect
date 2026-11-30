# Edit benchmark results

> **Format-1 baseline.** These results were measured on the format-1 UML implementation before
> profile milestone 4b removed it. The benchmark now measures UML models on the profile runtime
> (`UmlGenerator` in the architect-profile-uml test kit, shaped like the former
> `ModelGenerator`), so the table is the baseline the [profile budgets](profile-performance.md)
> compare against; rerun it on the same machine to compare.

Java 21.0.12.1 (Ubuntu), Linux 6.18.44-fc-v140 amd64, 4 CPUs, max heap 4096 MiB. Seed 20261020.

Milliseconds as median / p95 / max over 30 iterations after 5 warmups.

| Elements | Open (index + structural validation) | Rename | Move class | Create attribute | Delete class | Duplicate class | Undo |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1,001 | 2.4 / 4.4 / 10.1 | 2.0 / 3.1 / 3.4 | 1.6 / 1.8 / 2.1 | 1.7 / 2.1 / 4.7 | 1.6 / 1.9 / 2.2 | 1.7 / 2.7 / 2.9 | 0.2 / 0.3 / 0.3 |
| 10,001 | 10.9 / 18.9 / 22.6 | 9.1 / 16.7 / 19.0 | 9.2 / 13.7 / 14.9 | 8.9 / 15.6 / 16.1 | 9.3 / 14.5 / 18.7 | 9.5 / 13.2 / 19.9 | 1.8 / 2.0 / 2.1 |
| 100,001 | 171.2 / 1176.1 / 1183.9 | 195.8 / 1018.7 / 1431.4 | 194.6 / 735.8 / 873.7 | 189.5 / 260.1 / 263.5 | 209.7 / 277.6 / 297.4 | 211.7 / 254.7 / 255.3 | 21.5 / 73.6 / 77.6 |
Caveats: measured in a 4-CPU Linux cloud container on **Java 21** (the build's JDK 25 was not
available there; the code uses no Java 22+ features), warm JVM, generator seed 20261020, not
on the Phase 1 reference Mac. Each command runs through the full commit path: transaction
working copy, delta, snapshot build, incremental index update and structural validation.
Saving is excluded (see [storage-benchmark.md](storage-benchmark.md)). Rerun on the reference
machine with JDK 25 before treating these as certified numbers.

- At 10,000 elements every edit kind is far inside the 100 ms target (p95 ≤ 17 ms). UI
  update time (Phase 3) is not included.
- At 100,000 elements edits take about 0.2 s (median), with p95 up to about 1.2 s (open:
  1,176 ms; rename: 1,019 ms) and a slowest single rename of 1.4 s. The tail has not been
  attributed: GC pauses were not measured. Cost
  is linear: each commit copies the snapshot maps and re-runs structural validation. This
  remains an exploration size; persistent maps and incremental structural checks are the
  identified optimizations if pilots need it.
- Undo applies a stored record delta and skips validation (linear history guarantees the
  restored state existed before), so it is about ten times cheaper than an edit.

Run it with:

```sh
./mvnw -pl architect-profile-uml -am test -Djacoco.skip=true -Dtest=EditBenchmark \
  -Dsurefire.failIfNoSpecifiedTests=false -Darchitect.benchmark=true
```
