package dev.architect.profile.uml;

import dev.architect.profiles.FormPresentation;
import dev.architect.profiles.PropertyDescriptor;
import java.util.Set;

/** Human-facing UML guidance, kept outside the model's pinned language definition. */
final class UmlFormPresentation implements FormPresentation {
  private static final Set<String> COMMON =
      Set.of(
          "name",
          "documentation",
          "visibility",
          "isAbstract",
          "type",
          "multiplicity",
          "aggregation",
          "isStatic",
          "isReadOnly",
          "direction",
          "value",
          "body",
          "language",
          "source",
          "target",
          "general",
          "specific",
          "client",
          "supplier",
          "guard",
          "effect",
          "trigger",
          "kind",
          "messageSort",
          "argument",
          "operand",
          "defaultValue");

  @Override
  public Guidance describe(PropertyDescriptor p) {
    var description =
        switch (p.key()) {
          case "name" -> "The element's name in the model and diagrams.";
          case "documentation" ->
              "Explain this element's purpose, responsibilities and design decisions.";
          case "visibility" ->
              "Who may access this element: public, protected, package or private. This models access; it does not change file permissions.";
          case "qualifiedName" ->
              "The element's full name, including its containing packages and elements.";
          case "isLeaf" ->
              "Prevents this element from being redefined in a specialization, like a final method. It does not mean the element has no children. To prevent subclasses, use Final specialization.";
          case "isAbstract" ->
              "Requires a concrete specialization or implementation. An abstract class cannot be instantiated directly; an abstract operation needs an implementation.";
          case "isFinalSpecialization" ->
              "Prevents further specialization of this type, such as creating subclasses of a final class.";
          case "isActive" ->
              "Instances have their own execution activity. This models active objects; it does not enable or disable the element.";
          case "redefinedClassifier" ->
              "Classifiers that this classifier explicitly redefines in a specialized context. This is different from ordinary inheritance.";
          case "representation" ->
              "A collaboration use that describes how this classifier's internal roles work together.";
          case "classifierBehavior" ->
              "The behavior that describes how instances of this classifier act over their lifetime.";
          case "superClass" ->
              "The classes inherited through this class's generalization relationships.";
          case "part" ->
              "Attributes with composite ownership that make up this classifier's internal parts.";
          case "role" ->
              "Connectable elements, such as attributes and ports, that play roles inside this classifier.";
          case "keywords" -> "Keywords supplied by the stereotypes applied to this element.";
          case "taggedValues" -> "Additional property values supplied by applied stereotypes.";
          case "icon" -> "The icon supplied by an applied stereotype.";
          case "templateParameters" ->
              "Formal parameters that make this element a reusable template, similar to generic type parameters.";
          case "bindings" ->
              "Uses of templates with actual values substituted for their formal parameters.";
          case "type" ->
              "The model type of this element's values. For an operation, this is its return type, taken from its return parameter.";
          case "multiplicity" ->
              "How many values are allowed: 1 means exactly one, 0..1 means optional, and * means any number.";
          case "isStatic" ->
              "Belongs to the classifier itself rather than to each individual instance.";
          case "isReadOnly" ->
              "The modeled value cannot be changed after initialization. This does not lock editing in Architect.";
          case "isDerived" ->
              "The modeled value is calculated from other information rather than stored independently.";
          case "isDerivedUnion" ->
              "This derived property's values are the union of the properties that subset it.";
          case "isID" ->
              "This property contributes to identifying an instance of its owning classifier.";
          case "aggregation" ->
              "The whole-part relationship: none, shared aggregation, or composite ownership with exclusive ownership of parts.";
          case "redefinedProperty" ->
              "Inherited properties that this property refines or replaces in a specialized classifier.";
          case "subsettedProperty" ->
              "Properties whose values must include all values of this property.";
          case "redefinedOperation" ->
              "Inherited operations that this operation redefines, similar to overriding a method.";
          case "isQuery" ->
              "Calling this operation returns information without changing the modeled system's state.";
          case "signature" ->
              "A formatted summary computed from this element's name, type and other properties.";
          case "label" -> "The display label computed for this element.";
          case "isOrdered" -> "The order of values matters when this element has multiple values.";
          case "isUnique" ->
              "Duplicate values are not allowed when this element has multiple values.";
          case "direction" -> "Whether a parameter carries input, output, both, or a return value.";
          case "general" -> "The more general type whose features are inherited.";
          case "specific" -> "The more specialized type that inherits from the general type.";
          case "body" -> "The text or expression defining this element's behavior or value.";
          case "language" -> "The language used to interpret the accompanying body or expression.";
          default -> FormPresentation.defaults(p).description();
        };
    return new Guidance(!COMMON.contains(p.key()), description);
  }
}
