# ADR 0005: Diagram framework and class diagram editing

Status: proposed with the Phase 4 implementation; subject to owner review at the Phase 4 exit
gate. Date: 2026-10-21.

## Context

Format version 1 already stores diagrams as owned resources with one record per node view
and per edge view (ADR 0002): node bounds, edge source/target views, ordered bend points and
explicit styles. Phase 4 must make those records editable in a graphical editor with zoom,
selection, move/resize, snapping, alignment and keyboard actions; draw the supported class
diagram notation; keep tree, property and diagram views consistent; give each gesture one
undo step; and add image/vector export as derived output. Agents (Phase 2A) must be able to
make the same layout edits, producing the same files.

## Decisions

### Layout edits are commands like any other

Six commands in `architect-commands` change presentation records only: `AddNode`, `AddEdge`,
`MoveViews`, `SetBounds`, `SetRoute` and `SetStyle`. Removing a view stays `Delete` with view
IDs (attached edges go with a removed node; elements never do). They run through the same
transactions, structural checks, undo/redo, dirty tracking and journaled saves as semantic
edits, so tree, property, diagram and agent edits share one history.

- `AddNode` refuses kinds that cannot be nodes (`INVALID_VIEW_KIND`); `AddEdge` refuses
  views on another diagram (`EDGE_ENDPOINT_MISSING`) and views that do not show the
  relationship's ends in its direction (`EDGE_ENDPOINT_MISMATCH`; associations may be drawn
  either way). These are the validator's structural codes, raised earlier with a message.
- `AddNode` without a size uses the notation's default size of the element's content as it
  is inside the transaction. Default sizes are estimated from character counts (7 units per
  character, 12 for CJK) rather than measured with installed fonts, so the same edit writes
  the same bytes on every platform and from every client.

### What moves when a shape moves

Bend points are the user's route and are never recomputed. Edge end points are not stored:
they are derived from the end nodes' bounds (where the line from the node center to the
adjacent route point leaves the node). Therefore:

- `MoveViews` (one drag, one arrow-key press) translates the listed nodes; an edge's bend
  points move with it only if the edge is listed or **both** of its end nodes move. With
  one moving end, the manual route is preserved and only the derived end point follows.
- Resizing (`SetBounds`) never touches edges.
- Moving one node therefore writes one file; moving a group also writes the edges between
  group members that have bend points ("necessary connected geometry").

Deterministic tie-breaks (`Routing`): straight edges between the same two nodes are fanned out
16 units apart, ordered by edge ID and measured from the node with the smaller view ID; a
straight self-relationship is drawn as a loop over the node's top-right corner, stacked 12
units apart; overlapping nodes or bend points inside a node fall back to the node center.

Rejected: storing end points or anchors. It would rewrite connected edge files on every
move of a node, defeating the narrow-diff goal, and would need a format change.

### A toolkit-independent scene

`architect-diagrams` (depends only on `architect-model`) derives an immutable
`DiagramScene` from a snapshot: node content (keywords, name, compartments), bounds, routes,
notation, styles, paint order, hit testing, marquee containment and extent. Gesture
previews derive new scenes (`translated`, `withNodeBounds`, `withBends`), so the model changes
once, when the gesture ends. The Java2D painter and the SVG export follow the same
`NodeLayout`, so exports match the screen. Nothing in the scene is persisted; caches are not
needed at the measured sizes (see [diagram-benchmark.md](../diagram-benchmark.md)).

`architect-commands` depends on `architect-diagrams` for default sizes only. Both still point
toward the domain model.

### Notation of the supported subset

| Element | Notation |
| --- | --- |
| Class | Rectangle; bold name (italic when abstract); attribute and operation compartments; members as `+ name : Type [mult] = default` and `+ op(p : T, out q : U) : R`; static underlined, abstract operations italic |
| Interface | As class, with «interface» |
| Primitive type / component | Rectangle with «primitive» / «component» (component compartments, icon and port symbols: ADR 0006) |
| Package | Folder: tab and body with the name |
| Port | 20 × 20 square labelled outside (component diagrams, Phase 5) |
| Generalization | Solid line, hollow triangle at the general end |
| Interface realization | Dashed line, hollow triangle at the contract |
| Dependency | Dashed line, open arrowhead at the supplier; name at the middle |
| Association | Solid line; name at the middle; each end labelled with its name and multiplicity |

**Association ends** (owner review requested): the end whose `aggregation` is `shared` or
`composite` is taken to be the *whole*, and its hollow or filled diamond is drawn at that
end's node. A navigable end without aggregation gets an open arrowhead. This matches the
sample model (the `Order` end of `Order–LineItem` is composite) and the palette's
Aggregation and Composition tools (the source is the whole). UML 2 instead sets
`aggregation` on the property typed by the part and draws the diamond at the opposite end;
if the owner prefers that reading, only `Notation.edge`, the two palette tools and the
sample need to change — stored models keep their meaning as data.

Label positions are derived, not stored: names at the middle of the route, end labels near
each end. Persisting label offsets would need a format version change; it is deferred.

Colors are theme-independent `#rrggbb` values (`Colors`); views override fill, line and text
colors through their `style` record. The canvas is always light, so screens and exports
match.

### Desktop interaction

- Diagrams open in tabs (Enter or double-click in the tree, **Diagram › Open diagram**);
  tabs are retitled on rename and closed on deletion or when the model closes.
- One gesture is one command: a drag (`MoveViews`), a corner-handle resize (`SetBounds`), a
  bend-point drag or double-click (`SetRoute`), an alignment (`SetBounds` per moved node in
  one transaction), a palette creation (`CreateElement` + `AddNode`, or `CreateElement` +
  `AddEdge`), adding tree elements (`AddNode` per element plus `AddEdge` for their
  relationships to shapes already shown). Arrow keys are one step per press.
- Snapping moves the shape under the pointer onto the 10-unit grid and applies the same
  offset to the rest of the selection; Alt disables it.
- Ownership of new elements is explicit: the diagram's owner if it may own the kind,
  otherwise the nearest package (or the model); the status bar names the owner.
  Generalizations and realizations are owned by their source, dependencies and associations
  by the nearest package containing the source, as in the tree.
- Delete removes views from the diagram; Shift+Delete deletes the elements from the model
  after the same impact preview and confirmation as the tree.
- Selection is shared: selecting shapes selects their element in the tree and the property
  form; selecting elements in the tree highlights their views in the active diagram.
- Keyboard access: Tab/Shift+Tab cycle views (Ctrl+Tab leaves the canvas), arrows move,
  Enter shows properties, F2 renames, Shift+F10 opens the context menu, which offers
  creation (**New on diagram**) and connection (**Connect to › kind…** with a picker) without
  a pointer.

### Export

SVG export writes deterministic text (fixed number formatting and order) and PNG export
renders the same painter at 2× scale. Both are written only where the user chooses; they are
never read back and never affect model files.

### Agents

Change sets gain `add_node`, `add_edge`, `move_views`, `set_bounds`, `set_route` and
`set_style` ([mcp.md](../mcp.md)), translated to the same commands. Geometry is rounded
half-even to 0.01 as the format requires of producers. A test applies a batch through MCP and
the equivalent commands through a desktop session and compares the saved files byte for byte.

## Consequences

- Layout edits have narrow diffs and the same conflict behaviour as Phase 1 measured for view
  moves; concurrent moves of the same shape conflict visibly in Git.
- Text that does not fit a shape is clipped; shapes never resize themselves (auto-layout is
  an explicit edit, never a side effect).
- Default sizes may look slightly loose or tight with a particular font; users resize.
- The association-end reading above is a product decision to confirm before Phase 5.
