# ADR 0018: KerML profile and engine, text notation and record migrations

Status: accepted. Implemented: record migrations, SV2-03 (`org.architect.sysml2` 1.3.1), the
KerML/SysML coverage maps (phase 1); the textual notation parser, canonical printer and `.kpar`
reader in `architect-profile-kerml` (phase 2); and phase 3: `org.architect.kerml` 1.0.0 and
`org.architect.sysml2` 2.0.0 (frozen), the text ↔ items mapping, the ten standard libraries as
resident libraries, and the 1.x → 2.0.0 migration. Phase 4 so far (kerml 1.1.0, sysml2 2.1.0, in
development): the `EditPolicy` contract, expressions parsed and their names resolved and checked,
names in expressions following renames and moves, multiplicity, distinguishability (inherited
members included), end, typing, expression type and unit checks, derived effective types and
inherited features, SysML declarations and inherited ports on the resolver, and the KerML and
SysML validation constraints mapped one by one (64 KerML and 78 SysML rows: a rule, a resolver
check, or the representation that settles them), and the implicit specializations by kind and in
context (124 rows, shown as the derived `supertypes`); the rest stay open in the coverage maps.
Phase 5: the `TextNotation` contract and its KerML/SysML implementation (identity
matching, deletions), `ImportItems` deletions, binary exports, the `sysml-text`/`kerml-text`
formats, the CLI `text`, `export --format` and `import --format [--replace]`, and the MCP text
tools. Phase 6: the desktop text view (RSyntaxTextArea; apply, sync, Reload/Re-apply with a
line merge, text diagnostics in Problems). Phase 7: the `kpar` format (one file per top-level
package, library usages as references, additive or replacing import) and the `sysml-xmi`/`kerml-xmi`
formats against a metamodel table generated from the pinned `KerML.xmi`/`SysML.xmi`; `XmlNode`
moved to `architect-interchange`; file imports match top-level elements by name only. Phase 8: SysML labels resolved and quoted as
the text would be, unresolved references shown; recipes that place a library item (`start`,
`done`); event occurrences on lifelines; derived `exposedElements` of view usages with filter
evaluation, the stereotype `viewContent` and the browser and grid views; the Pilot oracle suite
(`scripts/pilot.py`, `PilotOracleTest`, CI job `oracle`). The geometry view and drawing a view
usage's exposed elements on the graphical views are open. kerml 1.1.0 and sysml2 2.1.0 are frozen after phase 8.
The text notation contract, text view and interchange are the
[phased plan](../roadmap.md#sysml-2-and-kerml).
Date: 2026-11-15. Review: [FIX_SYSML_V2.md](../../FIX_SYSML_V2.md) (SV2-01…14).

## Context

The bundled `org.architect.sysml2` 1.3.0 is a graphical authoring subset. It has no KerML
resolution or standard libraries, expressions are opaque text, relationship folding has no
reconstruction contract and there is no standard interchange. The owner wants full SysML 2.0 /
KerML 1.0 support, where one model can be edited as SysML/KerML text or through the existing
editors. ADRs 0011–0017 still apply: profiles are data, semantics are reviewed Java
capabilities, generic modules never name a language, edits are transactions, and a model has one
root profile whose dependencies are ingredients.

## Decision

1. **Items stay canonical.** SysML/KerML text is a generated, editable projection of a
   namespace. Applying text means parse, diff against the items, then one transaction. `.sysml`
   and `.kerml` files are interchange, not storage.
2. **KerML is its own bundled profile, `org.architect.kerml`, with an engine module
   (`architect-profile-kerml`).** `org.architect.sysml2` depends on it, as `org.architect.sysml1`
   depends on UML, and its root stereotype becomes `org.architect.kerml:RootNamespace`.
   KerML-only models are possible. The engine is a hand-written parser (KerML 1.0 §8.2 plus a
   SysML 2.0 §8.2 dialect), a canonical printer, a resolver (`Kerml.of(env, model)`), an
   expression parser and typer, and the item mapping. It has no third-party dependencies.
3. **Capabilities.** ADR 0016 §2 and ADR 0014 §2 name `org.architect.sysml.kerml-resolution`. It
   is renamed `org.architect.kerml.semantics/1` (derivations, constraint checks and an edit
   policy), next to `org.architect.kerml.text/1` (a text notation).
4. **Generic contracts** (in `architect-profiles` and `architect-commands`; no language names):
   - `RecordMigration`: reviewed Java installed with the capabilities, keyed by root profile and
     the version ranges it moves from and to. It supplies a mapping (the JSON shape of an upgrade
     mapping file) and record rewrites. It runs in the upgrade transaction after `ChangeProfile`
     (`MigrateRecords`, then `RewriteRecords`), so the result is validated under the new profile
     and is one undo step. `ProfileMigration.plan` finds it, so the desktop banner,
     `profile upgrade`, `project upgrade` and MCP `plan_profile_upgrade`/`apply_profile_upgrade`
     need no mapping file. A user's mapping is applied on top. Two migrations that claim the
     same upgrade are refused at installation.
   - `TextNotation`: `print(env, lookup, scope)` returns text with spans, `parse(…)` returns a
     scope-complete `TextChange` (records, deletions, ranged diagnostics, notes), and `tokens`
     drives highlighting. `architect-commands` turns a change into edits.
   - `EditPolicy`: `follow(env, before, after, delta)` returns records to rewrite. The editor runs
     installed policies once per transaction, after the edits and before validation, without
     recursion. This is how expressions follow a rename or move.
   - **Resident libraries**: a library flagged `"resident": true` is supplied by the environment
     for every model of its profile and of profiles that depend on it. A resident item is found
     by ID, like a foreign item (ADR 0017 §4), and is never stored, iterated, diffed or merged as
     model content.
   - A **`text` view kind** (`{"kind":"text","text":{"notation":…}}`), which stores only its owner
     scope and has no palette, recipes or layout.
   - `ImportItems` gains deletions, for replace imports and text apply. Exports carry bytes and a
     `binary` flag (for `.kpar`).
5. **Interchange.** `.sysml`/`.kerml` text, `.kpar` and XMI, in a new module
   `architect-interchange-sysml`. The JSON interchange named in ADR 0016 §4 and ADR 0014 §2 is
   dropped from this delivery. Each format works from the resolved model and reports what it
   cannot express as an explicit loss.
6. **Libraries** are generated from the pinned `.kpar` sources by the engine's parser and
   committed as resident library JSON. This replaces ADR 0016 §1, generation of the profile from
   `KerML.xmi`/`SysML.xmi`, which the 2026-11-08 update had already abandoned for the profile.
7. **Desktop text view** on RSyntaxTextArea (BSD-3-Clause), printed canonically: comments and
   documentation are elements, while whitespace and `//` notes are not kept. Apply is
   Ctrl/Cmd+Enter; Ctrl/Cmd+S stays the model's Save.
8. **Baseline and oracle** (ADR 0016 Q2 and Q3, answered 2026-11-15): keep SysML 2.0 / KerML 1.0.
   A checksum-pinned Pilot `2026-04` may be downloaded in development and CI as a test-only
   oracle. It is never on the runtime class path and never shipped.
9. **Schema version.** The `text` view kind and the `resident` library flag are additive. A
   reader that does not know them refuses the package with an unknown-key error rather than
   misreading it, so definition `schemaVersion` stays 1. Packages that use them can only be
   compiled by an Architect that has them, which bundled packages always are.

## Consequences

- The sysml2 profile changes representation in 2.0.0 (connector chains, typings, owned
  documentation, dependency clients, transition sub-items). Its 1.x → 2.0.0 migration is a
  `RecordMigration`. SV2-03 already ships this way: sysml2 1.3.1 derives `isReference` for
  attribute and reference usages, and its migration drops the stored flags of 1.x models.
- A kerml release needs a matching sysml2 release, because dependencies are pinned by exact
  version.
- Coverage is tracked row by row in `docs/standards/kerml-coverage.csv` and
  `sysml-coverage.csv`, with ratchets on the open rows (`Sysml2CoverageTest`). Until the KerML
  profile exists, KerML evidence resolves against the SysML profile.
- A synchronized text editor is no longer outside the delivery (docs/architecture.md, roadmap).
