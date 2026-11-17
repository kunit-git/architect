package dev.architect.profiles;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * A diagram type (docs/profile-definition.md): which stereotypes may own its diagrams, which
 * presentations it shows, its palette of creation tools and their recipes, visual nesting, its
 * layout policy ({@code free}, {@code sequence}, or an installed layout capability) and its diagram
 * frame.
 *
 * <p>A type of {@link #kind} {@value #TABLE} or {@value #MATRIX} is not drawn: it is a tabular view
 * over the containment tree, preset by {@link #table} or {@link #matrix}, and has no presentations,
 * palette, recipes, nesting or frame. A type of kind {@value #TEXT} is not drawn either: it shows
 * the members of its owner as textual notation, printed and parsed by the capability {@link #text}
 * names (ADR 0018), and stores nothing but its owner.
 *
 * <p>In schema 2 (ADR 0019 §2) a type may have been extended by other packages of the closure or
 * may inherit from a base type; this record is the result. {@link #contributions} lists the sources
 * of what was merged in besides {@link #source}: extensions, and an inheriting type's base with the
 * base's own contributions.
 */
public record DiagramType(
    DiagramTypeId id,
    String label,
    String treeIcon,
    Set<StereotypeId> owners,
    List<String> presentations,
    List<PaletteGroup> palette,
    List<Recipe> recipes,
    List<Nesting> nesting,
    String layout,
    Frame frame,
    Subject subject,
    String kind,
    Table table,
    Matrix matrix,
    Text text,
    String source,
    List<String> contributions) {
  public DiagramType {
    kind = kind == null ? DIAGRAM : kind;
    contributions = contributions == null ? List.of() : List.copyOf(contributions);
    owners = Collections.unmodifiableSortedSet(new TreeSet<>(owners));
    presentations = List.copyOf(presentations);
    palette = List.copyOf(palette);
    recipes = List.copyOf(recipes);
    nesting = List.copyOf(nesting);
  }

  public DiagramType(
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
    this(
        id,
        label,
        null,
        owners,
        presentations,
        palette,
        recipes,
        nesting,
        layout,
        frame,
        null,
        DIAGRAM,
        null,
        null,
        null,
        source,
        List.of());
  }

  /** This type with other content lists, layout, frame, subject and contributions. */
  DiagramType with(
      Set<StereotypeId> owners,
      List<String> presentations,
      List<PaletteGroup> palette,
      List<Recipe> recipes,
      List<Nesting> nesting,
      String layout,
      Frame frame,
      Subject subject,
      List<String> contributions) {
    return new DiagramType(
        id,
        label,
        treeIcon,
        owners,
        presentations,
        palette,
        recipes,
        nesting,
        layout,
        frame,
        subject,
        kind,
        table,
        matrix,
        text,
        source,
        contributions);
  }

  /** This type as described by another file; checks report against that file. */
  DiagramType from(String otherSource) {
    return new DiagramType(
        id,
        label,
        treeIcon,
        owners,
        presentations,
        palette,
        recipes,
        nesting,
        layout,
        frame,
        subject,
        kind,
        table,
        matrix,
        text,
        otherSource,
        contributions);
  }

  /** The kind of a drawn diagram. */
  public static final String DIAGRAM = "diagram";

  /** The kind of a table: one row per element of the chosen types under a scope. */
  public static final String TABLE = "table";

  /** The kind of a matrix: rows and columns of elements, a cell per relationship between them. */
  public static final String MATRIX = "matrix";

  /** True if diagrams of this type are drawn on a canvas rather than shown as a table or matrix. */
  public boolean graphical() {
    return DIAGRAM.equals(kind);
  }

  public boolean isTable() {
    return TABLE.equals(kind);
  }

  public boolean isMatrix() {
    return MATRIX.equals(kind);
  }

  /** The kind of a text view: the owner's members as textual notation. */
  public static final String TEXT = "text";

  public boolean isText() {
    return TEXT.equals(kind);
  }

  /** A text view type's preset: the text notation capability that prints and parses it. */
  public record Text(String notation) {
    public Text {
      Objects.requireNonNull(notation, "notation");
    }
  }

  /**
   * One column of a table: a property of the row element, the elements related to it through a
   * relationship, or free text typed by the user and kept with the table.
   */
  public sealed interface Column {
    String id();

    String label();

    /** The value of property {@code key} of the row element. */
    record Property(String id, String label, String key) implements Column {}

    /**
     * The elements at the other end of the {@code relationship} connections the row element takes
     * part in: as their source (first role) when {@code outgoing}, else as a target.
     */
    record Related(String id, String label, StereotypeId relationship, boolean outgoing)
        implements Column {}

    /** Free text, per row, stored with the table. */
    record Custom(String id, String label) implements Column {}
  }

  /**
   * A table type's presets: its row types, whether the scope is walked recursively, its columns.
   */
  public record Table(Set<StereotypeId> rowTypes, boolean recursive, List<Column> columns) {
    public Table {
      rowTypes = Collections.unmodifiableSortedSet(new TreeSet<>(rowTypes));
      columns = List.copyOf(columns);
    }
  }

  /**
   * A matrix type's presets: row and column element types, the relationships shown (rows are their
   * sources, columns their targets) and whether the scopes are walked recursively.
   */
  public record Matrix(
      Set<StereotypeId> rowTypes,
      Set<StereotypeId> columnTypes,
      List<StereotypeId> relationships,
      boolean recursive) {
    public Matrix {
      rowTypes = Collections.unmodifiableSortedSet(new TreeSet<>(rowTypes));
      columnTypes = Collections.unmodifiableSortedSet(new TreeSet<>(columnTypes));
      relationships = List.copyOf(relationships);
    }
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

  /**
   * The single semantic owner and frame of a diagram. Creation reuses an owner of this stereotype,
   * or creates one under the requested owner, naming it through {@code nameProperty}. Its frame is
   * created in the same transaction; views of other subjects or their content are not allowed.
   */
  public record Subject(StereotypeId stereotype, String presentation, String nameProperty) {}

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
