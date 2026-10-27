# ADR 0015: One profile per model

Status: proposed with profile milestone 0; subject to owner review at that milestone's exit gate.
Date: 2026-10-27. Implements the confirmed decision "exactly one profile per model".
Plan: [PLAN_PROFILE.md](../../PLAN_PROFILE.md) §4.3.

## Decision

1. **The manifest selects one root profile**, pinned by ID, package version and digest
   ([ADR 0013](0013-native-format-v2.md) §2). Every stereotype, diagram type, rule, recipe and
   capability used by the model must resolve in that profile's dependency closure.
2. **Dependencies are ingredients, not additional active profiles.** A profile may depend on
   reusable definitions or specialize a base profile; it decides which of that vocabulary it
   exposes. A custom profile that imports UML, SysML or BPMN vocabulary must itself declare the
   ownership, reference, connection and view rules that join them; a shared namespace alone does
   not make a cross-language relationship valid.
3. **The binding is chosen when the model is created and is stable.** Changing it is an explicit
   conversion with a validated mapping; no general conversion between unrelated languages is
   offered or advertised.
4. **Transactions are bound to an environment.** Every transaction, undo entry, preview receipt
   and MCP change set records the environment digest it was checked under; replaying it under a
   different digest is refused as stale, exactly as a stale revision is today.
5. **Imports respect the binding.** An interchange file for another language is rejected or
   offered as a new model with the matching profile; it never changes an existing model's
   language.
6. **Upgrades are explicit.** A new package version is adopted only by an upgrade transaction
   that previews affected items and rewrites the lock (PLAN_PROFILE.md §6.3); opening a model with
   a newer bundled package installed changes nothing.

## Rejected

- **Several active profiles per model (UML plus SysML plus a custom one).** Contradicts the
  confirmed decision; every cross-language rule would be implicit.
- **Selecting the profile per diagram.** Diagrams are views of one model; their element rules
  would conflict.

## Consequences

- The new-model flow (desktop, CLI `init`, MCP) asks for a profile; existing UML-only defaults
  become the bundled UML profile.
- MCP capability responses include the profile ID, version and environment digest.
- The derived-profile example of PLAN_PROFILE.md §11 (a profile extending bundled UML) is the
  test that "dependency, not mixing" works.
