package dev.architect.commands.generic;

import dev.architect.model.json.JsonValue;
import dev.architect.profiles.views.MatrixSpec;
import dev.architect.profiles.views.TableSpec;
import dev.architect.profiles.views.ViewSpecs;
import java.util.*;

/**
 * Replaces the configuration of a table or matrix: its scope, whether it is walked recursively, its
 * element types, and a table's columns or a matrix's relationships ({@code docs/format-v2.md}).
 * {@code spec} is the JSON of the {@value ViewSpecs#TABLE} or {@value ViewSpecs#MATRIX} extension.
 * A table's custom cells of rows no longer in the model are dropped.
 */
public record SetViewSpec(UUID diagram, JsonValue spec) implements Edit {
  public SetViewSpec {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(spec);
  }

  public static SetViewSpec of(UUID diagram, TableSpec table) {
    return new SetViewSpec(diagram, ViewSpecs.encode(table));
  }

  public static SetViewSpec of(UUID diagram, MatrixSpec matrix) {
    return new SetViewSpec(diagram, ViewSpecs.encode(matrix));
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var env = scope.env();
    var type =
        env.diagramType(d.type())
            .orElseThrow(() -> Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, d.type() + " is unknown"));
    try {
      if (type.isTable()) {
        var t = ViewSpecs.decodeTable(spec);
        scopeExists(scope, t.scope());
        typesExist(scope, t.rowTypes());
        for (var c : t.columns()) {
          var problem = ViewSpecs.columnProblem(env, t.rowTypes(), c);
          if (problem != null) throw invalid("column " + c.label() + ": " + problem);
        }
        t = t.retainRows(row -> scope.item(row).isPresent());
        var next = ViewSpecs.with(d, t);
        if (!next.equals(d)) scope.put(next);
      } else if (type.isMatrix()) {
        var m = ViewSpecs.decodeMatrix(spec);
        scopeExists(scope, m.rows().scope());
        scopeExists(scope, m.columns().scope());
        typesExist(scope, m.rows().types());
        typesExist(scope, m.columns().types());
        if (m.relationships().isEmpty()) throw invalid("a matrix shows a relationship");
        for (var r : m.relationships())
          if (env.stereotype(r).isEmpty() || env.roles(r).size() < 2)
            throw invalid(r + " is not a relationship of the profile");
        var next = ViewSpecs.with(d, m);
        if (!next.equals(d)) scope.put(next);
      } else
        throw Reject.of(
            Reject.NOT_A_VIEW,
            d.name() + " is a " + type.kind() + ", not a table or matrix",
            diagram);
    } catch (IllegalArgumentException e) {
      throw invalid(e.getMessage());
    }
  }

  private void scopeExists(EditScope scope, UUID id) {
    if (id != null) scope.require(id);
  }

  private void typesExist(EditScope scope, Set<dev.architect.model.generic.StereotypeId> types) {
    if (types.isEmpty()) throw invalid("choose at least one element type");
    for (var t : types)
      if (scope.env().stereotype(t).isEmpty())
        throw Reject.of(Reject.UNKNOWN_STEREOTYPE, t + " is not in the profile");
  }

  private RuntimeException invalid(String message) {
    return Reject.of(Reject.INVALID_VALUE, message, diagram);
  }

  @Override
  public String label() {
    return "Change view";
  }
}
