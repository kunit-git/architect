# Profile performance budgets

These proposed budgets extend the
[performance measurement contract](performance.md), whose method (reference machine, 5 warm-ups
and at least 30 measured iterations, median/p95/max, GC pauses and EDT stalls recorded, no
wall-clock assertions in the unit suite) applies unchanged.

## Baseline the budgets are derived from

Historical measurements used to propose the budgets, 10,001 elements unless stated:

| Measurement | Baseline (median / p95) | Source |
| --- | --- | --- |
| Load: discover, parse, canonical check | 270.6 / 471.6 ms | [storage-benchmark.md](storage-benchmark.md) (reference Mac) |
| Validate loaded snapshot | 7.6 / 13.6 ms | storage benchmark |
| Save ten renamed classes, journaled | 157.5 / 1838.5 ms | storage benchmark |
| Open (index + structural validation), in memory | 10.9 / 18.9 ms | [edit-benchmark.md](edit-benchmark.md) (Linux container, JDK 21) |
| Rename / move / create / delete / duplicate | ≤ 9.5 / ≤ 16.7 ms | edit benchmark |
| Desktop rename including UI refresh | 32.3 / 48.2 ms | [desktop-benchmark.md](desktop-benchmark.md) |
| Drag frame, 200-shape diagram | 5.4 / 6.9 ms | [diagram-benchmark.md](diagram-benchmark.md) |

## First measurements: SysML with resident standard libraries

Informal numbers, not yet taken with the measurement contract (one JVM, 4 iterations, no
warm-up separation), on an Apple M3 Max with JDK 25, 2026-11-16:

| Measurement | Result |
| --- | --- |
| KerML libraries (3 archives): items, size on disk | 3,317 items, 1.2 MB in 3 files |
| SysML libraries (7 archives): items, size on disk | 12,131 items, 5.2 MB in 29 files (Quantities and Units split per top-level package to stay under the 1 MiB file limit) |
| Packed SysML package archive | 5.1 MB |
| Compile the SysML profile with all 10 libraries | 569 ms first in a JVM, 143–204 ms after |
| Regenerate the 7 SysML libraries from the pinned archives (`Sysml2Libraries`) | 2.6 s wall |
| Read, write and reread the 7 SysML libraries as text (12,131 items) | 4.6 s wall |

The cold compile is inside the proposed 3 s budget below. The contract measurement is still owed.

## Proposed budgets

"Regression" budgets compare the generic implementation with the row above on the same machine
and the same generated UML model; absolute budgets apply to every bundled profile.

| Scenario | Budget | Kind |
| --- | --- | --- |
| Compile the bundled UML profile (descriptors, rules, notation) | p95 ≤ 500 ms cold; ≤ 50 ms from the verified compile cache | absolute |
| Compile the SysML profile including all 10 KerML/SysML standard libraries | p95 ≤ 3 s cold; ≤ 300 ms from cache | absolute |
| Compile the BPMN profile | p95 ≤ 500 ms cold | absolute |
| Load 10,000 items with representative diagrams, any bundled profile, environment cached | p95 ≤ 5 s (unchanged target); ≤ 1.5× the baseline load for UML | absolute and regression |
| Structural validation of 10,000 items | ≤ 2× the baseline 13.6 ms p95 | regression |
| Ordinary edit at 10,000 items (headless commit path) | ≤ 1.5× the baseline p95 per edit kind; never above 100 ms | regression and absolute |
| Ordinary edit at 10,000 items including UI refresh | p95 ≤ 100 ms (unchanged target) | absolute |
| SysML derived-semantics update after one edit, 10,000 items plus libraries | p95 ≤ 100 ms incremental; full recompute reported separately | absolute |
| Save 10 dirty records | p95 ≤ 1 s; no lock or package file written | absolute |
| Drag frame, 200 shapes, any notation family (incl. lanes, sequence, attached shapes) | p95 ≤ 16.7 ms | absolute |
| SVG export, 200-shape diagram | p95 ≤ 1 s | absolute |
| Import/export of a 10,000-element standard file (XMI, BPMN XML, SysML text) | p95 ≤ 10 s, with the loss report | absolute |

## New fixtures needed

The current generator (`UmlGenerator`, in the architect-profile-uml test kit) produces packages, primitive types, classes, attributes,
operations, parameters, associations, generalizations and class diagrams with their nodes and edges. Budgets are measured on:

- **UML**: the generator extended to every stereotype in the UML profile with realistic ratios,
  plus 1k/10k/100k sizes as today.
- **SysML**: OMG's vehicle example (`ptc/25-04-31.sysml`, pinned in
  [artifacts.json](standards/artifacts.json)) replicated to 10,000 authored elements, with every
  standard library loaded.
- **BPMN**: a collaboration of 20 pools with 2,000 flow nodes, boundary events, lanes and message
  flows, with BPMN DI.
- **Custom**: `samples/profiles/services` at 10,000 items.

These are measurement targets, not delivery estimates. Qualify them with the current runtime
and realistic language fixtures before making performance claims.
