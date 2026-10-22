package dev.architect.desktop;

import dev.architect.commands.ModelState;
import dev.architect.model.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.Icon;

/** User-visible names, element summaries and icons. Icons carry a letter, not only a color. */
public final class Labels {
  private Labels() {}

  public static String kind(ElementKind kind) {
    return switch (kind) {
      case MODEL -> "Model";
      case PACKAGE -> "Package";
      case CLASS -> "Class";
      case INTERFACE -> "Interface";
      case PRIMITIVE_TYPE -> "Primitive type";
      case COMPONENT -> "Component";
      case ATTRIBUTE -> "Attribute";
      case OPERATION -> "Operation";
      case PARAMETER -> "Parameter";
      case PORT -> "Port";
      case GENERALIZATION -> "Generalization";
      case INTERFACE_REALIZATION -> "Interface realization";
      case DEPENDENCY -> "Dependency";
      case ASSOCIATION -> "Association";
      case USAGE -> "Usage (required interface)";
      case CONNECTOR -> "Connector";
    };
  }

  public static String kind(DiagramKind kind) {
    return switch (kind) {
      case CLASS_DIAGRAM -> "Class diagram";
      case COMPONENT_DIAGRAM -> "Component diagram";
    };
  }

  /** A property's label in forms, for example {@code ends[1].typeId} → "End 2 type". */
  public static String property(String name) {
    if (name.startsWith("ends[")) {
      int end = name.charAt(5) - '0' + 1;
      return "End " + end + " " + property(name.substring(name.indexOf('.') + 1)).toLowerCase();
    }
    return switch (name) {
      case "name" -> "Name";
      case "visibility" -> "Visibility";
      case "isAbstract" -> "Abstract";
      case "isStatic" -> "Static";
      case "multiplicity" -> "Multiplicity";
      case "typeId" -> "Type";
      case "returnTypeId" -> "Return type";
      case "defaultValue" -> "Default value";
      case "direction" -> "Direction";
      case "documentation" -> "Documentation";
      case "generalId" -> "General";
      case "contractId" -> "Contract";
      case "clientId" -> "Client";
      case "supplierId" -> "Supplier";
      case "aggregation" -> "Aggregation";
      case "navigable" -> "Navigable";
      case "sourceId" -> "Source";
      case "targetId" -> "Target";
      default -> name;
    };
  }

  /** The editable name of an element or diagram, or null if it has none. */
  public static String name(ModelState state, UUID id) {
    var snapshot = state.snapshot();
    var diagram = snapshot.diagrams().get(id);
    if (diagram != null) return diagram.name();
    var element = snapshot.elements().get(id);
    if (element == null || !UmlRules.hasName(element.kind())) return null;
    return (String) ElementProperties.get(element, "name");
  }

  /** A short reference to another element: its label, or a marker if it is missing. */
  public static String ref(ModelState state, UUID id) {
    if (id == null) return "(none)";
    var e = state.snapshot().elements().get(id);
    return e == null ? "(missing " + id + ")" : e.label();
  }

  /** The tree text of an element: its name plus type, signature or ends. */
  public static String summary(ModelState state, Element e) {
    return switch (e) {
      case UmlAttribute a ->
          a.name()
              + (a.typeId() == null ? "" : " : " + ref(state, a.typeId()))
              + (a.multiplicity().equals(Multiplicity.ONE) ? "" : " [" + a.multiplicity() + "]");
      case UmlOperation o -> {
        var params = new ArrayList<String>();
        for (var child : state.children(o.id()))
          if (child instanceof UmlParameter p)
            params.add(p.name() + (p.typeId() == null ? "" : " : " + ref(state, p.typeId())));
        yield o.name()
            + "("
            + String.join(", ", params)
            + ")"
            + (o.returnTypeId() == null ? "" : " : " + ref(state, o.returnTypeId()));
      }
      case UmlParameter p ->
          (p.direction() == ParameterDirection.IN ? "" : p.direction().jsonName() + " ")
              + p.name()
              + (p.typeId() == null ? "" : " : " + ref(state, p.typeId()));
      case UmlPort p -> p.name() + (p.typeId() == null ? "" : " : " + ref(state, p.typeId()));
      case Generalization g -> "Generalization → " + ref(state, g.generalId());
      case InterfaceRealization r -> "Realizes → " + ref(state, r.contractId());
      case Dependency d ->
          (d.name().isEmpty() ? "Dependency" : d.name())
              + " ("
              + ref(state, d.clientId())
              + " → "
              + ref(state, d.supplierId())
              + ")";
      case Usage u -> "Requires → " + ref(state, u.supplierId());
      case Connector c ->
          connectorKind(state, c)
              + (c.name().isEmpty() ? "" : " " + c.name())
              + " ("
              + ref(state, c.sourceId())
              + " — "
              + ref(state, c.targetId())
              + ")";
      case Association a ->
          (a.name().isEmpty() ? "Association" : a.name())
              + " ("
              + ref(state, a.ends().get(0).typeId())
              + " — "
              + ref(state, a.ends().get(1).typeId())
              + ")";
      default -> e.label();
    };
  }

  /** "Assembly", "Delegation" or, for a connector that breaks the scope rules, "Connector". */
  public static String connectorKind(ModelState state, Connector c) {
    return ComponentRules.connectorKind(ComponentRules.lookup(state.snapshot(), state.index()), c)
        .map(k -> k == ComponentRules.ConnectorKind.ASSEMBLY ? "Assembly" : "Delegation")
        .orElse("Connector");
  }

  /** "Ordering › Order": the owner chain below the model root, for search results. */
  public static String path(ModelState state, UUID ownerId) {
    var names = new ArrayList<String>();
    var seen = new HashSet<UUID>();
    var current = state.snapshot().elements().get(ownerId);
    while (current != null && current.ownerId() != null && seen.add(current.id())) {
      names.addFirst(current.label());
      current = state.snapshot().elements().get(current.ownerId());
    }
    return String.join(" › ", names);
  }

  public static Icon icon(ElementKind kind) {
    return ICONS.get(kind);
  }

  public static Icon icon(DiagramKind kind) {
    return kind == DiagramKind.CLASS_DIAGRAM ? CLASS_DIAGRAM : COMPONENT_DIAGRAM;
  }

  private static final Map<ElementKind, Icon> ICONS = new EnumMap<>(ElementKind.class);
  private static final Icon CLASS_DIAGRAM = new KindIcon("D", new Color(0x0F766E), Shape.SHEET);
  private static final Icon COMPONENT_DIAGRAM = new KindIcon("D", new Color(0x7C3AED), Shape.SHEET);

  static {
    ICONS.put(ElementKind.MODEL, new KindIcon("M", new Color(0x334155), Shape.FOLDER));
    ICONS.put(ElementKind.PACKAGE, new KindIcon("P", new Color(0xB45309), Shape.FOLDER));
    ICONS.put(ElementKind.CLASS, new KindIcon("C", new Color(0x1D4ED8), Shape.BOX));
    ICONS.put(ElementKind.INTERFACE, new KindIcon("I", new Color(0x047857), Shape.ROUND));
    ICONS.put(ElementKind.PRIMITIVE_TYPE, new KindIcon("T", new Color(0x6B7280), Shape.BOX));
    ICONS.put(ElementKind.COMPONENT, new KindIcon("K", new Color(0x7C3AED), Shape.BOX));
    ICONS.put(ElementKind.ATTRIBUTE, new KindIcon("a", new Color(0x0369A1), Shape.SMALL));
    ICONS.put(ElementKind.OPERATION, new KindIcon("o", new Color(0xBE185D), Shape.SMALL));
    ICONS.put(ElementKind.PARAMETER, new KindIcon("p", new Color(0x4B5563), Shape.SMALL));
    ICONS.put(ElementKind.PORT, new KindIcon("▪", new Color(0x7C3AED), Shape.SMALL));
    for (var kind :
        List.of(
            ElementKind.GENERALIZATION,
            ElementKind.INTERFACE_REALIZATION,
            ElementKind.DEPENDENCY,
            ElementKind.ASSOCIATION,
            ElementKind.USAGE,
            ElementKind.CONNECTOR))
      ICONS.put(kind, new KindIcon("", new Color(0x475569), Shape.ARROW));
  }

  private enum Shape {
    FOLDER,
    BOX,
    ROUND,
    SMALL,
    SHEET,
    ARROW
  }

  /** A 16×16 glyph: an outline shape with a letter; Java2D scales it on high-DPI screens. */
  private record KindIcon(String letter, Color color, Shape shape) implements Icon {
    @Override
    public void paintIcon(Component c, Graphics graphics, int x, int y) {
      var g = (Graphics2D) graphics.create();
      try {
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(
            RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(color);
        switch (shape) {
          case FOLDER -> {
            g.fillRect(1, 3, 6, 2);
            g.drawRect(1, 4, 13, 10);
          }
          case BOX -> g.drawRect(1, 1, 13, 13);
          case ROUND -> g.drawOval(1, 1, 13, 13);
          case SMALL -> g.drawRoundRect(2, 2, 11, 11, 4, 4);
          case SHEET -> {
            g.drawRect(2, 1, 11, 13);
            g.drawLine(4, 11, 11, 11);
          }
          case ARROW -> {
            g.drawLine(2, 13, 13, 2);
            g.drawLine(13, 2, 8, 3);
            g.drawLine(13, 2, 12, 7);
          }
        }
        if (!letter.isEmpty()) {
          var font = (c == null ? new Font(Font.SANS_SERIF, Font.BOLD, 10) : c.getFont());
          g.setFont(font.deriveFont(Font.BOLD, 9.5f));
          var metrics = g.getFontMetrics();
          g.drawString(
              letter,
              8 - metrics.stringWidth(letter) / 2f,
              (shape == Shape.FOLDER ? 13 : 12) - (metrics.getDescent() / 2f));
        }
      } finally {
        g.dispose();
      }
    }

    @Override
    public int getIconWidth() {
      return 16;
    }

    @Override
    public int getIconHeight() {
      return 16;
    }
  }
}
