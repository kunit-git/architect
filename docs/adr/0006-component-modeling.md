# ADR 0006: Component modeling and the first usable release

Status: proposed with the Phase 5 implementation; subject to owner review at the Phase 5 exit
gate. Date: 2026-10-22.

Superseded in part by milestone 4c step 6 ([profile-milestone-4.md](../profile-milestone-4.md#decisions-made-in-4c)):
parts are properties of their component, connectors are owned by the component they wire and
have UML connector ends with a part with port, and `INVALID_CONNECTOR` is gone. The derived
interfaces and the notation below still apply.

## Context

Phase 5 completes the MVP subset: components, ports, provided and required interfaces,
dependencies and connectors with explicit validity rules, drawn on component diagrams by the
Phase 4 framework. It also adds the editing conveniences a first release needs (copy/paste,
scoped search, find usages, documentation editing, one validation panel), and the release
deliverables (one JAR, checksum, sample project, guides, support matrix, limitations).

Format v1 already has `Component` (owning classes, interfaces, components and ports), `Port`
(typed by a class, interface or component) and `InterfaceRealization` (a class or component
provides an interface). It has no way to say that a classifier *requires* an interface, and no
connectors. The format is still a draft: the Phase 1 exit gate is open, so the format can grow
without a version change (format-v1.md, status line). Adding kinds is safe for readers of the
earlier draft: they report `UNKNOWN_KIND` and open the model read-only; nothing is
misinterpreted or rewritten.

## Decisions

### Two new element kinds

| `kind` | Fields after `kind` | Owner | References |
| --- | --- | --- | --- |
| `Usage` | `supplierId` (uuid) | Class, Component (the client) | `supplierId` → Interface |
| `Connector` | `name` (string, `""` = unnamed), `sourceId`, `targetId` (uuid) | Component | `sourceId`, `targetId` → Component, Port |

Both are relationships: they are drawn as edges, deleted with either end, listed in usages
and relationship queries, and their ends are retargeted with `ChangeEnd`.

- **`Usage`** is UML's «use» dependency restricted to an interface supplier: the owning
  classifier *requires* the interface. It is owned by its client, like `InterfaceRealization`
  is owned by the implementer, so a component's provided and required interfaces live under it
  in the tree and in its own files' neighbourhood, and adding one never touches a package
  record. It has no name (as realizations have none).
- **`Connector`** links two connectable elements in the internal structure of the owning
  component. The format has no parts (properties typed by components); a **component owned by
  the connector's owner acts as its part**. This keeps one element per part and makes a
  connector end unambiguous: a port end implies the part that has the port (its owner).
  Rejected: separate `Part` elements and `partWithPort` fields. They are needed only when one
  component type is used for several parts, which the MVP does not support (see "Limitations").

### Provided and required interfaces are derived

Following UML 2.5 (Component::provided/required, Port::provided/required), nothing stores the
interface sets; `ComponentRules` (architect-model) derives them, so the desktop, agents, the
validator and the notation agree:

- A class or component **provides** the contracts of its interface realizations and
  **requires** the suppliers of its usages, including those inherited from its generals.
- A **port** typed by an interface provides that interface. A port typed by a class or
  component provides and requires what its type provides and requires. An untyped port has
  neither. (UML's `isConjugated` is not in the MVP.)
- A **component** additionally provides and requires what its ports provide and require.
- An interface **satisfies** a requirement for interface R if it is R or specializes R.

### Connector validity

Structural (the command engine rejects edits that introduce them; a merge result reports
them):

| Code | Rule |
| --- | --- |
| `CONNECTOR_END_OUT_OF_SCOPE` | Each end is a port of the owner, a component owned by the owner (a part), or a port of such a part |
| `INVALID_CONNECTOR` | The two ends differ, and at least one is inside the owner (two boundary ports of the owner cannot be connected) |

The **connector kind is derived**: a *delegation* when exactly one end is a port of the
owner, otherwise an *assembly*. Semantic warnings (never block editing):

| Code | Rule |
| --- | --- |
| `CONNECTOR_INTERFACE_MISMATCH` | Assembly: one end must require an interface the other end provides (either direction). Delegation: every interface the boundary port provides must be provided by the inner end, and every interface the port requires must be required by the inner end. Ends with no interfaces at all are not checked |
| `REDUNDANT_INTERFACE` | A classifier both provides and requires the same interface directly |

Because ownership defines the scope, moving a part or port out of the component, or the
component away from a connector's owner, is rejected while a connector depends on it; deleting
either end deletes the connector (it is a relationship).

### Component diagram notation

| Element | Notation |
| --- | --- |
| Component | Rectangle with «component» and the component icon at the top right; compartments «provided interfaces» and «required interfaces» list direct realizations and usages when there are any; nested components are drawn inside like any other node |
| Port | 20 × 20 square on the owner's boundary, its name written outside the component; each provided interface is a lollipop (ball) and each required one a socket (half circle), drawn outward from the boundary side the port sits on, with the interface name. A port reached by a connector from outside its component (the inner end of a delegation) draws no balls or sockets: the connector already shows the wiring |
| Usage | Dashed line with an open arrowhead at the interface and «use» |
| Assembly connector | Solid line; when one end requires what the other provides, a ball-and-socket symbol at the middle, the socket on the requiring end's side; the name is raised above the symbol |
| Delegation connector | Solid line with an open arrowhead at the inner end and «delegate» |

Port, component-icon, lollipop, socket and ball-and-socket symbols are **glyphs** derived in
the scene (circles, arcs, lines, texts). The Java2D painter and the SVG export draw the same
glyph list, as they share `NodeLayout` for nodes.

### Ports stay on their component's boundary

Ports are node views of their own (format v1, unchanged). A port view is **attached** to a
view of its owning component on the same diagram when its center lies on that view's
boundary (within 1 unit). Then:

- Creating a port from the palette (click on a component shape) or adding a component from
  the tree puts its ports on the boundary (new ports: left side, stacked; existing views are
  left where they are).
- Dragging a port slides it along the boundary of the component view it is attached to; it
  cannot be dragged off.
- Moving a component moves its attached ports in the same `MoveViews` (the port records are
  "necessary connected geometry", as edge bend points were in Phase 4). Resizing a component
  projects its attached ports onto the new boundary, keeping their relative position along
  the side, in the same transaction.
- Agents get the same behaviour from the same helpers: `move_views` of a component moves its
  attached ports; `add_node` of a port without bounds attaches it.

### Editing conveniences

- **Copy/Cut/Paste** (Ctrl+C/X/V) work on the tree selection and on diagram selections. The
  clipboard holds element IDs of one session (and plain text with their names for other
  applications). Paste after Copy duplicates (`Duplicate` copy rules) into the selected element
  if it may own them, otherwise into its nearest valid owner; paste after Cut moves. On a
  diagram, Paste duplicates the elements into the diagram's owner (as palette creation does) and
  adds views of the copies at the copied layout, offset by 20; **Paste as views**
  (Ctrl+Shift+V) shows the *same* elements instead. Each paste is one transaction.
- **Scoped search** (`ModelSearch`, Ctrl+Shift+F): case-insensitive text in names and,
  optionally, documentation; scope the whole model or the selected element's subtree; filter by
  kind. MCP `search_elements` gains `scopeId` and `inDocumentation`.
- **Find usages** (Alt+F7) also lists the derived roles: connectors attached to a port or part,
  and components that provide or require an interface.
- **Documentation** has its own view (Alt+7) with a larger editor; Ctrl+Enter applies it as one
  `SetProperty`. Diagram shapes show the first documentation line as a tooltip.
- **One validation panel** (Problems): reading (storage) diagnostics and structural and
  semantic validation findings together, with a category column, severity and category filters,
  and navigation. It is live after every edit; Validate re-reads nothing and only focuses it.

### Release deliverables

- `architect export <model> --diagram <id or name> --output <file.svg>` writes a diagram's SVG
  headlessly (same bytes as the desktop export).
- The sample project (`samples/shop`) is written by a test fixture and checked byte for byte,
  like the Orders golden files.
- The release JAR is published with a SHA-256 file; guides cover installation, GUI/CLI launch,
  Git workflows with external clients, and agent setup.

## Limitations (documented in the support matrix)

- A component type appears at most once as a part (parts are nested components, not typed
  properties); there are no multiplicities on parts and no conjugated ports.
- Connectors are binary and untyped (no association typing); n-ary connectors are not
  supported.
- Interface sets are derived, not stored, so they cannot be overridden per port.

## Consequences

- Two kinds join the draft format; golden files and the format document change with them.
- Component edits keep narrow diffs: a usage, connector or port is one new file; moving a
  component writes its node and its attached ports' nodes.
- The validator gains connector scope rules, so a clean Git merge that moves a part out of a
  component that has connectors to it fails `validate` instead of silently producing an
  invalid model.
