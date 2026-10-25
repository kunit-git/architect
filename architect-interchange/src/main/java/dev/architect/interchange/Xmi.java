package dev.architect.interchange;

import static dev.architect.model.ElementKind.*;

import dev.architect.model.*;
import java.util.*;

/** The XMI dialect Architect reads and writes: OMG XMI 2.5.1 of UML 2.5.1 (ADR 0008 §6). */
public final class Xmi {
  public static final String XMI_NS = "http://www.omg.org/spec/XMI/20131001";
  public static final String UML_NS = "http://www.omg.org/spec/UML/20161101";

  /** Where the metaclasses extended by stereotypes are referenced. */
  public static final String UML_METAMODEL = UML_NS + "/UML.xmi";

  /** The namespace of a profile without its own {@code URI}: this prefix, then its XMI ID. */
  public static final String PROFILE_NS_PREFIX = "http://architect.dev/xmi/profiles/";

  /** The {@code extender} of the {@code xmi:Extension} holding Architect's own extension values. */
  public static final String EXTENDER = "Architect";

  /** Earlier OMG XMI namespaces, read on a best-effort basis (no fixture covers them). */
  static final Set<String> OTHER_XMI_NS =
      Set.of(
          "http://www.omg.org/spec/XMI/20110701",
          "http://www.omg.org/spec/XMI/20100901",
          "http://schema.omg.org/spec/XMI/2.1");

  /** Earlier OMG UML namespaces, read on a best-effort basis (no fixture covers them). */
  static final Set<String> OTHER_UML_NS =
      Set.of(
          "http://www.omg.org/spec/UML/20131001",
          "http://www.omg.org/spec/UML/20110701",
          "http://www.omg.org/spec/UML/20100901",
          "http://www.omg.org/spec/UML/20090901",
          "http://schema.omg.org/spec/UML/2.1",
          "http://schema.omg.org/spec/UML/2.1.1",
          "http://schema.omg.org/spec/UML/2.2");

  /** The UML primitive types of the standard library, referenced by {@code href}. */
  static final Set<String> STANDARD_PRIMITIVES =
      Set.of("Boolean", "Integer", "Real", "String", "UnlimitedNatural");

  private Xmi() {}

  static boolean isXmi(String namespace) {
    return namespace != null && (XMI_NS.equals(namespace) || OTHER_XMI_NS.contains(namespace));
  }

  static boolean isUml(String namespace) {
    return namespace != null && (UML_NS.equals(namespace) || OTHER_UML_NS.contains(namespace));
  }

  /**
   * The UML metaclass of a native kind: its own name, except attributes, which are properties, and
   * links, which are instance specifications classified by their association (ADR 0008 §13).
   */
  public static String metaclass(ElementKind kind) {
    return switch (kind) {
      case ATTRIBUTE -> "Property";
      case LINK -> "InstanceSpecification";
      default -> kind.jsonName();
    };
  }

  /** The native kind of a concrete UML metaclass, if the subset has one. */
  static Optional<ElementKind> kindOf(String metaclass) {
    if (metaclass.equals("Property")) return Optional.of(ATTRIBUTE);
    for (var kind : ElementKind.values())
      if (kind.jsonName().equals(metaclass) && kind != STEREOTYPE_APPLICATION && kind != LINK)
        return Optional.of(kind);
    return Optional.empty();
  }

  /**
   * The native kinds an abstract UML metaclass extended by a stereotype stands for, for the
   * abstract metaclasses profiles commonly extend; empty for any other name.
   */
  static Set<ElementKind> abstractMetaclass(String metaclass) {
    var kinds = EnumSet.noneOf(ElementKind.class);
    switch (metaclass) {
      case "Element" -> kinds.addAll(UmlRules.STEREOTYPABLE);
      case "NamedElement" ->
          UmlRules.STEREOTYPABLE.stream().filter(UmlRules::hasName).forEach(kinds::add);
      case "InstanceSpecification" -> kinds.addAll(EnumSet.of(INSTANCE_SPECIFICATION, LINK));
      case "Classifier" -> {
        kinds.addAll(UmlRules.CLASSIFIERS);
        kinds.addAll(EnumSet.of(PRIMITIVE_TYPE, DATA_TYPE, ACTIVITY, STATE_MACHINE, INTERACTION));
      }
      case "Relationship", "DirectedRelationship" ->
          UmlRules.STEREOTYPABLE.stream()
              .filter(
                  k ->
                      k.isRelationship()
                          && k != CONTROL_FLOW
                          && k != OBJECT_FLOW
                          && k != TRANSITION
                          && k != MESSAGE
                          && k != CONNECTOR)
              .forEach(kinds::add);
      case "Behavior" -> kinds.addAll(EnumSet.of(ACTIVITY, STATE_MACHINE, INTERACTION));
      case "ActivityNode" -> kinds.addAll(UmlRules.ACTIVITY_NODES);
      case "Action" -> kinds.addAll(UmlRules.ACTIONS);
      case "ControlNode" -> kinds.addAll(UmlRules.CONTROL_NODES);
      case "ObjectNode" -> kinds.addAll(UmlRules.OBJECT_NODES);
      case "ActivityEdge" -> kinds.addAll(EnumSet.of(CONTROL_FLOW, OBJECT_FLOW));
      case "Vertex" -> kinds.addAll(UmlRules.VERTICES);
      case "Dependency" -> kinds.addAll(EnumSet.of(DEPENDENCY, USAGE, INTERFACE_REALIZATION));
      default -> {}
    }
    return kinds;
  }

  /**
   * An injective XML name encoding: unsafe characters become {@code _x<hex>_}; literal {@code _x}
   * prefixes are escaped too. Profile prefixes, stereotype element names and tag attribute names
   * use this encoding and are matched the same way on import. Original UML names remain in the
   * profile definitions.
   */
  public static String ncName(String value) {
    if (value.isEmpty()) return "_xempty_";
    var out = new StringBuilder();
    for (int offset = 0; offset < value.length(); ) {
      int c = value.codePointAt(offset);
      boolean valid =
          Character.isLetter(c)
              || c == '_'
              || (offset > 0 && (Character.isDigit(c) || c == '-' || c == '.'));
      // Escape the escape prefix too, so distinct names never acquire the same XML name.
      if (c == '_' && value.startsWith("_x", offset)) valid = false;
      if (valid) out.appendCodePoint(c);
      else out.append("_x").append(Integer.toHexString(c)).append('_');
      offset += Character.charCount(c);
    }
    return out.toString();
  }
}
