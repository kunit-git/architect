# Release notes: MVP (Phase 5)

Architect 0.1.0 is the first usable release: class and component modeling in a desktop editor,
native Git-friendly storage, headless validation and export, and an MCP server for AI agents in
read-only and read/write modes. Status of the release gate: [phase-5.md](phase-5.md).

## Artifacts

| File | Purpose |
| --- | --- |
| `architect.jar` | The application for every supported platform: desktop editor, command-line tools and MCP server |
| `architect.jar.sha256` | SHA-256 checksum (`<hex>  architect.jar`), written by `scripts/verify-artifact.py` and published by CI next to the JAR |
| `samples/shop` | Sample component model ([user guide](user-guide.md#2-the-sample-project)) |
| `samples/profiles/services` | Example of a profile defined only in files, for `profile validate` and `profile inspect` ([profile-definition.md](profile-definition.md); profile milestone 1, not yet usable for models) |
| [user-guide.md](user-guide.md), [agent-guide.md](agent-guide.md), [mcp.md](mcp.md) | User guide, agent setup guide, MCP contract |

Distribute only `architect.jar` (not `original-architect.jar`, the unshaded build
intermediate). The JAR is reproducible: two clean builds of the same commit produce identical
bytes (`scripts/reproducible-build.py`).

## Runtime requirements

- Java **25 or newer**; the desktop editor needs a desktop-capable runtime (`java.desktop`) and a
  display. Headless commands (`validate`, `check`, `export`, `diff`, `merge`, `mcp`, …) run with
  `-Djava.awt.headless=true` and never load the desktop toolkit.
- Optional: Git 2.30 or later for the review, conflict resolution and commit features (Phase 6);
  modeling, validation and directory `diff`/`merge` work without it.
- Supported platforms: Windows 11 x64, macOS 15 (arm64 and x64), Ubuntu 24.04 x64. The same JAR
  runs on all of them; no native libraries, installer, launcher script or network access.
- Verified offline: `scripts/verify-artifact.py` runs the JAR from a read-only directory whose
  path contains spaces and Unicode, with an empty home directory, no Maven cache, no
  `CLASSPATH` and all HTTP(S) traffic sent to an unreachable proxy, and creates, validates,
  checks and exports models.

## Supported UML subset

Architect does not claim full UML conformance. Supported constructs and their constraints:

| Construct | Supported | Constraints |
| --- | --- | --- |
| Model, Package | Yes | One root; acyclic single ownership; nested packages |
| Class, Interface, Primitive type | Yes | Name, visibility, abstract flag (classes), documentation; stable UUID |
| Attribute | Yes | Owned by class, interface or data type; type, multiplicity, visibility, static, default value; ordered |
| Operation, Parameter | Yes | Owned by class, interface or data type; return type, abstract, static; parameters with direction, type and multiplicity; ordered |
| Data type | Yes (Phase 7.9) | Owned by a package or the model; owns attributes and operations; types attributes, parameters, results and object nodes; drawn «dataType» with compartments |
| Generalization | Yes | Between classifiers of the same kind; cycles reported |
| Interface realization | Yes | A class or component provides an interface |
| Usage (required interface) | Yes | A class or component requires an interface (owned by the client) |
| Dependency | Yes | Named, directed, between packages, classifiers, attributes, operations and ports; owned by its client |
| Association | Yes | Binary; owned by the type of end 0; end types, names, multiplicities, aggregation (shared/composite), navigability |
| Component | Yes | Owned by a package, the model or another component (a part); owns classes, interfaces, components and ports |
| Port | Yes | Owned by a component; typed by an interface, class or component; provided/required interfaces derived from the type |
| Assembly and delegation connectors | Yes | Owned by their source end; join a component's ports, its parts and their ports; kind derived; interface fit checked (warning) |
| Actor | Yes (Phase 7.1) | Owned by a package or the model; name, visibility, abstract; associations, generalizations, dependencies |
| Use case, extension point | Yes (Phase 7.1) | Owned by a package, the model, or a class/component that is its **subject**; extension points owned by the use case, listed by name |
| Include, extend | Yes (Phase 7.1) | Owned by the including/extending use case; extend names at most one extension point of the extended case and a text condition; include cycles reported |
| Class, component, use case, package, deployment, activity, state machine and sequence diagrams | Yes | Any number of views of an element; layout in separate presentation records |
| Profile, stereotype, tag definition | Yes (Phase 7.2) | Profiles in packages or the model; stereotypes extend a set of element kinds; tag definitions are primitive-typed attributes of a stereotype |
| Stereotype application, tagged values | Yes (Phase 7.2) | Owned by the stereotyped element (any kind except profile content); one text value per tag; applicability, duplicates and Boolean/Integer/Real/UnlimitedNatural values checked |
| Package import, package merge | Yes (Phase 7.3) | Owned by the importing/receiving package or model; target a package; imports are public or private («access»); redundant imports, merge cycles and merges along containment reported |
| Package diagrams | Yes (Phase 7.3) | Packages, classes, interfaces and components; elements drawn inside a package's shape belong to it |
| Node, device, execution environment | Yes (Phase 7.4) | Owned by a package, the model or another node (nesting); name, visibility, abstract; generalizations, dependencies |
| Artifact, manifestation | Yes (Phase 7.4) | Artifacts owned by a package or the model, with an optional file name; an artifact manifests packages, classes, interfaces, primitive types and components |
| Deployment, communication path | Yes (Phase 7.4) | Deployments owned by the artifact, naming the node, device or execution environment it is deployed to; communication paths join two of them, owned by the source; repeated deployments and manifestations reported |
| Deployment diagrams | Yes (Phase 7.4) | Nodes as 3D boxes; nodes drawn inside a node are nested in it, artifacts drawn there are deployed to it |
| Activity, partition | Yes (Phase 7.5) | Activities owned by a package, the model, a class, a component or a use case; partitions (swimlanes) nest; a node is in at most one partition of its activity |
| Actions, control nodes, object nodes | Yes (Phase 7.5, 7.9) | Opaque, call behavior and call operation actions (an operation dropped on an activity diagram becomes a call to it); initial, activity final, flow final, decision, merge, fork and join nodes; central buffer and data store nodes, typed; owned by their activity |
| Control flow, object flow | Yes (Phase 7.5) | Owned by the source node; join two nodes of one activity; optional name and text guard; control node edge counts, flow kinds and unbound calls reported |
| Activity diagrams | Yes (Phase 7.5) | Swimlanes, rounded actions, control nodes as UML figures; content drawn inside a partition is in it, inside an activity shape belongs to it |
| State machine, region | Yes (Phase 7.6) | State machines owned by a package, the model, a class, a component or a use case; regions owned by the state machine or by a state, which is then composite |
| State, final state, pseudostate | Yes (Phase 7.6) | Owned by a region; states have text entry, do and exit behaviors; initial, history (shallow, deep), fork, join, junction, choice and terminate pseudostates |
| Transition | Yes (Phase 7.6) | Owned by the source vertex; joins two vertices of one state machine, across composite states; text trigger, guard and effect; initial pseudostate, final state, fork, join, history and pseudostate-trigger rules reported, including triggers or guards on incoming join transitions |
| State machine diagrams | Yes (Phase 7.6) | Rounded states with behavior compartments, dashed regions, pseudostates as UML figures; content drawn inside a region, state or state machine shape belongs to it |
| Interaction, lifeline | Yes (Phase 7.7) | Interactions owned by a package, the model, a class, a component or a use case; lifelines owned by the interaction, optionally typed by a classifier, possibly anonymous |
| Message | Yes (Phase 7.7) | Owned by the sending lifeline; placed among the fragments of the interaction or an operand, ordered together with combined fragments; synchronous and asynchronous calls, signals, replies, create and delete messages between two lifelines of one interaction; creation, deletion and reply rules reported |
| Combined fragment, interaction operand | Yes (Phase 7.7) | alt, opt, loop, break, par, strict, seq, critical, neg and assert with ordered operands and text guards; operand counts reported |
| Sequence diagrams | Yes (Phase 7.7) | Vertical layout derived from the order of messages: activation bars, created and deleted lifelines, fragments and the `sd` frame are computed; messages go where they are drawn; objects dropped on them become lifelines representing the object (Phase 7.10) |
| Object (instance specification), slot | Yes (Phase 7.10) | Objects owned by a package or the model, anonymous or named, of one class, interface, component, actor, node or artifact; slots give text values to the classifier's (inherited) attributes; slot rules reported |
| Link | Yes (Phase 7.10) | Owned by the source object; joins two objects; optionally an instance of an association, whose end names, navigability and aggregation it shows; conformance reported |
| Object diagrams | Yes (Phase 7.10) | Objects with underlined names and slot compartments, links, classes and packages |
| XMI import and export | Yes (Phase 7.8) | OMG XMI 2.5.1 of UML 2.5.1 for every supported kind; staged import with a report of everything not imported as is, external IDs for re-import, one undo step; deterministic export; tested with hand-written fixtures only |
| XMI dialects of specific tools (Enterprise Architect, MagicDraw/Cameo, Papyrus, Umbrello) | Not claimed | Supported only once a fixture exported by that tool passes in the test suite |
| Diagram interchange (UML DI), other diagram families | No | Diagrams are neither exported nor imported as XMI |

## Known limitations

- **Parts** are components owned by a component: a component type cannot be used as two parts,
  parts have no multiplicity, and there are no conjugated ports or n-ary/typed connectors.
- **Provided and required interfaces** are derived; they cannot be overridden per port.
- **Use cases** have one subject, expressed by ownership (UML allows several); an extend names at
  most one extension point and its condition is plain text; actors own no attributes or
  operations (ADR 0008).
- **Profiles** have no diagrams of their own and are not applied to packages (their stereotypes
  can be used anywhere); stereotypes have no generalizations, icons or required extensions;
  tags hold one string each (no multi-valued or element-typed tags), and default values are not
  shown on applications (ADR 0008 §5).
- **Packages** import whole packages only (no element imports or aliases); a package merge is
  recorded and drawn but its result is not computed (ADR 0008 §7).
- **Deployments** are at the type level: artifacts are deployed to nodes, not to instance
  specifications, and there are no deployment specifications; artifacts do not nest; communication
  paths have no end names or multiplicities; whether an artifact drawn inside a node is deployed to
  it is decided when it is drawn, not when its shape is later moved (ADR 0008 §8).
- **Activities** have no pins, activity parameter nodes, interruptible or expansion regions,
  structured nodes or signal actions; call operation actions have no target or argument pins; a node is in at most one partition and
  partitions do not represent elements; guards are plain text; token semantics are not checked
  (ADR 0008 §9).
- **State machines** have no entry or exit points, submachine states, internal or local
  transitions, deferrable triggers or protocol state machines; triggers, guards, effects and
  state behaviors are plain text, not events and behaviors; which region a vertex belongs to is
  decided when it is drawn, not when its shape is later moved (ADR 0008 §10).
- **Sequence diagrams** draw each message as one step: there are no occurrence specifications,
  lost, found or overtaking messages, gates, interaction uses (`ref`), state invariants, `ignore`
  or `consider` fragments, or time and duration constraints; lifelines are typed by a classifier
  and do not decompose; covered lifelines and activations are derived; guards and message
  signatures are plain text; lifetime and reply checks conservatively approximate fragment paths
  without interpreting guards or loop bounds, and do not exhaustively analyze concurrent matches;
  lifeline heads cannot be resized on the canvas (ADR 0008 §11).
- **Objects** have one classifier each and one text value per slot (no instance values or value
  specifications in slots); data types have no objects; links are binary, their association ends
  are derived, and links of no association are not written to XMI; a lifeline represents an object
  or is typed by a classifier, never a property (ADR 0008 §13).
- **Association-end notation**: the diamond is drawn at the end whose `aggregation` is set
  (ADR 0005); this reading awaits owner confirmation.
- **Labels** (relationship names, end labels, port names) are placed automatically and cannot
  be dragged; storing label positions needs a format change.
- **Diagram paste** copies shapes, not the relationships between the copies; use *Add to
  diagram* (Ctrl+Shift+A) on the copies to draw their relationships.
- **Git** (Phase 6): review, conflict resolution, staging and commits need Git 2.30 or later on
  the `PATH`. Merging, rebasing, checkout, pull and push are done in your Git client. Bend point
  lists merge as one value; octopus merges are left to Git. Git commands run on the desktop's
  event thread and may pause it briefly on very large repositories.
- **Text that does not fit** a shape is clipped; shapes never resize themselves.
- **Windows** has process-crash recovery for saves but no power-loss durability guarantee
  (directory flushes are not available to Java on Windows; see format-v1.md §7).
- **Accessibility**: keyboard access, accessible names and non-color cues are implemented; a
  screen-reader review (VoiceOver, NVDA, Orca) is still pending.
- **Format version 1** is still a draft until the Phase 1 gate is accepted; models created now
  will be migrated explicitly (never silently) if the format changes.
- **XMI interchange** reads and writes OMG XMI 2.5.1 of UML 2.5.1 only and is tested with
  hand-written fixtures, not with files exported by other tools; Eclipse UML2 (Papyrus) namespaces
  are not read. Diagrams are not interchanged. An import never deletes elements that are no longer
  in the file; documentation comments get new IDs on export and several comments on one element
  are joined; guards, triggers and behaviors travel as opaque text; importing the same file on two
  branches creates two copies (ADR 0008 §6).
