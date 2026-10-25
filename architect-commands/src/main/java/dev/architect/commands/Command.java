package dev.architect.commands;

/**
 * A typed editing operation. Commands are data: they name their targets by ID and carry new values.
 * A command checks its preconditions against the {@link EditContext} and records its changes there;
 * it fails by throwing {@link CommandException}, which rejects the whole transaction. Undo and redo
 * apply the recorded record-level delta, so commands are never re-executed.
 */
public sealed interface Command
    permits CreateElement,
        CreateDiagram,
        SetProperty,
        Rename,
        Move,
        ChangeEnd,
        Duplicate,
        Delete,
        SetExtension,
        RebalanceOrder,
        ImportElements,
        AddNode,
        AddEdge,
        MoveViews,
        SetBounds,
        SetParent,
        SetRoute,
        SetStyle {
  void execute(EditContext ctx);

  /** A short human-readable description for undo menus and activity history. */
  String label();
}
