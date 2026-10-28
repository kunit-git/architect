package dev.architect.desktop;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Binds the inputs of a palette tool's recipe from what the user points at (PLAN_PROFILE.md §8.2):
 * each click binds the next input to the innermost shape under it whose item the input accepts; an
 * input nothing on the diagram could satisfy but the diagram's owner can (the landscape owning a
 * new team) is bound to the owner without a click. The first click also says where new shapes go
 * and which shape they are drawn inside. Keyboard creation binds the same inputs from the
 * selection, so mouse and keyboard run the same recipe with the same rule.
 */
final class ProfileToolBinding {
  private final ProfileEnvironment env;
  private final DiagramType type;
  private final DiagramType.Tool tool;
  private final Recipe recipe;
  private final UUID diagramOwner;
  private final Map<String, UUID> inputs = new LinkedHashMap<>();
  private Pt at;
  private UUID parentView;
  private UUID pointedView;

  ProfileToolBinding(ProfileEnvironment env, DiagramType type, DiagramType.Tool tool, UUID owner) {
    this.env = env;
    this.type = type;
    this.tool = tool;
    this.recipe = type.recipe(tool.recipe()).orElseThrow();
    this.diagramOwner = owner;
  }

  DiagramType.Tool tool() {
    return tool;
  }

  Recipe recipe() {
    return recipe;
  }

  Map<String, UUID> inputs() {
    return Collections.unmodifiableMap(inputs);
  }

  /** Where the first click was, in absolute diagram coordinates; null before any click. */
  Pt at() {
    return at;
  }

  /** The node view new shapes are drawn inside, or null. */
  UUID parentView() {
    return parentView;
  }

  /** The node view the first click picked as an input (not as the context), or null. */
  UUID pointedView() {
    return pointedView;
  }

  boolean complete() {
    return recipe.inputs().stream().allMatch(i -> inputs.containsKey(i.id()));
  }

  /**
   * The next input a click binds: inputs pointed at come first; a context input is bound with the
   * first click and needs a click of its own only when nothing under that click and not the
   * diagram's owner fits it.
   */
  Optional<Recipe.Input> next() {
    var unbound = recipe.inputs().stream().filter(i -> !inputs.containsKey(i.id())).toList();
    return unbound.stream()
        .filter(i -> !i.context() || contextTried)
        .findFirst()
        .or(() -> unbound.stream().findFirst());
  }

  private boolean contextTried;

  /** What to tell the user now: which input the next click binds. */
  String prompt() {
    return next()
        .map(i -> tool.label() + ": click the " + i.label().toLowerCase(Locale.ROOT))
        .orElse(tool.label());
  }

  /**
   * Binds inputs from a click at {@code p}; returns false when the click could not bind the next
   * input (nothing under it is accepted and the diagram's owner is not either).
   */
  boolean click(ProfileScene scene, Pt p) {
    var under = new ArrayList<UUID>();
    for (var view : scene.nodesAt(p)) scene.itemOf(view).ifPresent(under::add);
    boolean first = at == null;
    if (first) {
      at = p;
      parentView = parentFor(scene, p);
    }
    var before = Set.copyOf(inputs.values());
    boolean consumed = bindPointed(scene, under);
    if (first && consumed) {
      var picked =
          inputs.values().stream().filter(id -> !before.contains(id)).findFirst().orElse(null);
      pointedView =
          scene.nodesAt(p).stream()
              .filter(v -> scene.itemOf(v).filter(i -> i.equals(picked)).isPresent())
              .findFirst()
              .orElse(null);
    }
    if (first) {
      bindContext(scene, scene.contextItemsAt(p));
      // A context input nothing fitted is pointed at like any other, from the next click on.
      if (!consumed) consumed = recipe.inputs().stream().anyMatch(i -> inputs.containsKey(i.id()));
    }
    if (!consumed && inputs.isEmpty()) {
      at = null;
      pointedView = null;
      contextTried = false;
    }
    return consumed;
  }

  /**
   * Binds the next pointed input from {@code under}, then owner defaults; true if one was bound.
   */
  private boolean bindPointed(ProfileScene scene, List<UUID> under) {
    boolean consumed = false;
    while (true) {
      var input = next();
      if (input.isEmpty()) return true;
      if (input.get().context() && !contextTried) return consumed;
      var accepted = input.get().targets();
      if (!consumed) {
        var hit = under.stream().filter(id -> eligible(scene, id, accepted)).findFirst();
        var free = hit.filter(id -> !inputs.containsValue(id)).or(() -> hit);
        if (free.isPresent()) {
          inputs.put(input.get().id(), free.get());
          consumed = true;
          continue;
        }
      }
      if (ownerDefault(scene, accepted)) {
        inputs.put(input.get().id(), diagramOwner);
        continue;
      }
      return consumed;
    }
  }

  /**
   * Binds every context input to the innermost item under the first click that it accepts and no
   * other input holds, or else to the diagram's owner when it accepts that.
   */
  private void bindContext(ProfileScene scene, List<UUID> under) {
    contextTried = true;
    for (var input : recipe.inputs()) {
      if (!input.context() || inputs.containsKey(input.id())) continue;
      var hit =
          under.stream()
              .filter(id -> !inputs.containsValue(id) && eligible(scene, id, input.targets()))
              .findFirst();
      if (hit.isPresent()) inputs.put(input.id(), hit.get());
      else if (eligible(scene, diagramOwner, input.targets())) inputs.put(input.id(), diagramOwner);
    }
  }

  /** Binds inputs from selected items in order, then owner defaults; true when complete. */
  boolean select(ProfileScene scene, List<UUID> items) {
    var remaining = new ArrayList<>(items);
    for (var input : recipe.inputs()) {
      var accepted = input.targets();
      var hit = remaining.stream().filter(id -> eligible(scene, id, accepted)).findFirst();
      if (hit.isPresent()) {
        inputs.put(input.id(), hit.get());
        remaining.remove(hit.get());
      } else if (eligible(scene, diagramOwner, accepted)) inputs.put(input.id(), diagramOwner);
      else return false;
    }
    return true;
  }

  /**
   * Binds an input to the diagram's owner when it accepts the owner and no shape on the diagram
   * shows an item it accepts, so a click could not choose anything else.
   */
  private boolean ownerDefault(ProfileScene scene, Set<StereotypeId> accepted) {
    if (!eligible(scene, diagramOwner, accepted)) return false;
    for (var n : scene.nodes())
      if (!n.itemId().equals(diagramOwner) && eligible(scene, n.itemId(), accepted)) return false;
    return true;
  }

  private boolean eligible(ProfileScene scene, UUID item, Set<StereotypeId> accepted) {
    return scene
        .snapshot()
        .item(item)
        .filter(i -> env.isAnyOf(i.stereotype(), accepted))
        .isPresent();
  }

  /** The innermost shape at {@code p} that may hold the recipe's first created shape. */
  private UUID parentFor(ProfileScene scene, Pt p) {
    return holder(scene, scene.nodesAt(p));
  }

  /** The first of the selected views that may hold the recipe's first created shape. */
  UUID parentIn(ProfileScene scene, Collection<UUID> views) {
    return holder(scene, views);
  }

  private UUID holder(ProfileScene scene, Collection<UUID> views) {
    var created =
        recipe.steps().stream()
            .filter(Recipe.Step.Create.class::isInstance)
            .map(s -> ((Recipe.Step.Create) s).stereotype())
            .findFirst();
    if (created.isEmpty()) return null;
    for (var view : views) {
      if (scene.node(view).isEmpty()) continue;
      var item = scene.item(view);
      if (item.isPresent() && env.nesting(type, item.get().stereotype(), created.get()).isPresent())
        return view;
    }
    return null;
  }
}
