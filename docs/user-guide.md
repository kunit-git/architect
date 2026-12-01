# Architect user guide

Architect is a UML modeling application for class and component models that live in Git. This
guide covers installation, launching, everyday editing, component modeling and working with Git.
UML is a bundled Architect profile, and other modeling languages can be added as profiles (§8).
What is supported (and what is not) is listed in the [release notes](release.md).

## 1. Install and launch

Architect is one file, `architect.jar`, for Windows, macOS and Linux. Install a desktop-capable
**Java 25 runtime** (for example Eclipse Temurin 25 JRE or JDK) and check it:

```sh
java -version
```

Verify the download against its checksum file (`architect.jar.sha256`):

```sh
shasum -a 256 -c architect.jar.sha256            # macOS, Linux
certutil -hashfile architect.jar SHA256          # Windows: compare with the file's first word
```

Launch:

| What | Command |
| --- | --- |
| Desktop editor | `java -jar architect.jar` |
| Desktop editor with a model | `java -jar architect.jar open my-model` |
| Command-line help | `java -Djava.awt.headless=true -jar architect.jar --help` |

The JAR needs no installation, no network access and no other files; it may live in a read-only
directory. Preferences (window layout, recent models) are stored per user outside models:
`%APPDATA%\Architect`, `~/Library/Application Support/Architect` or `~/.config/architect`.
Updating means replacing the JAR.

### Command-line tools

All of these run without a display and never create Git commits. Exit codes: `0` success,
`1` problems found or failure, `2` usage error.

| Command | Purpose |
| --- | --- |
| `init <dir> [--name <name>]` | Create a UML model (also writes `.gitattributes` and `.gitignore`, and runs `git init` unless the folder is already in a repository) |
| `init <dir> --profile <profile-dir> [--repository <dir>]... [--name <name>]` | Create a model whose language is an Architect profile (§8) |
| `profile validate\|inspect\|preview <profile-dir> ...` | Check, describe or try out a profile folder (§8) |
| `validate <dir>` | Storage and model diagnostics; fails on errors |
| `check <dir>` | File layout, schema and canonical bytes; fails on errors or non-canonical files |
| `canonicalize <dir>` | Rewrite non-canonical files (journaled) |
| `recover <dir>` | Finish or undo an interrupted save |
| `export <dir> --diagram <id or name> --output <file>` | Write a diagram as SVG, a table or matrix as CSV, a text view as its text |
| `export <dir> --format <id> --output <file>` | Write the model as a standard file: `uml-xmi`, `sysml-text` (`.sysml`), `kerml-text` (`.kerml`), `kpar` (`.kpar` project archive), `sysml-xmi` / `kerml-xmi` (XMI of the SysML or KerML abstract syntax) |
| `import <dir> <file> --format <id> [--into <package>] [--replace] [--dry-run] [--json]` | Import a standard file as one transaction and save. Additive: a re-imported text file or archive updates the elements it matches and keeps the rest: top-level elements match by name, so a renamed top-level element is added alongside the old one, while within a matched parent a renamed child can keep its ID, and XMI updates elements by ID; `--replace` also deletes what the target holds and the file does not, for `sysml-text`, `kerml-text`, `kpar`, `sysml-xmi` and `kerml-xmi` (`uml-xmi` refuses it) |
| `text <dir> <id\|A::B\|/>` | Print an element's members (`/`: the root's) in the textual notation of a SysML or KerML model |
| `export-xmi <dir> --output <file.xmi>` | Write the model as OMG XMI 2.5.1 (§5h); `export --format uml-xmi`, or `sysml-xmi`/`kerml-xmi` for SysML v2 and KerML models |
| `import-xmi <dir> <file.xmi> [--into <package>] [--dry-run] [--json]` | Import XMI and save; `--dry-run` only reports (§5h); `import --format uml-xmi` |
| `mcp --model <dir> [--mode read-only\|read-write]` | Serve the model to an AI agent ([agent guide](agent-guide.md)) |

## 2. The sample project

`samples/shop` is a complete component model: interfaces, components that provide and require
them, a `Shop` component whose parts are wired by assembly and delegation connectors, the shop's
use cases with the `Shop` component as their subject, the *Place order* activity, the *Order
lifecycle* state machine, an example order as objects, and ten diagrams. Copy it somewhere and open it with **File › Open model…** (or
`java -jar architect.jar open shop`). It is a good place to try every feature below.

## 3. The window

| Area | Shortcut | Contents |
| --- | --- | --- |
| Containment tree | Alt+1 | Packages, elements and their members; diagrams under the element that owns them |
| Diagram tabs | Alt+6 | Open diagrams with their palette |
| Properties | Alt+2 | The selected item's properties; derived information (interfaces, connector kind) |
| Problems | Alt+3 | All findings: storage, structural and semantic, with filters |
| Usages | Alt+4 | Where the selected element is used |
| Agents | Alt+5 | AI agent access and activity |
| Documentation | Alt+7 | A larger editor for the selected item's documentation |
| Search | Alt+8, Ctrl+Shift+F | Scoped search in names and documentation |

The containment tree is the *primary panel* on the left, the properties are the *secondary panel*
on the right, and Problems, Usages, Search, Documentation, Agents, Git and Review are tabs in the
*bottom panel* below the diagrams. Drag a panel's edge to resize it. **View › Primary panel**
(Ctrl+B), **Secondary panel** (Ctrl+Alt+B) and **Bottom panel** (Ctrl+J) show or hide them;
focusing a view (for example Alt+3) shows its panel again. Sizes and visibility are remembered.

Without a model, the diagram area offers **New model…** and **Open model…**; without an open
diagram, it explains how to open or create one. An empty diagram explains how to add elements.

Open diagrams appear as tabs above the diagram area; tabs that don't fit scroll. Close a
diagram with the **×** on its tab, a middle click on the tab, or **File › Close Diagram**
(Ctrl+W; Cmd+W on macOS). Its edits stay in the model until you save or discard them. Open the
diagram again from the containment tree.

Each diagram's palette runs down the left side of the diagram: **Select** first, then the
diagram type's tools in sections (on a class diagram *Classifiers*, *Relationships* and
*Annotations*). Click a section's heading to collapse or expand it; collapsed sections are
remembered per diagram type. Hide the palette with the **‹** in its heading, or **View ›
Palette**; a hidden palette leaves a narrow strip whose **›** shows it again. Hiding or showing
applies to every open diagram and is remembered.

The **Properties** pane keeps common UML fields visible and puts less common settings under
**Advanced** and values calculated from the model (provided and required interfaces, qualified
names, keywords) under **Calculated**, read-only. Both start collapsed; expand them to inspect
or edit those fields. Your choice is remembered across selections, edits and application
restarts.
Hover over a field label or control for an explanation. Calculated fields also explain that their
source elements or relationships must be edited instead. For example, **Leaf** prevents
redefinition of an element; **Final specialization** prevents subclasses.

## 4. Editing

Every edit is one undoable step (Ctrl+Z / Ctrl+Shift+Z) and is shared
by the tree, the diagrams, the property form and attached agents. **Save** (Ctrl+S) writes only
changed files.

- **Create** elements, relationships and diagrams from an element's context menu (Shift+F10 or
  right click) or the **Element** menu; on a diagram from the palette or **New on diagram**.
  Every relationship is owned by the element it starts from, its source, and appears in the tree
  under it: a dependency under its client, a flow under its source action, a message under its
  sending lifeline, a deployment under its artifact. A connector belongs to the component (or
  class or collaboration) whose parts and ports it wires. Copying an element copies its outgoing
  relationships; deleting either end deletes a relationship
  ([ADR 0009](adr/0009-relationships-owned-by-their-source.md)). The tree's **New** menu also
  creates relationships whose other ends are single elements (a generalization, an include, an
  extension, a protocol conformance): you pick each end first. Required values are asked for
  before creating, such as an extension's metaclass or an information flow's first conveyed
  item, source and target; cancelling creates nothing.
- **Rename** with F2; edit properties in the form (Enter or leaving a field applies it; invalid
  values are explained and kept for correction).
- **Documentation**: in the form, or in the Documentation view (Alt+7): Ctrl+Enter applies,
  Escape reverts; a draft is applied before saving or switching models. Diagram shapes show the
  first documentation line as a tooltip. A rejected draft stays attached to its original item
  until you apply or revert it, even if you select another item.
- **Cut, copy and paste** (Ctrl+X, Ctrl+C, Ctrl+V; Edit menu and context menus). In the tree,
  paste duplicates the copied elements, with everything they own, into the selected element (or
  the nearest owner that can hold them); after Cut it moves them. On a diagram, paste creates
  copies with shapes at the copied layout; **Paste as views** (Ctrl+Shift+V) shows the same
  elements instead. Element names are also put on the system clipboard as text.
- **Move** elements with drag and drop in the tree or **Move to…**; invalid moves are
  explained before anything changes.
- **Delete from Model…** (Ctrl+Delete) shows everything the deletion affects and asks first. On a diagram,
  Delete removes the shape only; Ctrl+Delete deletes the element from the model.
- **Find usages** (Ctrl+Shift+U) lists references, the classes, components and ports that provide or
  require an interface, and the diagrams showing the element. A diagram also counts when it shows a
  part, port, or instance typed by the element, even if the shape and the typed element belong to
  different models. Class compartments count when an attribute or an operation parameter uses the
  type. For example, searching for `Payment` finds a class box that lists `submit(payment : Payment)`.
- **Search** (Ctrl+Shift+F): type text and press Enter. Choose the scope (whole model or the
  element selected when the search started), a kind, and whether to search documentation.
  Results update as the model changes; Enter opens a result.
- **Problems** (Alt+3) follow every edit. Filter by severity and category: *Storage* (file
  problems found when reading), *Structural* (integrity errors; edits may not add them) and
  *Semantic* (modeling issues you may resolve later). Enter opens the affected element.

### Appearance settings

Open **Edit → Settings…** (Ctrl+, or Cmd+, on macOS) to choose a **Look & feel**
from the styles supported by your Java runtime, such as Metal, Nimbus, or a native
platform style. Choose **OK** to apply it to all open windows and remember it for
future launches. **Cancel** or closing the dialog discards the selection.
The preference is stored in your user configuration directory, outside model files.
If a saved style is unavailable on another computer, Architect uses its portable default.

### Keyboard shortcuts

Ctrl means Cmd on macOS. These shortcuts apply to the profile-driven editor; menu labels expose
the same actions.

| Action | Shortcut |
| --- | --- |
| New model / Open / Save | Ctrl+N / Ctrl+O / Ctrl+S |
| Settings | Ctrl+, |
| Close diagram / Close window | Ctrl+W / Ctrl+Shift+W |
| New element / Rename / Duplicate | Ctrl+Shift+N / F2 / Ctrl+D |
| Undo / Redo | Ctrl+Z / Ctrl+Shift+Z |
| Apply a text view's text | Ctrl+Enter |
| Cut / Copy / Paste / Paste as views | Ctrl+X / Ctrl+C / Ctrl+V / Ctrl+Shift+V |
| Delete from model | Ctrl+Delete |
| Find / Find usages / Validate | Ctrl+Shift+F / Ctrl+Shift+U / Ctrl+F7 |
| Reorder an ordered item | Ctrl+Alt+Up / Ctrl+Alt+Down |
| Select all diagram views | Ctrl+Shift+A |
| Zoom in / out / actual size | Ctrl+= / Ctrl+- / Ctrl+0 |

Move, reload, agent access, alignment and export are available from menus. Property fields
commit on Enter or focus loss; invalid values remain visible for correction. In a diagram,
Delete or Backspace removes selected views without deleting their model elements.

### Diagram controls

Open a diagram from the tree, or create one from an eligible element's context menu.

| Action | Control |
| --- | --- |
| Select / extend selection | Click / Shift-, Ctrl- or Cmd-click; drag empty space for a marquee |
| Move or resize | Drag a shape or a selected shape's resize handle |
| Create an element or connection | Select a palette tool, then click the items required by its recipe |
| Finish a repeating-input tool | Enter or double-click; Backspace removes the last input; Escape cancels |
| Add existing elements | Drag from the tree onto the diagram |
| Route a line | Select it, then drag the line to add a bend or drag an existing bend; use Straighten Selected Lines to reset |
| Move a label | Drag the label; Reset Label Positions restores automatic placement |
| Zoom | Ctrl/Cmd+wheel, or the zoom menu actions |
| Remove a view | Delete or Backspace; Ctrl+Delete deletes the selected model element |

Each committed gesture is one undo step. Canvas selection, tree selection and properties remain
synchronized. The diagram menu also provides alignment and right-angle connector styles.

With right-angle connectors, lines are routed around the shapes in their way, keep a small
clearance from them, and avoid crossing or running along other lines where there is a way around.
Bends you add stay on the line: the route passes through them in order and goes around shapes
between them. Moving a shape reroutes the lines around it.

Shapes are filled with the colours of the model's profile: each kind of classifier (a class, an
interface, a component, a block, a part definition, …) has its own light colour, and everything
else uses the profile's default colour; text stays dark and legible on all of them. A custom
profile sets its default colour with `defaultFill` in its `profile.json` and a colour per
presentation with the presentation's `style.fill`. **Diagram › Black & White** draws the active
diagram in black and white only (light fills white, bars and dots black, images grey), for printing
and documents; the setting is stored with the diagram and can be undone.

The model tree shows each element on a small tile in the colour its kind has on diagrams, with a
one or two letter mark (`C` a class, `B` a block, `P` a part definition), so a row is recognised
before its label is read. In SysML v2 a definition's mark is capitalised and its usages' is the
same in lower case on the default colour: `P` a part definition, `p` a part.


### Shapes inside shapes

A shape can be drawn inside the shape of an element that contains it: an action in its activity
or in the lane of what executes it, a nested activity in its activity, a state or region in
its state or state machine, a class in its package, a nested node in its node. A shape inside
another is positioned relative to it, so **moving the outer shape moves everything inside it**,
and resizing it leaves its contents where they are.

- **Adding a shape does not add its contents.** Right-click it and choose **Show contents ›**
  (all, or one element at a time) to draw the elements it holds inside it; the shape grows to
  hold them. **Hide contents** removes those shapes again; the elements stay in the model.
- An element drawn from the palette inside a shape whose element can own it belongs to that
  element and is drawn inside it, on every diagram: a component inside a component, a class or
  package inside a package, a node inside a node. Elements dropped from the tree onto a shape
  that contains them are drawn inside it.
- Dragging a shape onto a shape that contains its element nests it. Dragging a package,
  classifier, node, artifact or behavior onto the shape of another element that can own it (a
  package, component, class or node) also **moves it there in the model**, in the same undo step.
  When the model forbids the move (for example a package into one of its own subpackages), the
  shape still moves, the element stays where it is and the status bar says why.
  Actions, states and other activity, state machine and interaction content never change owner by
  dragging; dropping an action on another lane makes that lane's element execute it instead.
- Dragging a shape out of every shape that contains it makes it free-standing again; its element
  keeps its owner.
- Removing a shape from the diagram keeps the shapes drawn inside it: they move to the removed
  shape's parent (or the diagram) at the same place. Lines attached to the removed shape go.
- A line's labels (its name and the labels at its ends, such as an association end's role and
  multiplicity) can be dragged to where they read best; pressing one selects its line. They keep
  their distance from where they would be drawn, so they follow the line when its shapes move.
  **Diagram › Reset Label Positions** puts the selected lines' labels back.
- Ports stay on their component's border; sequence diagrams lay themselves out and have no
  nested shapes. Diagrams drawn before this feature have their shapes free-standing even when
  they lie inside another: drag each once (or use **Show contents**) to nest it. Moving an
  element to another owner in the tree leaves its shape where it is: nesting is presentation and
  is not compared with ownership. The problems view reports a shape nested inside a shape the
  diagram type does not allow as its parent (`NESTING_NOT_ALLOWED`).

## 4a. Classes, data types and operations

Classes, interfaces and **data types** own **attributes** and **operations**: pick the class
diagram palette's *Attribute* or *Operation* (under *Features*) and click a class, interface, data
type, signal or artifact shape, or use **New › Attribute…** and **New › Operation…** in the tree.
Operations own **Parameters** (**New › Parameter** in the tree). An attribute's or parameter's
**Type** may be a class, interface, component, primitive type or data type. An operation's result
is its parameter with **Direction** *return* (it may be unnamed); its type and multiplicity are
shown after the parameter list, `find(key : String) : Order [0..1]`, and the operation form shows
the **Return type**.
A data type (**New › Data type…** on a package, or the class diagram palette's *Data type*) is a
value type such as *Money* or *Address*: drawn «dataType» with its attribute and operation
compartments, like a class. The sample's *Domain* package has an *Address* data type. To use an
operation as a step of an activity, see [§5e](#5e-activity-diagrams).

Values are UML value specifications the element owns. An attribute's or parameter's **default
value** is created under it in the tree: **New › Integer literal**, **String literal**, **Boolean
literal**, **Real literal**, **Null literal**, or **Opaque expression** for any other text (its
**Bodies**); the attribute is drawn `name : Type = value`. Guards, conditions and slot values work
the same way. Every diagram's palette has *Comment* (a note) and *Constraint* (a note showing
`{specification}`, created with an opaque expression to edit); in the tree, **New › Comment** and
**New › Constraint** work on any element and namespace.

The properties form has UML's flags. On attributes: **Derived** (drawn `/name`), **Read only**,
**Derived union**, **Identifier**, **Ordered** and **Unique**, **Aggregation**, and the attributes
it **redefines** or **subsets**; they are drawn as UML's property string, `{readOnly, subsets
lines, ordered}`. On operations: **Query** (`{query}`), **Concurrency**, **Raised exceptions**,
**Redefined operations**, and preconditions, postconditions and a body condition (**New ›
Constraint (preconditions)** and so on). On parameters: **Exception**, **Stream** and **Effect**;
**New › Parameter set** groups parameters. On classifiers: **Leaf**, **Final specialization** and
**Redefined classifiers**. The problems view reports what UML forbids: specializing a final
classifier, redefining a leaf or an element that is not inherited, a redefinition or subset whose
type or multiplicity does not fit, two return parameters, a body condition on an operation that
is not a query, and the rules of parameter effects, exceptions, streams and parameter sets.

Other classification constructs, created in the tree:

| Construct | Do |
| --- | --- |
| Generalization set | **New › Generalization set** on a package; pick its **Generalizations** (of one general), **Covering**, **Disjoint** and an optional **Powertype** |
| Substitution, abstraction, realization | Palette *Substitution* («substitute»), *Abstraction* («abstraction», or the stereotype applied to it) and *Realization* (dashed line, hollow triangle) on class, component and package diagrams, or **New relationship** in the tree; an abstraction may own a **mapping** expression |
| Template | Palette *Template class* on class diagrams creates a class with a signature and a parameter `T`; or **New › Redefinable template signature** on a class, then **New › Classifier template parameter** under it (it asks for a **Parametered element**: pick any class for now), then **New › Class (owned parametered element)** under the parameter, and make that class its **Parametered element**. The parameters are listed in a dashed box over the shape's top-right corner |
| Bound element | **New › Template binding** on the bound class, picking the template's **Signature**, then **New › Template parameter substitution** for each parameter (**Formal** and **Actual**); its label reads `«bind» <T -> Integer>`, and on a diagram showing both it is a dashed arrow from the bound element to the template |

| Signal and reception | Palette *Signal* (drawn «signal» with its attributes) on class diagrams; **New › Reception** on an **Active** class or an interface, naming the **Signal**; its parameters match the signal's attributes, `«signal» Ping(n : Integer)` |
| Nested classifier | **New › Class** (or interface, data type, signal…) on a class or interface; behaviors and use cases created under a class stay its owned behaviors and use cases |
| Classifier behavior | A class's **Classifier behavior** is one of its own activities, state machines or interactions; a class with one or with receptions must be **Active** |
| N-ary association | Palette *N-ary association* on class diagrams, clicking three classes; or **New relationship › Association** from a class, then add **Ends** in the form (each a **Type**, name and multiplicity). It is drawn as a hollow diamond with each end's name and multiplicity at its class; only binary associations may be aggregations or compositions |
| Qualifier | **New › Attribute** under the association (its qualifiers), then name it in an end's **Qualifiers** |
| Association class | Palette *Association class* on class diagrams, between two classes; it has attributes and operations like a class, drawn in a class box joined to the association line by a dashed line |

Generalization sets are shown with their names and completeness/disjointness constraints.

## 5. Component modeling

| To model | Do |
| --- | --- |
| A component provides an interface | **New relationship › Interface realization to…** from the component, or the palette's *Interface realization* from the component to the interface |
| A component requires an interface | **New relationship › Usage (required interface) to…**, or the palette's *Usage («use»)* from the component to the interface |
| Ball-and-socket | Palette *Provided interface (ball)* or *Required interface (socket)*, then click a class or component near the side it should leave by. This creates an interface with the interface realization or usage to it, drawn as a ball or socket on a stem beyond the classifier's border and labelled with the interface (class, component and composite structure diagrams). Drag it to slide it along the border; it cannot be dropped away from the border or onto another classifier. To name an interface the model already has, set the realization's *Contract* or the usage's *Supplier*. A port typed by an interface or a class shows the same balls and sockets on its own |
| One thing uses another | Palette *Usage («use»)*: click the user, then what it uses. This draws a dashed «use» arrow from a class or component to an interface, class or component, or from a socket to a ball. A socket joins only a ball of the same interface; a socket using anything else, or a ball used by anything but a socket, is refused (`USE_INTERFACE_MISMATCH`), and so is a later change that would make a joined socket and ball differ |
| A port | Palette *Port*, then click on a component shape (the port is created on its boundary); or select the component and choose **New port…** in the diagram context menu; or **New › Port…** in the tree |
| What a port offers | Set its type: an interface (provided), or a class/component (whatever that type provides and requires) |
| Parts | Palette *Part*, then click on a component (or class) shape, and set the part's **Type** (any classifier) and **Multiplicity**; or **New › Attribute…** under the component with **Aggregation** *composite*. One component type can be used for several parts |
| A port on a part | Give the part's type the port; on the diagram, draw the port inside the part's shape |
| Connectors | Palette *Connector* between two parts or ports inside a component; the connector belongs to that component. Its form lists the **Ends** (each a **Role**, an optional **Part with port** and **Multiplicity**), an optional **Association** typing it and **Contracts** |
| A component realized by classifiers | Palette *Component realization* from the component to the classifier («realize») |

Provided and required interfaces are derived: the property form shows them under **Provides**
and **Requires** for classes, components and ports. A **conjugated** port (drawn `name : ~Type`)
provides what its type requires and requires what it provides; ports may also be **Behavior**
ports or not **Service** ports. A connector between the component's own port and a part (or a
part's port) is a **delegation**; between two parts (or their ports) an **assembly**. A port of
a part needs to know its part: when only one part has that port it is found automatically;
when several parts share the type, the problems view asks you to set **Part with port**
(`PART_WITH_PORT_AMBIGUOUS`). Connectors outside one component's structure are refused with an
explanation; interfaces that do not fit are reported as warnings (`CONNECTOR_INTERFACE_MISMATCH`).
A **collaboration** (palette *Collaboration*, a dashed ellipse) owns roles (attributes) joined by
connectors; a **collaboration use** (**New › Collaboration use** under a classifier) names it and
binds each of its roles to a part (**Role bindings**). The problems view reports unbound roles
and connected roles whose parts are not connected.

Ports stay on their component's boundary: dragging a port only slides it along the edge (it
cannot be dropped away from the border or onto another component), moving a component moves its
ports, and resizing keeps each port on its side. Balls (provided) and
sockets (required) are drawn outside the port, labelled with the interface. An assembly connector
is broken in its middle by a ball held in a socket: the ball on the part that provides the
interface the other requires, the socket on the requiring part.

## 5a. Use case modeling

Create a **Use case diagram** from **New diagram** on a package (or the model). Its palette has
*Actor*, *Use case*, *Component* (as the subject), *Package*, and the *Association*, *Include*,
*Extend*, *Generalization* and *Dependency* tools.

| To model | Do |
| --- | --- |
| The system boundary (subject) | Show a component or class on the diagram; use cases drawn inside its shape belong to it and name it as their **subject**. A use case may have several subjects, or one that does not own it: edit **Subjects** in its properties |
| Who uses it | *Actor* (actors live in packages), then *Association* from the actor to the use case |
| Shared steps | *Include* from the including use case to the included one |
| Optional behavior | *Extend* from the extending use case to the extended one; then pick the **Extension point**; for a condition, **New › Constraint** on the extend in the tree and a value under it (an **Opaque expression** with the condition as its body) |
| Extension points | **New › Extension point…** on a use case in the tree; they are listed in the use case's ellipse |

Only the extended use case's own extension points can be chosen; retargeting an extend to
another use case clears its extension point. Deleting an extension point keeps the extends that
named it (their extension point becomes empty). The problems view reports include cycles and
self-extension as errors (`INCLUDE_CYCLE`, `SELF_EXTEND`), an extend's extension point of another
use case (`EXTENSION_POINT_OUT_OF_SCOPE`), use cases in associations that are not binary or
associated with a use case of the same subject (`USE_CASE_ASSOCIATION`), and, as warnings, actors
in associations that are not binary or are with anything but use cases and classes that are not
behaviors (`INVALID_ACTOR_ASSOCIATION`); none of them blocks editing. Design and limitations: [ADR 0008](adr/0008-broader-uml-and-interchange.md).

## 5b. Profiles and stereotypes

A **profile** is a package of **stereotypes**; a stereotype extends element kinds (its
**extensions**) and has **tag definitions**, the extra properties it adds. A profile is
**applied** to the packages whose elements use its stereotypes.

| To | Do |
| --- | --- |
| Create a profile | **New › Profile…** on a package or the model |
| Define a stereotype | **New › Stereotype…** on the profile, then **New › Extension…** on the stereotype for each element kind it extends and pick the **Metaclass**, for example `Class`; an abstract kind such as `Classifier` covers all its kinds. The stereotype's form lists them under **Extends** |
| Require a stereotype | Tick **Required** on the extension: every element of that kind in a package applying the profile must have the stereotype (`REQUIRED_STEREOTYPE_MISSING`) |
| Specialize a stereotype | A **Generalization** from one stereotype to another; the special one inherits the general one's extensions and tags. Stereotypes only specialize stereotypes (`STEREOTYPE_GENERALIZATION`) |
| Give a stereotype an icon | Add an **Icon** in the stereotype's form: a location (file or URL), its format, or the image content itself |
| Apply the profile | **Profile application** from the package to the profile on a package diagram, or **New › Profile application** on the package in the tree; tick **Strict** for a strict application |
| Add a tag | **New › Attribute…** on the stereotype; give it a primitive **Type** (`Boolean`, `Integer`, `Real` and `UnlimitedNatural` values are checked; other types take any text) |
| Stereotype an element | **Apply stereotype…** in the element's context menu (only stereotypes that extend its kind and are not applied yet are offered) |
| Set tagged values | Select the application (`«Entity»` under the element in the tree); tick **Tag ‹name›** and type the value; untick to remove it |

Tagged values preserve line breaks. Press **Ctrl+Enter** or leave the field to commit, and
**Escape** to restore the current value. Tag fields follow changes to the application's
stereotype and its tag definitions; drafts in surviving fields are retained.

Diagrams show «Entity» above the element's name and set values as `{table=orders}` in a last
compartment; relationship labels get the keyword too. Applying and tagging never change the
stereotyped element's own file, so they merge cleanly with other edits. Deleting a stereotype
deletes its applications (the delete preview lists them); deleting a tag removes its values. The
problems view reports a stereotype applied to the wrong kind (`STEREOTYPE_NOT_APPLICABLE`),
applied twice (`DUPLICATE_STEREOTYPE_APPLICATION`) or a mistyped value (`INVALID_TAG_VALUE`),
warns about a stereotype whose profile no enclosing package applies (`PROFILE_NOT_APPLIED`) and
about a stereotype named like a UML keyword (`STEREOTYPE_NAME_CLASH`); none of them blocks
editing. The sample applies its *Persistence* profile to the model, and «Entity» to `Order`.

**Standard libraries.** **Model › Add Library** adds UML's **primitive types** (`Boolean`,
`Integer`, `Real`, `String`, `UnlimitedNatural`, in a `PrimitiveTypes` package) or its **standard
profile** (`StandardProfile`, with «Entity», «Utility», «Trace» and the other 30 stereotypes of
UML 2.5.1) to the model root, once each. Then pick them as an attribute's type or apply their
stereotypes like your own. Library elements cannot be edited or extended (`LIBRARY_ITEM_CHANGED`
rejects the change); delete the library's package to remove it. XMI refers to them by the OMG's
own documents, and importing a file that uses them adds the library.
Design and limitations: [ADR 0008 §5](adr/0008-broader-uml-and-interchange.md).

## 5c. Package diagrams

A **package diagram** (**New › Package diagram…** on a package or the model) shows how packages
depend on each other.

| To | Do |
| --- | --- |
| Nest an element | Draw a package, class, interface or component inside a package's shape: it is created in that package |
| Import a package | **Package import** from the importing package to the imported one, drawn «import»: its public names become visible to the importer and to whoever imports the importer |
| Access a package | **Package access**, drawn «access»: a private import, visible to the importer only; switch between the two with **Visibility** (public or private) |
| Import one element | **Element import** from the importing package to a class, interface, data type or other packageable element, drawn «import» (or «access» when private); set an **Alias** to use another name for it in the importer |
| Merge a package | **Package merge** from the receiving package to the merged one, drawn «merge» |

In the tree, **New relationship › Package import / Element import / Package merge** on a package
or the model does the same; classes and other namespaces can import elements too. An import or
merge is owned by its source package, so it moves and is deleted with it, and deleting the target
deletes it too. A form's **Qualified name** shows an element's full name, such as
`Shop::Domain::Order`. The problems view warns about an import of an enclosing package or of the
same package twice (`REDUNDANT_PACKAGE_IMPORT`) and reports an import of the importer itself
(`IMPORT_OF_IMPORTING_NAMESPACE`), an import of a private element (`ELEMENT_IMPORT_NOT_PUBLIC`) or
of one of the importer's own members (`ELEMENT_IMPORT_OF_OWNED_MEMBER`), members of a namespace
that cannot be told apart once imports are counted (`MEMBERS_NOT_DISTINGUISHABLE`), merge cycles (`PACKAGE_MERGE_CYCLE`) and merges between a package and one it contains or is
contained in (`INVALID_PACKAGE_MERGE`); none of them blocks editing. The sample's *Shop packages*
diagram shows Components importing Interfaces and accessing Domain. Merges are recorded and drawn;
their result is not computed. Design and limitations:
[ADR 0008 §7](adr/0008-broader-uml-and-interchange.md).

## 5d. Deployment diagrams

A **deployment diagram** (**New › Deployment diagram…** on a package or the model) shows where
the system runs.

| To | Do |
| --- | --- |
| Add hardware or a runtime | **Node**, **Device** («device») or **Execution environment** («executionEnvironment»), drawn as boxes; one drawn inside another node is nested in it |
| Add a deployable file | **Artifact**, with an optional **File name** in the properties; artifacts belong to the diagram's package |
| Deploy an artifact | Draw the artifact inside a node, or use **Deployment** from the artifact to the node, drawn «deploy» |
| Configure a deployment | **Deployment specification** («deploymentSpec»), with a **Deployment location** and **Execution location** in its properties; in the tree, **New › Deployment specification** on a deployment makes it that deployment's configuration |
| Say what an artifact implements | **Manifestation** from the artifact to a component, class, interface, primitive type or package, drawn «manifest» |
| Connect nodes | **Communication path** between two nodes, devices or execution environments, optionally named (for example *JDBC*) |

In the tree, **New relationship › Deployment / Manifestation** on an artifact and **Communication
path** on a node do the same. A deployment is owned by its artifact, so it moves and is deleted
with it; deleting the target node deletes it too. The problems view warns about
an artifact deployed to the same node, or manifesting the same element, more than once
(`REDUNDANT_DEPLOYMENT`, `REDUNDANT_MANIFESTATION`). The sample's *Shop deployment* diagram deploys
`shop.jar`, which manifests the Shop component, to a JVM on the app server, which talks JDBC to
the database server.

An artifact may own attributes, operations and nested artifacts (**New** on it in the tree). An
instance of an artifact may be deployed, and a deployment may target a part of a node or an
instance of a node; the problems view reports a deployed object that is not an instance of an
artifact (`DEPLOYED_INSTANCE_ARTIFACT`), a target object that is not an instance of a node typing
a part of a node (`DEPLOYMENT_TARGET_INSTANCE`), a target attribute that is not a part of a node
(`DEPLOYMENT_TARGET_PART`), a part of a node not typed by a node (`NODE_PARTS`), and a deployment
specification configuring a deployment to something other than an execution environment, or to
one where elements other than components are deployed (`DEPLOYMENT_SPECIFICATION_TARGET`,
`DEPLOYMENT_SPECIFICATION_ELEMENTS`).

**Information flows.** On class, component, deployment and use case diagrams, the palette's
*Information item* draws an `«information»` box and *Information flow* a dashed `«flow»` arrow:
click the source, the target and then the conveyed classifier. The arrow is labelled with what it
conveys; dragging one of its ends to another element replaces that source or target. A
generalization in a **generalization set** is labelled with the set, its powertype and
`{complete|incomplete, disjoint|overlapping}`. In the tree, **New › Information item** on a package names a kind of information, and
its **Represented** classifiers what it stands for; it is abstract
(`INFORMATION_ITEM_ABSTRACT`) and has no generalization (`INFORMATION_ITEM_FEATURES`). **New ›
Information flow** on a package says that **Conveyed** classifiers flow from **Sources** to
**Targets** (actors, nodes, use cases, artifacts, classes, components, ports, attributes,
interfaces, packages, activity nodes and partitions, behaviors and objects), optionally realized
by relationships, activity edges, connectors and messages. The problems view reports a flow whose
sources and targets are not those of a realizing relationship (`INFORMATION_FLOW_REALIZATION`),
and an item representing another item that flows where it does not
(`INFORMATION_ITEM_FLOWS`). Design and limitations:
[ADR 0008 §8](adr/0008-broader-uml-and-interchange.md).

## 5e. Activity diagrams

An **activity** describes a behavior as a flow of actions. Create one with **New › Activity…** on
a package, class, component or use case (whose behavior it then is), or on another activity (a
nested activity; on a diagram, draw it inside the activity's shape), and an **activity diagram**
with **New diagram › Activity diagram…** on the activity: everything drawn on that diagram
belongs to the activity. A **top-level activity diagram**, created on a package, describes a
product-level flow: actions and other nodes drawn on it belong to the package (or, drawn inside an
**Activity** shape, to that activity), and can later be moved anywhere in the tree.

**Swimlanes** say who executes the work. A lane is not an element of its own: it is how an
**object, class, component or actor** appears on an activity diagram. Drag an existing one from
the tree onto the diagram, or create one with the **Object**, **Class**, **Component** or
**Actor** tool, and it is drawn as a lane with its name in the header (`order42 : Order` for an
object, «component» above a component's name). Every node drawn in a lane is executed by that
element (**Responsible** in its properties); dragging a node to another lane hands it over, and
dragging it out of its lane clears it. Removing a lane from the diagram, or deleting the diagram,
never deletes the element or the nodes. Because diagrams are views, a node is in the same
element's lane on every diagram that shows both. Lanes side by side form one swimlane: each abuts
the one before it, they share the tallest lane's height and one header line, and dragging a lane
past another reorders them, taking everything drawn in it along. Lanes stacked above one another
form horizontal swimlanes the same way.

| To | Do |
| --- | --- |
| Show who does what | A lane: drag an object, class, component or actor from the tree, or use the **Object**, **Class**, **Component** or **Actor** tool; draw or drag nodes into it |
| Add a step | **Action**; or an **Activity**, a step whose workflow is drawn inside it or on its own diagram; or a **Call behavior action** to invoke an activity from elsewhere (choose it as **Behavior** in the properties; drawn with a rake). Double-click an activity or a call behavior action to open the activity's diagram |
| Call an operation | **Call operation action**, choosing the operation as **Operation** in the properties, or drag an operation of a class, interface or data type from the tree onto the diagram (or **Add to diagram**): it becomes a call to that operation, named after it, drawn with `(Owner::operation)` under the name |
| Start and end | **Initial node** (filled circle), **Activity final node** (bullseye) or **Flow final node** (circle with a cross, ends one flow only) |
| Branch and join again | **Decision node** and **Merge node** (diamonds); put a guard on each outgoing flow: **New › Opaque expression (guard)** (or a literal) on the flow in the tree, with the condition as its body, drawn `[guard]` |
| Run in parallel | **Fork node** and **Join node** (bars) |
| Show data | **Object node** or **Data store**, typed in the properties, connected by **Object flows** |
| Connect | **Control flow** or **Object flow** between two actions, activities or other nodes of one activity, or two top-level ones (an activity drawn in a lane is top-level) |
| Pass data in and out of an action | **Pins** tools on an action: **Input pin** and **Output pin** of an action, **Argument pin**, **Result pin** and **Target pin** of a call, **Value pin** (an argument with a fixed value), **Object pin** and **Value input pin** of the actions that read or write objects, **Link input pin** of a link action, **Loop variable** of a loop node; connect object flows to the pins. Pins are in order, and a call's argument and result pins match the called operation's or behavior's parameters in order |
| Read, write or create data | **Actions** tools: read or change a structural feature or a variable (**Read feature**, **Add feature value**, **Remove feature value**, **Clear feature**, and the same for variables), create, destroy, read or reclassify objects, read self or a classifier's extent, test identity, yield a **Value**, reduce a collection, raise an exception, and start a classifier's or an object's behavior. Choose what the action works on (**Structural feature**, **Variable**, **Classifier** and so on) in its properties |
| Work with links | **Create link**, **Create link object**, **Destroy link**, **Read link** and **Clear association** actions, choosing the **Association**; each **End data** stands for the association end at the same position, naming the input pin with that end's value (and qualifier values). **Read link object end** names the end by its number (1 for the first) |
| Send and receive | **Send signal**, **Broadcast signal** and **Send object** actions; **Accept event** with its triggers in the tree, **Accept call** with a call event trigger, and **Reply** to the accepted call; **Unmarshall** an object into its attributes |
| Branch, loop or sequence inside a node | **Structured nodes** tools: **Conditional node** (with a first **Clause**; each clause names its test and body nodes and its decider pin), **Loop node** (setup, test and body parts and a decider pin), **Sequence node** (its nodes run in the order of **Sequence** in its properties), **Expansion region** with **Expansion node**s (drawn in the region, a node is its input; make it an output in its properties) |
| Pass data in and out of the activity | **Activity parameter node** on the activity: it creates a parameter of the activity with its node |
| Group steps | **Structured activity node** (a dashed box owning the nodes drawn in it, with its own variables and pins); **Interruptible region** (a dashed box: nodes drawn in it are in the region, and a flow leaving it can be marked **Interrupts** in its properties) |
| Handle an exception | In the tree, **New › Exception handler** on the protected action, naming the handler body, its exception input pin and the exception types |

Control nodes are created without a name. In the tree, top-level nodes are created with **New ›
Activity node ›** on a package, class, component or use case, and **New relationship › Control
flow / Object flow** on a node or activity offers what it may be joined to. Activities are
joined to the steps next to them, as actions are; a flow between a node inside an activity and
one outside it is refused (`ACTIVITY_EDGE_OUT_OF_SCOPE`). UML joins activity nodes only, so XMI
export writes a flow to or from an activity as it is and reports `FLOW_END_NOT_A_NODE`. An action in the lane of an object, class or component should be one of its
functions: the problems view warns (`ACTION_NOT_A_FUNCTION`) until it is a call operation action
calling one of its operations (also inherited ones, and those of interfaces it or its parts
provide) or a call behavior action calling one of its activities; actions in an actor's lane
need no function. The problems view also reports an
initial node with incoming or a final node with outgoing flows, a second flow into a decision (besides its decision input flow) or
fork or out of a merge or join, a control flow to an object node not of control type, and a call behavior or call operation action that calls nothing.
It also reports (4c) every UML constraint of activities and of pins and calls:
- **Activity parameter nodes.** Each parameter has one (two for an inout parameter), with the parameter's type, and the node's flows go the parameter's direction.
- **Control nodes.**
  - Decision, merge, fork and join nodes don't mix control and object flows.
  - A decision node's input behavior has the parameters its flows need.
  - An initial node has only control flows.
  - Missing flows are warnings (`CONTROL_NODE_INCOMPLETE`).
- **Object nodes and flows.** The object nodes a flow joins (through control nodes) have compatible types and upper bounds. An object node of control type is the only object node a control flow may reach.
- **Groups.** Partitions and regions belong to the node's activity. A node isn't in a partition and also in one nested in it.
- **Pins and calls.**
  - Pin rules: a pin is not unique, and only the pins of a structured node have flows inside it.
  - A call's pins don't exceed or mismatch its parameters. A missing pin is a warning (`ACTION_PIN_MISSING`), and so is a missing parameter node.
  - A call operation action's operation belongs to its target pin's type.
- **Other actions.**
  - Each action's pins have the types, multiplicities and number it needs: a read's result has the feature's or variable's type, an accept event action's results match its signal, a send signal action's arguments the signal's attributes, a reply the operation's out parameters (`ACTION_PIN_MISMATCH`).
  - A feature is visible to the action and a feature of its object pin's type, and a variable is in the action's scope.
  - A link action's end data match its association's ends and pins.
  - What an action works on but does not name yet (a feature, a variable, an association, a classifier, a signal) is a warning (`ACTION_REFERENCE_MISSING`), like a missing pin.
- **Structured nodes.** A conditional node's clauses and a loop node's setup, test and body parts divide its nodes, deciders and body outputs come from them, and loop variables, their inputs and the results match. A sequence lists each of its nodes once. An expansion node is the input or the output of one region.
- **Exception handlers.** The handler body has the exception input as its only input and no flows.

An object flow drawn straight to an action warns: UML connects object flows to pins (`OBJECT_FLOW_AT_EXECUTABLE_NODE`). Deleting a
called operation keeps the action and clears its **Operation**. The sample's *Place order flow*
diagram shows the *Place order* use case's activity in the lanes of the *Customer* actor and the
*Shop* component; *Reserve stock* calls `IInventory::reserve`, which the Shop's *Inventory* part
provides; *Confirm order* passes the placed order from its result pin to the *order* buffer.
**Partitions** are created with the **Partition** tool (in an activity, or in another partition)
or in the tree on an activity (and nested in one another); they are drawn as lanes too, with
«external» above the name of an external one. A node or flow can be in several (**Partitions** in
its properties). Dragging a node into a partition's shape adds it to that partition, and dragging
it out removes it from that partition only. Pins sit on their action's border. An accept event
action is a box with a notch on its left, an hourglass with its name below when it waits only
for time events (a **Trigger** whose **Event** is a time event); a send signal action is a box
pointing right; an expansion node is a small box divided in three on its region's border, its
name beside it.
Design and limitations:
[ADR 0008 §9, §12 and §14](adr/0008-broader-uml-and-interchange.md).

## 5f. State machine diagrams

A **state machine** describes the states something goes through and the events that move it
between them. Create one with **New › State machine…** on a package, class, component or use case
(whose behavior it then is), and a **state machine diagram** with **New diagram › State machine
diagram…** on the state machine: everything drawn on that diagram belongs to it. On a state
machine diagram owned by a package, draw a **State machine** shape first and draw its states
inside it.

| To | Do |
| --- | --- |
| Add a state | **State**; its entry, do and exit behaviors (**New › Opaque behavior (entry)**, **(do activity)** or **(exit)** on the state in the tree, then type the behavior as its body) are listed in the shape as `entry / …`, `do / …` and `exit / …` |
| Nest states | Draw a **State** (or any vertex) inside a state: the state gets a region and becomes composite |
| Run in parallel | **Region** inside a state or state machine; each region has its own states. A state's regions fill its body below its name and behaviors, stacked (or side by side, when drawn next to each other) and divided by dashed lines; a lone region draws no line. Resize a region to move the line after it, or drag it past another to reorder them; its states move along |
| Start and end | **Initial pseudostate** (filled circle), **Final state** (bullseye) or **Terminate** (a cross) |
| Branch | **Choice** (diamond) or **Junction** (small dot), with a guard on each outgoing transition |
| Split and synchronize | **Fork** and **Join** (bars) between regions |
| Resume where it left off | **Shallow history** (H) or **Deep history** (H*) |
| Enter and leave a part | **Entry point** (open circle) and **Exit point** (circle with a cross) on a state machine or a composite state |
| Reuse a state machine | Set a state's **Submachine** (shown `name : Machine`, with the composite icon in its bottom-right corner) and add **Connection point references** naming the submachine's entry and exit points, to draw transitions into and out of it; drawn on the state's border, a reference to entry points is a circle and one to exit points a circle with a cross |
| React without leaving | Set a transition's **Kind** to *internal* (it leaves and enters the same state and is listed in the state as `trigger / effect`) or *local* (from a composite state or an entry point into its own content); a trigger under the state's **Deferrable triggers** is listed as `trigger / defer`, its **State invariant** as `[condition]` |
| Describe an interface's protocol | **Protocol state machine** on an interface (its *protocol*), a class or a component, with **Protocol transitions** drawn `[precondition] operation / [postcondition]`; a port may name one as its **Protocol** |
| Connect | **Transition** between two vertices; its triggers (**New › Trigger** on the transition, choosing an event), its effect (**New › Opaque behavior**, with the effect as its body) and its guard (**New › Constraint (guard)**, then an opaque expression under the constraint) are items it owns, drawn `trigger [guard] / effect` |

A trigger fires on an **event**, which a package owns (**New › Signal event**, **Call event**,
**Change event**, **Time event** or **Any receive event** on the package). A transition shows a
signal event by its signal's name, a call event by its operation's name, a change event as `when
condition`, a time event as `after 5 s` (relative) or `at 12:00`, and an any receive event as
`all`. Behaviors may also be activities or state machines, shown by name; a behavior that
implements an operation names it as its **Specification**, and the operation lists it under
**Methods**. The problems view reports a method whose parameters do not match its operation's, a
method of an abstract operation or of an operation its class does not have, and a trigger with
ports whose event is not a signal, call or any receive event. The sample's triggers are signal
events of signals named *pay*, *ship* and so on, in the *Domain* package.

A vertex drawn inside a region's shape belongs to that region; inside a state or state machine
shape it belongs to its first region, which is created in the same step if there is none.
Regions, final states and pseudostates are created without a name; each pseudostate tool sets the
pseudostate's kind, which can be changed in the properties. A transition belongs to the innermost
region containing both of its vertices, so it may enter or leave a composite state. In the tree,
**New › …** on a region offers states and one item per pseudostate kind, and **New relationship ›
Transition** on a vertex offers the state machine's vertices. A transition between two state
machines is refused (`TRANSITION_OUT_OF_SCOPE`); the problems view reports a second initial
pseudostate in a region, an initial pseudostate with incoming, several or guarded outgoing
transitions, a final state with outgoing transitions, a second transition into a fork or out of a
join or history pseudostate, a trigger on a transition leaving a pseudostate, a trigger or guard
on a transition entering a join, and a state machine without a region. It also reports UML's other
state machine rules: forks and joins between states in different regions of one orthogonal
state, without guards on fork segments; entry and exit points only as connection points of state
machines and composite states; connection point references only in submachine states, naming
the submachine's points; transition kinds (an internal transition returns to its state, a local
one leaves a composite state or an entry point, an external one never leaves an entry point);
final states without regions, submachines or behaviors; at most one deep and one shallow history
per region; and protocol state machines without history, state behaviors, effects or ordinary
transitions, whose operations belong to their context. A fork, join, junction or choice with too
few transitions is a warning. The sample's *Order lifecycle* diagram shows the life of an
`Order`, with a composite *Shipping* state. Design and limitations: [ADR 0008
§10](adr/0008-broader-uml-and-interchange.md).

## 5g. Sequence diagrams

An **interaction** describes the messages its participants exchange, in order. Choose
**New diagram › Sequence diagram…** on a package, class, component or use case: Architect creates
an Interaction with the diagram's name and opens the diagram with its `sd` frame ready for lifelines.
Creating the diagram on an existing Interaction reuses it and preserves its name. Creation is one
undoable step. Each sequence diagram has exactly one owning Interaction and one outer frame;
the frame cannot be removed separately. Use **Interaction use** (`ref`) to refer to another
Interaction. Multiple `alt`, `loop`, `par` and `ref` frames may appear inside the outer frame.

In the containment tree an Interaction with a single sequence diagram shows as one row, the
diagram, with the lifelines and messages under it. Renaming that row renames both, deleting it
deletes the Interaction, and its properties are the Interaction's. Once the Interaction gets a
second diagram (a timing or communication diagram, say), it shows as its own row again.

| To | Do |
| --- | --- |
| Add a participant | **Lifeline**; give it a name, or leave the name empty for an anonymous one, and set its **Type** (a class, interface, component, actor, node or artifact): it shows `name : Type` or `:Type` |
| Call and wait | **Synchronous message** (filled arrowhead) from one lifeline to another; the receiver shows an activation bar until it replies |
| Answer | **Reply message** (dashed) back to the caller; it closes the activation |
| Send and go on | **Asynchronous message** (open arrowhead); change its **Sort** to an asynchronous signal in the properties |
| Create or delete a participant | **Create message** to a lifeline (its head moves down to the message) or **Delete message** (a cross marks deletion; a conditional deletion lets surviving paths continue) |
| Show alternatives, options or loops | **Alt**, **Opt**, **Loop**, **Par** or **Break fragment** where it belongs; add operands in the tree (**New › Interaction operand**) and give each operand a **Guard** (**New › Interaction constraint** on the operand, with its condition as the specification; a loop's guard may also have **minint** and **maxint**) |
| Say what a message is | In its properties, its **Signature** (the operation it calls or replies to, or the signal it sends; the message is then named after it), its **Connector**, and its arguments (**New › …** value specifications on the message) |
| Refer to another interaction | **Interaction use**: a `ref` frame across the lifelines it covers (all of them until you set **Covered**), showing the interaction it **Refers to** and its arguments |
| State what holds | **State invariant**, clicking a lifeline: `{condition}` on the lifeline at that point (edit the condition under its constraint in the tree) |
| Mark a shared point | **Continuation**: a rounded box across the lifelines it covers |
| Show an execution | **Execution specification**, clicking a lifeline: a bar on it; set its **Start** and **Finish** messages and it spans the rows between them |
| Pass a message through a frame | **Gate** on the interaction, an interaction use or a fragment: a dot on the frame's side at the row of its message; **Message to or from a gate** |
| Send to or receive from outside | **Lost message** (ends in a dot beside its sender) and **Found message** (starts at a dot beside its receiver) |
| Model more of an interaction | In the tree: **Part decomposition**, **General ordering** between two message ends (a dotted line with an arrowhead between them), and **Action execution specification**s; a lifeline may **Represent** a part or parameter, with a **Selector** |

Only the left-to-right position and the width of lifeline heads are yours to arrange. Everything
vertical follows from the order of the messages: a message is drawn where you press, after the
messages above it, and inside the innermost fragment operand at that height; a fragment tool works
the same way and creates the fragment's first operand with it. To change the order, use **Move
up** and **Move down** in the tree (they move messages and fragments alike) or **Move to…** to put
a message into an operand; the diagram follows, and no shape needs to be moved. Fragments and the
interaction's frame are sized to their messages and cannot be dragged or resized; a fragment
spans the lifelines its messages connect. Hiding a fragment frame keeps its messages and their
operand placement: drawing among them still inserts into the corresponding operand. In the tree,
**New relationship › Message** on a
lifeline offers the interaction's lifelines, the lifeline itself included. A message to a
lifeline of another interaction is refused (`MESSAGE_OUT_OF_SCOPE`); the problems view reports a
fragment without operands, a second operand of an opt, loop, break, neg or assert fragment, a
message to or from a lifeline before the message that creates it or after the one that deletes it
on every path, a second create message, and a reply that answers no possible unanswered synchronous
call. It also reports (4c) every UML constraint of interactions: a message's signature that does
not fit its sort, name or arguments, arguments naming nothing the message may pass, unmatched or
ambiguous gates, an interaction use not covering the lifelines it shares or not matching the
referred interaction, a continuation out of place, a break fragment not covering every lifeline,
a cycle of general orderings, an execution starting or finishing on another lifeline, loop bounds
out of order, and a create or delete message without a receiver. What a fragment does not name yet
is a warning (`INTERACTION_REFERENCE_MISSING`). Alternatives are checked independently; parallel operands are not assumed to execute in their
display order. Two people
inserting messages at the same place on different branches keep both, with an explicit duplicate-order-key conflict requiring resolution or rebalancing. The sample's *Checkout* diagram shows the
order service creating an order and confirming or deleting it in an alt fragment. Interaction
uses, state invariants and continuations each take a row in the order, like messages; an
execution specification with a start and finish message takes none.

**Other interaction diagrams.** On an interaction, **New diagram ›** also offers:

- **Communication diagram**: lifelines as boxes you arrange freely, with *Lifeline* and the
  message tools. The messages between two lifelines share one line, and beside it each message is
  a short arrow from its sender, labelled with its number in the interaction's order
  (`2: charge`).
- **Timing diagram**: each lifeline is a row, ordered by height and as wide as the timeline needs.
  Its states are the state invariants covering it (*State* tool, clicking a lifeline), listed on
  the left, and its timeline steps to each state at its invariant's place in the order; a message
  goes from its sender's timeline to its receiver's at its place in the order.

On an activity, **New diagram › Interaction overview diagram** draws the flow between interactions:
*Interaction reference* (a `ref` frame showing the call behavior action's **Behavior**), the
control nodes and *Control flow*. Every interaction diagram is framed `sd name`.
Design and limitations: [ADR 0008 §11](adr/0008-broader-uml-and-interchange.md).

## 5h. XMI import and export

Architect reads and writes **OMG XMI 2.5.1** of UML 2.5.1 and supported UMLDI diagram content.
UML's standard libraries are referenced, never copied: an attribute of type `String` is written as
`<type href=".../PrimitiveTypes.xmi#String"/>`, an «Entity» application as `StandardProfile:Entity`.
Diagram content is included through UMLDI. Independent Enterprise Architect exports are covered
by fixtures; other producers and versions are supported only as far as their content maps to the
implemented reader. Unsupported content is reported. See [interchange evidence](uml-design.md#xmi-and-diagram-interchange).

**Export.** **File › Export Model…** (or `architect export-xmi <dir> --output
shop.xmi`) writes the whole model; the file is derived output, like an SVG export, and the same
model always gives the same file. The desktop displays the full export report, including
omitted values and renamed identities.

**Import.** Select the package to import into (or nothing, for the model root) and choose **File
› Import…** and the XMI file. Nothing changes yet: Architect shows how many elements it would create and update,
and a table of everything it would not import as it is, with a code, the XMI ID and what happens
instead. Unsupported metaclasses, diagram constructs and unmapped values are reported rather
than silently discarded; the report distinguishes supported imports from omissions. **Import** applies it as one step you can undo; **Cancel** leaves the model
as it was. The content of the file's root model goes into the chosen package; a profile defined in
the file comes with it, and its stereotype applications are applied.

**Importing again.** Imported elements remember their source file URI and XMI ID. Importing a
newer version at the same path updates them in place; importing the same file again changes
nothing. Unrelated files may reuse IDs without overwriting each other. Moving or renaming a
third-party file makes it a new source. Architect exports preserve original source identities,
so re-importing an Architect export from another path still finds the originals. An import never deletes: elements you added, or that the file no longer contains, stay.
On the command line, `architect import-xmi <dir> <file.xmi> --dry-run` prints the same report
without changing anything (add `--json` for a machine-readable plan, `--into <package>` for a
target other than the model root). Import a shared file on one branch only: importing it on two
branches gives two copies after the merge, which later imports and exports report
(`AMBIGUOUS_EXTERNAL_ID`, `DUPLICATE_EXTERNAL_ID`). Design and limitations:
[ADR 0008 §6](adr/0008-broader-uml-and-interchange.md).

## 5i. Object diagrams

An **object** is an instance of a class (or of an interface, component, actor, node or artifact):
`order42 : Order` with the values its attributes have. Create one with **New object of 'Order'…**
on the class in the tree, with **New › Object…** on a package, or with the **Object** tool on an
**object diagram** (**New diagram › Object diagram…** on a package). Leave the name empty for an
anonymous object (`:Order`), and set or change its **Classifiers** in the properties. An object
may have several classifiers (`c : Circle, Named`); its slots may then be for the attributes of
any of them, and it may own a **specification** value (**New › … literal** on the object).

| To | Do |
| --- | --- |
| Give an attribute a value | **New › Slot** on the object and pick its attribute (one of the classifier's, inherited ones included; the problems view reports any other), then add its values under the slot (**New › Integer literal**, **String literal**, …); the object shows `attribute = value`. Creating an item that must refer to another, such as a slot, an interval or an instance value, always asks for that item first |
| Connect two objects | **Link** tool from one object to another, or **New relationship › Link to…** in the tree; when exactly one association fits the objects' classes, the link is an instance of it and shows its role names, navigability and aggregation |
| Show an object in a sequence diagram | Drag the object from the tree onto the sequence diagram: a lifeline representing it is created, labelled with the object's name and class; it keeps following the object when the object is renamed or reclassified |

An object's name is underlined, as UML draws instances. Slots are listed in the order of the
class's attributes, general classes first. The problems view reports a slot for an attribute the
object's class does not have (for example after the class was changed), two slots for one
attribute, a link whose objects do not fit its association, and a lifeline whose own type differs
from the class of the object it represents. Deleting an attribute deletes its slots; deleting an
object deletes its links and makes the lifelines that represented it plain lifelines again. The
sample's *Order example* diagram shows an order with one line. Links without an association are
not written to XMI. Design and
limitations: [ADR 0008 §13](adr/0008-broader-uml-and-interchange.md).

## 6. Working with Git

A model is a directory of small JSON files designed for Git. Use any Git client for history:
Architect never merges, rebases, pulls or pushes by itself. It reviews changes by element,
resolves conflicts by element, and stages and commits model files when you ask. Git 2.30 or
later must be on the `PATH` for the Git features (or named by the `ARCHITECT_GIT` variable);
everything else works without it.

1. **Start**: `java -jar architect.jar init my-model` (or *New Model…* in the app), then
   `git add -A` and commit. Creating a model writes `.gitattributes` (LF line endings for model
   files) and `.gitignore` (the local lock, save journal and merge drafts, plus operating system
   files such as macOS's `.DS_Store`), and initializes a Git repository in the folder unless it is
   already inside one; without Git the model is still created, with a warning.
2. **Branch and edit**: create a branch, edit in Architect, **Save**. Typical edits change few
   files: a rename one file, a new element one file, a moved shape one file.
3. **Review by element**: the **Review** view (Alt+0, *Model › Review changes*) compares the
   model as it is now — including unsaved edits — with `HEAD` or any revision you type (a
   branch, tag or commit). It lists added, deleted and changed elements with each changed
   property (old → new, references by name), marks moves, renames and reorders, and lists
   diagram changes separately. Enter shows the element. From the command line:
   `architect review my-model` (HEAD to the files on disk), `architect review my-model main
   feature`, or `architect diff old-copy new-copy`; add `--json` for tools.
4. **Status and commit**: the **Git** view (Alt+9) shows the branch, an operation in progress
   and every changed file with the element or diagram it stores (Enter shows it). Files outside
   the model are listed apart (in a project the view covers the whole project, grouped by model;
   see [projects](projects.md#git)). **Stage** stages the selected files, or every model change
   when none is selected; **Commit…**
   shows exactly the files the commit will contain and refuses if that list changed meanwhile.
   Unsaved edits are not on disk: save first, or commit without them. `architect git-status
   my-model` prints the same.
5. **Merge or rebase** with Git as usual. Independent edits merge cleanly.
   *Optional:* `architect git-setup my-model` installs a field-level merge driver for this
   repository only (`.git/config` and `.git/info/attributes`; nothing tracked or global;
   `--remove` undoes it). With it, edits to different properties of one element merge even
   when they are adjacent lines (for example a rename and a visibility change).
6. **Conflicts**: when Git stops with conflicts, opening the model (or the banner, if it is
   open) offers **Resolve conflicts…**. The resolver reads base, ours and theirs from Git's
   commits and says what they are — in a merge *ours* is your branch; in a rebase *ours* is the
   upstream branch and *theirs* is your commit being replayed. Each row is one conflicting
   property (or a whole element or diagram, for delete-versus-edit) with the three values;
   choose with **O**, **T**, **B** or enter a new value with **V**. After each decision the merged
   model is validated; findings the merge itself caused are marked `[merge]`.
   **Apply and stage** writes the model (the previous files are copied to
   `.architect-local/merge/backup/`) and stages it; then commit (Git view) or run `git rebase
   --continue`. **Save draft** keeps your decisions for later; **Cancel** changes nothing.
   Headless: `architect conflicts my-model` lists them; `architect resolve my-model --choices
   decisions.json` or `--take ours|theirs|base` applies them.
7. **Validate after every merge**: `architect validate my-model`. A clean text merge can still
   produce an invalid model (a containment cycle, a reference to an element deleted on the
   other branch, a broken connector). Such a model opens for repair; the Problems view lists
   what to fix. `architect merge base ours theirs --output merged` merges three copies of a
   model directly and fails on conflicts or such problems.
8. **While Architect is open**: when files change on disk (for example after `git pull`), a
   banner offers **Reload**, which merges the disk changes with your unsaved edits record by
   record. Saving never overwrites files changed on disk.

### Continuous integration

Check every pull request that touches a model; the review step prints what changed by element
(a GitHub Actions example is in [ci/architect-review.yml](ci/architect-review.yml)):

```sh
java -Djava.awt.headless=true -jar architect.jar check my-model
java -Djava.awt.headless=true -jar architect.jar validate my-model
java -Djava.awt.headless=true -jar architect.jar review my-model origin/main HEAD
```

## 7. Recovery

Saves are journaled. If Architect or the computer stops during a save, the next open offers to
recover (or run `java -jar architect.jar recover my-model`): a successful recovery either
completes or undoes the save, never leaving it half applied. If a file the save touched was
edited after the interruption, recovery stops (`BLOCKED`), changes nothing and keeps the journal,
so you can resolve the edit and recover again. On Windows this holds when Architect itself stops; a power loss or
operating-system crash during a save is not covered there ([format details](format-v1.md)). If a save fails while editing, editing is blocked until you recover;
**Save a copy…** keeps your unsaved work in another directory.

### Diagnosing slow opens and saves

Start Architect with `java -Darchitect.trace=true -jar architect.jar open my-model` to print
timings to the terminal. Each open and save reports its stages: profile, items, diagrams, journal
flush and apply, and the time spent refreshing the window. Each save also lists which records it
wrote and which fields changed in them. An ordinary edit should write one or a few files. If a
save writes many files, the listed fields show what changed them.

### Collecting performance statistics

To measure how Architect performs on your own models, start it with statistics on:

```sh
java -Darchitect.stats=true -jar architect.jar
```

or set the environment variable `ARCHITECT_STATS=1` before starting it. Work as usual, then open
**Help ▸ About Architect**. Below the memory figures it lists the live heap after a full garbage
collection, the Java version and operating system, and one row per operation:

- menu commands, such as Save, Save All, Find Usages and Open Model;
- edits, undo and redo, each including the window refresh, and the stages of the refresh;
- background validation, the Git view refresh, Review's revision read and diff, painting a
  diagram, writing files on save, and the file watcher's disk check;
- every full model read, by the code that asked for it;
- every event the window handled, and those that took 100 ms or more (stalls).

Each row gives the count, median, 95th percentile and maximum in milliseconds, the total time,
and the full model reads that started while it ran. **Copy to clipboard** copies the whole report.
**Help ▸ Reset Performance Statistics** starts again, for example after opening the models, to
measure only what follows. Without the option, nothing is collected and About says how to turn it
on.

## 8. Models with a custom profile

Every model selects the modeling language it is written in, an **Architect profile**: a folder
of JSON files describing stereotypes, connections, properties, rules, notation and diagram types
(see the [profile reference](profile-definition.md) and the example
[samples/profiles/services](../samples/profiles/services)). UML is the bundled profile
`org.architect.uml`, so everything in §4–§6 is UML on that profile; a custom profile gets the
same window, tree, form, diagrams, problems, Git and agent support. SysML comes as two bundled
profiles ([SysML design](sysml-design.md)). **SysML v1** (`org.architect.sysml1`) is UML with
SysML's stereotypes: blocks, value types, constraint blocks and requirements, with the block
definition, requirements, package, use case, activity, sequence and state machine diagrams on a
package, and the internal block and parametric diagrams on a block. **SysML v2**
(`org.architect.sysml2`) has the general, interconnection, action flow, state transition and
sequence views, and the browser view (a table) and grid view (a matrix); in SysML 2 a block is a
*part definition*. The action flow palette's **Start** and **Done** tools draw the start and done
every action inherits, and the sequence palette's **Event occurrence** tool adds an event to a
lifeline, which messages can start or end at. A browser or grid view created on a *view* usage
lists what the view exposes (its `expose` statements and filters). A SysML v2 or KerML namespace also has
a **text view**, which shows its members in the SysML or KerML textual notation as an editable
text (see below). All models use native format
2 ([format-v2.md](format-v2.md)). Models of the earlier format 1 are reported as
`UNSUPPORTED_FORMAT_VERSION` and never changed.

- **Text views:** **New › Text view** on a package (or the model) opens its members as text, with
  highlighting and line numbers. The caret selects the element it is in, and selecting an element
  in the tree moves the caret to it. **Apply** (Ctrl+Enter) applies the edited text to the model
  as one undoable edit: renamed elements keep their identity, diagram shapes and documentation;
  what the text no longer holds is deleted after a confirmation; a changed kind (`part` to
  `item`) replaces the element. Errors are underlined as you type, listed under **Text** in
  Problems, and refuse the apply. The text is printed canonically, so spacing and `//` notes are
  not kept. While the text is unedited it follows the model; when the model changes under edited
  text, a banner offers **Reload** (discard the edits) or **Re-apply** (merge the edits into the
  new text line by line and apply them; overlapping changes are refused). Library content is
  read-only. Ctrl+S still saves the model.
- **Projects:** models live in a **project**, a folder (usually a Git repository) holding the
  models and the profile versions they use ([projects](projects.md)). **File › New Project…** and
  **Open Project…** open one; its models are listed in the **Project** tab, whose context menu
  opens, closes and exports a model, or opens or closes them all. Opening a model
  folder outside a project offers to import a copy. `java -jar architect.jar project init`,
  `import`, `new`, `list` and `validate` do the same from the command line. A model may reference
  elements of the project's other models (reference fields offer them as "Name — Model ↗") and show
  them on its diagrams (**Diagram › Show Element from Another Model…**); they stay read-only and
  open in their own model on double-click. Selected on a diagram, such an element shows its
  properties read-only, and **Find Usages** lists its usages in this model and in every other
  model of the project, its own included.
- **Create:** **File › New Model…** creates the model inside the open project (with no project
  open, it first offers to create one). It asks for a name and the language the model uses (the
  newest version of a profile in the project's library, of a bundled profile, or a **Profile folder…**, whose problems are reported first), and opens the new
  model with a first diagram. `java -jar architect.jar init <dir>` creates a
  UML model and `init <dir> --profile <profile-dir>` one with a custom profile. The model keeps a
  copy of the profile, so it opens on any machine without the profile folder.
- **Draw:** the palette at the left of a diagram lists the diagram type's tools. Click a tool, then click
  where the new shape goes, or the shapes a connection joins; the status bar says what to click
  next. A shape created on another shape that may hold it (a service on a team) is drawn inside
  it. **Diagram › Add …** does the same from the selected shapes, from the keyboard. Drag shapes to
  move them, the corner handle to resize, a hub to move it; dropping a shape on another nests it
  where the diagram type allows, and where the profile says that nesting means ownership, the item
  moves there too. Drag items from the tree onto a diagram to show them; **Delete** removes the
  selected views from the diagram, **Edit › Delete from Model…** deletes items after showing what
  goes with them.
- **Properties:** the form beside the diagram is generated from the stereotype: text, numbers,
  choices, references, lists with **Add**, **Remove** and arrows, and nested structures. A
  reference is a button showing its target; it opens a dialog with a **Kind** drop-down of the
  kinds the reference accepts (and **None** when it may be empty) above a filterable table of the
  model's elements of that kind: select one row and confirm (or double-click it). A list of
  references has **Choose…** instead of **Add**: the same dialog with a check box per row, its
  members checked; checks are kept while switching kinds. A value the profile's rules refuse is
  not applied, and the reason is shown.
- **Change type:** **Edit › Change Type…** (also in the tree's context menu) turns the selected
  items into a more specific or more general type of their own, such as a UML component into a
  microservice of a profile derived from UML, and back. The items keep their identity, owner,
  relationships and diagram shapes; a shape switches to the new type's notation where the old one
  cannot show it. The choice lists the values each type would drop. Agents use the `retype`
  change-set operation.
- **Profile information:** **File › Profile Information…** shows the profile, its versions,
  digests, packages, capabilities and diagnostics.
- **Author a profile:** **Profile › Validate Profile Folder…** checks a folder; **Profile ›
  Preview Profile Folder…** opens a temporary sample model in which every palette tool has been
  run once or twice, with a report of tools that could not run. The sample is deleted when you
  close it. `profile preview <dir> --output <model> --svg <dir>` writes the same sample and its
  diagrams.
- **Upgrade a model's profile:** a model keeps the profile version it was made with. When a
  newer bundled version exists, a banner says so when the model opens; **Review upgrade…** shows
  what the version changes (presentation, additive, or changes that can affect models) and applies
  it as one edit, which **Undo** reverts and **Save** keeps. A model saved by a development build
  with a bundled version this Architect does not include is offered a migration to the bundled
  release before it opens. `java -jar architect.jar profile upgrade <model> [--repository
  <profile-library>] [--to <version>] [--dry-run]` does the same from the command line, also for
  custom profiles: put the new version of the profile (with a higher `packageVersion`) in a
  library folder and pass it with `--repository`. Bundled languages ship the migrations between
  their own versions (for example SysML v2 1.3.1, where attribute and reference usages are always
  references and the flag earlier versions stored is dropped, and SysML v2 2.0.0, rebuilt on
  KerML: documentation and transition triggers, guards and effects become owned elements,
  connector ends become feature chains and a view's exposed elements become expose
  relationships), so upgrading to a newer bundled
  version needs no mapping; the preview names the migration it uses. When records would become invalid (a renamed
  property, a removed stereotype, a new required value), the desktop asks what becomes of them,
  one row per question: items of a stereotype the new version lacks are renamed to another or
  deleted, values of a property it lacks are renamed or dropped, values it no longer allows are
  mapped, a new required property gets a default, and missing presentations and diagram types
  are renamed. **Check** shows what is still open (an answer can raise a further question, such as
  a value the renamed property does not allow); the upgrade button appears once every item would
  be valid. **Save Mapping…** writes the answers as a mapping file. The command line changes
  nothing in that case and lists the affected items; describe how they map with `--mapping
  <file.json>`:

  ```json
  {"renameStereotypes": {"ns:Topic": "ns:Channel"},
   "renameProperties": {"ns:Service": {"tier": "layer"}},
   "dropProperties": {"ns:Service": ["legacyId"]},
   "mapLiterals": {"ns:Service": {"layer": {"edge": "front"}}},
   "defaults": {"ns:Service": {"criticality": "medium"}},
   "delete": ["ns:Queue"],
   "renamePresentations": {"ns:Topic.queue": "ns:Channel.queue"},
   "renameDiagramTypes": {"ns:Map": "ns:ServiceMap"},
   "renameEndRoles": {"ns:Calls": {"caller": "client"}}}
  ```

  `renameEndRoles` renames the connection roles that diagram lines of a connection stereotype
  attach to. A stereotype named in a rename, drop, deletion or end-role rename covers its
  specializations. Agents use
  `plan_profile_upgrade` and `apply_profile_upgrade` ([MCP guide](mcp.md)).
- **Extend a bundled profile:** a custom profile may depend on a bundled one and specialize its
  types (see [samples/profiles/uml-services](../samples/profiles/uml-services), microservices that
  are UML components). With definition schema 2 it can also add its tools to the base's own
  diagram types, so microservices appear on UML component diagrams of its models. An existing model takes it up with **Model › Change Profile…**, which lists
  the bundled and project-library profiles that extend the model's profile, or that it extends.
  Adopting an extension changes no item; use **Edit › Change Type…** to turn existing items into
  its types (a component into a microservice). To drop an extension, change its items back to the
  base types first; the change is refused, naming them, while any item, diagram or view uses the
  extension. From the command line: `profile upgrade <model> --to <profile-dir>` or `--to
  <profile-id>[@<version>]`. Standard files of the base language still work (see **Standard
  files** below). When Architect bundles a newer version of the base, `profile validate` says so,
  and `profile rebase <profile-dir> --base <id>@<version> --output <dir>` writes the extension
  moved onto it, or lists what the new base breaks
  ([profile definition §14](profile-definition.md#14-extending-a-bundled-profile)).
- **Agents:** `mcp --model <dir>` and **Model › Agent access…** serve any profile model with the
  same tools ([MCP guide](mcp.md)).
- **Standard files:** **File › Import…** and **File › Export Model…** use the formats installed
  for the model's profile (for UML, OMG XMI, §5h); a profile without one has none. A profile that
  extends a bundled language gets that language's formats: a model of SysML v1 or of a profile
  derived from UML exports UML XMI, and one derived from SysML v2 exports SysML text, XMI and
  `.kpar`. The file holds each specialized item as its base kind (a microservice as a UML
  component), and the export report lists what it leaves out: the extension's types, the values
  only they declare, and diagrams of the extension's own diagram types. Text views show such an
  item with its base kind's keyword and keep its type and values when the text is edited.
