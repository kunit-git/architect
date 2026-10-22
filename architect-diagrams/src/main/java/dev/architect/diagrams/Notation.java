package dev.architect.diagrams;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.diagrams.NodeContent.Line;
import dev.architect.diagrams.NodeContent.Shape;
import dev.architect.model.*;
import java.util.*;

/**
 * The supported UML notation: what node and edge views of each element kind show, and the default
 * size of a new node. Sizes are estimated from character counts, not from installed fonts, so the
 * desktop and agents create identical geometry for the same content on every platform.
 *
 * <p>Association ends: the end whose {@code aggregation} is {@code shared} or {@code composite} is
 * the whole, and its diamond is drawn at that end's node; a navigable end without aggregation gets
 * an open arrowhead. Each end is labelled with its name and multiplicity.
 */
public final class Notation {
  /** Estimated advance of one character at the diagram font size (12 px). */
  public static final double CHAR_WIDTH = 7;

  /** Estimated advance of one wide (CJK) character. */
  public static final double WIDE_CHAR_WIDTH = 12;

  public static final double LINE_HEIGHT = 16;
  public static final double NAME_HEIGHT = 18;
  public static final double PADDING = 6;
  public static final double MIN_CLASSIFIER_WIDTH = 100;
  public static final double MAX_DEFAULT_WIDTH = 400;
  public static final double PORT_SIZE = 20;

  private Notation() {}

  /** Read access to the model for notation: elements by ID and owned elements in tree order. */
  public interface Lookup extends ComponentRules.Lookup {
    /** Elements owned by {@code ownerId} in {@link ModelSnapshot#TREE_ORDER}. */
    @Override
    List<Element> children(UUID ownerId);
  }

  /** A lookup over one snapshot and its index. */
  public static Lookup lookup(ModelSnapshot snapshot, ModelIndex index) {
    return new Lookup() {
      @Override
      public Optional<Element> element(UUID id) {
        return snapshot.element(id);
      }

      @Override
      public List<Element> children(UUID ownerId) {
        return index.children(ownerId).stream()
            .map(snapshot.elements()::get)
            .filter(Objects::nonNull)
            .sorted(ModelSnapshot.TREE_ORDER)
            .toList();
      }
    };
  }

  /** The content of a node view of {@code element}; members are read in tree order. */
  public static NodeContent node(ModelSnapshot snapshot, ModelIndex index, Element element) {
    return node(lookup(snapshot, index), element);
  }

  /** The content of a node view of {@code element}, or of a missing element if it is null. */
  public static NodeContent node(Lookup model, Element element) {
    if (element == null)
      return new NodeContent(Shape.MISSING, List.of(), "(missing element)", false, List.of());
    return switch (element) {
      case UmlPackage p -> new NodeContent(Shape.PACKAGE, List.of(), p.name(), false, List.of());
      case UmlPort p ->
          new NodeContent(
              Shape.PORT,
              List.of(),
              portLabel(model, p),
              false,
              List.of(),
              portInterfaces(model, p));
      case UmlPrimitiveType t ->
          new NodeContent(Shape.CLASSIFIER, List.of("«primitive»"), t.name(), false, List.of());
      case UmlComponent c ->
          new NodeContent(
              Shape.CLASSIFIER,
              List.of("«component»"),
              c.name(),
              c.isAbstract(),
              interfaceCompartments(model, c.id()));
      case UmlClass c ->
          new NodeContent(
              Shape.CLASSIFIER, List.of(), c.name(), c.isAbstract(), members(model, c.id()));
      case UmlInterface i ->
          new NodeContent(
              Shape.CLASSIFIER, List.of("«interface»"), i.name(), false, members(model, i.id()));
      default -> new NodeContent(Shape.CLASSIFIER, List.of(), element.label(), false, List.of());
    };
  }

  /**
   * A component's compartments: «provided interfaces» and «required interfaces», each listing the
   * component's own realizations or usages by name, when there are any.
   */
  private static List<List<Line>> interfaceCompartments(Lookup model, UUID component) {
    var direct = ComponentRules.direct(model, component);
    var out = new ArrayList<List<Line>>();
    if (!direct.provided().isEmpty())
      out.add(compartment(model, "«provided interfaces»", direct.provided()));
    if (!direct.required().isEmpty())
      out.add(compartment(model, "«required interfaces»", direct.required()));
    return out;
  }

  private static List<Line> compartment(Lookup model, String title, Collection<UUID> ids) {
    var lines = new ArrayList<Line>();
    lines.add(new Line(title, false, false));
    ids.stream()
        .map(id -> typeName(model, id))
        .sorted(Comparator.naturalOrder())
        .forEach(name -> lines.add(new Line(name, false, false)));
    return lines;
  }

  /** Provided interfaces, then required ones, each sorted by name then ID. */
  private static List<NodeContent.PortInterface> portInterfaces(Lookup model, UmlPort p) {
    var interfaces = ComponentRules.interfaces(model, p.id());
    var out = new ArrayList<NodeContent.PortInterface>();
    for (var provided : List.of(true, false)) {
      var ids = provided ? interfaces.provided() : interfaces.required();
      ids.stream()
          .sorted(Comparator.comparing((UUID id) -> typeName(model, id)).thenComparing(id -> id))
          .forEach(id -> out.add(new NodeContent.PortInterface(typeName(model, id), provided)));
    }
    return out;
  }

  private static List<List<Line>> members(Lookup model, UUID owner) {
    var attributes = new ArrayList<Line>();
    var operations = new ArrayList<Line>();
    for (var child : model.children(owner)) {
      if (child instanceof UmlAttribute a)
        attributes.add(new Line(attribute(model, a), a.isStatic(), false));
      else if (child instanceof UmlOperation o)
        operations.add(new Line(operation(model, o), o.isStatic(), o.isAbstract()));
    }
    return List.of(attributes, operations);
  }

  /** "+ name : Type [0..*] = default" */
  public static String attribute(Lookup model, UmlAttribute a) {
    var text = new StringBuilder(visibility(a.visibility())).append(' ').append(a.name());
    if (a.typeId() != null) text.append(" : ").append(typeName(model, a.typeId()));
    if (!a.multiplicity().equals(Multiplicity.ONE))
      text.append(" [").append(a.multiplicity()).append(']');
    if (a.defaultValue() != null && !a.defaultValue().isEmpty())
      text.append(" = ").append(firstLine(a.defaultValue()));
    return text.toString();
  }

  /** "+ name(p : Type, out q : Type [*]) : Result" */
  public static String operation(Lookup model, UmlOperation o) {
    var parameters = new ArrayList<String>();
    for (var child : model.children(o.id()))
      if (child instanceof UmlParameter p) {
        var text = new StringBuilder();
        if (p.direction() != ParameterDirection.IN)
          text.append(p.direction().jsonName()).append(' ');
        text.append(p.name());
        if (p.typeId() != null) text.append(" : ").append(typeName(model, p.typeId()));
        if (!p.multiplicity().equals(Multiplicity.ONE))
          text.append(" [").append(p.multiplicity()).append(']');
        parameters.add(text.toString());
      }
    var text =
        new StringBuilder(visibility(o.visibility()))
            .append(' ')
            .append(o.name())
            .append('(')
            .append(String.join(", ", parameters))
            .append(')');
    if (o.returnTypeId() != null) text.append(" : ").append(typeName(model, o.returnTypeId()));
    return text.toString();
  }

  private static String portLabel(Lookup model, UmlPort p) {
    return p.typeId() == null ? p.name() : p.name() + " : " + typeName(model, p.typeId());
  }

  private static String typeName(Lookup model, UUID id) {
    return model.element(id).map(Element::label).orElse("?");
  }

  private static String firstLine(String text) {
    int lf = text.indexOf('\n');
    return lf < 0 ? text : text.substring(0, lf) + "…";
  }

  public static String visibility(Visibility v) {
    return switch (v) {
      case PUBLIC -> "+";
      case PROTECTED -> "#";
      case PACKAGE -> "~";
      case PRIVATE -> "-";
    };
  }

  /**
   * The notation of an edge view of {@code relationship}, without model access: connectors are
   * drawn as plain lines. {@code reversed} is true when the view's source shows the relationship's
   * target end (allowed for associations and connectors only).
   */
  public static EdgeNotation edge(Element relationship, boolean reversed) {
    return edge(null, relationship, reversed);
  }

  /**
   * The notation of an edge view of {@code relationship}. With a model, a delegation connector gets
   * an arrowhead at its inner end and «delegate», and an assembly connector whose one end requires
   * what the other provides gets a ball-and-socket.
   */
  public static EdgeNotation edge(Lookup model, Element relationship, boolean reversed) {
    var notation =
        switch (relationship) {
          case Generalization g ->
              new EdgeNotation(
                  false, Decoration.NONE, Decoration.HOLLOW_TRIANGLE, "", List.of(), List.of());
          case InterfaceRealization r ->
              new EdgeNotation(
                  true, Decoration.NONE, Decoration.HOLLOW_TRIANGLE, "", List.of(), List.of());
          case Dependency d ->
              new EdgeNotation(
                  true, Decoration.NONE, Decoration.OPEN_ARROW, d.name(), List.of(), List.of());
          case Association a ->
              new EdgeNotation(
                  false,
                  decoration(a.ends().get(0)),
                  decoration(a.ends().get(1)),
                  a.name(),
                  endLabels(a.ends().get(0)),
                  endLabels(a.ends().get(1)));
          case Usage u ->
              new EdgeNotation(
                  true, Decoration.NONE, Decoration.OPEN_ARROW, "«use»", List.of(), List.of());
          case Connector c -> connector(model, c);
          default ->
              new EdgeNotation(
                  false,
                  Decoration.NONE,
                  Decoration.NONE,
                  relationship.label(),
                  List.of(),
                  List.of());
        };
    return reversed ? notation.reversed() : notation;
  }

  private static EdgeNotation connector(Lookup model, Connector c) {
    var kind = model == null ? null : ComponentRules.connectorKind(model, c).orElse(null);
    if (kind == ComponentRules.ConnectorKind.DELEGATION) {
      var sourceIsBoundary =
          ComponentRules.boundaryEnd(model, c).orElseThrow().equals(c.sourceId());
      var label = c.name().isEmpty() ? "«delegate»" : "«delegate» " + c.name();
      return new EdgeNotation(
          false,
          sourceIsBoundary ? Decoration.NONE : Decoration.OPEN_ARROW,
          sourceIsBoundary ? Decoration.OPEN_ARROW : Decoration.NONE,
          label,
          List.of(),
          List.of());
    }
    var middle = EdgeNotation.Middle.NONE;
    if (kind == ComponentRules.ConnectorKind.ASSEMBLY) {
      var source = ComponentRules.interfaces(model, c.sourceId());
      var target = ComponentRules.interfaces(model, c.targetId());
      if (!ComponentRules.matched(model, target.provided(), source.required()).isEmpty())
        middle = EdgeNotation.Middle.SOCKET_AT_SOURCE;
      else if (!ComponentRules.matched(model, source.provided(), target.required()).isEmpty())
        middle = EdgeNotation.Middle.SOCKET_AT_TARGET;
    }
    return new EdgeNotation(
        false, Decoration.NONE, Decoration.NONE, c.name(), List.of(), List.of(), middle);
  }

  private static Decoration decoration(AssociationEnd end) {
    return switch (end.aggregation()) {
      case COMPOSITE -> Decoration.FILLED_DIAMOND;
      case SHARED -> Decoration.HOLLOW_DIAMOND;
      case NONE -> end.navigable() ? Decoration.OPEN_ARROW : Decoration.NONE;
    };
  }

  private static List<String> endLabels(AssociationEnd end) {
    var labels = new ArrayList<String>();
    if (!end.name().isEmpty()) labels.add(end.name());
    labels.add(end.multiplicity().toString());
    return labels;
  }

  /**
   * The default size of a new node showing {@code content}: wide enough for its longest line
   * (estimated), tall enough for all lines, rounded up to the 10-unit grid.
   */
  public static Rect defaultSize(NodeContent content) {
    return switch (content.shape()) {
      case PORT -> new Rect(0, 0, PORT_SIZE, PORT_SIZE);
      case PACKAGE ->
          new Rect(0, 0, Math.max(140, ceil10(textWidth(content.name()) * 1.1 + 40)), 100);
      case MISSING -> new Rect(0, 0, 140, 60);
      case CLASSIFIER -> {
        double width = textWidth(content.name()) * 1.1;
        for (var keyword : content.keywords()) width = Math.max(width, textWidth(keyword));
        for (var compartment : content.compartments())
          for (var line : compartment) width = Math.max(width, textWidth(line.text()));
        double w = Math.min(MAX_DEFAULT_WIDTH, Math.max(MIN_CLASSIFIER_WIDTH, ceil10(width + 24)));
        yield new Rect(0, 0, w, ceil10(NodeLayout.contentHeight(content)));
      }
    };
  }

  /** Estimated width: wide (CJK) characters count as {@link #WIDE_CHAR_WIDTH}. */
  static double textWidth(String text) {
    return text.codePoints().mapToDouble(cp -> isWide(cp) ? WIDE_CHAR_WIDTH : CHAR_WIDTH).sum();
  }

  private static boolean isWide(int codePoint) {
    if (Character.isIdeographic(codePoint)) return true;
    var script = Character.UnicodeScript.of(codePoint);
    return script == Character.UnicodeScript.HIRAGANA
        || script == Character.UnicodeScript.KATAKANA
        || script == Character.UnicodeScript.HANGUL;
  }

  private static double ceil10(double value) {
    return Math.ceil(value / 10) * 10;
  }
}
