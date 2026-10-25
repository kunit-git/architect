# ADR 0010: Flows may join activities

Status: accepted. Date: 2026-10-27. Extends ADR 0008 §9 and §14 and ADR 0009.

## Context

Activity diagrams show who does what in swimlanes (ADR 0008 §14). Modelers draw an activity in a
class's lane as one step of a larger flow, a step whose own workflow is detailed inside it or on
its own diagram, and expect to join it to the steps before and after it, as they join actions.
UML does not allow that: control and object flows join activity nodes, and a step that runs an
activity is a call behavior action naming it. Modeling it that way means two elements for one
step (the activity under the class and an action calling it in the lane), and the owner found
the call action confusing in practice.

## Decision

An activity is a valid end of control and object flows, like an action (`UmlRules.FLOW_ENDS`):

- A flow may start at an activity (it is then the flow's owner, ADR 0009) and end at one.
- The scope rule is unchanged: both ends are owned by one activity, or both are outside
  activities (`ACTIVITY_EDGE_OUT_OF_SCOPE`). An activity counts as a step of its owner's activity,
  so it is joined to the steps next to it, never to the nodes inside it.
- The other flow rules treat it as an action: a control flow to an object node is invalid, and an
  object flow with no object node at either end is warned about.
- The editor offers flows from activities, accepts them on the diagram, and opens an activity's
  diagram when its shape (or a call behavior action calling it) is double-clicked.
- Call behavior actions stay, to call an activity from places other than where it is owned.
- XMI export writes such a flow with the activity as its source or target, and reports
  `FLOW_END_NOT_A_NODE`; import reads it back, so the model round-trips.

Rejected: generating a call behavior action for each activity end on export. It would give
other tools legal UML but would not import back to the same model, and the generated action
would need its own lane and identity.

## Consequences

- No format change: `ControlFlow` and `ObjectFlow` keep their fields; only the kinds allowed at
  `ownerId` and `targetId` grow. Models without such flows are unchanged.
- XMI with activity ends is not strictly UML; the export report says which flows.
