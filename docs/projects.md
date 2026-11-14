# Projects

A **project** keeps related models and the profile versions they use together
([ADR 0017](adr/0017-projects.md)). It is a folder you choose, usually one Git repository:

```text
my-system/
  architect-project.json          the project: ID, name and the models it maintains
  models/
    orders/                       an ordinary model folder (format 2)
    vehicle/
  profiles/
    com.example.services-1.0.0/   the profile library: one folder per profile version
    com.example.services-1.1.0/
```

`architect-project.json` is canonical JSON, models in folder order:

```json
{
  "formatVersion": 1,
  "id": "86919c5e-ce07-4370-9873-a607091ad31c",
  "name": "Demo",
  "models": [
    {"id": "209d72b0-80a4-400b-9179-3a8bb5322cef", "path": "models/orders"}
  ]
}
```

## Models

Each model folder is unchanged from a standalone model: it embeds the exact profile version it
uses, so it opens, validates, diffs and merges on its own. The project lists it by model ID.

- **Import** copies a model folder into `models/<slug of its name>` (without its local state or Git
  data). The source folder is not changed. A model the project already has is refused
  (`DUPLICATE_MODEL`).
- **New model** creates one inside the project from a bundled profile, a library profile (newest
  version), or a profile folder (which joins the library).
- Opening a project checks it against its folders: a listed model whose folder is missing
  (`MISSING_MODEL`) or holds another model (`MODEL_ID_MISMATCH`) is an error; a model folder the
  project does not list (`UNLISTED_MODEL`, for example after an interrupted import) is a warning.

## Profile library

`profiles/` holds every custom profile version the project's models use or may move to. A model's
own copy stays authoritative for that model; the library is where new versions come from.

- Importing or creating a model adds the custom profile versions it embeds; bundled profiles are
  never copied.
- **A version never changes.** The same profile ID and version with different content is refused
  (`PROFILE_VERSION_CONFLICT`): give the changed profile a new `packageVersion`.
- To evolve a custom profile (add an attribute, a connector), add its next version to the library
  (`project add-profile`), then upgrade models to it: the desktop banner, `profile upgrade <model>
  --repository <project>/profiles`, or MCP `plan_profile_upgrade` (see the
  [user guide](user-guide.md#8-models-with-a-custom-profile)).

## Commands

```sh
java -jar architect.jar project init <dir> [--name <name>]
java -jar architect.jar project import <project> <model-dir>
java -jar architect.jar project new <project> --name <name> [--profile <dir|id>]
java -jar architect.jar project add-profile <project> <profile-dir>
java -jar architect.jar project list <project>
java -jar architect.jar project validate <project>      # exit 1 on any error
java -jar architect.jar mcp --project <project> --model <id|folder|name> [--mode read-write]
```

Model commands (`validate`, `check`, `diff`, `merge`, `profile upgrade`, …) take a model folder,
inside a project or not.

## Desktop

**File › New Project…** and **Open Project…** (also **Open Recent**) open a project; the
**Project** tab of the primary panel lists its models with their profile versions and the library.
Double-click a model to open it; **File › New Model…**, **Open Model…** and **Import Model into
Project…** work within the project. Opening a model folder that is not in a project offers to
import a copy into the open project, a new project or another project.

## Planned

Cross-model references: a model may point at elements of other models of the project and show
them on its diagrams; they are edited only in their own model, with impact analysis on delete and
rename ([ADR 0017](adr/0017-projects.md) §4).
