# Standards baseline and coverage inventories

UML, SysML 2.0 and KerML are implemented against the pinned baselines below: Architect registers
their language modules and interchange formats. BPMN artifacts are inventoried for a future
provider. Changing a baseline requires an explicit design decision.

| Profile | Standard | Pinned machine-readable artifacts |
| --- | --- | --- |
| UML | UML 2.5.1 (`formal/17-12-05`, URI `http://www.omg.org/spec/UML/20161101`) | `UML.xmi`, `PrimitiveTypes.xmi`, `StandardProfile.xmi`, `UMLDI.xmi` |
| SysML | SysML 2.0 (URI `…/SysML/20250201`) | `SysML.xmi`, `SysML.json`, 7 library `.kpar` files, the informative vehicle example `ptc/25-04-31.sysml` (a machine-readable example, not normative) |
| SysML (foundation) | KerML 1.0 (URI `…/KerML/20250201`) | `KerML.xmi`, `KerML.json`, `KerML-Model-Interchange.json`, 3 library `.kpar` files |
| BPMN | BPMN 2.0.2 (`formal/13-12-09`; machine-readable files dated 20100501) | `BPMN20.cmof`, `BPMNDI.cmof`, `DC.cmof`, `DI.cmof`, `Infrastructure.cmof`, `BPMN20.xsd`, `Semantic.xsd`, `BPMNDI.xsd`, `DC.xsd`, `DI.xsd` |

Each specification PDF is pinned as well. [artifacts.json](artifacts.json) lists the pinned files with
URL, size and SHA-256, retrieved 2026-10-27. The ten model-library source archives are included
with their [redistribution notices](../../third-party/sysml-model-libraries/README.md).
The verification workflow downloads the pinned artifacts into `target/standards` and checks them.

## Reproducing the inventories

```sh
python3 scripts/standards.py fetch                 # downloads and verifies every pinned artifact
./mvnw -pl architect-interchange-uml -am test -Dtest=NativeInventoryTest -Dsurefire.failIfNoSpecifiedTests=false
python3 scripts/standards.py inventory --check     # fails if a committed inventory is stale
python3 scripts/standards.py inventory             # regenerates after a deliberate change
```

`NativeInventoryTest` keeps [uml-native.csv](uml-native.csv) (every concrete kind of the UML
profile, its UML metaclass and its stored properties) equal to the profile; regenerate it with
`-Darchitect.updateInventory=true`. The script joins it with the UML metamodel, so the
inventory's `native` and `status` columns follow the code. The output depends only on the pinned
artifacts and that file (Python standard library only, sorted output).

## Inventory format

One CSV per standard in [inventory/](inventory/), one row per construct, sorted by `id`:

| Column | Meaning |
| --- | --- |
| `id` | Stable row ID, for example `uml:Class::isAbstract`, `uml:Operation::[at_most_one_return]`, `sysml-view:InterconnectionView` |
| `standard`, `clause`, `package` | Where the construct is defined. UML clauses come from the metamodel package (clause 7–22, Annex A diagrams, Annex B DI); SysML and KerML metaclasses are clause 8.3 and libraries clause 9; BPMN clauses are filled in by the prose audit |
| `construct` | `metaclass`, `property`, `query` (operation), `constraint`, `enumeration`, `literal`, `primitive`, `stereotype`, `library`, `library-package`, `view-definition`, `diagram`, `interchange`, `native-only`; diagram-interchange rows are prefixed `di-` |
| `classification` | `abstract`, `derived`, `union`, `read-only`, `stored`, `concrete`, `library`, `notation`, `interchange` |
| `multiplicity`, `type` | Property multiplicity and type; a metaclass's supertypes |
| `native` | Native kinds or fields that implement the row today |
| `status` | `open` (no implementation evidence), `partial` (a native counterpart exists; full coverage not shown), `abstract` (needs no concrete creation path), `decision` (a native field needing a mapping or extension decision), `artifact-defect` (the published artifact is inconsistent); for UML metamodel rows, the outcome of the coverage map below |

### UML coverage map

[uml-coverage.csv](uml-coverage.csv) is reviewed by hand, not generated. It has one row for every
UML `metaclass`, `property`, `enumeration`, `literal`, `primitive`, `stereotype`, `constraint`
and `query` row, with an `outcome`, the profile `evidence` and a `note`; `scripts/standards.py`
copies the outcome into the inventory's `status`. Outcomes: `implemented` (evidence required),
`derived` (computed from what the evidence or note names), `abstract`, `library` (standard
library content), `scope` (outside the confirmed scope, with the reason) and
`open`. Evidence tokens: `library:Library/Name` an item of a library of the package (required for `library` rows), `S` a stereotype, `S.key` a property, `S.key[].field` a structure field,
`S.key=literal` an enumeration literal, `S/role` a containment role, `S#role` a connection role,
`rule:CODE` a declarative constraint and `check:CODE` a capability check. `UmlCoverageTest`
(architect-profile-uml) fails the build when a row is unmapped, a token names nothing in the
compiled profile, or the number of `open` rows differs from its ratchet, which may only fall.
A native text standing for a value specification or behavior is recorded as `open` with the
UB-S row it belongs to, not as `implemented`.

The coverage dimensions (`descriptor/service → creation/editing path →
validation → notation/view → import/export → positive and negative fixtures`) record evidence as each
language implements rows. `partial` is never promoted to complete by generation.

### Current counts

See [inventory/summary.md](inventory/summary.md), generated from the inventories. UML 2.5.1
(2026-11-07):

| Rows | Outcomes |
| --- | --- |
| 242 metaclasses | 188 implemented, 5 derived, 49 abstract |
| 622 properties | 470 implemented, 152 derived |
| 449 constraints, 205 queries | 430 implemented, 13 derived, 6 scope; 2 implemented, 203 derived |
| 13 enumerations, 62 literals | 12 and 58 implemented, the rest derived |
| 5 primitive types, 33 standard-profile stereotypes | `library`: shipped in the bundled package's `PrimitiveTypes` and `StandardProfile` libraries |
| 14 diagram families | implemented |
| 136 `di-*` rows (UMLDI and DI) | 131 open, 5 abstract; evidence audit pending |
| 2 `interchange` rows | 1 partial (XMI), 1 open (UMLDI) |
| 103 `native-only` rows | `decision` |

`UmlCoverageTest.OPEN == 0` covers the metamodel rows of the coverage map only (`metaclass`,
`property`, `enumeration`, `literal`, `primitive`, `stereotype`, `constraint`, `query` and
`diagram`). It does not cover the `interchange` and `di-*` rows. UMLDI import/export and independent
producer fixtures are implemented (see [UML design](../uml-design.md#xmi-and-diagram-interchange)),
but these inventory rows still need an evidence audit. Their old statuses must not be read as
proof that diagram interchange is absent or as a full conformance claim.

SysML 93 metaclasses, 218 properties, 365 constraints, 7 libraries with 58 packages, 8 standard
view definitions; KerML 82 metaclasses, 210 properties, 258 constraints, 3 libraries; BPMN 139
metaclasses, 330 properties, 4 diagram kinds, plus DI.

## What the generated rows do not cover

The machine-readable files seed the inventories; they are not the whole requirement. The prose
audit, done per language and recorded as added rows with `construct` `notation` or
`rule`, must cover:

- **UML**: notation in each clause's *Notation* subclauses and Annex A, semantic rules stated
  only in prose, standard-profile keyword notation.
- **SysML/KerML**: clause 8.2 concrete syntax (textual and graphical BNF), clause 8.4 semantics
  (implicit specializations, required library types), and the views and renderings of clause 9.
- **BPMN**: constraints stated in the specification tables (the CMOF has none), the notation of
  clause 7 and 12 (markers, event variants, gateway kinds), conformance categories of clause 2.
  The CMOF also has no clause structure, so `clause` is filled in by this audit.

## Pilot oracle

`python3 -I scripts/pilot.py fetch` downloads the SysML v2 Pilot Implementation `2026-04` into
`target/pilot`, checking the size and SHA-256 of the release archive and of its kernel JAR, and
extracts only the JAR and its `sysml.library`. It is a test-only oracle (ADR 0018 §8), never on
Architect's class path and never shipped. `PilotOracleTest` (architect-profile-sysml2) runs
[`scripts/sysml-study/Oracle.java`](../../scripts/sysml-study/Oracle.java) with it in its own JVM
on the [shared fixtures](../../scripts/sysml-study/README.md) and OMG's vehicle example, and
compares its declared typings, specializations, subsettings and redefinitions (by qualified name)
and its error lines with Architect's. The differences are kept in
`architect-profile-sysml2/src/test/resources/oracle/pilot-differences.txt`; the test fails when
they change. Without the download the test is skipped locally; the CI job `oracle` requires it.

The recorded differences on 2026-11-16 (17), by cause:

- **Folded in Architect:** an accept action's payload is stored as text, so the Pilot's payload
  typing has no counterpart; the ends of `allocate a to b` stay unnamed where the Pilot names them
  after the definition's ends; an unnamed objective is not named after the objective it implicitly
  redefines (`tradeStudyObjective`).
- **Checks only the Pilot makes:** "Must reference an occurrence" (4), "Subject must be first
  parameter" (2), an inaccessible feature, and flow ends without dot notation.
- **Checks only Architect makes:** the specialization cycle in `invalid.sysml`, a bound feature's
  conformance as an error (the Pilot warns), and the unit mismatch `velocity = 0 [m]` in the
  vehicle example.

## Findings

- **Published SysML library index defects.** `Systems-Library.kpar` indexes `AnalysisCases` as
  `AnalysisCase.sysml` (the file is `AnalysisCases.sysml`) and contains macOS `.DS_Store` and
  `__MACOSX/` entries; `Requirement-Derivation-Domain-Library.kpar` indexes
  `RequirementsDerivation.sysml` (the file is `RequirementDerivation.sysml`). Rows with status
  `artifact-defect`; the loader must diagnose them ([ADR 0016](../adr/0016-sysml-semantic-backend.md)).
- **Few abstract KerML/SysML metaclasses in the XMI.** Only 4 SysML and 4 KerML classes are marked
  `isAbstract` in the published XMI; abstractness of the others must come from the specification
  text, not from the artifact.
- **UML native coverage** is detailed in [uml-baseline.md](uml-baseline.md).
- **KerML and SysML coverage** is mapped row by row in [kerml-coverage.csv](kerml-coverage.csv) and
  [sysml-coverage.csv](sysml-coverage.csv), with outcomes `implemented`, `partial`, `derived`,
  `folded`, `abstract`, `library`, `scope` and `open` and evidence in the bundled profile.
  `Sysml2CoverageTest` checks them and lets the number of open rows only fall.

## Capability-backed constraints

[capability-constraints.csv](capability-constraints.csv) lists every constraint of a bundled
package that a Java capability checks, with the capability and version the package pins and the
reason the rule language cannot express it. `CapabilityContractCoverageTest`
fails when a capability-backed constraint has no row or a row no longer matches one. Rows whose
reason starts with "candidate" could become schema 2 rules when their package's next version is
cut.
