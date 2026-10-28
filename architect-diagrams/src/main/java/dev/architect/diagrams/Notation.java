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
 *
 * <p>Applied stereotypes (ADR 0008) are shown as one «A, B» keyword line above the name, after any
 * built-in keyword, in front of a port's name and of an edge's label; classifiers and use cases
 * list their tagged values in a last compartment of {@code {tag=value}} lines.
 *
 * <p>Activities (ADR 0008 §9): an activity is a rounded frame, a partition a swimlane with a
 * header, an action a rounded rectangle; control nodes are glyphs labelled below; object nodes are
 * rectangles with «centralBuffer» or «datastore»; flows are solid arrows labelled {@code name
 * [guard]}.
 *
 * <p>State machines (ADR 0008 §10): a state machine is a frame, a region a dashed rectangle, a
 * state a rounded rectangle with its behaviors in a compartment; final states and pseudostates are
 * glyphs labelled below; transitions are solid arrows labelled {@code trigger [guard] / effect}.
 *
 * <p>Interactions (ADR 0008 §11): an interaction is a frame tabbed {@code sd name}, a lifeline a
 * head labelled {@code name : Type} over a dashed line, a combined fragment a frame tabbed with its
 * operator; messages are horizontal arrows, filled for synchronous calls, open for asynchronous
 * messages, dashed for replies and create messages. Vertical geometry is derived ({@link
 * SequenceLayout}).
 *
 * <p>Objects (ADR 0008 §13): an object is a rectangle with its underlined {@code name : Classifier}
 * and a compartment of {@code attribute = value} slots; a link is a solid line labelled with its
 * name or its association's, with the association's end names, navigability and aggregation at the
 * objects playing those ends. A lifeline representing an object shows the object's name and
 * classifier unless it has its own.
 *
 * <p>Swimlanes (ADR 0008 §14): on activity diagrams an object, class, component or actor is drawn
 * as a lane with its name in the header; the activity nodes drawn in it are executed by it.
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
  public static final double ACTOR_WIDTH = 60;
  public static final double MIN_USE_CASE_WIDTH = 120;
  public static final double MIN_USE_CASE_HEIGHT = 50;
  public static final double NODE_DEPTH = 12;
  public static final double MIN_NODE_WIDTH = 140;
  public static final double MIN_ACTION_WIDTH = 100;
  public static final double MIN_ACTION_HEIGHT = 40;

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

      @Override
      public List<Element> referrers(UUID targetId, String field) {
        return ComponentRules.lookup(snapshot, index).referrers(targetId, field);
      }
    };
  }

  /** The content of a node view of {@code element}; members are read in tree order. */
  public static NodeContent node(ModelSnapshot snapshot, ModelIndex index, Element element) {
    return node(lookup(snapshot, index), element);
  }

  /** The content of a node view of {@code element}, or of a missing element if it is null. */
  public static NodeContent node(Lookup model, Element element) {
    return node(model, element, null);
  }

  /**
   * The content of a node view of {@code element} on a diagram of {@code kind} (null when unknown):
   * on activity diagrams an object, class, component or actor is a swimlane (ADR 0008 §14).
   */
  public static NodeContent node(Lookup model, Element element, DiagramKind kind) {
    if (element == null)
      return new NodeContent(Shape.MISSING, List.of(), "(missing element)", false, List.of());
    if (kind == DiagramKind.ACTIVITY_DIAGRAM && UmlRules.LANE_KINDS.contains(element.kind()))
      return stereotyped(model, element, lane(model, element));
    return stereotyped(model, element, plain(model, element));
  }

  /**
   * The content of a node view on a diagram of {@code kind}; see {@link #node(Lookup, Element,
   * DiagramKind)}.
   */
  public static NodeContent node(
      ModelSnapshot snapshot, ModelIndex index, Element element, DiagramKind kind) {
    return node(lookup(snapshot, index), element, kind);
  }

  /**
   * A swimlane of the object, class, component or actor executing the nodes drawn in it: its name
   * in the header, {@code name : Classifier} for an object and «component» above a component's.
   */
  private static NodeContent lane(Lookup model, Element element) {
    return switch (element) {
      case InstanceSpecification i ->
          new NodeContent(Shape.PARTITION, List.of(), instanceLabel(model, i), false, List.of());
      case UmlComponent c ->
          new NodeContent(
              Shape.PARTITION, List.of("«component»"), c.name(), c.isAbstract(), List.of());
      case UmlClass c ->
          new NodeContent(Shape.PARTITION, List.of(), c.name(), c.isAbstract(), List.of());
      default -> new NodeContent(Shape.PARTITION, List.of(), element.label(), false, List.of());
    };
  }

  private static NodeContent plain(Lookup model, Element element) {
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
      case UmlDataType t ->
          new NodeContent(
              Shape.CLASSIFIER, List.of("«dataType»"), t.name(), false, members(model, t.id()));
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
      case UmlActor a ->
          new NodeContent(Shape.ACTOR, List.of(), a.name(), a.isAbstract(), List.of());
      case UmlUseCase u ->
          new NodeContent(
              Shape.USE_CASE, List.of(), u.name(), u.isAbstract(), extensionPoints(model, u.id()));
      case UmlNode n -> new NodeContent(Shape.NODE, List.of(), n.name(), n.isAbstract(), List.of());
      case UmlDevice d ->
          new NodeContent(Shape.NODE, List.of("«device»"), d.name(), d.isAbstract(), List.of());
      case UmlExecutionEnvironment x ->
          new NodeContent(
              Shape.NODE, List.of("«executionEnvironment»"), x.name(), x.isAbstract(), List.of());
      case UmlArtifact a ->
          new NodeContent(Shape.CLASSIFIER, List.of("«artifact»"), a.name(), false, List.of());
      case UmlActivity a -> new NodeContent(Shape.ACTIVITY, List.of(), a.name(), false, List.of());
      case ActivityPartition p ->
          new NodeContent(Shape.PARTITION, List.of(), p.name(), false, List.of());
      case OpaqueAction a -> new NodeContent(Shape.ACTION, List.of(), a.name(), false, List.of());
      case CallBehaviorAction a ->
          new NodeContent(Shape.ACTION, List.of(), a.name(), false, List.of());
      case CallOperationAction a ->
          new NodeContent(Shape.ACTION, List.of(), a.name(), false, calledOperation(model, a));
      case ControlNode c -> new NodeContent(controlShape(c), List.of(), c.name(), false, List.of());
      case ObjectNode o ->
          new NodeContent(
              Shape.CLASSIFIER,
              List.of(o.kind() == ElementKind.DATA_STORE_NODE ? "«datastore»" : "«centralBuffer»"),
              o.typeId() == null ? o.name() : o.name() + " : " + typeName(model, o.typeId()),
              false,
              List.of());
      case UmlStateMachine m ->
          new NodeContent(Shape.STATE_MACHINE, List.of(), m.name(), false, List.of());
      case Region r -> new NodeContent(Shape.REGION, List.of(), r.name(), false, List.of());
      case UmlState st ->
          new NodeContent(Shape.STATE, List.of(), st.name(), false, stateCompartments(model, st));
      case FinalState f ->
          new NodeContent(Shape.ACTIVITY_FINAL, List.of(), f.name(), false, List.of());
      case Pseudostate p ->
          new NodeContent(pseudostateShape(p), List.of(), p.name(), false, List.of());
      case UmlInteraction i ->
          new NodeContent(Shape.INTERACTION, List.of(), i.name(), false, List.of());
      case Lifeline l ->
          new NodeContent(Shape.LIFELINE, List.of(), lifelineLabel(model, l), false, List.of());
      case InstanceSpecification i ->
          new NodeContent(Shape.OBJECT, List.of(), instanceLabel(model, i), false, slots(model, i));
      case CombinedFragment f ->
          new NodeContent(
              Shape.COMBINED_FRAGMENT,
              List.of(),
              f.interactionOperator().label(),
              false,
              List.of());
      default -> new NodeContent(Shape.CLASSIFIER, List.of(), element.label(), false, List.of());
    };
  }

  /**
   * A state's compartments: its "entry / …", "do / …" and "exit / …" lines (first lines) when it
   * has behaviors, then an empty compartment for its regions when it is composite.
   */
  private static List<List<Line>> stateCompartments(Lookup model, UmlState state) {
    var out = new ArrayList<List<Line>>();
    var behaviors = new ArrayList<Line>();
    if (!state.entry().isEmpty())
      behaviors.add(new Line("entry / " + firstLine(state.entry()), false, false));
    if (!state.doActivity().isEmpty())
      behaviors.add(new Line("do / " + firstLine(state.doActivity()), false, false));
    if (!state.exit().isEmpty())
      behaviors.add(new Line("exit / " + firstLine(state.exit()), false, false));
    if (!behaviors.isEmpty()) out.add(behaviors);
    if (model != null && !StateMachines.regions(model, state.id()).isEmpty()) out.add(List.of());
    return out;
  }

  /**
   * "name : Type", ":Type" for an anonymous typed lifeline, else the name; a lifeline representing
   * an object shows the object's name and classifier unless it has its own.
   */
  static String lifelineLabel(Lookup model, Lifeline l) {
    if (model == null) return l.label();
    var name = Instances.lifelineName(model, l);
    var typeId = Instances.lifelineType(model, l);
    if (typeId == null) return name.isEmpty() ? l.label() : name;
    var type = typeName(model, typeId);
    return name.isEmpty() ? ":" + type : name + " : " + type;
  }

  /** "name : Classifier", ":Classifier" for an anonymous object, else the name (or ":"). */
  static String instanceLabel(Lookup model, InstanceSpecification i) {
    if (i.classifierId() == null || model == null) return i.name().isEmpty() ? ":" : i.name();
    var type = typeName(model, i.classifierId());
    return i.name().isEmpty() ? ":" + type : i.name() + " : " + type;
  }

  /** An object's "attribute = value" lines in attribute order, as one compartment when any. */
  private static List<List<Line>> slots(Lookup model, InstanceSpecification i) {
    if (model == null) return List.of();
    var lines = new ArrayList<Line>();
    for (var slot : Instances.slots(model, i.id())) {
      var feature = Instances.featureName(model, slot);
      lines.add(
          new Line(
              slot.value().isEmpty() ? feature : feature + " = " + firstLine(slot.value()),
              false,
              false));
    }
    return lines.isEmpty() ? List.of() : List.of(lines);
  }

  private static Shape pseudostateShape(Pseudostate p) {
    return switch (p.pseudostateKind()) {
      case INITIAL -> Shape.INITIAL;
      case CHOICE -> Shape.DIAMOND;
      case FORK, JOIN -> Shape.BAR;
      case JUNCTION -> Shape.JUNCTION;
      case SHALLOW_HISTORY -> Shape.SHALLOW_HISTORY;
      case DEEP_HISTORY -> Shape.DEEP_HISTORY;
      case TERMINATE -> Shape.TERMINATE;
    };
  }

  private static Shape controlShape(ControlNode c) {
    return switch (c.kind()) {
      case INITIAL_NODE -> Shape.INITIAL;
      case ACTIVITY_FINAL_NODE -> Shape.ACTIVITY_FINAL;
      case FLOW_FINAL_NODE -> Shape.FLOW_FINAL;
      case DECISION_NODE, MERGE_NODE -> Shape.DIAMOND;
      default -> Shape.BAR;
    };
  }

  /** The content with the element's applied stereotypes and tagged values added. */
  private static NodeContent stereotyped(Lookup model, Element element, NodeContent content) {
    var applications = applications(model, element.id());
    if (applications.isEmpty()) return content;
    var keyword = stereotypeKeyword(model, applications);
    if (content.shape() == Shape.PORT)
      return new NodeContent(
          Shape.PORT,
          content.keywords(),
          keyword + " " + content.name(),
          content.italicName(),
          content.compartments(),
          content.interfaces());
    var keywords = new ArrayList<>(content.keywords());
    keywords.add(keyword);
    var compartments = new ArrayList<>(content.compartments());
    if (content.shape() == Shape.CLASSIFIER
        || content.shape() == Shape.OBJECT
        || content.shape() == Shape.USE_CASE
        || content.shape() == Shape.NODE) {
      var tags = taggedValues(model, applications);
      if (!tags.isEmpty()) compartments.add(tags);
    }
    return new NodeContent(
        content.shape(),
        keywords,
        content.name(),
        content.italicName(),
        compartments,
        content.interfaces());
  }

  private static List<StereotypeApplication> applications(Lookup model, UUID id) {
    return model == null ? List.of() : Stereotypes.applications(model, id);
  }

  /** "«A, B»": the names of the applied stereotypes. */
  private static String stereotypeKeyword(Lookup model, List<StereotypeApplication> applications) {
    return "«"
        + String.join(
            ", ", applications.stream().map(a -> typeName(model, a.stereotypeId())).toList())
        + "»";
  }

  /** "{tag=value}" lines: each application's values in its stereotype's tag definition order. */
  private static List<Line> taggedValues(Lookup model, List<StereotypeApplication> applications) {
    var lines = new ArrayList<Line>();
    for (var a : applications)
      for (var child : model.children(a.stereotypeId()))
        if (child instanceof UmlAttribute tag && a.values().containsKey(tag.id()))
          lines.add(
              new Line(
                  "{" + tag.name() + "=" + firstLine(a.values().get(tag.id())) + "}",
                  false,
                  false));
    return lines;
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

  /**
   * A use case's «extension points» compartment listing its extension points in tree order, when it
   * has any.
   */
  private static List<List<Line>> extensionPoints(Lookup model, UUID useCase) {
    var lines = new ArrayList<Line>();
    for (var child : model.children(useCase))
      if (child instanceof ExtensionPoint p) lines.add(new Line(p.name(), false, false));
    if (lines.isEmpty()) return List.of();
    lines.addFirst(new Line("extension points", false, false));
    return List.of(lines);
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

  /**
   * A call operation action's "(Owner::operation)" line below its name, as one compartment; none
   * while no operation is chosen.
   */
  private static List<List<Line>> calledOperation(Lookup model, CallOperationAction a) {
    if (model == null || a.operationId() == null) return List.of();
    var operation = model.element(a.operationId()).orElse(null);
    if (operation == null) return List.of();
    var owner = typeName(model, operation.ownerId());
    return List.of(List.of(new Line("(" + owner + "::" + operation.label() + ")", false, false)));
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
    var notation = plainEdge(model, relationship);
    var applications = applications(model, relationship.id());
    if (!applications.isEmpty()) {
      var keyword = stereotypeKeyword(model, applications);
      notation =
          new EdgeNotation(
              notation.dashed(),
              notation.source(),
              notation.target(),
              notation.label().isEmpty() ? keyword : keyword + " " + notation.label(),
              notation.sourceLabels(),
              notation.targetLabels(),
              notation.middle());
    }
    return reversed ? notation.reversed() : notation;
  }

  private static EdgeNotation plainEdge(Lookup model, Element relationship) {
    return switch (relationship) {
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
      case Include i ->
          new EdgeNotation(
              true, Decoration.NONE, Decoration.OPEN_ARROW, "«include»", List.of(), List.of());
      case PackageImport i ->
          new EdgeNotation(
              true,
              Decoration.NONE,
              Decoration.OPEN_ARROW,
              i.visibility() == Visibility.PRIVATE ? "«access»" : "«import»",
              List.of(),
              List.of());
      case PackageMerge m ->
          new EdgeNotation(
              true, Decoration.NONE, Decoration.OPEN_ARROW, "«merge»", List.of(), List.of());
      case Deployment d ->
          new EdgeNotation(
              true, Decoration.NONE, Decoration.OPEN_ARROW, "«deploy»", List.of(), List.of());
      case Manifestation m ->
          new EdgeNotation(
              true, Decoration.NONE, Decoration.OPEN_ARROW, "«manifest»", List.of(), List.of());
      case CommunicationPath c ->
          new EdgeNotation(false, Decoration.NONE, Decoration.NONE, c.name(), List.of(), List.of());
      case ActivityEdge f ->
          new EdgeNotation(
              false, Decoration.NONE, Decoration.OPEN_ARROW, flowLabel(f), List.of(), List.of());
      case Transition t ->
          new EdgeNotation(
              false,
              Decoration.NONE,
              Decoration.OPEN_ARROW,
              transitionLabel(t),
              List.of(),
              List.of());
      case Message m -> message(m);
      case Link l -> link(model, l);
      case Extend x ->
          new EdgeNotation(
              true,
              Decoration.NONE,
              Decoration.OPEN_ARROW,
              extendLabel(model, x),
              List.of(),
              List.of());
      default ->
          new EdgeNotation(
              false, Decoration.NONE, Decoration.NONE, relationship.label(), List.of(), List.of());
    };
  }

  private static EdgeNotation connector(Lookup model, Connector c) {
    var kind = model == null ? null : ComponentRules.connectorKind(model, c).orElse(null);
    if (kind == ComponentRules.ConnectorKind.DELEGATION) {
      var sourceIsBoundary = ComponentRules.boundaryEnd(model, c).orElseThrow().equals(c.ownerId());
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
      var source = ComponentRules.interfaces(model, c.ownerId());
      var target = ComponentRules.interfaces(model, c.targetId());
      if (!ComponentRules.matched(model, target.provided(), source.required()).isEmpty())
        middle = EdgeNotation.Middle.SOCKET_AT_SOURCE;
      else if (!ComponentRules.matched(model, source.provided(), target.required()).isEmpty())
        middle = EdgeNotation.Middle.SOCKET_AT_TARGET;
    }
    return new EdgeNotation(
        false, Decoration.NONE, Decoration.NONE, c.name(), List.of(), List.of(), middle);
  }

  /**
   * "«extend» (point) [condition]": the extension point's name when known, the condition's first
   * line.
   */
  private static String extendLabel(Lookup model, Extend x) {
    var label = new StringBuilder("«extend»");
    if (model != null && x.extensionPointId() != null)
      label.append(" (").append(typeName(model, x.extensionPointId())).append(')');
    if (!x.condition().isEmpty()) label.append(" [").append(firstLine(x.condition())).append(']');
    return label.toString();
  }

  /** "name [guard]": a flow's name and its guard's first line, each when present. */
  private static String flowLabel(ActivityEdge f) {
    var guard = f.guard().isEmpty() ? "" : "[" + firstLine(f.guard()) + "]";
    if (f.name().isEmpty()) return guard;
    return guard.isEmpty() ? f.name() : f.name() + " " + guard;
  }

  /**
   * "trigger [guard] / effect": the first line of each part that is present; the name when none is.
   */
  private static String transitionLabel(Transition t) {
    var parts = new ArrayList<String>();
    if (!t.trigger().isEmpty()) parts.add(firstLine(t.trigger()));
    if (!t.guard().isEmpty()) parts.add("[" + firstLine(t.guard()) + "]");
    if (!t.effect().isEmpty()) parts.add("/ " + firstLine(t.effect()));
    return parts.isEmpty() ? t.name() : String.join(" ", parts);
  }

  /**
   * A message's line and arrowhead by its sort: a filled arrowhead for a synchronous call, open for
   * asynchronous messages, replies, create and delete messages; replies and create messages are
   * dashed. An unnamed create or delete message is labelled «create» or «destroy».
   */
  private static EdgeNotation message(Message m) {
    var label = m.name();
    if (label.isEmpty() && m.messageSort() == MessageSort.CREATE_MESSAGE) label = "«create»";
    if (label.isEmpty() && m.messageSort() == MessageSort.DELETE_MESSAGE) label = "«destroy»";
    boolean dashed =
        m.messageSort() == MessageSort.REPLY || m.messageSort() == MessageSort.CREATE_MESSAGE;
    var head =
        m.messageSort() == MessageSort.SYNCH_CALL ? Decoration.FILLED_ARROW : Decoration.OPEN_ARROW;
    return new EdgeNotation(dashed, Decoration.NONE, head, label, List.of(), List.of());
  }

  /**
   * A link: a solid line labelled with its name, else its association's; when it is an instance of
   * an association, each object gets the end name, navigability and aggregation of the end it plays
   * ({@link Instances#sourceEnd}), without multiplicities.
   */
  private static EdgeNotation link(Lookup model, Link l) {
    var association =
        model == null || l.associationId() == null
            ? null
            : model.element(l.associationId()).orElse(null) instanceof Association a ? a : null;
    if (association == null)
      return new EdgeNotation(
          false, Decoration.NONE, Decoration.NONE, l.name(), List.of(), List.of());
    int sourceEnd = Instances.sourceEnd(model, l);
    var source = association.ends().get(sourceEnd);
    var target = association.ends().get(1 - sourceEnd);
    return new EdgeNotation(
        false,
        decoration(source),
        decoration(target),
        l.name().isEmpty() ? association.name() : l.name(),
        source.name().isEmpty() ? List.of() : List.of(source.name()),
        target.name().isEmpty() ? List.of() : List.of(target.name()));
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
      case PACKAGE -> new Rect(0, 0, Math.max(140, ceil10(widest(content) * 1.1 + 40)), 100);
      case MISSING -> new Rect(0, 0, 140, 60);
      case ACTOR ->
          new Rect(
              0,
              0,
              Math.max(ACTOR_WIDTH, ceil10(widest(content) * 1.1 + 10)),
              90 + content.keywords().size() * LINE_HEIGHT);
      case USE_CASE -> {
        // The text block must fit the rectangle inscribed in the ellipse: √2 times larger.
        double width = widest(content) * 1.1;
        for (var compartment : content.compartments())
          for (var line : compartment) width = Math.max(width, textWidth(line.text()));
        double w =
            Math.min(MAX_DEFAULT_WIDTH, Math.max(MIN_USE_CASE_WIDTH, ceil10((width + 12) * 1.42)));
        double h = Math.max(MIN_USE_CASE_HEIGHT, ceil10(NodeLayout.useCaseHeight(content) * 1.42));
        yield new Rect(0, 0, w, h);
      }
      case NODE -> {
        var front = defaultSize(classifierContent(content));
        yield new Rect(
            0,
            0,
            Math.max(MIN_NODE_WIDTH, front.width() + NODE_DEPTH),
            ceil10(front.height() + NODE_DEPTH));
      }
      case ACTIVITY ->
          new Rect(
              0,
              0,
              Math.min(MAX_DEFAULT_WIDTH, Math.max(300, ceil10(widest(content) * 1.1 + 40))),
              200);
      case PARTITION ->
          new Rect(
              0,
              0,
              Math.min(MAX_DEFAULT_WIDTH, Math.max(160, ceil10(widest(content) * 1.1 + 24))),
              300);
      case ACTION -> {
        // A called operation's line sits below the name, without a separator.
        double width = widest(content) * 1.1;
        for (var compartment : content.compartments())
          for (var line : compartment) width = Math.max(width, textWidth(line.text()));
        yield new Rect(
            0,
            0,
            Math.min(MAX_DEFAULT_WIDTH, Math.max(MIN_ACTION_WIDTH, ceil10(width + 24))),
            Math.max(MIN_ACTION_HEIGHT, ceil10(NodeLayout.useCaseHeight(content) + 16)));
      }
      case STATE_MACHINE ->
          new Rect(
              0,
              0,
              Math.min(MAX_DEFAULT_WIDTH, Math.max(400, ceil10(widest(content) * 1.1 + 40))),
              260);
      case REGION ->
          new Rect(
              0,
              0,
              Math.min(MAX_DEFAULT_WIDTH, Math.max(300, ceil10(widest(content) * 1.1 + 24))),
              160);
      case STATE -> {
        double width = widest(content) * 1.1;
        for (var compartment : content.compartments())
          for (var line : compartment) width = Math.max(width, textWidth(line.text()));
        double w = Math.min(MAX_DEFAULT_WIDTH, Math.max(MIN_ACTION_WIDTH, ceil10(width + 24)));
        boolean composite =
            !content.compartments().isEmpty() && content.compartments().getLast().isEmpty();
        if (composite) yield new Rect(0, 0, Math.max(240, w), 160);
        if (content.compartments().isEmpty())
          yield new Rect(
              0, 0, w, Math.max(MIN_ACTION_HEIGHT, ceil10(NodeLayout.useCaseHeight(content) + 16)));
        yield new Rect(0, 0, w, ceil10(NodeLayout.contentHeight(content)));
      }
      case INTERACTION ->
          new Rect(
              0,
              0,
              Math.min(MAX_DEFAULT_WIDTH, Math.max(400, ceil10(widest(content) * 1.1 + 60))),
              300);
      case LIFELINE ->
          new Rect(
              0,
              0,
              Math.min(MAX_DEFAULT_WIDTH, Math.max(MIN_ACTION_WIDTH, ceil10(widest(content) + 24))),
              SequenceLayout.HEAD);
      case COMBINED_FRAGMENT -> new Rect(0, 0, 240, 80);
      case JUNCTION -> new Rect(0, 0, 14, 14);
      case SHALLOW_HISTORY, DEEP_HISTORY -> new Rect(0, 0, 26, 26);
      case TERMINATE -> new Rect(0, 0, 20, 20);
      case INITIAL -> new Rect(0, 0, 20, 20);
      case ACTIVITY_FINAL, FLOW_FINAL -> new Rect(0, 0, 24, 24);
      case DIAMOND -> new Rect(0, 0, 30, 30);
      case BAR -> new Rect(0, 0, 80, 10);
      case CLASSIFIER, OBJECT -> {
        double width = textWidth(content.name()) * 1.1;
        for (var keyword : content.keywords()) width = Math.max(width, textWidth(keyword));
        for (var compartment : content.compartments())
          for (var line : compartment) width = Math.max(width, textWidth(line.text()));
        double w = Math.min(MAX_DEFAULT_WIDTH, Math.max(MIN_CLASSIFIER_WIDTH, ceil10(width + 24)));
        yield new Rect(0, 0, w, ceil10(NodeLayout.contentHeight(content)));
      }
    };
  }

  private static NodeContent classifierContent(NodeContent content) {
    return new NodeContent(
        Shape.CLASSIFIER,
        content.keywords(),
        content.name(),
        content.italicName(),
        content.compartments());
  }

  /** The estimated width of the name or the widest keyword line. */
  private static double widest(NodeContent content) {
    double width = textWidth(content.name());
    for (var keyword : content.keywords()) width = Math.max(width, textWidth(keyword));
    return width;
  }

  /** Estimated width: wide (CJK) characters count as {@link #WIDE_CHAR_WIDTH}. */
  public static double textWidth(String text) {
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
