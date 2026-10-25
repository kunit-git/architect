# ADR 0009: Relationships are owned by their source

Status: accepted. Date: 2026-10-26. Supersedes the ownership of dependencies, associations,
connectors (ADR 0006), communication paths, deployments (ADR 0008 §8), flows (§9, §14),
transitions (§10), messages (§11) and links (§13).

## Context

The containment tree is a projection of `ownerId` (format-v1.md §3). Seven kinds of relationship
were already owned by their source, as UML specifies for them: generalizations, interface
realizations, usages, includes, extends, package imports, package merges and manifestations. The
others followed UML's namespace ownership: dependencies, associations, communication paths and
links lived in a package, connectors in their component, flows in their activity, transitions in
a region, messages in their interaction or operand, and deployments in their target node.

So the tree showed some relationships under the element they start from and the rest somewhere
else, often far from either end, and a modeler had to know UML's ownership rules to find a link.
The owner asked for one rule: every node holds its relationships as children, and a relationship
(source → destination) is stored under its source.

## Decisions

### 1. Every relationship is owned by its source

A relationship's `ownerId` is the element it starts from; it refers to its target by ID. The
tree, deletion (deleting an element deletes what it owns, so its outgoing relationships, and what
references it as an end, so its incoming ones), duplication and moves follow from ownership
without special cases.

| Kind | Owner (source) | Fields after `kind` |
| --- | --- | --- |
| Dependency | the client | `name`, `supplierId` |
| Association | the type of end 0 | `name`, `ends` (end 0 typed by the owner) |
| Connector | the source port or part | `name`, `targetId` |
| CommunicationPath | the source node | `name`, `targetId` |
| ControlFlow, ObjectFlow | the source activity node | `name`, `targetId`, `guard` |
| Transition | the source vertex | `name`, `targetId`, `trigger`, `guard`, `effect` |
| Message | the sending lifeline | `name`, `messageSort`, `enclosingId`, `targetId` |
| Link | the source object | `name`, `associationId`, `targetId` |
| Deployment | the deployed artifact | `locationId` |

### 2. The source is not stored twice

The `clientId` and `sourceId` fields are removed: the owner *is* the source, as it already was
for generalizations. Changing a relationship's source is a move (`ChangeEnd` with the source end,
`Move`, or a drag in the tree), and the data cannot disagree with itself. An association keeps its
two end objects, since they carry IDs, names, multiplicities and aggregation; end 0 must be typed
by the owner (`ASSOCIATION_END_NOT_OWNER`), and moving an association retypes end 0.

Rejected: keeping `sourceId` with an `ownerId == sourceId` invariant. It changes fewer lines, but
stores one fact twice in every record and makes every editor keep the two in step.

### 3. What the owner used to carry gets its own field or is derived

- A **deployment** names its target by `locationId`, mirroring a manifestation's
  `utilizedElementId`.
- A **message** names the interaction or operand it appears in by `enclosingId`. Its `order` is
  relative to that (`Element.Ordered.orderScope()`), among the combined fragments the interaction
  or operand owns. Deleting the interaction or operand deletes the messages it encloses.
- A **connector's** component, a **flow's** activity and a **transition's** region are derived
  from the ends (`ComponentRules.connectorOwner`, the source node's owner,
  `StateMachines.transitionOwner`). The scope rules are unchanged: both ends must lie in one
  component's structure, one activity (or both outside activities), or one state machine.

### 4. UML ownership is restored at the interchange boundary

XMI export writes each relationship where UML owns it (`XmiExport.umlOwner`): dependencies,
associations, communication paths, links and usages of classes in the nearest package or
component, connectors in their component, flows in their activity (or the activity generated for
top-level content), transitions in their region, deployments in their target and messages among
their enclosing interaction's or operand's fragments. Import reverses this: the owner is the
source end, a message's XMI owner becomes its `enclosingId` and a deployment's its `locationId`.
A model exported and imported again is unchanged.

### 5. Format v1 changes in place

Format v1 is still a draft and nothing has been released, so the records change without a
version bump or migration, as kinds were added in Phases 5 and 7. Models written before this
change report `UNKNOWN_FIELD` (`sourceId`, `clientId`, `deployedArtifactId`) or
`MISSING_FIELD` (`enclosingId`, `locationId`) and open read-only. The sample project and golden
files are regenerated.

## Consequences

- The tree shows every relationship under its source, next to the element's members. Copying an
  element copies its outgoing relationships, which keep their targets; incoming ones are not
  copied.
- Moving an element moves its outgoing relationships with it; scope rules (activity, state
  machine, component, interaction) are still checked, so a move that strands a flow, transition,
  connector or message is refused as before.
- Native ownership no longer matches UML for nine kinds; only interchange needs UML's owners, and
  it derives them.
- Agents create a relationship with `ownerId` set to its source; a message also needs
  `enclosingId` (the MCP tool description says so).
