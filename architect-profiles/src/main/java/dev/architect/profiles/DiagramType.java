package dev.architect.profiles;

import java.util.*;

/**
 * A diagram type (PLAN_PROFILE.md §5.1): which stereotypes may own its diagrams, which
 * presentations it shows, its palette of creation tools and their recipes, visual nesting, and its
 * layout policy ({@code free}, or an installed layout capability).
 */
public record DiagramType(
    DiagramTypeId id,
    String label,
    Set<StereotypeId> owners,
    List<String> presentations,
    List<PaletteGroup> palette,
    List<Recipe> recipes,
    List<Nesting> nesting,
    String layout,
    String source) {
  public DiagramType {
    owners = Collections.unmodifiableSortedSet(new TreeSet<>(owners));
    presentations = List.copyOf(presentations);
    palette = List.copyOf(palette);
    recipes = List.copyOf(recipes);
    nesting = List.copyOf(nesting);
  }

  public static final String FREE_LAYOUT = "free";

  public record PaletteGroup(String label, List<Tool> tools) {
    public PaletteGroup {
      tools = List.copyOf(tools);
    }
  }

  /** A palette entry running the recipe {@code recipe} of this diagram type. */
  public record Tool(String id, String label, String recipe) {}

  /**
   * Shapes of {@code child} may be drawn inside shapes of {@code parent}. With {@code ownsChild}
   * the drop makes the parent the child's owner (an explicit semantic effect); otherwise the
   * nesting is visual only (PLAN_PROFILE.md §8.1).
   */
  public record Nesting(StereotypeId parent, StereotypeId child, boolean ownsChild) {}

  public Optional<Recipe> recipe(String id) {
    return recipes.stream().filter(r -> r.id().equals(id)).findFirst();
  }
}
