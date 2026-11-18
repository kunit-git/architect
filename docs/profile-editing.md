# Profile editing

A custom profile evolves by **new versions**: a released version never changes
([projects](projects.md#profile-library)). Profile editing prepares the next version of a library
profile from typed edits, checks it, and adds it to the project's library; models then move to it
by an ordinary [profile upgrade](projects.md#profile-library). It is the foundation of a future
graphical profile editor and is used today from the CLI, MCP (`create_profile`, `edit_profile`, see
[MCP](mcp.md)) and Java.

## Model

- **`ProfileDraft`** (`architect-profiles`) is an editable copy of a released package. It is
  immutable: applying an edit returns a new draft, so an editor keeps earlier drafts for undo.
  Its files are always the definition JSON of an ordinary package (canonical form), so the result
  can be read, diffed and reviewed like a hand-written profile.
- **`ProfileEdit`** is one change. Edits change the definition files; whether the result is a
  valid profile is decided by compiling the draft, not by the edit.
- **`ProfileDraft.check`** compiles the draft against the library and the bundled profiles, and
  diffs it with the version it started from (`ProfileDiff`: presentation, additive or breaking).
  Beyond compilation problems, a draft must change something (`NO_CHANGE`) and raise its version
  (`VERSION_NOT_RAISED`). `next(impact)` suggests the version: the next major version for a
  breaking change, else the next minor.
- **`Project.draftProfile` / `publishProfile`** start a draft from a library version (the newest
  by default; `NOT_IN_LIBRARY` otherwise) and add a checked draft as a new library version
  (`INVALID_PROFILE` when it has errors; `PROFILE_VERSION_CONFLICT` when that version exists
  with different content).

Bundled profiles (`org.architect.*`) cannot be edited (`BUNDLED_PROFILE`): create a profile that
depends on one instead.

## New profiles

`ProfileDraft.create(id, label, license, base)` starts a profile that **extends** `base`
([profile definition §14](profile-definition.md#14-extending-a-bundled-profile)): version 1.0.0,
depending on `base`'s exact version, with its root stereotype and entry diagrams, and no
definitions yet. Edits then add the specializations (a `put` of a stereotype that `specializes` a
base stereotype). It is checked like any draft, except that there is nothing to diff: instead its
ID must be new (`PROFILE_EXISTS` when the library or Architect already has it), and IDs under
`org.architect` are reserved (`INVALID_EDIT`). `Project.publishProfile` adds it to the library.
MCP `create_profile` does this in one call ([MCP](mcp.md#project-tools)); later versions come from
`edit_profile`.

## Edits

An edit file is `{"edits": [...]}` or a bare array, applied in order:

| `op` | Fields | Does |
|---|---|---|
| `setVersion` | `version` | sets `packageVersion` |
| `setDependency` | `id`, `version` | sets the version of the dependency on profile `id`, to move an extension to another release of its base ([profile definition §14](profile-definition.md#14-extending-a-bundled-profile)) |
| `setLabel`, `setDescription` | `label`, `description` | sets the manifest field |
| `put` | `kind`, `definition` | adds a definition, or replaces the one with the same ID |
| `remove` | `kind`, `id` | removes a definition and its file |
| `putProperty` | `stereotype`, `property` | adds a property to a stereotype, or replaces the one with the same `key` |
| `removeProperty` | `stereotype`, `key` | removes a property |
| `putAsset`, `removeAsset` | `path` (under `assets/`), `svg` | adds, replaces or removes an SVG asset |

`kind` is `stereotype`, `diagram`, `rule`, `notation` or `library`; definitions are written as in
[profile definitions](profile-definition.md) and identified by `id` (`code` for rules). A new
definition gets its own file (`stereotypes/calls.json`, `notation/calls-line.json`) and is listed
in the manifest. Errors are `INVALID_EDIT` (malformed edit) and `NOT_FOUND` (no such definition or
property).

A new attribute:

```json
{"edits": [
  {"op": "putProperty", "stereotype": "Service",
   "property": {"key": "sla", "label": "SLA (%)", "type": "decimal"}}
]}
```

A new connector is a stereotype with roles, its notation, and the diagram type that shows it
(`put` of the diagram with the presentation added to `presentations`, and a palette tool if
wanted).

## Command

```sh
java -jar architect.jar project edit-profile <project> <edits.json> --profile <id>
    [--from <version>] [--to <version>] [--dry-run]       # exit 1 when the result has errors
```

It prints the version change, its impact and every change, adds the version to the library
(unless `--dry-run`), and lists the project's models of the profile as `ready` or `blocked` for
the new version. Without `--to` (and no `setVersion` edit) the version is raised by the impact.
Then `project upgrade <project> --profile <id>` moves the models.

## Planned

- A graphical profile editor in the desktop on the same drafts.
