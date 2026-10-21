# Performance measurement contract

These are targets. Phase 1 storage measurements are in
[storage-benchmark.md](storage-benchmark.md) (one reference machine, warm cache); Phase 2
in-memory edit measurements are in [edit-benchmark.md](edit-benchmark.md) (cloud container,
JDK 21, not yet the reference machine). The Phase 0 shell uses six fixture elements
and two drawn classes, so it cannot validate large-model performance.

| Scenario | Initial target | Measurement stage |
| --- | --- | --- |
| Open 10,000 semantic elements with representative diagrams | p95 ≤ 5 s | Phase 1/2 |
| Ordinary tree/property edit | p95 ≤ 100 ms from action to visible result | Phase 3 |
| Save 10 dirty records | p95 ≤ 1 s; only expected records touched | Phase 1/2 |
| Pan/drag 200-node diagram | target 60 FPS; record p95 frame duration | Phase 4 |
| 100,000 semantic elements | exploration; no support promise | Phase 1/8 |

Record CPU, RAM, OS, filesystem, Java vendor/version, heap limits, display scaling,
commit, model generation seed, record/diagram counts and bytes. Distinguish cold
filesystem cache from warm JVM/cache results. Run 5 warmups and at least 30 measured
iterations for timings; report median, p95, max, and raw samples. Record GC pauses and
EDT stalls, not just total throughput. Never add flaky wall-clock assertions to the
standard unit suite.

Phase 1 experiment order: 1k/10k/100k semantic records, directory sharding/discovery,
full read versus dirty-record writes, Git status and branch/merge/rebase timings.
For rename, package move, and shape move, report file count and bytes changed. A
rename touches one semantic record; a package move does not rewrite descendants;
a shape move changes presentation only. Explicit consequences such as connected
edge geometry must be reported separately.

The local smoke reference was macOS arm64, Temurin 25.0.4.1, Maven 3.10.0. No
performance threshold or cross-platform rendering equivalence has been certified.
