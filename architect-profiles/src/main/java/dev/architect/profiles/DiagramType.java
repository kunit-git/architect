package dev.architect.profiles;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * A diagram type (docs/profile-definition.md): which stereotypes may own its diagrams, which
 * presentations it shows, its palette of creation tools and their recipes, visual nesting, its
 * layout policy ({@code free}, {@code sequence}, or an installed layout capability) and its diagram
 * frame.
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
    Frame frame,
    String source) {
  public DiagramType {
    owners = Collections.unmodifiableSortedSet(new TreeSet<>(owners));
    presentations = List.copyOf(presentations);
    palette = List.copyOf(palette);
    recipes = List.copyOf(recipes);
    nesting = List.copyOf(nesting);
  }

  public static final String FREE_LAYOUT = "free";

  /**
   * The built-in sequence layout: lifelines are the views drawn with the {@code lifeline} shape and
   * messages the edges between them, in their items' order.
   */
  public static final String SEQUENCE_LAYOUT = "sequence";

  /** Whether {@code layout} is built in rather than a declared layout capability. */
  public static boolean builtInLayout(String layout) {
    return FREE_LAYOUT.equals(layout) || SEQUENCE_LAYOUT.equals(layout);
  }

  /**
   * The frame drawn around a diagram's content, headed by {@code kind} and the diagram's name (UML
   * 2.5.1 Annex A: {@code class Domain}); it also bounds exports. Absent when a view of the owner
   * is the frame, as an interaction is on a sequence diagram.
   */
  public record Frame(String kind) {
    public Frame {
      Objects.requireNonNull(kind, "kind");
    }

    /** The heading of a diagram named {@code name}. */
    public String heading(String name) {
      return kind.isEmpty() ? name : kind + " " + name;
    }
  }

  public Optional<Frame> frameOf() {
    return Optional.ofNullable(frame);
  }

  public record PaletteGroup(String label, List<Tool> tools) {
    public PaletteGroup {
      tools = List.copyOf(tools);
    }
  }

  /** A palette entry running the recipe {@code recipe} of this diagram type. */
  public record Tool(String id, String label, String recipe) {}

  /**
   * Shapes of {@code child} may be drawn inside shapes of {@code parent}. With {@code ownsChild}
   * the drop makes the parent the child's owner, and with {@code sets} it sets the child's single
   * reference property of that key to the parent's item (an assignment such as the lane that
   * executes an activity node, which leaves ownership alone); these are explicit semantic effects.
   * Otherwise the nesting is visual only (docs/profile-definition.md). With {@code boundary} the
   * child is drawn centred on the parent's border, at the point nearest where it is stored, as a
   * port on its classifier or a pin on its action.
   */
  public record Nesting(
      StereotypeId parent, StereotypeId child, boolean ownsChild, String sets, boolean boundary) {
    public Nesting(StereotypeId parent, StereotypeId child, boolean ownsChild, String sets) {
      this(parent, child, ownsChild, sets, false);
    }

    public Nesting(StereotypeId parent, StereotypeId child, boolean ownsChild) {
      this(parent, child, ownsChild, null);
    }

    /** True if dropping a child shape into a parent shape changes the model. */
    public boolean semantic() {
      return ownsChild || sets != null;
    }
  }

  public Optional<Recipe> recipe(String id) {
    return recipes.stream().filter(r -> r.id().equals(id)).findFirst();
  }
}
