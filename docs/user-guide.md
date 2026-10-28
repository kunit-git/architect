# Architect user guide

Architect is a UML modeling application for class and component models that live in Git. This
guide covers installation, launching, everyday editing, component modeling and working with Git.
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
| `init <dir> [--name <name>]` | Create a model (also writes `.gitattributes` and `.gitignore`) |
| `init <dir> --profile <profile-dir> [--repository <dir>]... [--name <name>]` | Create a model whose language is an Architect profile (§8) |
| `profile validate\|inspect\|preview <profile-dir> ...` | Check, describe or try out a profile folder (§8) |
| `validate <dir>` | Storage and model diagnostics; fails on errors |
| `check <dir>` | File layout, schema and canonical bytes; fails on errors or non-canonical files |
| `canonicalize <dir>` | Rewrite non-canonical files (journaled) |
| `recover <dir>` | Finish or undo an interrupted save |
| `export <dir> --diagram <id or name> --output <file.svg>` | Write a diagram as SVG |
| `export-xmi <dir> --output <file.xmi>` | Write the model as OMG XMI 2.5.1 (§5h) |
| `import-xmi <dir> <file.xmi> [--into <package>] [--dry-run] [--json]` | Import XMI and save; `--dry-run` only reports (§5h) |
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

## 4. Editing

Every edit is one undoable step (Ctrl+Z / Ctrl+Shift+Z; on Windows also Ctrl+Y) and is shared
by the tree, the diagrams, the property form and attached agents. **Save** (Ctrl+S) writes only
changed files.

- **Create** elements, relationships and diagrams from an element's context menu (Shift+F10 or
  right click) or the **Element** menu; on a diagram from the palette or **New on diagram**.
  Every relationship is owned by the element it starts from, its source, and appears in the tree
  under it: a dependency under its client, a flow under its source action, a message under its
  sending lifeline, a deployment under its artifact. Copying an element copies its outgoing
  relationships; deleting either end deletes a relationship
  ([ADR 0009](adr/0009-relationships-owned-by-their-source.md)).
- **Rename** with F2; edit properties in the form (Enter or leaving a field applies it; invalid
  values are explained and kept for correction).
- **Documentation**: in the form, or in the Documentation view (Alt+7): Ctrl+Enter applies,
  Escape reverts; a draft is applied before saving or switching models. Diagram shapes show the
  first documentation line as a tooltip. A rejected draft stays attached to its original item
  until you apply or revert it, even if you select another item.
- **Cut, copy and paste** (Ctrl+X, Ctrl+C, Ctrl+V; Edit menu and context menus). In the tree,
  paste duplicates the copied elements, with everything they own, into the selected element (or
  the nearest owner that can hold them); after Cut it moves them. On a diagram, paste creates
  copies with shapes at the copied layout; **Paste as views** (Ctrl+Alt+V) shows the same
  elements instead. Element names are also put on the system clipboard as text.
- **Move** elements with drag and drop in the tree or **Move to…** (Ctrl+M); invalid moves are
  explained before anything changes.
- **Delete** (Delete) shows everything the deletion affects and asks first. On a diagram,
  Delete removes the shape only; Shift+Delete deletes the element from the model.
- **Find usages** (Alt+F7) lists references, the classes, components and ports that provide or
  require an interface, and the diagrams showing the element.
- **Search** (Ctrl+Shift+F): type text and press Enter. Choose the scope (whole model or the
  element selected when the search started), a kind, and whether to search documentation.
  Results update as the model changes; Enter opens a result.
- **Problems** (Alt+3) follow every edit. Filter by severity and category: *Storage* (file
  problems found when reading), *Structural* (integrity errors; edits may not add them) and
  *Semantic* (modeling issues you may resolve later). Enter opens the affected element.

Diagram mouse and keyboard controls are listed in [phase-4.md](phase-4.md#using-the-diagram-editor).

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
  When the model forbids the move (for example a part wired by connectors to its component's
  ports), the shape still moves, the element stays where it is and the status bar says why.
  Actions, states and other activity, state machine and interaction content never change owner by
  dragging; dropping an action on another lane makes that lane's element execute it instead.
- Dragging a shape out of every shape that contains it makes it free-standing again; its element
  keeps its owner.
- Removing a shape from the diagram removes the shapes drawn inside it as well.
- Ports stay on their component's border; sequence diagrams lay themselves out and have no
  nested shapes. Diagrams drawn before this feature have their shapes free-standing even when
  they lie inside another: drag each once (or use **Show contents**) to nest it. Moving an
  element to another owner in the tree leaves its shape where it is; the problems view reports a
  shape drawn inside a shape that no longer contains it (`VIEW_NOT_CONTAINED`).

## 4a. Classes, data types and operations

Classes, interfaces and **data types** own **attributes** and **operations** (**New › Attribute…**
and **New › Operation…** in the tree; operations own **Parameters**). An attribute's, parameter's
or operation result's **Type** may be a class, interface, component, primitive type or data type.
A data type (**New › Data type…** on a package, or the class diagram palette's *Data type*) is a
value type such as *Money* or *Address*: drawn «dataType» with its attribute and operation
compartments, like a class. The sample's *Domain* package has an *Address* data type. To use an
operation as a step of an activity, see [§5e](#5e-activity-diagrams).

## 5. Component modeling

| To model | Do |
| --- | --- |
| A component provides an interface | **New relationship › Interface realization to…** from the component, or the palette's *Interface realization* from the component to the interface |
| A component requires an interface | **New relationship › Usage (required interface) to…**, or the palette's *Usage (requires)* |
| A port | Palette *Port*, then click on a component shape (the port is created on its boundary); or select the component and choose **New port…** in the diagram context menu; or **New › Port…** in the tree |
| What a port offers | Set its type: an interface (provided), or a class/component (whatever that type provides and requires) |
| Parts | Components owned by a component (create them under it in the tree, or drag them inside) |
| Connectors | Palette *Connector* between two shapes inside a component, or **New relationship › Connector to…** |

Provided and required interfaces are derived: the property form shows them under **Provides**
and **Requires** for classes, components and ports. A connector between the component's own
port and a part (or a part's port) is a **delegation**; between two parts (or their ports) an
**assembly**. Connectors outside one component's structure are refused with an explanation;
interfaces that do not fit are reported as warnings (`CONNECTOR_INTERFACE_MISMATCH`).

Ports stay on their component's boundary: dragging a port slides it along the edge, moving a
component moves its ports, and resizing keeps each port on its side. Balls (provided) and
sockets (required) are drawn outside the port; an assembly whose ends fit shows a
ball-and-socket in the middle.

## 5a. Use case modeling

Create a **Use case diagram** from **New diagram** on a package (or the model). Its palette has
*Actor*, *Use case*, *Component* (as the subject), *Package*, and the *Association*, *Include*,
*Extend*, *Generalization* and *Dependency* tools.

| To model | Do |
| --- | --- |
| The system boundary (subject) | Show a component or class on the diagram; use cases drawn inside its shape belong to it (their **subject**). In the tree, move a use case under a component or class to change its subject |
| Who uses it | *Actor* (actors live in packages), then *Association* from the actor to the use case |
| Shared steps | *Include* from the including use case to the included one |
| Optional behavior | *Extend* from the extending use case to the extended one; then pick the **Extension point** and type a **Condition** in the property form |
| Extension points | **New › Extension point…** on a use case in the tree; they are listed in the use case's ellipse |

Only the extended use case's own extension points can be chosen; retargeting an extend to
another use case clears its extension point. Deleting an extension point keeps the extends that
named it (their extension point becomes empty). The problems view reports include cycles and
self-extension as errors (`INCLUDE_CYCLE`, `SELF_EXTEND`) and actors associated with anything but
use cases, classes and components as warnings (`INVALID_ACTOR_ASSOCIATION`); none of them blocks
editing. Design and limitations: [ADR 0008](adr/0008-broader-uml-and-interchange.md).

## 5b. Profiles and stereotypes

A **profile** is a package of **stereotypes**; a stereotype extends element kinds (its
**metaclasses**) and has **tag definitions**, the extra properties it adds.

| To | Do |
| --- | --- |
| Create a profile | **New › Profile…** on a package or the model |
| Define a stereotype | **New › Stereotype…** on the profile; in the property form type its **Metaclasses**, for example `Class, Component` |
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
applied twice (`DUPLICATE_STEREOTYPE_APPLICATION`) or a mistyped value (`INVALID_TAG_VALUE`);
none of them blocks editing. The sample's *Persistence* profile applies «Entity» to `Order`.
Design and limitations: [ADR 0008 §5](adr/0008-broader-uml-and-interchange.md).

## 5c. Package diagrams

A **package diagram** (**New › Package diagram…** on a package or the model) shows how packages
depend on each other.

| To | Do |
| --- | --- |
| Nest an element | Draw a package, class, interface or component inside a package's shape: it is created in that package |
| Import a package | **Package import** from the importing package to the imported one, drawn «import»: its public names become visible to the importer and to whoever imports the importer |
| Access a package | **Package access**, drawn «access»: a private import, visible to the importer only; switch between the two with **Visibility** (public or private) |
| Merge a package | **Package merge** from the receiving package to the merged one, drawn «merge» |

In the tree, **New relationship › Package import / Package merge** on a package or the model does
the same. An import or merge is owned by its source package, so it moves and is deleted with it,
and deleting the target deletes it too. The problems view warns about an import of the package
itself, of an enclosing package or of the same package twice (`REDUNDANT_PACKAGE_IMPORT`) and
reports merge cycles (`PACKAGE_MERGE_CYCLE`) and merges between a package and one it contains or is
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
| Say what an artifact implements | **Manifestation** from the artifact to a component, class, interface, primitive type or package, drawn «manifest» |
| Connect nodes | **Communication path** between two nodes, devices or execution environments, optionally named (for example *JDBC*) |

In the tree, **New relationship › Deployment / Manifestation** on an artifact and **Communication
path** on a node do the same. A deployment is owned by its artifact, so it moves and is deleted
with it; deleting the target node deletes it too. The problems view warns about
an artifact deployed to the same node, or manifesting the same element, more than once
(`REDUNDANT_DEPLOYMENT`, `REDUNDANT_MANIFESTATION`). The sample's *Shop deployment* diagram deploys
`shop.jar`, which manifests the Shop component, to a JVM on the app server, which talks JDBC to
the database server. Deployment is at the type level: there are no instance specifications or
deployment specifications. Design and limitations:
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
element's lane on every diagram that shows both.

| To | Do |
| --- | --- |
| Show who does what | A lane: drag an object, class, component or actor from the tree, or use the **Object**, **Class**, **Component** or **Actor** tool; draw or drag nodes into it |
| Add a step | **Action**; or an **Activity**, a step whose workflow is drawn inside it or on its own diagram; or a **Call behavior action** to invoke an activity from elsewhere (choose it as **Behavior** in the properties; drawn with a rake). Double-click an activity or a call behavior action to open the activity's diagram |
| Call an operation | **Call operation action**, choosing the operation as **Operation** in the properties, or drag an operation of a class, interface or data type from the tree onto the diagram (or **Add to diagram**): it becomes a call to that operation, named after it, drawn with `(Owner::operation)` under the name |
| Start and end | **Initial node** (filled circle), **Activity final node** (bullseye) or **Flow final node** (circle with a cross, ends one flow only) |
| Branch and join again | **Decision node** and **Merge node** (diamonds); put conditions on the outgoing flows' **Guard**, drawn `[guard]` |
| Run in parallel | **Fork node** and **Join node** (bars) |
| Show data | **Object node** or **Data store**, typed in the properties, connected by **Object flows** |
| Connect | **Control flow** or **Object flow** between two actions, activities or other nodes of one activity, or two top-level ones (an activity drawn in a lane is top-level) |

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
initial node with incoming or a final node with outgoing flows, a second flow into a decision or
fork or out of a merge or join, a control flow to an object node, an object flow with no object
node at either end and a call behavior or call operation action that calls nothing. Deleting a
called operation keeps the action and clears its **Operation**. The sample's *Place order flow*
diagram shows the *Place order* use case's activity in the lanes of the *Customer* actor and the
*Shop* component; *Reserve stock* calls `IInventory::reserve`, which the Shop's *Inventory* part
provides. Partitions of models made before swimlanes still load and keep working, but are no
longer created. There are no
pins, parameter nodes or regions. Design and limitations:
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
| Add a state | **State**; its **Entry**, **Do activity** and **Exit** behaviors are listed in the shape as `entry / …`, `do / …` and `exit / …` |
| Nest states | Draw a **State** (or any vertex) inside a state: the state gets a region and becomes composite |
| Run in parallel | **Region** inside a state or state machine (a dashed area); each region has its own states |
| Start and end | **Initial pseudostate** (filled circle), **Final state** (bullseye) or **Terminate** (a cross) |
| Branch | **Choice** (diamond) or **Junction** (small dot), with a **Guard** on each outgoing transition |
| Split and synchronize | **Fork** and **Join** (bars) between regions |
| Resume where it left off | **Shallow history** (H) or **Deep history** (H*) |
| Connect | **Transition** between two vertices; set its **Trigger**, **Guard** and **Effect**, drawn `trigger [guard] / effect` |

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
on a transition entering a join, and a state machine without a region. The sample's *Order
lifecycle* diagram shows the life of an `Order`, with a composite *Shipping* state. There are no
entry or exit points, submachine states or internal
transitions. Design and limitations: [ADR 0008 §10](adr/0008-broader-uml-and-interchange.md).

## 5g. Sequence diagrams

An **interaction** describes the messages its participants exchange, in order. Create one with
**New › Interaction…** on a package, class, component or use case (whose behavior it then is), and
a **sequence diagram** with **New diagram › Sequence diagram…** on the interaction: everything
drawn on that diagram belongs to it. On a sequence diagram owned by a package, draw an
**Interaction** frame first and draw its lifelines inside it.

| To | Do |
| --- | --- |
| Add a participant | **Lifeline**; give it a name, or leave the name empty for an anonymous one, and set its **Type** (a class, interface, component, actor, node or artifact): it shows `name : Type` or `:Type` |
| Call and wait | **Synchronous message** (filled arrowhead) from one lifeline to another; the receiver shows an activation bar until it replies |
| Answer | **Reply message** (dashed) back to the caller; it closes the activation |
| Send and go on | **Asynchronous message** (open arrowhead); change its **Sort** to an asynchronous signal in the properties |
| Create or delete a participant | **Create message** to a lifeline (its head moves down to the message) or **Delete message** (a cross marks deletion; a conditional deletion lets surviving paths continue) |
| Show alternatives, options or loops | **Alt**, **Opt**, **Loop**, **Par** or **Break fragment** where it belongs; add operands in the tree (**New › Interaction operand**) and set each operand's **Guard** |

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
call. Alternatives are checked independently; parallel operands are not assumed to execute in their
display order. Two people
inserting messages at the same place on different branches keep both, with a duplicate order key
warning until one of them is moved up or down (or an agent rebalances the order). The sample's *Checkout* diagram shows the
order service creating an order and confirming or deleting it in an alt fragment. There are no
interaction uses (`ref`), lost or found messages, gates, state invariants or time constraints.
Design and limitations: [ADR 0008 §11](adr/0008-broader-uml-and-interchange.md).

## 5h. XMI import and export

Architect reads and writes **OMG XMI 2.5.1** of UML 2.5.1 for everything in its UML subset.
Diagrams are not part of the exchange, and no specific tool's dialect is promised: files from
other tools are read as far as they follow the standard, and everything else is reported.

**Export.** **File › Export model as XMI…** (or `architect export-xmi <dir> --output
shop.xmi`) writes the whole model; the file is derived output, like an SVG export, and the same
model always gives the same file. The desktop displays the full export report, including
omitted values and renamed identities.

**Import.** Select the package to import into (or nothing, for the model root) and choose **File
› Import XMI…**. Nothing changes yet: Architect shows how many elements it would create and update,
and a table of everything it would not import as it is, with a code, the XMI ID and what happens
instead — for example `UNSUPPORTED_METACLASS` for a signal, `MULTIPLE_SUBJECTS` for a use case
with two subjects, `RELOCATED` for a class nested in a class (it goes to the package), or
`DIAGRAM_NOT_IMPORTED`. **Import** applies it as one step you can undo; **Cancel** leaves the model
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
anonymous object (`:Order`), and set or change its **Classifier** in the properties.

| To | Do |
| --- | --- |
| Give an attribute a value | **New › Slot…** on the object: pick one of the classifier's attributes (inherited ones included) that has no value yet, then type the value; the object shows `attribute = value` |
| Connect two objects | **Link** tool from one object to another, or **New relationship › Link to…** in the tree; when exactly one association fits the objects' classes, the link is an instance of it and shows its role names, navigability and aggregation |
| Show an object in a sequence diagram | Drag the object from the tree onto the sequence diagram: a lifeline representing it is created, labelled with the object's name and class; it keeps following the object when the object is renamed or reclassified |

An object's name is underlined, as UML draws instances. Slots are listed in the order of the
class's attributes, general classes first. The problems view reports a slot for an attribute the
object's class does not have (for example after the class was changed), two slots for one
attribute, a link whose objects do not fit its association, and a lifeline whose own type differs
from the class of the object it represents. Deleting an attribute deletes its slots; deleting an
object deletes its links and makes the lifelines that represented it plain lifelines again. The
sample's *Order example* diagram shows an order with one line. Objects have one class each, slot
values are plain text, and links without an association are not written to XMI. Design and
limitations: [ADR 0008 §13](adr/0008-broader-uml-and-interchange.md).

## 6. Working with Git

A model is a directory of small JSON files designed for Git. Use any Git client for history:
Architect never merges, rebases, pulls or pushes by itself. It reviews changes by element,
resolves conflicts by element, and stages and commits model files when you ask. Git 2.30 or
later must be on the `PATH` for the Git features (or named by the `ARCHITECT_GIT` variable);
everything else works without it.

1. **Start**: `java -jar architect.jar init my-model`, then `git init`, `git add -A` and
   commit. `init` writes `.gitattributes` (LF line endings for model files) and `.gitignore`
   (the local lock, save journal and merge drafts).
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
   the model are listed apart. **Stage model changes** stages only model files; **Commit…**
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
recover (or run `java -jar architect.jar recover my-model`): the save is either completed or
undone, never half applied. If a save fails while editing, editing is blocked until you recover;
**Save a copy…** keeps your unsaved work in another directory.

## 8. Models with a custom profile

A model can use a modeling language defined by an **Architect profile**: a folder of JSON files
describing stereotypes, connections, properties, rules, notation and diagram types (see the
[profile reference](profile-definition.md) and the example
[samples/profiles/services](../samples/profiles/services)). Such models use native format 2; the
UML model of the main window keeps format 1 until UML becomes a bundled profile.

- **Create:** **File › New profile model…** asks for the profile folder, reports its problems if
  it has any, then for an empty folder and a name, and opens the new model with a first diagram in
  its own window. `java -jar architect.jar init <dir> --profile <profile-dir>` does the same
  headlessly. The model keeps a copy of the profile, so it opens on any machine without the
  profile folder.
- **Open:** opening a format-2 model (from **File › Open model…**, the recent list or `open <dir>`)
  opens it in its own window; the model in the main window stays open.
- **Draw:** the palette above a diagram lists the diagram type's tools. Click a tool, then click
  where the new shape goes, or the shapes a connection joins; the status bar says what to click
  next. A shape created on another shape that may hold it (a service on a team) is drawn inside
  it. **Diagram › Add …** does the same from the selected shapes, from the keyboard. Drag shapes to
  move them, the corner handle to resize, a hub to move it; dropping a shape on another nests it
  where the diagram type allows, and where the profile says that nesting means ownership, the item
  moves there too. Drag items from the tree onto a diagram to show them; **Delete** removes the
  selected views from the diagram, **Edit › Delete from model…** deletes items after showing what
  goes with them.
- **Properties:** the form beside the diagram is generated from the stereotype: text, numbers,
  choices, references offering only valid targets, lists with **Add**, **Remove** and arrows, and
  nested structures. A value the profile's rules refuse is not applied, and the reason is shown.
- **Profile information:** **File › Profile information…** shows the profile, its versions,
  digests, packages, capabilities and diagnostics.
- **Author a profile:** **Profile › Validate profile folder…** checks a folder; **Profile › Preview
  profile folder…** opens a temporary sample model in which every palette tool has been run once
  or twice, with a report of tools that could not run. The sample is deleted when you close it.
  `profile preview <dir> --output <model> --svg <dir>` writes the same sample and its diagrams.
- **Agents:** `mcp --model <dir>` serves a profile model with tools generated from its profile
  ([MCP guide](mcp.md#profile-models-native-format-2)).

Profile windows do not yet watch the files (use **File › Reload from disk**), host agent access,
or show the Git panels; use the CLI for those.
