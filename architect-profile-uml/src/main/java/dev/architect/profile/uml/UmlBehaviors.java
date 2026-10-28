package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.Many;
import dev.architect.model.generic.Value.Text;
import java.util.*;

/**
 * The queries of UML's common behavior (clause 13) on generic items: the context of a behavior, its
 * parameters, the methods of behavioral features, and the UML text of behaviors and triggers.
 * Behaviors, events and triggers are items: a state owns its entry, do and exit behaviors, a
 * transition its triggers and effect, a package its events (step 8 decisions in
 * profile-milestone-4.md).
 */
public final class UmlBehaviors {
  private final Uml uml;
  private final UmlClassification classification;

  private UmlBehaviors(Uml uml) {
    this.uml = uml;
    this.classification = UmlClassification.of(uml);
  }

  public static UmlBehaviors of(Uml uml) {
    return new UmlBehaviors(uml);
  }

  // ---------------------------------------------------------------- behaviors

  /**
   * {@code Behavior::behavioredClassifier(from)}: {@code from} when it is a behaviored classifier,
   * else the nearest one owning it; null when there is none.
   */
  public Item behavioredClassifier(Item from) {
    var seen = new HashSet<UUID>();
    for (var e = from; e != null && seen.add(e.id()); e = uml.owner(e))
      if (uml.is(e, "BehavioredClassifier")) return e;
    return null;
  }

  /**
   * {@code Behavior::context}: none for a nested classifier of a class; else the nearest behaviored
   * classifier owning the behavior, or that classifier's own context when it is a behavior that has
   * one (the class whose state machine owns a state's entry behavior).
   */
  public Item context(Item behavior) {
    var owner = uml.owner(behavior);
    if (owner == null
        || uml.is(owner, "Class") && "nestedClassifiers".equals(uml.env.ownerRole(owner, behavior)))
      return null;
    var b = behavioredClassifier(owner);
    if (b != null && uml.is(b, "Behavior")) {
      var context = context(b);
      if (context != null) return context;
    }
    return b;
  }

  /** {@code Behavior::inputParameters()}: in and inout parameters, in order. */
  public List<Item> inputParameters(Item behavior) {
    return classification.inputParameters(behavior);
  }

  /** {@code Behavior::outputParameters()}: out, inout and return parameters, in order. */
  public List<Item> outputParameters(Item behavior) {
    return classification.outputParameters(behavior);
  }

  /** {@code BehavioralFeature::method}: the behaviors whose specification is the feature. */
  public List<UUID> methods(UUID feature) {
    return uml.referrers(feature, "specification").stream()
        .filter(b -> uml.is(b, "Behavior"))
        .map(Item::id)
        .sorted()
        .toList();
  }

  /**
   * {@code OpaqueExpression::result()}: the return parameter of the expression's behavior, else its
   * first parameter; null without a behavior.
   */
  public Item result(Item expression) {
    var behavior = uml.follow(expression, "behavior");
    if (behavior == null) return null;
    var parameters = classification.parameters(behavior);
    var result = classification.returnResult(behavior);
    return result != null ? result : parameters.isEmpty() ? null : parameters.getFirst();
  }

  /**
   * {@code FunctionBehavior::hasAllDataTypeAttributes(d)}: every attribute of the data type, its
   * attributes' types included, is typed by a data type.
   */
  public boolean hasAllDataTypeAttributes(UUID dataType) {
    return hasAllDataTypeAttributes(dataType, new HashSet<>());
  }

  private boolean hasAllDataTypeAttributes(UUID type, Set<UUID> seen) {
    if (!seen.add(type)) return true;
    for (var attribute : uml.features(type)) {
      var t = ref(attribute, "type");
      if (t == null || !uml.is(t, "DataType") || !hasAllDataTypeAttributes(t, seen)) return false;
    }
    return true;
  }

  // ---------------------------------------------------------------- notation

  /**
   * The text of a behavior where UML writes a behavior expression ({@code entry / text}, {@code /
   * effect}): an opaque behavior's first body, else its name.
   */
  public String text(Item behavior) {
    if (behavior == null) return "";
    if (uml.is(behavior, "OpaqueBehavior")
        && behavior.values().get("body") instanceof Many m
        && !m.values().isEmpty()
        && m.values().getFirst() instanceof Text t
        && !t.value().isEmpty()) return t.value();
    return Uml.text(behavior, "name");
  }

  /**
   * A trigger as UML writes it on a transition: the signal or operation name of a message event,
   * {@code when e} for a change event, {@code after t} or {@code at t} for a time event, {@code
   * all} for any receive event; the trigger's name without an event.
   */
  public String trigger(Item trigger) {
    var event = uml.follow(trigger, "event");
    if (event == null) return Uml.text(trigger, "name");
    return switch (kind(event)) {
      case "SignalEvent" -> name(event, "signal");
      case "CallEvent" -> name(event, "operation");
      case "AnyReceiveEvent" -> "all";
      case "ChangeEvent" -> "when " + UmlValues.notation(uml, uml.part(event, "changeExpression"));
      case "TimeEvent" ->
          (bool(event, "isRelative") ? "after " : "at ")
              + UmlValues.notation(uml, uml.part(event, "when"));
      default -> Uml.text(event, "name");
    };
  }

  private String name(Item event, String key) {
    var target = ref(event, key);
    return target == null ? Uml.text(event, "name") : uml.name(target);
  }
}
