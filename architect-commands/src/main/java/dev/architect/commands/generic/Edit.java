package dev.architect.commands.generic;

/**
 * A descriptor-driven editing operation on a format-2 model (docs/architecture.md). Edits are data:
 * they name targets by ID and stereotypes, roles and properties by their profile identities, and
 * carry typed values. An edit checks its preconditions against the {@link EditScope} and records
 * its changes there; it fails by throwing {@link dev.architect.commands.CommandException}, which
 * rejects the whole transaction. Undo and redo apply the recorded delta; edits are never
 * re-executed. No edit names a particular stereotype, so file-defined profiles get every operation.
 */
public sealed interface Edit
    permits CreateItem,
        CreateConnection,
        RunRecipe,
        SetValue,
        Retype,
        MoveItem,
        Retarget,
        Reorder,
        Rebalance,
        DeleteItems,
        AddLibrary,
        DuplicateItems,
        CreateDiagram,
        RenameDiagram,
        AddNode,
        AddEdge,
        SetBounds,
        PlaceNode,
        SetRoute,
        SetLabelOffset,
        RemoveViews,
        ChangeProfile,
        MigrateRecords,
        RewriteRecords,
        ImportItems,
        DocumentDiagram,
        SetConnectorStyle,
        SetColorMode,
        DuplicateDiagram,
        SetViewSpec,
        SetCustomCell,
        RefreshReferences,
        ShowWithContents {
  void execute(EditScope scope);

  /** A short human-readable description for undo menus and activity history. */
  String label();
}
