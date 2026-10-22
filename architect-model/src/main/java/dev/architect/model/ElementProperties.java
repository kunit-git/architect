package dev.architect.model;

import static dev.architect.model.ElementKind.*;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Named, typed access to the editable properties of the immutable element records. Property names
 * equal the persisted field names; association ends are addressed as {@code ends[0].name} and so
 * on. Identity ({@code id}, {@code kind}), ownership ({@code ownerId}), order keys and extensions
 * are not properties: they change only through dedicated operations.
 *
 * <p>{@link #with} validates the value's Java type and the format's value rules (names, text) so
 * that an accepted edit always encodes; it does not check references, which need the model.
 */
public final class ElementProperties {
  /** Value types; the Java class of accepted values is given in each constant's comment. */
  public enum Type {
    /** String: non-blank name. */
    NAME(String.class, false),
    /** String: empty (unnamed) or a name. */
    OPTIONAL_NAME(String.class, false),
    /** String: text without CR or NUL. */
    TEXT(String.class, false),
    /** String or null: text without CR or NUL, or absent. */
    TEXT_OR_NULL(String.class, true),
    /** Boolean. */
    BOOLEAN(Boolean.class, false),
    /** {@link Visibility}. */
    VISIBILITY(Visibility.class, false),
    /** {@link Multiplicity}. */
    MULTIPLICITY(Multiplicity.class, false),
    /** {@link ParameterDirection}. */
    DIRECTION(ParameterDirection.class, false),
    /** {@link Aggregation}. */
    AGGREGATION(Aggregation.class, false),
    /** UUID of another element. */
    REFERENCE(UUID.class, false),
    /** UUID of another element, or null (for example an untyped attribute). */
    REFERENCE_OR_NULL(UUID.class, true);

    private final Class<?> javaType;
    private final boolean nullable;

    Type(Class<?> javaType, boolean nullable) {
      this.javaType = javaType;
      this.nullable = nullable;
    }

    public Class<?> javaType() {
      return javaType;
    }

    public boolean nullable() {
      return nullable;
    }

    public boolean isReference() {
      return this == REFERENCE || this == REFERENCE_OR_NULL;
    }
  }

  public record Property(String name, Type type) {}

  private static final Map<ElementKind, List<Property>> PROPERTIES =
      new EnumMap<>(ElementKind.class);

  static {
    var name = p("name", Type.NAME);
    var optionalName = p("name", Type.OPTIONAL_NAME);
    var visibility = p("visibility", Type.VISIBILITY);
    var isAbstract = p("isAbstract", Type.BOOLEAN);
    var isStatic = p("isStatic", Type.BOOLEAN);
    var multiplicity = p("multiplicity", Type.MULTIPLICITY);
    var typeId = p("typeId", Type.REFERENCE_OR_NULL);
    var doc = p("documentation", Type.TEXT);
    PROPERTIES.put(MODEL, List.of(name, doc));
    PROPERTIES.put(PACKAGE, List.of(name, visibility, doc));
    PROPERTIES.put(CLASS, List.of(name, visibility, isAbstract, doc));
    PROPERTIES.put(INTERFACE, List.of(name, visibility, doc));
    PROPERTIES.put(PRIMITIVE_TYPE, List.of(name, visibility, doc));
    PROPERTIES.put(COMPONENT, List.of(name, visibility, isAbstract, doc));
    PROPERTIES.put(
        ATTRIBUTE,
        List.of(
            name,
            visibility,
            typeId,
            multiplicity,
            isStatic,
            p("defaultValue", Type.TEXT_OR_NULL),
            doc));
    PROPERTIES.put(
        OPERATION,
        List.of(
            name,
            visibility,
            p("returnTypeId", Type.REFERENCE_OR_NULL),
            isAbstract,
            isStatic,
            doc));
    PROPERTIES.put(
        PARAMETER, List.of(name, p("direction", Type.DIRECTION), typeId, multiplicity, doc));
    PROPERTIES.put(PORT, List.of(name, visibility, typeId, multiplicity, doc));
    PROPERTIES.put(GENERALIZATION, List.of(p("generalId", Type.REFERENCE), doc));
    PROPERTIES.put(INTERFACE_REALIZATION, List.of(p("contractId", Type.REFERENCE), doc));
    PROPERTIES.put(
        DEPENDENCY,
        List.of(optionalName, p("clientId", Type.REFERENCE), p("supplierId", Type.REFERENCE), doc));
    var association = new ArrayList<Property>();
    association.add(optionalName);
    for (int i = 0; i < 2; i++) {
      var prefix = "ends[" + i + "].";
      association.add(p(prefix + "typeId", Type.REFERENCE));
      association.add(p(prefix + "name", Type.OPTIONAL_NAME));
      association.add(p(prefix + "multiplicity", Type.MULTIPLICITY));
      association.add(p(prefix + "aggregation", Type.AGGREGATION));
      association.add(p(prefix + "navigable", Type.BOOLEAN));
    }
    association.add(doc);
    PROPERTIES.put(ASSOCIATION, List.copyOf(association));
    PROPERTIES.put(USAGE, List.of(p("supplierId", Type.REFERENCE), doc));
    PROPERTIES.put(
        CONNECTOR,
        List.of(optionalName, p("sourceId", Type.REFERENCE), p("targetId", Type.REFERENCE), doc));
  }

  private static Property p(String name, Type type) {
    return new Property(name, type);
  }

  private ElementProperties() {}

  /** Editable properties of a kind, in schema order. */
  public static List<Property> of(ElementKind kind) {
    return PROPERTIES.get(kind);
  }

  public static Optional<Property> find(ElementKind kind, String name) {
    return PROPERTIES.get(kind).stream().filter(p -> p.name().equals(name)).findFirst();
  }

  private static Property require(ElementKind kind, String name) {
    return find(kind, name)
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    kind.jsonName() + " has no editable property '" + name + "'"));
  }

  /** The current value of a property. */
  public static Object get(Element e, String property) {
    require(e.kind(), property);
    if (property.startsWith("ends[")) {
      var end = ((Association) e).ends().get(endIndex(property));
      return component(end, property.substring(property.indexOf('.') + 1));
    }
    return component(e, property);
  }

  /** A copy with one property changed, after checking the value's type and value rules. */
  public static Element with(Element e, String property, Object value) {
    var descriptor = require(e.kind(), property);
    check(descriptor, value);
    if (property.startsWith("ends[")) {
      var a = (Association) e;
      int index = endIndex(property);
      var ends = new ArrayList<>(a.ends());
      ends.set(index, copy(ends.get(index), property.substring(property.indexOf('.') + 1), value));
      return copy(a, "ends", List.copyOf(ends));
    }
    return copy(e, property, value);
  }

  /** Checks a value against a property type; throws IllegalArgumentException if invalid. */
  public static void check(Property property, Object value) {
    var type = property.type();
    if (value == null) {
      if (!type.nullable())
        throw new IllegalArgumentException("Property '" + property.name() + "' requires a value");
      return;
    }
    if (!type.javaType().isInstance(value))
      throw new IllegalArgumentException(
          "Property '"
              + property.name()
              + "' requires a "
              + type.javaType().getSimpleName()
              + ", not "
              + value.getClass().getSimpleName());
    try {
      switch (type) {
        case NAME -> UmlRules.checkName((String) value);
        case OPTIONAL_NAME -> UmlRules.checkOptionalName((String) value);
        case TEXT, TEXT_OR_NULL -> UmlRules.checkText((String) value);
        default -> {}
      }
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException(
          "Property '" + property.name() + "': " + ex.getMessage(), ex);
    }
  }

  // Structural changes that are not properties. They do not check validity.

  public static Element withId(Element e, UUID id) {
    return copy(e, "id", Objects.requireNonNull(id));
  }

  public static Element withOwner(Element e, UUID ownerId) {
    if (e instanceof UmlModel) throw new IllegalArgumentException("The model root has no owner");
    return copy(e, "ownerId", Objects.requireNonNull(ownerId));
  }

  public static Element withOrder(Element e, OrderKey order) {
    if (!(e instanceof Element.Ordered))
      throw new IllegalArgumentException(e.kind().jsonName() + " has no order key");
    return copy(e, "order", Objects.requireNonNull(order));
  }

  public static Element withExtensions(Element e, Extensions extensions) {
    return copy(e, "extensions", Objects.requireNonNull(extensions));
  }

  /** A copy whose association ends have the given IDs (in end order). */
  public static Association withEndIds(Association a, UUID end0, UUID end1) {
    var ends = List.of(copy(a.ends().get(0), "id", end0), copy(a.ends().get(1), "id", end1));
    return copy(a, "ends", ends);
  }

  /** Replaces one component, without validation beyond the record's own constructor checks. */
  static Element unchecked(Element e, String component, Object value) {
    return copy(e, component, value);
  }

  private static int endIndex(String property) {
    return property.charAt(5) - '0';
  }

  // Generic record access: element records and association ends are plain records whose
  // component names equal the persisted field names.

  private record Shape(RecordComponent[] components, Constructor<?> constructor) {}

  private static final Map<Class<?>, Shape> SHAPES = new ConcurrentHashMap<>();

  private static Shape shape(Class<?> type) {
    return SHAPES.computeIfAbsent(
        type,
        t -> {
          var components = t.getRecordComponents();
          try {
            return new Shape(
                components,
                t.getDeclaredConstructor(
                    Arrays.stream(components)
                        .map(RecordComponent::getType)
                        .toArray(Class<?>[]::new)));
          } catch (NoSuchMethodException ex) {
            throw new IllegalStateException(ex);
          }
        });
  }

  private static Object component(Object r, String name) {
    for (var c : shape(r.getClass()).components())
      if (c.getName().equals(name)) return invoke(() -> c.getAccessor().invoke(r));
    throw new IllegalArgumentException(r.getClass().getSimpleName() + " has no " + name);
  }

  @SuppressWarnings("unchecked")
  private static <T> T copy(T r, String name, Object value) {
    var shape = shape(r.getClass());
    var args = new Object[shape.components().length];
    boolean found = false;
    for (int i = 0; i < args.length; i++) {
      var c = shape.components()[i];
      if (c.getName().equals(name)) {
        args[i] = value;
        found = true;
      } else {
        args[i] = invoke(() -> c.getAccessor().invoke(r));
      }
    }
    if (!found)
      throw new IllegalArgumentException(r.getClass().getSimpleName() + " has no " + name);
    return (T) invoke(() -> shape.constructor().newInstance(args));
  }

  private interface Reflective {
    Object run() throws ReflectiveOperationException;
  }

  private static Object invoke(Reflective action) {
    try {
      return action.run();
    } catch (InvocationTargetException ex) {
      if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
      throw new IllegalStateException(ex.getCause());
    } catch (ReflectiveOperationException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
