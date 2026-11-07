package dev.architect.desktop;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Names;
import java.util.*;

/**
 * Binds the inputs of a palette tool's recipe from what the user points at
 * (docs/profile-definition.md): each click binds the next input to the innermost shape under it
 * whose item the input accepts; an input nothing on the diagram could satisfy but the diagram's
 * owner can (the landscape owning a new team) is bound to the owner without a click. The first
 * click also says where new shapes go and which shape they are drawn inside. A repeating input (the
 * other ends of an N-ary association) takes clicks until it is full or the user finishes; each
 * click can be taken back. Creation from the selection binds the same inputs from the selected
 * shapes, so mouse and keyboard run the same recipe with the same rule.
 */
final class ProfileToolBinding {
  private final ProfileEnvironment env;
  private final DiagramType type;
  private final DiagramType.Tool tool;
  private final Recipe recipe;
  private final UUID diagramOwner;
  private final Map<String, List<UUID>> inputs = new LinkedHashMap<>();
  private final List<UUID> picked = new ArrayList<>();
  private final Deque<State> history = new ArrayDeque<>();
  private Pt at;
  private UUID parentView;
  private UUID pointedView;
  private boolean contextTried;

  /** What a click changes, kept so that the click can be taken back. */
  private record State(
      Map<String, List<UUID>> inputs,
      List<UUID> picked,
      Pt at,
      UUID parentView,
      UUID pointedView,
      boolean contextTried) {}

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

  /** The elements bound to each input so far. */
  Map<String, List<UUID>> inputs() {
    var out = new LinkedHashMap<String, List<UUID>>();
    inputs.forEach((k, v) -> out.put(k, List.copyOf(v)));
    return Collections.unmodifiableMap(out);
  }

  /** The node views clicked so far, in order. */
  List<UUID> picked() {
    return List.copyOf(picked);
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

  private int count(Recipe.Input input) {
    return inputs.getOrDefault(input.id(), List.of()).size();
  }

  private void bind(Recipe.Input input, UUID item) {
    inputs.computeIfAbsent(input.id(), k -> new ArrayList<>()).add(item);
  }

  /** Every input has at least its fewest elements: the recipe can run. */
  boolean complete() {
    return recipe.inputs().stream().allMatch(i -> count(i) >= i.min());
  }

  /** The recipe can run and no input takes more, so it runs without being finished by hand. */
  boolean finished() {
    return complete() && recipe.inputs().stream().allMatch(i -> i.full(count(i)));
  }

  /**
   * The next input a click binds: inputs short of their fewest elements first, pointed ones before
   * a context input, which is bound with the first click and needs a click of its own only when
   * nothing under that click and not the diagram's owner fits it; then a repeating input that takes
   * more.
   */
  Optional<Recipe.Input> next() {
    var needed = recipe.inputs().stream().filter(i -> count(i) < i.min()).toList();
    if (needed.isEmpty())
      return recipe.inputs().stream().filter(i -> i.repeating() && !i.full(count(i))).findFirst();
    return needed.stream()
        .filter(i -> !i.context() || contextTried)
        .findFirst()
        .or(() -> needed.stream().findFirst());
  }

  /** What to tell the user now: which input the next click binds, and how to finish. */
  String prompt() {
    var input = next();
    if (input.isEmpty()) return tool.label();
    var i = input.get();
    var label = i.label().toLowerCase(Locale.ROOT);
    var what = i.repeating() ? label : "the " + label;
    if (complete()) return tool.label() + ": click " + what + ", Enter to finish, Esc to cancel";
    int missing = i.min() - count(i);
    return tool.label()
        + ": click "
        + what
        + (i.repeating() ? " (" + missing + " more needed)" : "");
  }

  /**
   * Binds inputs from a click at {@code p}; returns false, changing nothing, when the click could
   * not bind the next input (nothing under it is accepted and the diagram's owner is not either).
   */
  boolean click(ProfileScene scene, Pt p) {
    var before = save();
    var under = new ArrayList<UUID>();
    for (var view : scene.nodesAt(p)) scene.itemOf(view).ifPresent(under::add);
    boolean first = at == null;
    if (first) {
      at = p;
      parentView = parentFor(scene, p);
    }
    boolean consumed = next().isEmpty();
    var hit = bindPointed(scene, under);
    if (hit != null) {
      consumed = true;
      var view =
          scene.nodesAt(p).stream()
              .filter(v -> scene.itemOf(v).filter(hit::equals).isPresent())
              .findFirst()
              .orElse(null);
      if (view != null) picked.add(view);
      if (first) pointedView = view;
    }
    if (first) {
      bindContext(scene, scene.contextItemsAt(p));
      // A context input nothing fitted is pointed at like any other, from the next click on.
      if (!consumed) consumed = !inputs.isEmpty();
    }
    if (!consumed) restore(before);
    else history.push(before);
    return consumed;
  }

  /** Takes back the last click; false when there was none. */
  boolean back() {
    if (history.isEmpty()) return false;
    restore(history.pop());
    return true;
  }

  private List<UUID> all() {
    return inputs.values().stream().flatMap(List::stream).toList();
  }

  private State save() {
    var copy = new LinkedHashMap<String, List<UUID>>();
    inputs.forEach((k, v) -> copy.put(k, List.copyOf(v)));
    return new State(copy, List.copyOf(picked), at, parentView, pointedView, contextTried);
  }

  private void restore(State s) {
    inputs.clear();
    s.inputs().forEach((k, v) -> inputs.put(k, new ArrayList<>(v)));
    picked.clear();
    picked.addAll(s.picked());
    at = s.at();
    parentView = s.parentView();
    pointedView = s.pointedView();
    contextTried = s.contextTried();
  }

  /**
   * Binds the next pointed input from {@code under}, then owner defaults; returns the item the
   * click bound, or null. A repeating input takes no item an earlier click bound: each end of an
   * N-ary association is a different class.
   */
  private UUID bindPointed(ProfileScene scene, List<UUID> under) {
    UUID hit = null;
    while (true) {
      var input = next();
      if (input.isEmpty()) return hit;
      var i = input.get();
      if (i.context() && !contextTried) return hit;
      // A repeating input that has enough waits for another click rather than an owner default.
      if (hit != null && count(i) >= i.min()) return hit;
      if (hit == null) {
        var eligible =
            under.stream()
                .filter(id -> eligible(scene, id, i.targets()))
                .filter(id -> !i.repeating() || !all().contains(id))
                .findFirst();
        var free = eligible.filter(id -> !all().contains(id)).or(() -> eligible);
        if (free.isPresent()) {
          bind(i, free.get());
          hit = free.get();
          continue;
        }
      }
      if (!i.repeating() && ownerDefault(scene, i.targets())) {
        bind(i, diagramOwner);
        continue;
      }
      return hit;
    }
  }

  /**
   * Binds every context input to the innermost item under the first click that it accepts and no
   * other input holds, or else to the diagram's owner when it accepts that.
   */
  private void bindContext(ProfileScene scene, List<UUID> under) {
    contextTried = true;
    for (var input : recipe.inputs()) {
      if (!input.context() || count(input) > 0) continue;
      var hit =
          under.stream()
              .filter(id -> !all().contains(id) && eligible(scene, id, input.targets()))
              .findFirst();
      if (hit.isPresent()) bind(input, hit.get());
      else if (eligible(scene, diagramOwner, input.targets())) bind(input, diagramOwner);
    }
  }

  /**
   * The node views the next click could use: those showing an item the next pointed input accepts
   * and, for a repeating input, no input holds yet and, before the first click, those showing an
   * item a context input accepts or that may hold the recipe's first created shape. The canvas
   * greys out every other view.
   */
  Set<UUID> usable(ProfileScene scene) {
    var out = new LinkedHashSet<UUID>();
    var input = next();
    boolean first = at == null;
    for (var n : scene.nodes()) {
      var item = n.itemId();
      if (input.isPresent()
          && (!input.get().context() || contextTried)
          && eligible(scene, item, input.get().targets())
          && !(input.get().repeating() && all().contains(item))) out.add(n.id());
      else if (first && (fitsContext(scene, item) || holder(scene, List.of(n.id())) != null))
        out.add(n.id());
    }
    return out;
  }

  private boolean fitsContext(ProfileScene scene, UUID item) {
    for (var i : recipe.inputs())
      if (i.context() && count(i) == 0 && eligible(scene, item, i.targets())) return true;
    return false;
  }

  /**
   * Binds inputs from the selected items in order, then owner defaults: a single input takes the
   * first item it accepts, a repeating one every item it accepts up to its most. Returns why the
   * selection does not fit, or empty when it does: an item no input accepts, an input left short,
   * or an item left over.
   */
  Optional<String> select(ProfileScene scene, List<UUID> items) {
    for (var item : items)
      if (recipe.inputs().stream().noneMatch(i -> eligible(scene, item, i.targets())))
        return Optional.of(unusable(scene, item));
    var remaining = new ArrayList<>(items);
    for (var input : recipe.inputs()) {
      var accepted = input.targets();
      var hits = remaining.stream().filter(id -> eligible(scene, id, accepted)).toList();
      if (input.repeating()) {
        var taken =
            input.max() == null ? hits : hits.subList(0, Math.min(input.max(), hits.size()));
        if (taken.size() < input.min())
          return Optional.of(
              tool.label()
                  + ": select "
                  + (input.min() - taken.size())
                  + " more ("
                  + input.label().toLowerCase(Locale.ROOT)
                  + " takes "
                  + input.multiplicity()
                  + ")");
        for (var id : taken) bind(input, id);
        remaining.removeAll(taken);
      } else if (!hits.isEmpty()) {
        bind(input, hits.getFirst());
        remaining.remove(hits.getFirst());
      } else if (eligible(scene, diagramOwner, accepted)) bind(input, diagramOwner);
      else
        return Optional.of(
            tool.label()
                + ": nothing selected can be the "
                + input.label().toLowerCase(Locale.ROOT));
    }
    if (remaining.isEmpty()) return Optional.empty();
    return Optional.of(
        tool.label()
            + ": "
            + Names.name(scene.snapshot(), remaining.getFirst())
            + " is one more than it takes");
  }

  private String unusable(ProfileScene scene, UUID item) {
    var kind =
        scene
            .snapshot()
            .item(item)
            .flatMap(i -> env.stereotype(i.stereotype()))
            .map(Stereotype::label)
            .orElse("element");
    var article = "AEIOUaeiou".indexOf(kind.charAt(0)) >= 0 ? "an " : "a ";
    return tool.label()
        + ": "
        + Names.name(scene.snapshot(), item)
        + " is "
        + article
        + kind
        + ", which it cannot use";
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
    var created = recipe.shown();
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
