package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.profiles.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * Runs a creation recipe of the diagram's type (PLAN_PROFILE.md §5.1, §8.2) as part of the
 * transaction: the profile's {@link Recipes} plan the items with their defaults, member IDs and
 * order keys, and every placement becomes a view on {@code diagram}: nodes at {@code at} (each
 * further node offset diagonally), lines between views of the connection's endpoints. A recipe
 * whose plan would introduce a blocking finding is rejected with those findings.
 */
public record RunRecipe(UUID diagram, String recipe, Map<String, UUID> inputs, Point at)
    implements Edit {
  static final BigDecimal STEP = BigDecimal.valueOf(24);

  public RunRecipe {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(recipe);
    inputs = Map.copyOf(inputs);
    at = at == null ? Point.of(0, 0) : at;
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireDiagram(diagram);
    var env = scope.env();
    var type =
        env.diagramType(d.type())
            .orElseThrow(() -> Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, d.type() + " is unknown"));
    if (type.recipe(recipe).isEmpty())
      throw Reject.of(Reject.UNKNOWN_RECIPE, type.label() + " has no recipe " + recipe);
    var outcome =
        Recipes.run(env, new Validation(env), type, recipe, inputs, scope.snapshot(), scope::newId);
    if (!outcome.accepted())
      throw new CommandException(outcome.introduced().stream().map(Finding::diagnostic).toList());
    for (var item : outcome.created()) {
      scope.put(item);
      scope.created(item.id());
    }
    int placed = 0;
    for (var placement : outcome.placements()) {
      if (placement.edge()) {
        var edge =
            AddEdge.project(
                scope, diagram, placement.item(), placement.presentation(), scope.newId());
        scope.put(edge);
        scope.created(edge.id());
      } else {
        var notation = (Notation.Node) env.notation(placement.presentation()).orElseThrow();
        var offset = STEP.multiply(BigDecimal.valueOf(placed++));
        var size = AddNode.size(notation);
        var bounds =
            new Bounds(at.x().add(offset), at.y().add(offset), size.width(), size.height());
        var node =
            new dev.architect.profiles.model.NodeView(
                scope.newId(),
                diagram,
                placement.item(),
                placement.presentation(),
                null,
                bounds,
                null,
                null);
        scope.put(node);
        scope.created(node.id());
      }
    }
  }

  @Override
  public String label() {
    return "Run " + recipe;
  }
}
