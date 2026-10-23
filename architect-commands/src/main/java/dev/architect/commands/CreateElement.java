package dev.architect.commands;

import static dev.architect.commands.Problems.*;

import dev.architect.model.*;
import java.util.*;

/**
 * Creates an element of a supported kind under {@code ownerId}.
 *
 * <p>{@code properties} uses {@link ElementProperties} names and value types. Names and the
 * references a relationship connects ({@code generalId}, {@code contractId}, {@code clientId},
 * {@code supplierId}, {@code ends[0].typeId}, {@code ends[1].typeId}, {@code sourceId}, {@code
 * targetId}, {@code additionId}, {@code extendedCaseId}, {@code importedPackageId}, {@code
 * mergedPackageId}, {@code deployedArtifactId}, {@code utilizedElementId}) and an application's
 * {@code stereotypeId} are required; everything else defaults: visibility {@code public}, flags
 * {@code false}, multiplicity {@code 1}, direction {@code in}, no type, no default value, empty
 * documentation, unnamed relationships and association ends, aggregation {@code none},
 * non-navigable ends, no extension point, an empty extend condition, no metaclasses, no tagged
 * values ({@code values[<tagId>]} sets one), no artifact file name, unnamed control nodes, no
 * partition, no called behavior and no guard; unnamed regions, final states and pseudostates, an
 * initial pseudostate kind, and no state behaviors, trigger or effect; unnamed, untyped lifelines,
 * unnamed synchronous call messages, {@code alt} fragments and operands without a guard. A
 * stereotype application is owned by the stereotyped element. A generalization, interface
 * realization, usage, include, extend, package import, package merge or manifestation is owned by
 * its specific, implementing, using, including, extending, importing, receiving or manifesting
 * element, so {@code ownerId} is its source. A deployment is owned by its target (the node, device
 * or execution environment the artifact is deployed to). A connector is owned by the component
 * whose internal structure it belongs to. Activity nodes, partitions and flows are owned by their
 * activity (a subpartition by its partition). Regions are owned by a state machine or a composite
 * state; vertices and transitions by a region. Lifelines are owned by their interaction; messages
 * and combined fragments by the interaction or an operand, among whose fragments {@code placement}
 * puts them; operands by their combined fragment.
 *
 * @param id the new element's ID, or null to generate one; it is reported by {@link
 *     CommitResult#created()}
 * @param placement position among ordered siblings of the same kind; null means {@link
 *     Placement#END}
 */
public record CreateElement(
    UUID id, ElementKind kind, UUID ownerId, Map<String, Object> properties, Placement placement)
    implements Command {
  private static final UUID PLACEHOLDER = new UUID(0, 0);

  public CreateElement {
    Objects.requireNonNull(kind);
    Objects.requireNonNull(ownerId);
    // Map.copyOf rejects null values, which optional properties may legitimately use.
    properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
  }

  /** A named element (package, class, attribute, …) with default properties. */
  public static CreateElement named(ElementKind kind, UUID ownerId, String name) {
    return new CreateElement(null, kind, ownerId, Map.of("name", name), null);
  }

  @Override
  public void execute(EditContext ctx) {
    if (kind == ElementKind.MODEL)
      throw reject(UNSUPPORTED, "A model has exactly one root; it cannot be created");
    var owner = ctx.requireElement(ownerId);
    var newId = id == null ? ctx.newId() : id;
    if (ctx.inUse(newId)) throw reject(DUPLICATE_ID, "ID " + newId + " is already in use", newId);
    CommandSupport.checkOwner(owner, kind, newId);

    var element = defaults(newId, ctx);
    for (var entry : properties.entrySet()) {
      if (ElementProperties.find(kind, entry.getKey()).isEmpty())
        throw reject(
            UNKNOWN_PROPERTY,
            kind.jsonName()
                + " has no property '"
                + entry.getKey()
                + "'; properties: "
                + ElementProperties.of(kind).stream()
                    .map(ElementProperties.Property::name)
                    .toList(),
            newId);
      try {
        element = ElementProperties.with(element, entry.getKey(), entry.getValue());
      } catch (IllegalArgumentException e) {
        throw reject(INVALID_VALUE, e.getMessage(), newId);
      }
    }
    for (var property : ElementProperties.of(kind))
      if ((property.type() == ElementProperties.Type.NAME
              || property.type() == ElementProperties.Type.REFERENCE)
          && !properties.containsKey(property.name()))
        throw reject(
            MISSING_PROPERTY,
            "Creating a " + kind.jsonName() + " requires '" + property.name() + "'",
            newId);
    if (element instanceof Element.Ordered)
      element =
          ElementProperties.withOrder(
              element,
              CommandSupport.orderKey(
                  ctx, ownerId, kind, placement == null ? Placement.END : placement, newId));
    else CommandSupport.requireEndPlacement(element, placement);
    CommandSupport.checkReferences(ctx, element);
    ctx.put(element);
    ctx.created(newId);
  }

  /** The element with default values; required names and references hold placeholders. */
  private Element defaults(UUID newId, EditContext ctx) {
    var pub = Visibility.PUBLIC;
    var none = Extensions.NONE;
    var order = OrderKey.between(null, null);
    return switch (kind) {
      case MODEL -> throw new IllegalStateException();
      case PACKAGE -> new UmlPackage(newId, ownerId, "?", pub, "", none);
      case CLASS -> new UmlClass(newId, ownerId, "?", pub, false, "", none);
      case INTERFACE -> new UmlInterface(newId, ownerId, "?", pub, "", none);
      case PRIMITIVE_TYPE -> new UmlPrimitiveType(newId, ownerId, "?", pub, "", none);
      case COMPONENT -> new UmlComponent(newId, ownerId, "?", pub, false, "", none);
      case ATTRIBUTE ->
          new UmlAttribute(
              newId, ownerId, order, "?", pub, null, Multiplicity.ONE, false, null, "", none);
      case OPERATION ->
          new UmlOperation(newId, ownerId, order, "?", pub, null, false, false, "", none);
      case PARAMETER ->
          new UmlParameter(
              newId, ownerId, order, "?", ParameterDirection.IN, null, Multiplicity.ONE, "", none);
      case PORT -> new UmlPort(newId, ownerId, "?", pub, null, Multiplicity.ONE, "", none);
      case GENERALIZATION -> new Generalization(newId, ownerId, PLACEHOLDER, "", none);
      case INTERFACE_REALIZATION -> new InterfaceRealization(newId, ownerId, PLACEHOLDER, "", none);
      case DEPENDENCY -> new Dependency(newId, ownerId, "", PLACEHOLDER, PLACEHOLDER, "", none);
      case ASSOCIATION ->
          new Association(
              newId, ownerId, "", List.of(end(ctx.newId()), end(ctx.newId())), "", none);
      case USAGE -> new Usage(newId, ownerId, PLACEHOLDER, "", none);
      case CONNECTOR -> new Connector(newId, ownerId, "", PLACEHOLDER, PLACEHOLDER, "", none);
      case ACTOR -> new UmlActor(newId, ownerId, "?", pub, false, "", none);
      case USE_CASE -> new UmlUseCase(newId, ownerId, "?", pub, false, "", none);
      case EXTENSION_POINT -> new ExtensionPoint(newId, ownerId, "?", "", none);
      case INCLUDE -> new Include(newId, ownerId, PLACEHOLDER, "", none);
      case EXTEND -> new Extend(newId, ownerId, PLACEHOLDER, null, "", "", none);
      case PROFILE -> new UmlProfile(newId, ownerId, "?", pub, "", none);
      case STEREOTYPE -> new UmlStereotype(newId, ownerId, "?", Set.of(), "", none);
      case STEREOTYPE_APPLICATION ->
          new StereotypeApplication(newId, ownerId, PLACEHOLDER, Map.of(), "", none);
      case PACKAGE_IMPORT -> new PackageImport(newId, ownerId, PLACEHOLDER, pub, "", none);
      case PACKAGE_MERGE -> new PackageMerge(newId, ownerId, PLACEHOLDER, "", none);
      case NODE -> new UmlNode(newId, ownerId, "?", pub, false, "", none);
      case DEVICE -> new UmlDevice(newId, ownerId, "?", pub, false, "", none);
      case EXECUTION_ENVIRONMENT ->
          new UmlExecutionEnvironment(newId, ownerId, "?", pub, false, "", none);
      case ARTIFACT -> new UmlArtifact(newId, ownerId, "?", pub, "", "", none);
      case DEPLOYMENT -> new Deployment(newId, ownerId, PLACEHOLDER, "", none);
      case MANIFESTATION -> new Manifestation(newId, ownerId, PLACEHOLDER, "", none);
      case COMMUNICATION_PATH ->
          new CommunicationPath(newId, ownerId, "", PLACEHOLDER, PLACEHOLDER, "", none);
      case ACTIVITY -> new UmlActivity(newId, ownerId, "?", pub, "", none);
      case ACTIVITY_PARTITION -> new ActivityPartition(newId, ownerId, "?", "", none);
      case OPAQUE_ACTION -> new OpaqueAction(newId, ownerId, "?", null, "", none);
      case CALL_BEHAVIOR_ACTION ->
          new CallBehaviorAction(newId, ownerId, "?", null, null, "", none);
      case INITIAL_NODE,
          ACTIVITY_FINAL_NODE,
          FLOW_FINAL_NODE,
          DECISION_NODE,
          MERGE_NODE,
          FORK_NODE,
          JOIN_NODE ->
          new ControlNode(newId, kind, ownerId, "", null, "", none);
      case CENTRAL_BUFFER_NODE, DATA_STORE_NODE ->
          new ObjectNode(newId, kind, ownerId, "?", null, null, "", none);
      case CONTROL_FLOW, OBJECT_FLOW ->
          new ActivityEdge(newId, kind, ownerId, "", PLACEHOLDER, PLACEHOLDER, "", "", none);
      case STATE_MACHINE -> new UmlStateMachine(newId, ownerId, "?", pub, "", none);
      case REGION -> new Region(newId, ownerId, "", "", none);
      case STATE -> new UmlState(newId, ownerId, "?", "", "", "", "", none);
      case FINAL_STATE -> new FinalState(newId, ownerId, "", "", none);
      case PSEUDOSTATE -> new Pseudostate(newId, ownerId, "", PseudostateKind.INITIAL, "", none);
      case TRANSITION ->
          new Transition(newId, ownerId, "", PLACEHOLDER, PLACEHOLDER, "", "", "", "", none);
      case INTERACTION -> new UmlInteraction(newId, ownerId, "?", pub, "", none);
      case LIFELINE -> new Lifeline(newId, ownerId, "", null, "", none);
      case MESSAGE ->
          new Message(
              newId,
              ownerId,
              order,
              "",
              MessageSort.SYNCH_CALL,
              PLACEHOLDER,
              PLACEHOLDER,
              "",
              none);
      case COMBINED_FRAGMENT ->
          new CombinedFragment(newId, ownerId, order, InteractionOperator.ALT, "", none);
      case INTERACTION_OPERAND -> new InteractionOperand(newId, ownerId, order, "", "", none);
    };
  }

  private static AssociationEnd end(UUID id) {
    return new AssociationEnd(id, PLACEHOLDER, "", Multiplicity.ONE, Aggregation.NONE, false);
  }

  @Override
  public String label() {
    var name = properties.get("name");
    return "Create "
        + kind.jsonName()
        + (name instanceof String s && !s.isEmpty() ? " '" + s + "'" : "");
  }
}
