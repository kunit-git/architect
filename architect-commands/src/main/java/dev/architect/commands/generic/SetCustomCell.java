package dev.architect.commands.generic;

import dev.architect.profiles.DiagramType;
import dev.architect.profiles.views.ViewSpecs;
import java.util.Objects;
import java.util.UUID;

/**
 * Sets the text of a table's custom column for one row element, kept with the table; empty text
 * removes it. The row element itself is not changed.
 */
public record SetCustomCell(UUID diagram, UUID row, String column, String text) implements Edit {
  public SetCustomCell {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(row);
    Objects.requireNonNull(column);
    text = text == null ? "" : text;
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var type = scope.env().diagramType(d.type()).filter(DiagramType::isTable);
    if (type.isEmpty()) throw Reject.of(Reject.NOT_A_VIEW, d.name() + " is not a table", diagram);
    scope.require(row);
    var table = ViewSpecs.table(d, type.get());
    if (!(table.column(column).orElse(null) instanceof DiagramType.Column.Custom))
      throw Reject.of(
          Reject.INVALID_VALUE, column + " is not a custom column of " + d.name(), diagram);
    var next = ViewSpecs.with(d, table.withCell(row, column, text));
    if (!next.equals(d)) scope.put(next);
  }

  @Override
  public String label() {
    return "Edit cell";
  }
}
