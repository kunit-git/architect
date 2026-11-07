package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import java.math.BigDecimal;
import java.util.*;

/**
 * A presentation of a stereotype on diagrams (docs/profile-definition.md): a node shape or a line,
 * with text bound to properties through templates such as {@code "{name}"}. A presentation applies
 * to its stereotype and to the stereotypes specializing it. It is a description for the shared
 * scene; it contains no code, and a symbol is a static asset of the package.
 */
public sealed interface Notation {
  /**
   * The qualified presentation ID, {@code <namespace>:<local>}, for example {@code ns:Service.box}.
   */
  String id();

  StereotypeId stereotype();

  String accessibility();

  String source();

  enum Shape {
    RECTANGLE,
    ROUNDED_RECTANGLE,
    ELLIPSE,
    DIAMOND,
    HEXAGON,
    CYLINDER,
    NOTE,
    FOLDER,
    BOX3D,
    ACTOR,
    BULLSEYE,
    CIRCLE_CROSS,
    CROSS,
    FRAME,
    LIFELINE,
    PENTAGON,
    NOTCHED,
    HOURGLASS,
    SEGMENTED,
    BALL,
    SOCKET;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  /** A line or border style; {@code NONE} is only a node's border: the outline is not drawn. */
  enum LineStyle {
    SOLID,
    DASHED,
    DOTTED,
    NONE;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  enum Decoration {
    NONE,
    ARROW,
    OPEN_ARROW,
    TRIANGLE,
    FILLED_TRIANGLE,
    DIAMOND,
    FILLED_DIAMOND,
    CIRCLE,
    SOCKET,
    DOT,
    ARROW_DOT;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  /**
   * A mark drawn at the middle of a line, which it breaks: a ball held in a socket (a UML assembly
   * connector). {@code BALL_SOCKET} puts the ball on the source's half and the socket on the
   * target's, {@code SOCKET_BALL} the reverse.
   */
  enum Middle {
    NONE,
    BALL_SOCKET,
    SOCKET_BALL;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  enum TextStyle {
    NORMAL,
    BOLD,
    ITALIC,
    BOLD_ITALIC,
    UNDERLINE;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  /** The fill of a shape drawn without one, so what lies behind it shows (a frame). */
  String NO_FILL = "none";

  /** Colours are {@code #rrggbb}; null means the theme default; a fill may be {@link #NO_FILL}. */
  record Style(String fill, String stroke, LineStyle border) {}

  record Size(BigDecimal width, BigDecimal height) {}

  /**
   * A line of text: a template over the item's properties, drawn inside the node or, with {@link
   * TextPlacement#OUTSIDE}, next to it, or, with {@link TextPlacement#CORNER}, in a dashed box over
   * its top-right corner, or, with {@link TextPlacement#WRAP}, inside it as wrapped paragraphs.
   */
  record Text(String template, TextStyle style, TextPlacement placement) {
    public Text(String template, TextStyle style) {
      this(template, style, TextPlacement.INSIDE);
    }

    public boolean outside() {
      return placement == TextPlacement.OUTSIDE;
    }

    public boolean corner() {
      return placement == TextPlacement.CORNER;
    }

    public boolean wrap() {
      return placement == TextPlacement.WRAP;
    }
  }

  /**
   * Where a node's text line is drawn: inside the shape, clipped to it; outside it: below the
   * shape, or beyond the parent's border for a shape on that border, unclipped; or in a dashed box
   * straddling the shape's top-right corner (a UML template's parameters), unclipped; or inside the
   * shape below its other lines, left-aligned, its paragraphs wrapped to the shape's width and
   * clipped to it (a comment's text).
   */
  enum TextPlacement {
    INSIDE,
    OUTSIDE,
    CORNER,
    WRAP;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /**
   * A compartment listing the members of a multi-valued property, one line per member rendered by
   * {@code template} (over the member's fields when it is a structure, or {@code {value}}), or,
   * with {@code children}, the items the stereotype owns in that containment role, in order, each
   * rendered by {@code template} over the child's properties. Exactly one of {@code property} and
   * {@code children} is set. With {@code hideEmpty} a compartment without members is not drawn.
   */
  record Compartment(
      String id,
      String label,
      String property,
      String children,
      String template,
      boolean hideEmpty) {
    public Compartment {
      if ((property == null) == (children == null))
        throw new IllegalArgumentException(id + ": exactly one of property and children");
    }

    public Compartment(String id, String label, String property, String template) {
      this(id, label, property, null, template, false);
    }
  }

  /**
   * An alternative appearance used when {@code when}, a rule over the item ({@code self}), holds:
   * each non-null part replaces the presentation's. The first variant that holds applies.
   */
  record NodeVariant(Expr when, Shape shape, String symbol, Style style, List<Text> text) {
    public NodeVariant {
      text = text == null ? null : List.copyOf(text);
    }
  }

  /** An alternative appearance of a line, as {@link NodeVariant}. */
  record EdgeVariant(
      Expr when,
      LineStyle line,
      Decoration sourceEnd,
      Decoration targetEnd,
      Middle middle,
      String label) {}

  /** Where a member-end decoration is drawn: at the member's own end or at the other end. */
  enum EndPlacement {
    END,
    OPPOSITE;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /**
   * A decoration drawn when {@code when} holds for a connection ({@code self}) and one of its
   * member ends ({@code end}, the structured member).
   */
  record EndDecoration(Expr when, EndPlacement at, Decoration decoration) {}

  /**
   * The notation of the member ends of a connection whose roles are bound to identified members: a
   * label near each end (a template over the member's fields) and decorations chosen by the
   * members' values. The first decoration that holds at a line end is drawn there and replaces the
   * presentation's own decoration of that end.
   *
   * <p>With {@code of}, a single reference property of the item, the line instead shows the member
   * ends of the connection that property refers to, as a link shows its association's: the member
   * at position {@code sourceMember} (an integer property of the item, else 1) at the line's source
   * and the first other member at its target. Decoration rules then see that connection as {@code
   * self}.
   */
  record MemberEnds(String label, List<EndDecoration> decorations, String of, String sourceMember) {
    public MemberEnds {
      decorations = List.copyOf(decorations);
    }

    public MemberEnds(String label, List<EndDecoration> decorations) {
      this(label, decorations, null, null);
    }
  }

  /**
   * Lines drawn from a node to the views of the items its {@code property} refers to: a
   * multi-valued reference, or a list of structures whose reference field {@code to} names the
   * item. Each line is labelled by {@code label}, a template over the member's fields (a
   * collaboration use's role bindings, labelled with the role). A member whose item has no view on
   * the diagram draws nothing; one with several views draws a line to the nearest. With {@code
   * owner} the line goes to the item's owner instead and {@code label} is a template over the
   * item's properties (an extension's line to its stereotype). With {@code self} the line goes to
   * the nearest line or hub showing the item itself, the node's own connection (a UML association
   * class's box to its association line). {@code sourceEnd} decorates the line at the node, {@code
   * targetEnd} at the item it refers to.
   */
  record Link(
      String property,
      String to,
      String label,
      LineStyle line,
      boolean owner,
      Decoration sourceEnd,
      Decoration targetEnd,
      boolean self) {
    public Link {
      line = line == null ? LineStyle.SOLID : line;
      sourceEnd = sourceEnd == null ? Decoration.NONE : sourceEnd;
      targetEnd = targetEnd == null ? Decoration.NONE : targetEnd;
    }

    public Link(
        String property,
        String to,
        String label,
        LineStyle line,
        boolean owner,
        Decoration sourceEnd,
        Decoration targetEnd) {
      this(property, to, label, line, owner, sourceEnd, targetEnd, false);
    }

    public Link(String property, String to, String label, LineStyle line) {
      this(property, to, label, line, false, null, null);
    }
  }

  /**
   * A short line from a node to a ball or a socket for each item its multi-valued reference {@code
   * property} names, labelled with that item's name: a UML port's provided interfaces as balls and
   * required ones as sockets. The line leaves the node away from its parent when the node sits on
   * the parent's border, else to the right.
   */
  record Stub(String property, StubEnd end) {}

  /** The corner of a node its {@code symbol} is drawn in. */
  enum SymbolPlacement {
    TOP_RIGHT,
    BOTTOM_RIGHT;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
  }

  /** What a {@link Stub} ends in. */
  enum StubEnd {
    BALL,
    SOCKET;

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  record Node(
      String id,
      StereotypeId stereotype,
      Shape shape,
      String symbol,
      Size defaultSize,
      Size minimumSize,
      Style style,
      List<Text> text,
      List<Compartment> compartments,
      List<NodeVariant> variants,
      List<Link> links,
      List<Stub> stubs,
      SymbolPlacement symbolPlacement,
      String icon,
      String accessibility,
      String source)
      implements Notation {
    public Node {
      text = List.copyOf(text);
      compartments = List.copyOf(compartments);
      variants = List.copyOf(variants);
      links = List.copyOf(links);
      stubs = List.copyOf(stubs);
      symbolPlacement = symbolPlacement == null ? SymbolPlacement.TOP_RIGHT : symbolPlacement;
    }

    public Node(
        String id,
        StereotypeId stereotype,
        Shape shape,
        String symbol,
        Size defaultSize,
        Size minimumSize,
        Style style,
        List<Text> text,
        List<Compartment> compartments,
        List<NodeVariant> variants,
        List<Link> links,
        List<Stub> stubs,
        String icon,
        String accessibility,
        String source) {
      this(
          id,
          stereotype,
          shape,
          symbol,
          defaultSize,
          minimumSize,
          style,
          text,
          compartments,
          variants,
          links,
          stubs,
          null,
          icon,
          accessibility,
          source);
    }

    public Node(
        String id,
        StereotypeId stereotype,
        Shape shape,
        String symbol,
        Size defaultSize,
        Size minimumSize,
        Style style,
        List<Text> text,
        List<Compartment> compartments,
        List<NodeVariant> variants,
        List<Link> links,
        String icon,
        String accessibility,
        String source) {
      this(
          id,
          stereotype,
          shape,
          symbol,
          defaultSize,
          minimumSize,
          style,
          text,
          compartments,
          variants,
          links,
          List.of(),
          icon,
          accessibility,
          source);
    }

    public Node(
        String id,
        StereotypeId stereotype,
        Shape shape,
        String symbol,
        Size defaultSize,
        Size minimumSize,
        Style style,
        List<Text> text,
        List<Compartment> compartments,
        List<NodeVariant> variants,
        List<Link> links,
        String accessibility,
        String source) {
      this(
          id,
          stereotype,
          shape,
          symbol,
          defaultSize,
          minimumSize,
          style,
          text,
          compartments,
          variants,
          links,
          null,
          accessibility,
          source);
    }

    public Node(
        String id,
        StereotypeId stereotype,
        Shape shape,
        String symbol,
        Size defaultSize,
        Size minimumSize,
        Style style,
        List<Text> text,
        List<Compartment> compartments,
        List<NodeVariant> variants,
        String accessibility,
        String source) {
      this(
          id,
          stereotype,
          shape,
          symbol,
          defaultSize,
          minimumSize,
          style,
          text,
          compartments,
          variants,
          List.of(),
          accessibility,
          source);
    }

    public Node(
        String id,
        StereotypeId stereotype,
        Shape shape,
        String symbol,
        Size defaultSize,
        Size minimumSize,
        Style style,
        List<Text> text,
        List<Compartment> compartments,
        String accessibility,
        String source) {
      this(
          id,
          stereotype,
          shape,
          symbol,
          defaultSize,
          minimumSize,
          style,
          text,
          compartments,
          List.of(),
          accessibility,
          source);
    }

    /** This presentation with {@code variant}'s parts applied. */
    public Node apply(NodeVariant variant) {
      return new Node(
          id,
          stereotype,
          variant.shape() != null ? variant.shape() : shape,
          variant.symbol() != null ? variant.symbol() : symbol,
          defaultSize,
          minimumSize,
          variant.style() != null ? variant.style() : style,
          variant.text() != null ? variant.text() : text,
          compartments,
          List.of(),
          links,
          stubs,
          symbolPlacement,
          icon,
          accessibility,
          source);
    }
  }

  /**
   * A line between the endpoints of the {@code sourceRole} and {@code targetRole} ends, or, when
   * the connection has one or more than two ends, a hub of shape {@code hub} with one spoke per
   * end, {@code hubSize} wide and high and filled with {@code hubFill} (null: the line colour and
   * the default size). {@code middle} is a mark at the middle of a binary line.
   */
  record Edge(
      String id,
      StereotypeId stereotype,
      String sourceRole,
      String targetRole,
      LineStyle line,
      Decoration sourceEnd,
      Decoration targetEnd,
      Middle middle,
      Shape hub,
      String hubFill,
      BigDecimal hubSize,
      String label,
      String stroke,
      List<EdgeVariant> variants,
      MemberEnds memberEnds,
      String accessibility,
      String source)
      implements Notation {
    public Edge {
      variants = List.copyOf(variants);
      middle = middle == null ? Middle.NONE : middle;
    }

    public Edge(
        String id,
        StereotypeId stereotype,
        String sourceRole,
        String targetRole,
        LineStyle line,
        Decoration sourceEnd,
        Decoration targetEnd,
        Shape hub,
        String label,
        String stroke,
        String accessibility,
        String source) {
      this(
          id,
          stereotype,
          sourceRole,
          targetRole,
          line,
          sourceEnd,
          targetEnd,
          Middle.NONE,
          hub,
          null,
          null,
          label,
          stroke,
          List.of(),
          null,
          accessibility,
          source);
    }

    /** This presentation with {@code variant}'s parts applied. */
    public Edge apply(EdgeVariant variant) {
      return new Edge(
          id,
          stereotype,
          sourceRole,
          targetRole,
          variant.line() != null ? variant.line() : line,
          variant.sourceEnd() != null ? variant.sourceEnd() : sourceEnd,
          variant.targetEnd() != null ? variant.targetEnd() : targetEnd,
          variant.middle() != null ? variant.middle() : middle,
          hub,
          hubFill,
          hubSize,
          variant.label() != null ? variant.label() : label,
          stroke,
          List.of(),
          memberEnds,
          accessibility,
          source);
    }
  }
}
