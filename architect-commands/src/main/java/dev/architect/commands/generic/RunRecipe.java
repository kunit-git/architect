package dev.architect.commands.generic;

import dev.architect.commands.CommandException;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Names;
import java.math.BigDecimal;
import java.util.*;

/**
 * Runs a creation recipe of the diagram's type (docs/profile-definition.md) as part of the
 * transaction: the profile's {@link Recipes} plan the items with their defaults, member IDs and
 * order keys, and every placement becomes a view on {@code diagram}: nodes at {@code at} (each
 * further node offset diagonally), lines between views of the connection's endpoints. With a {@code
 * parent} node view, {@code at} is relative to it and nodes the diagram type lets it hold are
 * nested in it, with the nesting rule's {@code sets} assignment when the recipe left that reference
 * unset; others are placed at the same spot at the top level. {@code inputs} gives the elements of
 * each input, one unless the input repeats. {@code existing} items by step name stand for what
 * those {@code reuse} steps would create. A recipe whose plan would introduce a blocking finding is
 * rejected with those findings, and one that would show an item it did not create the way this
 * diagram already shows it (a provided interface the class already shows as a ball) is rejected.
 */
public record RunRecipe(
    UUID diagram,
    String recipe,
    Map<String, List<UUID>> inputs,
    Point at,
    UUID parent,
    Map<String, UUID> existing)
    implements Edit {
  static final BigDecimal STEP = BigDecimal.valueOf(24);

  public RunRecipe {
    Objects.requireNonNull(diagram);
    Objects.requireNonNull(recipe);
    var copied = new LinkedHashMap<String, List<UUID>>();
    inputs.forEach((k, v) -> copied.put(k, List.copyOf(v)));
    inputs = Collections.unmodifiableMap(copied);
    at = at == null ? Point.of(0, 0) : at;
    existing = existing == null ? Map.of() : Map.copyOf(existing);
  }

  /** Runs a recipe with one element per input. */
  public RunRecipe(UUID diagram, String recipe, Map<String, UUID> inputs, Point at, UUID parent) {
    this(diagram, recipe, Recipes.single(inputs), at, parent, Map.of());
  }

  public RunRecipe(UUID diagram, String recipe, Map<String, UUID> inputs, Point at) {
    this(diagram, recipe, inputs, at, null);
  }

  @Override
  public void execute(EditScope scope) {
    var d = scope.requireGraphical(diagram);
    var env = scope.env();
    var type =
        env.diagramType(d.type())
            .orElseThrow(() -> Reject.of(Reject.UNKNOWN_DIAGRAM_TYPE, d.type() + " is unknown"));
    if (type.recipe(recipe).isEmpty())
      throw Reject.of(
          Reject.UNKNOWN_RECIPE,
          type.label()
              + " has no recipe "
              + recipe
              + "; its recipes are "
              + String.join(", ", type.recipes().stream().map(Recipe::id).toList()));
    var host = parent == null ? null : scope.snapshot().nodes().get(parent);
    if (parent != null && (host == null || !host.diagramId().equals(diagram)))
      throw Reject.of(Reject.NOT_FOUND, "No node view " + parent + " on this diagram", parent);
    var hostItem = host == null ? null : scope.require(host.itemId());
    var origin = host == null ? Point.of(0, 0) : Support.absolute(scope.snapshot(), parent);
    // Inputs may be other models' elements this diagram shows (docs/projects.md).
    var outcome =
        Recipes.run(
            env,
            new Validation(env),
            type,
            recipe,
            inputs,
            existing,
            dev.architect.profiles.model.ModelContext.of(scope.snapshot(), scope.foreign()),
            scope::newId);
    if (!outcome.accepted())
      throw new CommandException(outcome.introduced().stream().map(Finding::diagnostic).toList());
    for (var placement : outcome.placements())
      if (shown(scope, placement))
        throw Reject.of(
            Reject.INVALID_PLACEMENT,
            Names.name(scope.snapshot(), placement.item()) + " is already shown on this diagram",
            placement.item());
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
        // A placement may show an existing library item (SysML start and done): shown, not edited.
        var created = scope.requireShown(placement.item());
        var rule =
            hostItem == null
                ? Optional.<DiagramType.Nesting>empty()
                : env.nesting(type, hostItem.stereotype(), created.stereotype());
        boolean nested = rule.isPresent();
        var x = at.x().add(offset);
        var y = at.y().add(offset);
        if (host != null && !nested) {
          x = x.add(origin.x());
          y = y.add(origin.y());
        }
        var node =
            new dev.architect.model.generic.NodeView(
                scope.newId(),
                diagram,
                placement.item(),
                placement.presentation(),
                nested ? parent : null,
                new Bounds(x, y, size.width(), size.height()),
                null,
                null);
        scope.put(node);
        scope.created(node.id());
        if (nested && rule.get().sets() != null && !created.values().containsKey(rule.get().sets()))
          Support.assign(scope, created.id(), rule.get().sets(), hostItem.id());
      }
    }
  }

  /** Whether the diagram already has a view of the placement's item with its presentation. */
  private boolean shown(EditScope scope, Recipes.Placement placement) {
    var s = scope.snapshot();
    if (placement.edge())
      return s.edges().values().stream()
          .anyMatch(
              e ->
                  e.diagramId().equals(diagram)
                      && e.itemId().equals(placement.item())
                      && placement.presentation().equals(e.presentation()));
    return s.nodes().values().stream()
        .anyMatch(
            n ->
                n.diagramId().equals(diagram)
                    && n.itemId().equals(placement.item())
                    && placement.presentation().equals(n.presentation()));
  }

  @Override
  public String label() {
    return "Run " + recipe;
  }
}
