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
      case DATA_TYPE -> "Data type";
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
      case ACTOR -> "Actor";
      case USE_CASE -> "Use case";
      case EXTENSION_POINT -> "Extension point";
      case INCLUDE -> "Include";
      case EXTEND -> "Extend";
      case PROFILE -> "Profile";
      case STEREOTYPE -> "Stereotype";
      case STEREOTYPE_APPLICATION -> "Stereotype application";
      case PACKAGE_IMPORT -> "Package import";
      case PACKAGE_MERGE -> "Package merge";
      case NODE -> "Node";
      case DEVICE -> "Device";
      case EXECUTION_ENVIRONMENT -> "Execution environment";
      case ARTIFACT -> "Artifact";
      case DEPLOYMENT -> "Deployment";
      case MANIFESTATION -> "Manifestation";
      case COMMUNICATION_PATH -> "Communication path";
      case ACTIVITY -> "Activity";
      case ACTIVITY_PARTITION -> "Partition";
      case OPAQUE_ACTION -> "Action";
      case CALL_BEHAVIOR_ACTION -> "Call behavior action";
      case CALL_OPERATION_ACTION -> "Call operation action";
      case INITIAL_NODE -> "Initial node";
      case ACTIVITY_FINAL_NODE -> "Activity final node";
      case FLOW_FINAL_NODE -> "Flow final node";
      case DECISION_NODE -> "Decision node";
      case MERGE_NODE -> "Merge node";
      case FORK_NODE -> "Fork node";
      case JOIN_NODE -> "Join node";
      case CENTRAL_BUFFER_NODE -> "Object node";
      case DATA_STORE_NODE -> "Data store";
      case CONTROL_FLOW -> "Control flow";
      case OBJECT_FLOW -> "Object flow";
      case STATE_MACHINE -> "State machine";
      case REGION -> "Region";
      case STATE -> "State";
      case FINAL_STATE -> "Final state";
      case PSEUDOSTATE -> "Pseudostate";
      case TRANSITION -> "Transition";
      case INTERACTION -> "Interaction";
      case LIFELINE -> "Lifeline";
      case MESSAGE -> "Message";
      case COMBINED_FRAGMENT -> "Combined fragment";
      case INTERACTION_OPERAND -> "Interaction operand";
      case INSTANCE_SPECIFICATION -> "Object";
      case SLOT -> "Slot";
      case LINK -> "Link";
    };
  }

  public static String kind(DiagramKind kind) {
    return switch (kind) {
      case CLASS_DIAGRAM -> "Class diagram";
      case COMPONENT_DIAGRAM -> "Component diagram";
      case USE_CASE_DIAGRAM -> "Use case diagram";
      case PACKAGE_DIAGRAM -> "Package diagram";
      case DEPLOYMENT_DIAGRAM -> "Deployment diagram";
      case ACTIVITY_DIAGRAM -> "Activity diagram";
      case STATE_MACHINE_DIAGRAM -> "State machine diagram";
      case SEQUENCE_DIAGRAM -> "Sequence diagram";
      case OBJECT_DIAGRAM -> "Object diagram";
    };
  }

  /** A property's label in forms, for example {@code ends[1].typeId} → "End 2 type". */
  public static String property(String name) {
    if (name.startsWith("ends[")) {
      int end = name.charAt(5) - '0' + 1;
      return "End " + end + " " + property(name.substring(name.indexOf('.') + 1)).toLowerCase();
    }
    if (ElementProperties.tagDefinition(name).isPresent()) return "Tagged value";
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
      case "supplierId" -> "Supplier";
      case "aggregation" -> "Aggregation";
      case "navigable" -> "Navigable";
      case "targetId" -> "Target";
      case "additionId" -> "Addition";
      case "extendedCaseId" -> "Extended case";
      case "extensionPointId" -> "Extension point";
      case "condition" -> "Condition";
      case "metaclasses" -> "Metaclasses";
      case "stereotypeId" -> "Stereotype";
      case "importedPackageId" -> "Imported package";
      case "mergedPackageId" -> "Merged package";
      case "fileName" -> "File name";
      case "locationId" -> "Deployed to";
      case "enclosingId" -> "Fragment of";
      case "utilizedElementId" -> "Manifested element";
      case "partitionId" -> "Partition";
      case "responsibleId" -> "Responsible";
      case "behaviorId" -> "Behavior";
      case "operationId" -> "Operation";
      case "guard" -> "Guard";
      case "entry" -> "Entry";
      case "doActivity" -> "Do activity";
      case "exit" -> "Exit";
      case "pseudostateKind" -> "Pseudostate kind";
      case "trigger" -> "Trigger";
      case "effect" -> "Effect";
      case "messageSort" -> "Sort";
      case "interactionOperator" -> "Operator";
      case "classifierId" -> "Classifier";
      case "instanceId" -> "Object";
      case "definingFeatureId" -> "Attribute";
      case "value" -> "Value";
      case "associationId" -> "Association";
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

  /**
   * "name : Type", ": Type" or the name; a lifeline representing an object shows the object's name
   * and classifier unless it has its own, followed by "→ object".
   */
  private static String lifeline(ModelState state, Lifeline l) {
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    var name = Instances.lifelineName(lookup, l);
    var type = Instances.lifelineType(lookup, l);
    var text =
        type == null
            ? name.isEmpty() ? l.label() : name
            : (name.isEmpty() ? "" : name + " ") + ": " + ref(state, type);
    return l.instanceId() == null ? text : text + " → " + ref(state, l.instanceId());
  }

  /** " → Owner::operation" for a call operation action, or nothing while none is chosen. */
  private static String calledOperation(ModelState state, UUID operationId) {
    if (operationId == null) return "";
    var operation = state.snapshot().elements().get(operationId);
    if (operation == null) return " → " + ref(state, operationId);
    return " → " + ref(state, operation.ownerId()) + "::" + operation.label();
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
              + ref(state, d.ownerId())
              + " → "
              + ref(state, d.supplierId())
              + ")";
      case Usage u -> "Requires → " + ref(state, u.supplierId());
      case UmlStereotype s -> s.name() + " (" + metaclasses(s.metaclasses()) + ")";
      case StereotypeApplication a -> {
        var text = new StringBuilder("«").append(ref(state, a.stereotypeId())).append('»');
        a.values()
            .forEach(
                (tag, value) ->
                    text.append(" {")
                        .append(ref(state, tag))
                        .append('=')
                        .append(value.lines().findFirst().orElse(""))
                        .append('}'));
        yield text.toString();
      }
      case Include i -> "Includes → " + ref(state, i.additionId());
      case PackageImport i ->
          (i.visibility() == Visibility.PRIVATE ? "Accesses → " : "Imports → ")
              + ref(state, i.importedPackageId());
      case PackageMerge m -> "Merges → " + ref(state, m.mergedPackageId());
      case Deployment d -> "Deployed to → " + ref(state, d.locationId());
      case Manifestation m -> "Manifests → " + ref(state, m.utilizedElementId());
      case UmlArtifact a ->
          a.fileName().isEmpty() ? a.name() : a.name() + " (" + a.fileName() + ")";
      case CommunicationPath c ->
          (c.name().isEmpty() ? "Communication path" : c.name())
              + " ("
              + ref(state, c.ownerId())
              + " — "
              + ref(state, c.targetId())
              + ")";
      case CallBehaviorAction a ->
          a.name() + (a.behaviorId() == null ? "" : " → " + ref(state, a.behaviorId()));
      case CallOperationAction a -> a.name() + calledOperation(state, a.operationId());
      case ObjectNode o -> o.name() + (o.typeId() == null ? "" : " : " + ref(state, o.typeId()));
      case ActivityEdge f ->
          f.label()
              + (f.guard().isEmpty() ? "" : " [" + f.guard().lines().findFirst().orElse("") + "]")
              + " ("
              + ref(state, f.ownerId())
              + " → "
              + ref(state, f.targetId())
              + ")";
      case Pseudostate p ->
          p.name().isEmpty() ? p.label() : p.name() + " (" + p.pseudostateKind().label() + ")";
      case Transition t -> {
        var text = new StringBuilder(t.name().isEmpty() ? "" : t.name() + " ");
        if (!t.trigger().isEmpty()) text.append(t.trigger().lines().findFirst().orElse(""));
        if (!t.guard().isEmpty())
          text.append(" [").append(t.guard().lines().findFirst().orElse("")).append(']');
        if (!t.effect().isEmpty())
          text.append(" / ").append(t.effect().lines().findFirst().orElse(""));
        var label = text.toString().strip();
        yield (label.isEmpty() ? "Transition" : label)
            + " ("
            + ref(state, t.ownerId())
            + " → "
            + ref(state, t.targetId())
            + ")";
      }
      case Lifeline l -> lifeline(state, l);
      case InstanceSpecification i ->
          i.classifierId() == null
              ? i.label()
              : (i.name().isEmpty() ? "" : i.name() + " ") + ": " + ref(state, i.classifierId());
      case Slot s ->
          ref(state, s.definingFeatureId())
              + (s.value().isEmpty() ? "" : " = " + s.value().lines().findFirst().orElse(""));
      case Link l ->
          (l.name().isEmpty()
                  ? l.associationId() == null ? "Link" : "Link of " + ref(state, l.associationId())
                  : l.name())
              + " ("
              + ref(state, l.ownerId())
              + " — "
              + ref(state, l.targetId())
              + ")";
      case Message m ->
          (m.name().isEmpty() ? m.messageSort().label() : m.name())
              + " ("
              + ref(state, m.ownerId())
              + " → "
              + ref(state, m.targetId())
              + ")";
      case CombinedFragment f -> f.label() + " fragment";
      case Extend x ->
          "Extends → "
              + ref(state, x.extendedCaseId())
              + (x.extensionPointId() == null ? "" : " at " + ref(state, x.extensionPointId()))
              + (x.condition().isEmpty()
                  ? ""
                  : " [" + x.condition().lines().findFirst().orElse("") + "]");
      case Connector c ->
          connectorKind(state, c)
              + (c.name().isEmpty() ? "" : " " + c.name())
              + " ("
              + ref(state, c.ownerId())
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

  /** "Class, Component": metaclass names sorted, or "none". */
  public static String metaclasses(Set<ElementKind> kinds) {
    return kinds.isEmpty()
        ? "none"
        : String.join(", ", kinds.stream().map(ElementKind::jsonName).sorted().toList());
  }

  /** "«Entity», «Audited»": the stereotypes applied to an element, or "" if none. */
  public static String stereotypes(ModelState state, UUID elementId) {
    return String.join(
        ", ",
        Stereotypes.applications(ComponentRules.lookup(state.snapshot(), state.index()), elementId)
            .stream()
            .map(a -> "«" + ref(state, a.stereotypeId()) + "»")
            .toList());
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
    return switch (kind) {
      case CLASS_DIAGRAM -> CLASS_DIAGRAM;
      case COMPONENT_DIAGRAM -> COMPONENT_DIAGRAM;
      case USE_CASE_DIAGRAM -> USE_CASE_DIAGRAM;
      case PACKAGE_DIAGRAM -> PACKAGE_DIAGRAM;
      case DEPLOYMENT_DIAGRAM -> DEPLOYMENT_DIAGRAM;
      case ACTIVITY_DIAGRAM -> ACTIVITY_DIAGRAM;
      case STATE_MACHINE_DIAGRAM -> STATE_MACHINE_DIAGRAM;
      case SEQUENCE_DIAGRAM -> SEQUENCE_DIAGRAM;
      case OBJECT_DIAGRAM -> OBJECT_DIAGRAM;
    };
  }

  private static final Map<ElementKind, Icon> ICONS = new EnumMap<>(ElementKind.class);
  private static final Icon CLASS_DIAGRAM = new KindIcon("D", new Color(0x0F766E), Shape.SHEET);
  private static final Icon COMPONENT_DIAGRAM = new KindIcon("D", new Color(0x7C3AED), Shape.SHEET);
  private static final Icon USE_CASE_DIAGRAM = new KindIcon("D", new Color(0xC2410C), Shape.SHEET);
  private static final Icon PACKAGE_DIAGRAM = new KindIcon("D", new Color(0xB45309), Shape.SHEET);
  private static final Icon DEPLOYMENT_DIAGRAM =
      new KindIcon("D", new Color(0x15803D), Shape.SHEET);
  private static final Icon ACTIVITY_DIAGRAM = new KindIcon("D", new Color(0x1D4ED8), Shape.SHEET);
  private static final Icon STATE_MACHINE_DIAGRAM =
      new KindIcon("D", new Color(0x6D28D9), Shape.SHEET);
  private static final Icon SEQUENCE_DIAGRAM = new KindIcon("D", new Color(0x0E7490), Shape.SHEET);
  private static final Icon OBJECT_DIAGRAM = new KindIcon("D", new Color(0x1E40AF), Shape.SHEET);

  static {
    ICONS.put(ElementKind.MODEL, new KindIcon("M", new Color(0x334155), Shape.FOLDER));
    ICONS.put(ElementKind.PACKAGE, new KindIcon("P", new Color(0xB45309), Shape.FOLDER));
    ICONS.put(ElementKind.CLASS, new KindIcon("C", new Color(0x1D4ED8), Shape.BOX));
    ICONS.put(ElementKind.INTERFACE, new KindIcon("I", new Color(0x047857), Shape.ROUND));
    ICONS.put(ElementKind.PRIMITIVE_TYPE, new KindIcon("T", new Color(0x6B7280), Shape.BOX));
    ICONS.put(ElementKind.DATA_TYPE, new KindIcon("Dt", new Color(0x6B7280), Shape.BOX));
    ICONS.put(ElementKind.COMPONENT, new KindIcon("K", new Color(0x7C3AED), Shape.BOX));
    ICONS.put(ElementKind.ATTRIBUTE, new KindIcon("a", new Color(0x0369A1), Shape.SMALL));
    ICONS.put(ElementKind.OPERATION, new KindIcon("o", new Color(0xBE185D), Shape.SMALL));
    ICONS.put(ElementKind.PARAMETER, new KindIcon("p", new Color(0x4B5563), Shape.SMALL));
    ICONS.put(ElementKind.PORT, new KindIcon("▪", new Color(0x7C3AED), Shape.SMALL));
    ICONS.put(ElementKind.ACTOR, new KindIcon("A", new Color(0xC2410C), Shape.BOX));
    ICONS.put(ElementKind.USE_CASE, new KindIcon("U", new Color(0xC2410C), Shape.ROUND));
    ICONS.put(ElementKind.EXTENSION_POINT, new KindIcon("x", new Color(0xC2410C), Shape.SMALL));
    ICONS.put(ElementKind.NODE, new KindIcon("N", new Color(0x15803D), Shape.BOX));
    ICONS.put(ElementKind.DEVICE, new KindIcon("Dv", new Color(0x15803D), Shape.BOX));
    ICONS.put(ElementKind.EXECUTION_ENVIRONMENT, new KindIcon("E", new Color(0x15803D), Shape.BOX));
    ICONS.put(ElementKind.ARTIFACT, new KindIcon("Ar", new Color(0x0F766E), Shape.SHEET));
    var activity = new Color(0x0E7490);
    ICONS.put(ElementKind.ACTIVITY, new KindIcon("Ac", activity, Shape.BOX));
    ICONS.put(ElementKind.ACTIVITY_PARTITION, new KindIcon("Pt", activity, Shape.BOX));
    ICONS.put(ElementKind.OPAQUE_ACTION, new KindIcon("a", activity, Shape.SMALL));
    ICONS.put(ElementKind.CALL_BEHAVIOR_ACTION, new KindIcon("c", activity, Shape.SMALL));
    ICONS.put(ElementKind.CALL_OPERATION_ACTION, new KindIcon("co", activity, Shape.SMALL));
    ICONS.put(ElementKind.INITIAL_NODE, new KindIcon("In", activity, Shape.ROUND));
    ICONS.put(ElementKind.ACTIVITY_FINAL_NODE, new KindIcon("Fi", activity, Shape.ROUND));
    ICONS.put(ElementKind.FLOW_FINAL_NODE, new KindIcon("Ff", activity, Shape.ROUND));
    ICONS.put(ElementKind.DECISION_NODE, new KindIcon("Dc", activity, Shape.ROUND));
    ICONS.put(ElementKind.MERGE_NODE, new KindIcon("Mg", activity, Shape.ROUND));
    ICONS.put(ElementKind.FORK_NODE, new KindIcon("Fk", activity, Shape.ROUND));
    ICONS.put(ElementKind.JOIN_NODE, new KindIcon("Jn", activity, Shape.ROUND));
    ICONS.put(ElementKind.CENTRAL_BUFFER_NODE, new KindIcon("O", activity, Shape.BOX));
    ICONS.put(ElementKind.DATA_STORE_NODE, new KindIcon("DS", activity, Shape.BOX));
    var stateMachine = new Color(0x6D28D9);
    ICONS.put(ElementKind.STATE_MACHINE, new KindIcon("Sm", stateMachine, Shape.BOX));
    ICONS.put(ElementKind.REGION, new KindIcon("Rg", stateMachine, Shape.BOX));
    ICONS.put(ElementKind.STATE, new KindIcon("St", stateMachine, Shape.SMALL));
    ICONS.put(ElementKind.FINAL_STATE, new KindIcon("Fi", stateMachine, Shape.ROUND));
    ICONS.put(ElementKind.PSEUDOSTATE, new KindIcon("Ps", stateMachine, Shape.ROUND));
    var interaction = new Color(0x0E7490);
    ICONS.put(ElementKind.INTERACTION, new KindIcon("Sd", interaction, Shape.BOX));
    ICONS.put(ElementKind.LIFELINE, new KindIcon("Ll", interaction, Shape.SMALL));
    ICONS.put(ElementKind.COMBINED_FRAGMENT, new KindIcon("Cf", interaction, Shape.BOX));
    ICONS.put(ElementKind.INTERACTION_OPERAND, new KindIcon("Op", interaction, Shape.SMALL));
    var object = new Color(0x1E40AF);
    ICONS.put(ElementKind.INSTANCE_SPECIFICATION, new KindIcon("Ob", object, Shape.BOX));
    ICONS.put(ElementKind.SLOT, new KindIcon("s", object, Shape.SMALL));
    ICONS.put(ElementKind.PROFILE, new KindIcon("Pr", new Color(0x9D174D), Shape.FOLDER));
    ICONS.put(ElementKind.STEREOTYPE, new KindIcon("S", new Color(0x9D174D), Shape.BOX));
    ICONS.put(
        ElementKind.STEREOTYPE_APPLICATION, new KindIcon("«", new Color(0x9D174D), Shape.SMALL));
    for (var kind :
        List.of(
            ElementKind.GENERALIZATION,
            ElementKind.INTERFACE_REALIZATION,
            ElementKind.DEPENDENCY,
            ElementKind.ASSOCIATION,
            ElementKind.USAGE,
            ElementKind.CONNECTOR,
            ElementKind.INCLUDE,
            ElementKind.EXTEND,
            ElementKind.PACKAGE_IMPORT,
            ElementKind.PACKAGE_MERGE,
            ElementKind.DEPLOYMENT,
            ElementKind.MANIFESTATION,
            ElementKind.COMMUNICATION_PATH,
            ElementKind.CONTROL_FLOW,
            ElementKind.OBJECT_FLOW,
            ElementKind.TRANSITION,
            ElementKind.MESSAGE,
            ElementKind.LINK)) ICONS.put(kind, new KindIcon("", new Color(0x475569), Shape.ARROW));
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
