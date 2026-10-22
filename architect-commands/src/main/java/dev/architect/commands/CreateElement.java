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
 * targetId}) are required; everything else defaults: visibility {@code public}, flags {@code
 * false}, multiplicity {@code 1}, direction {@code in}, no type, no default value, empty
 * documentation, unnamed relationships and association ends, aggregation {@code none},
 * non-navigable ends. A generalization, interface realization or usage is owned by its specific,
 * implementing or using classifier, so {@code ownerId} is its source. A connector is owned by the
 * component whose internal structure it belongs to.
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
