package dev.architect.application;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.Diagnostic;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import java.util.function.Supplier;

/**
 * Builds a sample model for a draft profile (docs/profile-definition.md): one diagram of each entry
 * diagram type, and every palette tool run through the same {@link RunRecipe} edit the desktop and
 * MCP use, with inputs bound to items the sample already has. Tools that create shapes run twice
 * (one that only shows an existing library item, once), so connection tools find distinct
 * endpoints; a tool that cannot be bound or whose result the profile's rules reject is reported,
 * never forced. The desktop opens the result as a temporary model and the CLI writes it with its
 * SVG exports, so authors see menus, forms, notation, connections and diagnostics before packaging
 * a version.
 */
public final class ProfilePreview {
  public enum Outcome {
    RAN,
    REJECTED,
    SKIPPED
  }

  /** What happened to one palette tool (or to a diagram that could not be created). */
  public record Step(
      DiagramTypeId diagramType,
      String tool,
      Outcome outcome,
      String detail,
      List<Diagnostic> diagnostics) {
    public Step {
      diagnostics = List.copyOf(diagnostics);
    }

    @Override
    public String toString() {
      var out =
          diagramType.name()
              + (tool == null ? "" : " " + tool)
              + ": "
              + outcome.name().toLowerCase(Locale.ROOT)
              + (detail.isEmpty() ? "" : " (" + detail + ")");
      for (var d : diagnostics) out += "\n    " + d;
      return out;
    }
  }

  /**
   * The sample and what was done to build it.
   *
   * @param findings every finding of the sample, semantic ones included
   * @param sceneProblems what the scenes could not draw, by diagram
   */
  public record Result(
      Snapshot snapshot,
      List<UUID> diagrams,
      List<Step> steps,
      List<Finding> findings,
      Map<UUID, List<ProfileScene.Problem>> sceneProblems) {
    public Result {
      diagrams = List.copyOf(diagrams);
      steps = List.copyOf(steps);
      findings = List.copyOf(findings);
      sceneProblems = Map.copyOf(sceneProblems);
    }

    /** True when every tool ran and every diagram was drawn as stored. */
    public boolean complete() {
      return steps.stream().allMatch(s -> s.outcome() == Outcome.RAN)
          && sceneProblems.values().stream().allMatch(List::isEmpty);
    }
  }

  private static final int COPIES = 2;
  private static final double COLUMN = 220, ROW = 160, MARGIN = 40;

  private ProfilePreview() {}

  public static Result run(ProfileEnvironment env, Supplier<UUID> ids, Layouts layouts) {
    var modelId = ids.get();
    var editor =
        new Editor(
            Snapshot.create(modelId, env.root().label() + " preview", env, ids),
            ids,
            Editor.DEFAULT_HISTORY_LIMIT);
    var steps = new ArrayList<Step>();
    var diagrams = new ArrayList<UUID>();
    var created = new ArrayList<UUID>();
    for (var typeId : env.entryDiagrams()) {
      var type = env.diagramType(typeId).orElseThrow();
      var owner = candidates(env, editor, type.owners(), created).stream().findFirst();
      if (owner.isEmpty()) {
        steps.add(new Step(typeId, null, Outcome.SKIPPED, "no item may own it", List.of()));
        continue;
      }
      var result = editor.execute(new CreateDiagram(typeId, owner.get(), type.label()));
      var diagram = result.created().getFirst();
      for (var id : result.created())
        if (editor.state().snapshot().item(id).isPresent()) created.add(id);
      diagrams.add(diagram);
      new Run(env, editor, type, diagram, created, steps).all();
    }
    var snapshot = editor.state().snapshot();
    var problems = new LinkedHashMap<UUID, List<ProfileScene.Problem>>();
    for (var d : diagrams) problems.put(d, ProfileScene.of(snapshot, d, layouts).problems());
    return new Result(snapshot, diagrams, steps, editor.state().findings(), problems);
  }

  /** Items that are or specialize one of {@code targets}: earlier sample items first. */
  private static List<UUID> candidates(
      ProfileEnvironment env, Editor editor, Set<StereotypeId> targets, List<UUID> created) {
    var s = editor.state().snapshot();
    var out = new ArrayList<UUID>();
    if (s.item(s.modelId()).filter(i -> env.isAnyOf(i.stereotype(), targets)).isPresent())
      out.add(s.modelId());
    for (var id : created)
      if (s.item(id).filter(i -> env.isAnyOf(i.stereotype(), targets)).isPresent()) out.add(id);
    return out;
  }

  /** The palette of one diagram, run round by round until no further tool can be bound. */
  private static final class Run {
    final ProfileEnvironment env;
    final Editor editor;
    final DiagramType type;
    final UUID diagram;
    final List<UUID> created;
    final List<Step> steps;
    final Map<UUID, Integer> nestedCount = new HashMap<>();
    int placed;

    Run(
        ProfileEnvironment env,
        Editor editor,
        DiagramType type,
        UUID diagram,
        List<UUID> created,
        List<Step> steps) {
      this.env = env;
      this.editor = editor;
      this.type = type;
      this.diagram = diagram;
      this.created = created;
      this.steps = steps;
    }

    void all() {
      var tools = new ArrayList<DiagramType.Tool>();
      for (var g : type.palette()) tools.addAll(g.tools());
      var shapes = tools.stream().filter(t -> !connects(t)).toList();
      var lines = tools.stream().filter(this::connects).toList();
      var done = new HashMap<String, Integer>();
      var outcome = new LinkedHashMap<String, Step>();
      for (var group : List.of(shapes, lines)) {
        boolean progress = true;
        while (progress) {
          progress = false;
          for (var tool : group) {
            // A tool that only shows an existing item (SysML start) can show it once.
            int wanted = group == shapes && creates(tool) ? COPIES : 1;
            if (done.getOrDefault(tool.id(), 0) >= wanted) continue;
            if (outcome.containsKey(tool.id())
                && outcome.get(tool.id()).outcome() == Outcome.REJECTED) continue;
            var step = once(tool);
            outcome.put(tool.id(), step);
            if (step.outcome() == Outcome.RAN) {
              done.merge(tool.id(), 1, Integer::sum);
              progress = true;
            }
          }
        }
      }
      for (var tool : tools) steps.add(outcome.get(tool.id()));
    }

    /** True for a tool whose recipe creates items, not only shows existing ones. */
    private boolean creates(DiagramType.Tool tool) {
      return type.recipe(tool.recipe()).orElseThrow().steps().stream()
          .anyMatch(Recipe.Step.Create.class::isInstance);
    }

    /** True for a tool whose recipe draws a line or hub. */
    private boolean connects(DiagramType.Tool tool) {
      var recipe = type.recipe(tool.recipe()).orElseThrow();
      return recipe.steps().stream()
          .anyMatch(
              s ->
                  s instanceof Recipe.Step.Place p
                      && env.notation(p.presentation()).orElse(null) instanceof Notation.Edge);
    }

    /** Combinations of input bindings tried before a tool is reported as rejected. */
    private static final int ATTEMPTS = 64;

    /**
     * Runs {@code tool} once with inputs bound to sample items: shown items first, then earlier
     * ones, each input to a different item where possible. When the profile refuses a binding the
     * next combination is tried, so a rule that only some pairs satisfy (a generalization between
     * classifiers of one kind) is not mistaken for a broken tool; the first refusal is reported
     * when every combination is refused.
     */
    private Step once(DiagramType.Tool tool) {
      var recipe = type.recipe(tool.recipe()).orElseThrow();
      // A repeating input takes its fewest elements, one option list per element.
      var options = new ArrayList<List<UUID>>();
      var slots = new ArrayList<String>();
      for (var input : recipe.inputs()) {
        var all = candidates(env, editor, input.targets(), created);
        if (all.isEmpty())
          return new Step(
              type.id(),
              tool.id(),
              Outcome.SKIPPED,
              "no item for the input " + input.id() + " (" + input.targets() + ")",
              List.of());
        var ordered = new ArrayList<UUID>(all.stream().filter(this::shown).toList());
        for (var c : all) if (!ordered.contains(c)) ordered.add(c);
        for (int n = 0; n < input.min(); n++) {
          options.add(ordered);
          slots.add(input.id());
        }
      }
      CommandException first = null;
      int attempts = 0;
      for (var combination : combinations(options)) {
        if (attempts++ >= ATTEMPTS) break;
        var inputs = new LinkedHashMap<String, List<UUID>>();
        for (int i = 0; i < combination.size(); i++)
          inputs.computeIfAbsent(slots.get(i), k -> new ArrayList<>()).add(combination.get(i));
        try {
          return run(tool, recipe, inputs);
        } catch (CommandException e) {
          if (first == null) first = e;
        }
      }
      return new Step(
          type.id(),
          tool.id(),
          Outcome.REJECTED,
          "the profile refused it",
          first == null ? List.of() : first.problems());
    }

    /**
     * The bindings in preference order: distinct items before repeated ones, each input's earlier
     * options first.
     */
    private static List<List<UUID>> combinations(List<List<UUID>> options) {
      var all = new ArrayList<List<UUID>>();
      collect(options, 0, new ArrayList<>(), all, ATTEMPTS * 4);
      var distinct = all.stream().filter(c -> new HashSet<>(c).size() == c.size()).toList();
      var out = new ArrayList<List<UUID>>(distinct);
      for (var c : all) if (!distinct.contains(c)) out.add(c);
      return out;
    }

    private static void collect(
        List<List<UUID>> options, int i, List<UUID> prefix, List<List<UUID>> out, int limit) {
      if (out.size() >= limit) return;
      if (i == options.size()) {
        out.add(List.copyOf(prefix));
        return;
      }
      for (var option : options.get(i)) {
        prefix.add(option);
        collect(options, i + 1, prefix, out, limit);
        prefix.removeLast();
        if (out.size() >= limit) return;
      }
    }

    private Step run(DiagramType.Tool tool, Recipe recipe, Map<String, List<UUID>> inputs) {
      var first = recipe.shown();
      UUID parent = null;
      Point at;
      for (var item : inputs.values().stream().flatMap(List::stream).toList()) {
        var view = view(item);
        var hostItem = editor.state().snapshot().item(item).orElseThrow();
        if (view != null
            && first.isPresent()
            && env.nesting(type, hostItem.stereotype(), first.get()).isPresent()) {
          parent = view;
          break;
        }
      }
      int k = placed;
      if (parent != null) {
        int n = nestedCount.getOrDefault(parent, 0);
        at = Point.of(20 + (n % 2) * 180, 40 + (n / 2) * 110.0);
      } else at = Point.of(MARGIN + (k % 4) * COLUMN * 2, MARGIN + (k / 4) * ROW * 2);
      var result =
          editor.execute(new RunRecipe(diagram, recipe.id(), inputs, at, parent, Map.of()));
      if (parent != null) nestedCount.merge(parent, 1, Integer::sum);
      else placed++;
      var s = result.state().snapshot();
      for (var id : result.created()) if (s.item(id).isPresent()) created.add(id);
      return new Step(type.id(), tool.id(), Outcome.RAN, "", List.of());
    }

    /** True if {@code item} has a view on the diagram, a shape or a line. */
    private boolean shown(UUID item) {
      return viewOf(editor.state().snapshot(), diagram, item).isPresent();
    }

    private UUID view(UUID item) {
      return viewOf(editor.state().snapshot(), diagram, item)
          .filter(v -> editor.state().snapshot().nodes().containsKey(v))
          .orElse(null);
    }
  }

  /** The first view of {@code item} on {@code diagram} by ID: a shape, else a line. */
  private static Optional<UUID> viewOf(Snapshot s, UUID diagram, UUID item) {
    var nodes =
        s.nodes().values().stream()
            .filter(n -> n.diagramId().equals(diagram) && n.itemId().equals(item))
            .map(dev.architect.model.generic.NodeView::id)
            .sorted()
            .findFirst();
    if (nodes.isPresent()) return nodes;
    return s.edges().values().stream()
        .filter(e -> e.diagramId().equals(diagram) && e.itemId().equals(item))
        .map(dev.architect.model.generic.EdgeView::id)
        .sorted()
        .findFirst();
  }
}
