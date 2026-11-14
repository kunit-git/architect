# ADR 0017: Projects

Status: accepted. Projects, the profile library, references between models and foreign elements
on diagrams are implemented.
Date: 2026-11-14. Design reference: [projects](../projects.md).

## Context

A model folder is self-contained: it pins and embeds the exact profile versions it uses
([ADR 0013](0013-native-format-v2.md), [ADR 0015](0015-one-profile-per-model.md)), and references
resolve only inside it. Users need custom profiles to evolve without recreating models, a single
place for the profile versions a team shares, and references between models (a SysML block
satisfying a requirement kept in another model).

## Decision

1. **A project is a folder the user chooses**, typically one Git repository:
   `architect-project.json` (format 1: project ID, name, and the models it maintains by model ID
   and folder), `models/<slug>/` (ordinary format-2 model folders) and `profiles/<id>-<version>/`
   (the profile library). Several projects can exist; the desktop remembers recent ones.
2. **The desktop opens models from projects.** A model folder outside a project is offered for
   import (a copy; the source is not changed). Model commands of the CLI (`validate`, `diff`,
   `merge`, the Git merge driver, `profile upgrade`, …) keep accepting model folders, which Git and
   CI need.
3. **Profiles: library plus frozen copies.** Models still embed the exact version they use. The
   library is where versions come from: importing or creating a model adds its custom profile
   versions; a version never changes (same ID and version with different content is refused,
   `PROFILE_VERSION_CONFLICT`); upgrades are explicit, per model or for every model of a profile.
4. **Cross-model references:** a model records each foreign target it references in its root
   item's `architect:references` extension (model, stereotype, last known name); references stay
   plain UUIDs and resolve through a lookup of the model plus read-only snapshots of the project's
   other models (`ModelContext`, `ForeignModels`). A foreign target must have a stereotype the referencing profile knows, so only
   models of the same language (or a language built on it) reference each other. Foreign elements
   may be shown on diagrams (a view of this model, drawn from a snapshot with the shown foreign
   items added, `ModelContext.shown`) but are edited only in their own model; an unresolved foreign
   reference or view is a warning, never a reason a model cannot open.

## Rejected

- **One tool-managed global folder for all models.** Conflicts with one Git repository per team or
  system, branches and clones, CI, and several unrelated projects.
- **Models that reference library profiles without embedding them.** Lighter, but a model could no
  longer leave its project, the format would change, and an upgrade would hit every model at once.
- **Editing another model's elements from the referencing model.** Needs transactions and saves
  across models and makes review per model impossible.

## Consequences

- New module `architect-project` (generic: no language module).
- New CLI `project init|import|new|add-profile|list|validate`; `mcp --project <dir> --model <id>`.
- Desktop: New/Open Project, Import Model, a Project panel; profile upgrades consult the library.
