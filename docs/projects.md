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
  .architect-local/               this machine only, ignored by Git: the project lock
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
- **Remove** takes a model out of the project (`project remove`, or **File › Remove Model from
  Project…**): its folder is deleted, or moved to a folder outside the project with `--move-to`
  (without its local state). A model open for editing is refused (`MODEL_IN_USE`). While other
  models reference or show its elements, the command lists them and needs `--force`; their
  references then become `UNRESOLVED_MODEL_REFERENCE` warnings. Profile versions stay in the
  library.
- **Changes never overwrite each other.** Changing the project file or the library (import, new,
  remove, adding a profile version) takes the project lock, a file lock in the project's
  `.architect-local/` (a folder that ignores itself in Git), for as long as the change takes, and
  applies to the project file as it is then: a desktop and a CLI working on one project keep both
  changes. A change waits up to ten seconds for another process's, then fails with
  `PROJECT_IN_USE`. Editing a model uses that model's own lock.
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
- To evolve a custom profile (add an attribute, a connector), add its next version to the library,
  either from typed edits (`project edit-profile`, see [profile editing](profile-editing.md)) or as
  an edited copy of its folder (`project add-profile`, or **File › Profile › Add Profile Version to
  Project…**), then upgrade models to it:
  - **every model of the profile at once:** `project upgrade <project> --profile <id> [--to
    <version>] [--mapping <file.json>] [--dry-run]` or **File › Profile › Upgrade Models of a
    Profile…**. A mapping for blocked models can be built in the desktop (**Review upgrade…** on
    one of them, then **Save Mapping…**). Each model is planned on its own; models that can take the upgrade are upgraded and
    saved one by one, blocked models (records that would become invalid) are listed and left
    unchanged, and a model open elsewhere is reported as in use. A model that uses the profile only
    through another profile (for example a derived profile) is listed as `dependent`: upgrade that
    profile instead.
  - **one model:** the desktop banner, `profile upgrade <model>`, or MCP `plan_profile_upgrade` /
    `apply_profile_upgrade`. A model inside a project finds the library's versions without
    `--repository` (see the [user guide](user-guide.md#8-models-with-a-custom-profile)).
- To start using an **extension** of a model's profile (a library profile that depends on it and
  specializes its types), or to stop using one, change the model's profile: **Model › Change
  Profile…**, `profile upgrade <model> --to <profile-id>[@<version>]`, `project upgrade <project>
  --profile <id> --to <extension-id>` for every model of the profile, or MCP
  `plan_profile_upgrade` / `apply_profile_upgrade` with `profile`. Adopting an extension changes no
  record; **Edit › Change Type…** then turns existing items into its types. Dropping one is refused
  (`PROFILE_IN_USE`) while items, diagrams or views use it.

## Commands

```sh
java -jar architect.jar project init <dir> [--name <name>]
java -jar architect.jar project import <project> <model-dir>
java -jar architect.jar project new <project> --name <name> [--profile <dir|id>]
java -jar architect.jar project add-profile <project> <profile-dir>
java -jar architect.jar project edit-profile <project> <edits.json> --profile <id>
    [--from <version>] [--to <version>] [--dry-run]        # exit 1 when the result has errors
java -jar architect.jar project remove <project> <model> [--move-to <dir>] [--force]
java -jar architect.jar project list <project>
java -jar architect.jar project validate <project>      # exit 1 on any error
java -jar architect.jar project refresh-references <project>
java -jar architect.jar project upgrade <project> --profile <id>
    [--to <version> | <profile-id>[@<version>]]
    [--mapping <file.json>] [--dry-run] [--json]           # exit 1 when a model is blocked
java -jar architect.jar mcp --project <project> [--model <id|folder|name>] [--mode read-write]
```

Model commands (`validate`, `check`, `diff`, `merge`, `profile upgrade`, …) take a model folder,
inside a project or not.

## Desktop

**File › New Project…** and **Open Project…** (also **Open Recent**) open a project; the
**Project** tab of the primary panel lists its models with their profile versions and the library.
Its context menu (right-click, Shift+F10 or the Menu key) opens, closes and exports the model under
it (**Export Model…** reads a closed model from its folder without opening it) and opens or closes
all of them.
A window has one project at a time: opening another closes the current one first. **File › Close
Project** closes the project's models, asking about unsaved changes, and leaves the window with no
project; agent access to the project stops with it.
Double-click a model to open it; **File › New Model…**, **Open Model…**, **Import Model into
Project…** and **Remove Model from Project…** work within the project.

Several models of the project can be open at once. Each is a top-level row of the **Containment**
tree (marked `*` while it has unsaved changes), the **Diagrams** tab groups diagrams by model, and
diagram tabs carry their model's name. Selecting a row or an editor tab makes its model the
*active* one, which Save, Undo, validation and the other model commands act on; each model keeps
its own undo history and lock. **File › Close Model** (or **Close Model** on a model's row) closes
the active model and its editors, asking about its unsaved changes; **Close All Models** and
quitting ask about each one. **File › Save All** saves every model with unsaved changes. Opening
a model folder of another project, or a model outside any project, closes the open models first. **File › Profile › Add Profile Version to Project…** and
**Upgrade Models of a Profile…** manage the library; the upgrade banner of an open model also
offers library versions. Opening a model folder that is not in a project offers to
import a copy into the open project, a new project or another project.

## References between models

A model may reference elements of the project's other models: a property whose type is a
reference accepts, besides the model's own items, items of other models whose stereotype this
model's profile knows and the property allows. Models of the same language, or of a language built
on it (SysML v1 and `uml-services` on UML), can therefore reference each other; a UML model cannot
point at a SysML v2 element (`CROSS_MODEL_PROFILE`).

- **Read-only.** Another model's elements are never edited, owned, moved, retyped, deleted or
  copied under their own ID from this model, in the desktop, through MCP or by an import; they
  are changed in their own model. Such an edit is rejected as `FOREIGN_READ_ONLY`, naming the
  element's model, and changes nothing.
- **Recorded in the model.** Each foreign target is listed in the root item's extension
  `architect:references` (`{"<item id>": {"model", "stereotype", "name"}}`), written by the edit
  that first references it. The model is therefore self-describing: saved, undone, diffed and merged
  as usual, no format change.
- **Kept up to date on save.** Before a model is saved (desktop, MCP `save_model`, CLI), the
  table takes the current names and stereotypes of targets after renames in their models, and
  drops targets nothing references or shows any more, as one undoable step ("Update references to
  other models"). A target that cannot be resolved keeps its last known entry. `project
  refresh-references <project>` does the same for every model of the project and saves those
  that change (a model open for editing is reported and refreshed by its next save).
- **Validated against the project.** Inside a project (desktop, `validate`, `project validate`,
  MCP), the target is resolved in its model as saved and checked like any reference. Outside the
  project, or after the target was deleted in its own model, the reference is an
  `UNRESOLVED_MODEL_REFERENCE` **warning**, never an error: the model opens and stays editable.
- **Impact.** Deleting elements in their own model lists the items of other models that reference
  them (they keep the warning until changed). **Find Usages** lists, after the model's own
  usages, the items of other models that reference the element and their diagrams that show it
  (marked ↗), including diagrams that show it only through an element typed by it (a part or
  port) or a compartment listing one; opening one opens that model there. A model open beside it is searched as it is
  now, unsaved edits included; the others as saved. Validation still sees other models as saved. Find Usages on another model's
  element shown on a diagram lists this model's usages of it, then the usages in every other model
  of the project, its own model included. MCP `find_usages` gives them as `otherModels` and
  `otherDiagrams`, and accepts the ID of another model's element this model references or shows
  (with `fromModel` naming its model).
  Renaming needs no update: references are by ID; only the cached names follow (see above).

In the desktop, reference fields and **Add** lists offer matching elements of other models as
"Name — Model ↗"; the form and tree show a foreign target by its last known name with ↗. Agents set
such references with ordinary change sets.

### On diagrams

On a graphical diagram, choose **Diagram › Show Element from Another Model…** to pick a saved
element from any model in the project, grouped by model. You can also drag an element from its
model's tree onto the canvas. The view belongs to the diagram's model and points to the original
element through `architect:references`.

- When the diagram has suitable notation, it draws the element with that notation. It also draws
  owned elements that its nesting rules allow, and relationships whose ends are on the diagram.
  MCP change sets use `show_with_contents` for the same operation.
- When the diagram has no suitable notation, it shows a reference box with the source stereotype
  and name. For example, a UML class can appear on a SysML v2 diagram.
- A node from another model carries a ↗ in its top right corner. Its accessible text ends
  "(from another model)", and MCP `get_diagram` gives its `foreignModel`.
- You can move, resize, or remove the view. A relationship can use the element as an endpoint
  when its profile allows that type. Selecting the view shows the element's properties read-only,
  with that model's profile, and **Open in <model>**; double-click the view to edit the element in
  its own model.
  Saving that model refreshes the element in the other open models.
- Showing another element later also draws the relationships between it and what is already on
  the diagram. Lines can be removed from the diagram like any view.
- Outside the project, or once its model no longer has it, the view is drawn as a placeholder with
  its last known name ("↗ Payments (other model not available)") and validation gives an
  `UNRESOLVED_MODEL_REFERENCE` warning.

`export --diagram` and MCP `get_diagram` / `export_diagram_svg` draw foreign elements the same way
inside a project.

## Git

A project is one Git repository: the project folder, or a folder inside a larger repository.
**New Project…** initializes one unless the folder is already in a work tree. Git works on the
whole project, whichever models are open:

- The **Git** view lists every changed file grouped by model (open or not; an open model names
  the element or diagram a file stores), the project's own files (the project file, the profile
  library) and files of the repository outside the project. **Stage** and **Unstage** act on the
  selected rows, or on every change of the project when none is selected; files outside the
  project are staged only when selected. **Commit…** lists the staged files by model and offers
  to save every open model with unsaved edits first. A project folder without a repository shows
  **Initialize repository**. `architect git-status <project>` prints the same grouping.
- **Conflicts**: the project file merges by model: models added, moved or removed on either side
  are kept, and only competing changes (both renamed the project, or moved or removed one model
  differently) need a Git client. **Resolve conflicts…** merges it and then opens the resolver for
  the conflicted model (or asks which one, when several are). A project whose project file has
  conflict markers offers the merge when it is opened. From the command line, `architect resolve
  <project>` merges the project file and lists the models still to resolve, each with `architect
  resolve <project>/models/<folder>`; `architect conflicts <project>` lists them.
- `architect git-setup <project>` installs the merge driver for every model folder under
  `models/` (present and future) and for the project file.
- A model folder that is a Git repository of its own (for example one cloned into `models/`) is
  listed with its own changes and a warning; the project's repository cannot stage or commit
  them. Commit them in that repository with your Git client, or remove its `.git` to make the
  model part of the project's history.
- The **Review** view stays per model: it compares the active model with a revision.

## Planned

- A graphical profile editor ([profile editing](profile-editing.md)).
