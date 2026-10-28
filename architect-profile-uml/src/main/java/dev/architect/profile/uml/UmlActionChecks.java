package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import java.util.*;

/**
 * The checks of UML actions other than calls, and of conditional, loop and expansion nodes (clause
 * 16), for {@link UmlChecks}. A pin is owned in its action's role; an action's required pins and
 * references may be missing while it is drawn (warnings), while extra or mismatched pins are
 * errors. The end data of a link action are structures, end data {@code i} standing for association
 * end {@code i}.
 */
final class UmlActionChecks {
  private final Uml uml;
  private final UmlActivities activities;
  private final UmlClassification classification;

  private UmlActionChecks(Uml uml) {
    this.uml = uml;
    this.activities = UmlActivities.of(uml);
    this.classification = UmlClassification.of(uml);
  }

  static UmlActionChecks of(Uml uml) {
    return new UmlActionChecks(uml);
  }

  // ---------------------------------------------------------------- what is missing (warnings)

  /** The single pins each kind requires, by role, with the kinds declaring them. */
  private static final List<String[]> REQUIRED_PINS =
      List.of(
          new String[] {"StructuralFeatureAction", "object"},
          new String[] {"ReadStructuralFeatureAction", "result"},
          new String[] {"AddStructuralFeatureValueAction", "value"},
          new String[] {"ReadVariableAction", "result"},
          new String[] {"AddVariableValueAction", "value"},
          new String[] {"ClearAssociationAction", "object"},
          new String[] {"CreateObjectAction", "result"},
          new String[] {"DestroyObjectAction", "target"},
          new String[] {"ReadSelfAction", "result"},
          new String[] {"ReadExtentAction", "result"},
          new String[] {"ReadIsClassifiedObjectAction", "object"},
          new String[] {"ReadIsClassifiedObjectAction", "result"},
          new String[] {"ReclassifyObjectAction", "object"},
          new String[] {"ReduceAction", "collection"},
          new String[] {"ReduceAction", "result"},
          new String[] {"RaiseExceptionAction", "exception"},
          new String[] {"StartClassifierBehaviorAction", "object"},
          new String[] {"StartObjectBehaviorAction", "object"},
          new String[] {"TestIdentityAction", "first"},
          new String[] {"TestIdentityAction", "second"},
          new String[] {"TestIdentityAction", "result"},
          new String[] {"ValueSpecificationAction", "result"},
          new String[] {"UnmarshallAction", "object"},
          new String[] {"SendSignalAction", "target"},
          new String[] {"SendObjectAction", "target"},
          new String[] {"ReadLinkAction", "result"},
          new String[] {"CreateLinkObjectAction", "result"},
          new String[] {"ReadLinkObjectEndAction", "object"},
          new String[] {"ReadLinkObjectEndAction", "result"},
          new String[] {"ReadLinkObjectEndQualifierAction", "object"},
          new String[] {"ReadLinkObjectEndQualifierAction", "result"},
          new String[] {"AcceptCallAction", "returnInformation"},
          new String[] {"ReplyAction", "returnInformation"});

  /** The pins UML requires of an action other than a call that it does not have. */
  List<String> missingPins(Item action) {
    var missing = new ArrayList<String>();
    for (var r : REQUIRED_PINS)
      if (uml.is(action, r[0]) && uml.part(action, r[1]) == null) missing.add("a " + r[1] + " pin");
    if (uml.is(action, "SendObjectAction") && uml.parts(action, "argument").isEmpty())
      missing.add("a request pin");
    if (uml.is(action, "AddStructuralFeatureValueAction"))
      insertAt(action, uml.follow(action, "structuralFeature"), missing);
    if (uml.is(action, "AddVariableValueAction"))
      insertAt(action, uml.follow(action, "variable"), missing);
    if (uml.is(action, "RemoveStructuralFeatureValueAction"))
      removeAt(action, uml.follow(action, "structuralFeature"), missing);
    if (uml.is(action, "RemoveVariableValueAction"))
      removeAt(action, uml.follow(action, "variable"), missing);
    count(missing, "result", uml.parts(action, "result").size(), expectedResults(action));
    if (uml.is(action, "ReplyAction"))
      count(
          missing, "reply value", uml.parts(action, "replyValue").size(), replyParameters(action));
    if (uml.is(action, "SendSignalAction") || uml.is(action, "BroadcastSignalAction"))
      count(missing, "argument", uml.parts(action, "argument").size(), signalAttributes(action));
    if (uml.is(action, "ExpansionRegion") && activities.expansionNodes(action, true).isEmpty())
      missing.add("an input expansion node");
    return missing;
  }

  private void insertAt(Item action, Item feature, List<String> missing) {
    if (feature != null
        && bool(feature, "isOrdered")
        && !bool(action, "isReplaceAll")
        && uml.part(action, "insertAt") == null) missing.add("an insertAt pin");
  }

  private void removeAt(Item action, Item feature, List<String> missing) {
    if (feature == null) return;
    if (positional(action, feature)) {
      if (uml.part(action, "removeAt") == null) missing.add("a removeAt pin");
    } else if (uml.part(action, "value") == null) missing.add("a value pin");
  }

  /**
   * Whether a remove action removes by position: an ordered non-unique feature, duplicates kept.
   */
  private static boolean positional(Item action, Item feature) {
    return bool(feature, "isOrdered")
        && !bool(feature, "isUnique")
        && !bool(action, "isRemoveDuplicates");
  }

  private static void count(List<String> missing, String what, int have, List<Item> expected) {
    if (expected != null && have < expected.size())
      missing.add((expected.size() - have) + " " + what + " pin(s)");
  }

  /**
   * The elements whose kinds and order an accept event or unmarshall action's results follow: the
   * attributes of the unmarshalled type or signal, the in parameters of an accepted call, one for a
   * signal or time event; null when they are not known.
   */
  private List<Item> expectedResults(Item action) {
    if (uml.is(action, "UnmarshallAction")) {
      var type = ref(action, "unmarshallType");
      return type == null ? null : classification.allAttributes(type);
    }
    if (uml.is(action, "AcceptCallAction")) {
      var operation = acceptedOperation(action);
      return operation == null ? null : classification.inputParameters(operation);
    }
    if (!uml.is(action, "AcceptEventAction")) return null;
    var events = triggerEvents(action);
    if (bool(action, "isUnmarshall")) {
      if (events.size() != 1 || !uml.is(events.getFirst(), "SignalEvent")) return null;
      var signal = ref(events.getFirst(), "signal");
      return signal == null ? null : classification.allAttributes(signal);
    }
    if (events.stream().anyMatch(e -> uml.is(e, "SignalEvent") || uml.is(e, "TimeEvent")))
      return List.of(action);
    return null;
  }

  private List<Item> triggerEvents(Item action) {
    var out = new ArrayList<Item>();
    for (var t : uml.parts(action, "trigger")) {
      var event = uml.follow(t, "event");
      if (event != null) out.add(event);
    }
    return out;
  }

  /** The operation of an accept call action's call event trigger, or null. */
  private Item acceptedOperation(Item action) {
    var events = triggerEvents(action);
    if (events.size() != 1 || !uml.is(events.getFirst(), "CallEvent")) return null;
    return uml.follow(events.getFirst(), "operation");
  }

  /** The out parameters of the operation a reply action replies to, or null. */
  private List<Item> replyParameters(Item action) {
    var trigger = uml.follow(action, "replyToCall");
    var event = trigger == null ? null : uml.follow(trigger, "event");
    var operation = uml.is(event, "CallEvent") ? uml.follow(event, "operation") : null;
    return operation == null ? null : classification.outputParameters(operation);
  }

  /** The attributes of the signal a send or broadcast signal action sends, or null. */
  private List<Item> signalAttributes(Item action) {
    var signal = ref(action, "signal");
    return signal == null ? null : classification.allAttributes(signal);
  }

  /** The references an action or clause requires that it does not name. */
  private static final List<String[]> REQUIRED_REFERENCES =
      List.of(
          new String[] {"StructuralFeatureAction", "structuralFeature", "structural feature"},
          new String[] {"VariableAction", "variable", "variable"},
          new String[] {"LinkAction", "association", "association"},
          new String[] {"ClearAssociationAction", "association", "association"},
          new String[] {"ReadLinkObjectEndAction", "association", "association"},
          new String[] {"ReadLinkObjectEndAction", "end", "end"},
          new String[] {"ReadLinkObjectEndQualifierAction", "qualifier", "qualifier"},
          new String[] {"CreateObjectAction", "classifier", "classifier"},
          new String[] {"ReadExtentAction", "classifier", "classifier"},
          new String[] {"ReadIsClassifiedObjectAction", "classifier", "classifier"},
          new String[] {"SendSignalAction", "signal", "signal"},
          new String[] {"BroadcastSignalAction", "signal", "signal"},
          new String[] {"UnmarshallAction", "unmarshallType", "unmarshall type"},
          new String[] {"ReduceAction", "reducer", "reducer"},
          new String[] {"ReplyAction", "replyToCall", "call trigger to reply to"},
          new String[] {"Clause", "test", "test node"},
          new String[] {"Clause", "decider", "decider pin"},
          new String[] {"LoopNode", "test", "test node"},
          new String[] {"LoopNode", "decider", "decider pin"});

  /** {@code ACTION_REFERENCE_MISSING}. */
  void missingReferences(Item item, UmlChecks.Out out) {
    var missing = new ArrayList<String>();
    for (var r : REQUIRED_REFERENCES)
      if (uml.is(item, r[0]) && !present(item, r[1])) missing.add("a " + r[2]);
    if (uml.is(item, "LinkAction")) {
      int ends = ends(item).size();
      int data = endData(item).size();
      if (data < ends) missing.add("end data for each end of its association");
    }
    if (missing.isEmpty()) return;
    var name = text(item, "name");
    out.add(
        "",
        (name.isEmpty() ? "the clause" : "'" + name + "'")
            + " does not name "
            + String.join(" or ", missing));
  }

  private static boolean present(Item item, String key) {
    var v = item.values().get(key);
    return v != null && !(v instanceof Many m && m.values().isEmpty());
  }

  // ---------------------------------------------------------------- pins (errors)

  /** {@code ACTION_PIN_MISMATCH}: the types, multiplicities and numbers of an action's pins. */
  void pinMismatch(Item action, UmlChecks.Out out) {
    if (uml.is(action, "StructuralFeatureAction")) structuralFeaturePins(action, out);
    if (uml.is(action, "VariableAction")) variablePins(action, out);
    if (uml.is(action, "ClearAssociationAction")) {
      var object = one(action, "object", out);
      var type = object == null ? null : ref(object, "type");
      var association = uml.follow(action, "association");
      if (type != null
          && association != null
          && ends(action).stream()
              .noneMatch(e -> e.type() != null && classification.conformsTo(type, e.type())))
        out.add("object", "the object pin's type is not the type of an end of the association");
    }
    if (uml.is(action, "CreateObjectAction")) {
      one(action, "result", out);
      typed(action, "result", ref(action, "classifier"), "its classifier", out);
    }
    if (uml.is(action, "DestroyObjectAction")) untyped(action, one(action, "target", out), out);
    if (uml.is(action, "ReadSelfAction")) {
      one(action, "result", out);
      var context = activities.context(action);
      if (context != null) typed(action, "result", context.id(), "its context", out);
    }
    if (uml.is(action, "ReadExtentAction")) {
      typed(action, "result", ref(action, "classifier"), "its classifier", out);
      var result = uml.part(action, "result");
      if (result != null && !UmlClassification.is(result, 0, -1))
        out.add("result", "the result pin must have multiplicity 0..*", result.id());
    }
    if (uml.is(action, "ReadIsClassifiedObjectAction")) {
      untyped(action, one(action, "object", out), out);
      one(action, "result", out);
      booleanPin(action, "result", out);
    }
    if (uml.is(action, "ReclassifyObjectAction")) untyped(action, one(action, "object", out), out);
    if (uml.is(action, "StartClassifierBehaviorAction")) {
      var object = one(action, "object", out);
      var type = object == null ? null : uml.item(ref(object, "type")).orElse(null);
      if (type != null && uml.follow(type, "classifierBehavior") == null)
        out.add("object", "the object pin's type has no classifier behavior", type.id());
    }
    if (uml.is(action, "StartObjectBehaviorAction")) {
      var object = one(action, "object", out);
      if (object != null && ref(object, "type") != null && activities.called(action) == null)
        out.add(
            "object",
            "the object pin's type is neither a behavior nor a classifier with a classifier"
                + " behavior");
    }
    if (uml.is(action, "TestIdentityAction")) {
      untyped(action, one(action, "first", out), out);
      untyped(action, one(action, "second", out), out);
      booleanPin(action, "result", out);
    }
    if (uml.is(action, "ValueSpecificationAction")) {
      var result = one(action, "result", out);
      var value = uml.part(action, "value");
      var type = value == null ? null : ref(value, "type");
      if (result != null && type != null && !conforms(type, ref(result, "type")))
        out.add("result", "the value's type does not conform to the result pin's", result.id());
    }
    if (uml.is(action, "UnmarshallAction")) unmarshallPins(action, out);
    if (uml.is(action, "AcceptEventAction")) acceptPins(action, out);
    if (uml.is(action, "ReplyAction")) {
      var parameters = replyParameters(action);
      if (parameters != null)
        match(uml.parts(action, "replyValue"), parameters, true, "reply value", out);
    }
    if (uml.is(action, "SendSignalAction") || uml.is(action, "BroadcastSignalAction")) {
      var attributes = signalAttributes(action);
      if (attributes != null)
        match(uml.parts(action, "argument"), attributes, true, "argument", out);
    }
    if (uml.is(action, "SendSignalAction") || uml.is(action, "SendObjectAction"))
      targetPort(action, out);
    if (uml.is(action, "CreateLinkObjectAction")) {
      one(action, "result", out);
      typed(action, "result", ref(action, "association"), "its association", out);
    }
    if (uml.is(action, "ReadLinkObjectEndAction")) {
      var object = one(action, "object", out);
      one(action, "result", out);
      var association = ref(action, "association");
      if (object != null
          && association != null
          && !Objects.equals(ref(object, "type"), association))
        out.add("object", "the object pin is not typed by the association", object.id());
      var end = endAt(action);
      if (end != null) typed(action, "result", end.type(), "the end's type", out);
    }
    if (uml.is(action, "ReadLinkObjectEndQualifierAction")) {
      var object = one(action, "object", out);
      one(action, "result", out);
      var qualifier = uml.follow(action, "qualifier");
      if (qualifier == null) return;
      if (!UmlClassification.is(qualifier, 1, 1))
        out.add("qualifier", "the qualifier must have multiplicity 1", qualifier.id());
      typed(action, "result", ref(qualifier, "type"), "the qualifier's type", out);
      var association = uml.owner(qualifier);
      if (object != null
          && association != null
          && !Objects.equals(ref(object, "type"), association.id()))
        out.add(
            "object", "the object pin is not typed by the qualifier's association", object.id());
    }
  }

  private void structuralFeaturePins(Item action, UmlChecks.Out out) {
    var object = one(action, "object", out);
    var feature = uml.follow(action, "structuralFeature");
    var objectType = object == null ? null : ref(object, "type");
    if (uml.is(action, "ReadStructuralFeatureAction") && feature != null)
      read(action, feature, out);
    if (uml.is(action, "WriteStructuralFeatureAction")) {
      var value = one(action, "value", out);
      if (value != null && feature != null && !conforms(ref(value, "type"), ref(feature, "type")))
        out.add("value", "the value pin's type does not conform to the feature's", value.id());
    }
    if (uml.is(action, "WriteStructuralFeatureAction")
        || uml.is(action, "ClearStructuralFeatureAction")) {
      var result = uml.part(action, "result");
      if (result != null) {
        one(action, "result", out);
        if (objectType != null && !Objects.equals(ref(result, "type"), objectType))
          out.add("result", "the result pin does not have the object pin's type", result.id());
      }
    }
    if (uml.is(action, "AddStructuralFeatureValueAction")
        || uml.is(action, "RemoveStructuralFeatureValueAction")) positionPin(action, out);
  }

  private void variablePins(Item action, UmlChecks.Out out) {
    var variable = uml.follow(action, "variable");
    if (uml.is(action, "ReadVariableAction") && variable != null) read(action, variable, out);
    if (uml.is(action, "WriteVariableAction")) {
      var value = one(action, "value", out);
      if (value != null && variable != null && !conforms(ref(value, "type"), ref(variable, "type")))
        out.add("value", "the value pin's type does not conform to the variable's", value.id());
    }
    if (uml.is(action, "AddVariableValueAction") || uml.is(action, "RemoveVariableValueAction"))
      positionPin(action, out);
  }

  /** A read action's result: the feature's or variable's type, ordering and multiplicity. */
  private void read(Item action, Item source, UmlChecks.Out out) {
    var result = uml.part(action, "result");
    if (result == null) return;
    if (!Objects.equals(ref(result, "type"), ref(source, "type"))
        || bool(result, "isOrdered") != bool(source, "isOrdered"))
      out.add("result", "the result pin does not have the type and ordering it reads", result.id());
    if (!UmlClassification.compatibleWith(source, result))
      out.add(
          "result", "the result pin's multiplicity does not include what it reads", result.id());
  }

  /** An insertAt or removeAt pin: an UnlimitedNatural with multiplicity 1. */
  private void positionPin(Item action, UmlChecks.Out out) {
    for (var role : List.of("insertAt", "removeAt")) {
      var pin = uml.part(action, role);
      if (pin != null
          && (!primitive(ref(pin, "type"), "UnlimitedNatural") || !UmlClassification.is(pin, 1, 1)))
        out.add(
            role, "the " + role + " pin must be an UnlimitedNatural with multiplicity 1", pin.id());
    }
  }

  private void unmarshallPins(Item action, UmlChecks.Out out) {
    var object = one(action, "object", out);
    var type = ref(action, "unmarshallType");
    if (type == null) return;
    if (object != null && ref(object, "type") != null && !conforms(ref(object, "type"), type))
      out.add(
          "object", "the object pin's type does not conform to the unmarshall type", object.id());
    var attributes = classification.allAttributes(type);
    if (attributes.isEmpty())
      out.add("unmarshallType", "the unmarshall type has no attributes", type);
    match(uml.parts(action, "result"), attributes, false, "result", out);
  }

  private void acceptPins(Item action, UmlChecks.Out out) {
    var results = uml.parts(action, "result");
    if (uml.is(action, "AcceptCallAction")) {
      var operation = acceptedOperation(action);
      if (operation != null)
        match(results, classification.inputParameters(operation), false, "result", out);
      return;
    }
    var events = triggerEvents(action);
    if (bool(action, "isUnmarshall")) {
      var attributes = expectedResults(action);
      if (attributes != null) match(results, attributes, false, "result", out);
      return;
    }
    if (results.isEmpty()) return;
    var result = results.getFirst();
    if (events.stream().anyMatch(e -> uml.is(e, "SignalEvent") || uml.is(e, "TimeEvent"))
        && !UmlClassification.is(result, 1, 1))
      out.add("result", "the result pin must have multiplicity 1", result.id());
    var type = ref(result, "type");
    if (type == null) return;
    boolean signals =
        !events.isEmpty()
            && events.stream().allMatch(e -> uml.is(e, "SignalEvent"))
            && events.stream()
                .allMatch(e -> ref(e, "signal") == null || conforms(ref(e, "signal"), type));
    if (!signals)
      out.add(
          "result",
          "the result pin is typed, but the triggers are not all signal events whose signals"
              + " conform to its type",
          result.id());
  }

  /** {@code type_target_pin} of send signal and send object actions. */
  private void targetPort(Item action, UmlChecks.Out out) {
    var port = ref(action, "onPort");
    var target = uml.part(action, "target");
    var type = target == null ? null : ref(target, "type");
    if (port == null || type == null) return;
    if (classification.allFeatures(type).stream().noneMatch(f -> f.id().equals(port)))
      out.add("onPort", "the port is not a feature of the target pin's type", port, type);
  }

  /**
   * Pins against the elements they stand for, in order: more pins than elements, or a pin whose
   * type, ordering or multiplicity does not fit (the pin's to the element's when {@code in}).
   */
  private void match(
      List<Item> pins, List<Item> elements, boolean in, String role, UmlChecks.Out out) {
    if (pins.size() > elements.size())
      out.add(
          role,
          pins.size() + " " + role + " pins for " + elements.size(),
          pins.get(elements.size()).id());
    for (int i = 0; i < Math.min(pins.size(), elements.size()); i++) {
      var pin = pins.get(i);
      var element = elements.get(i);
      var from = in ? pin : element;
      var to = in ? element : pin;
      if (!conforms(ref(from, "type"), ref(to, "type"))
          || bool(pin, "isOrdered") != bool(element, "isOrdered")
          || !UmlClassification.compatibleWith(from, to))
        out.add(
            role,
            role + " pin " + (i + 1) + " does not match " + uml.name(element.id()),
            pin.id(),
            element.id());
    }
  }

  /** The single pin in a role, reported unless its multiplicity is 1. */
  private Item one(Item action, String role, UmlChecks.Out out) {
    var pin = uml.part(action, role);
    if (pin != null && !UmlClassification.is(pin, 1, 1))
      out.add(role, "the " + role + " pin must have multiplicity 1", pin.id());
    return pin;
  }

  private Item untyped(Item action, Item pin, UmlChecks.Out out) {
    if (pin != null && ref(pin, "type") != null)
      out.add(uml.env.ownerRole(action, pin), "the pin must not have a type", pin.id());
    return pin;
  }

  private void booleanPin(Item action, String role, UmlChecks.Out out) {
    var pin = uml.part(action, role);
    if (pin != null && !primitive(ref(pin, "type"), "Boolean"))
      out.add(role, "the " + role + " pin must be a Boolean", pin.id());
  }

  private void typed(Item action, String role, UUID type, String what, UmlChecks.Out out) {
    var pin = uml.part(action, role);
    if (pin != null && type != null && !type.equals(ref(pin, "type")))
      out.add(role, "the " + role + " pin is not typed by " + what, pin.id(), type);
  }

  /** Whether a type conforms to another; an absent type on either side fits. */
  private boolean conforms(UUID type, UUID other) {
    return type == null || other == null || classification.conformsTo(type, other);
  }

  private boolean primitive(UUID type, String name) {
    var t = uml.item(type).orElse(null);
    return uml.is(t, "PrimitiveType") && text(t, "name").equals(name);
  }

  // ---------------------------------------------------------------- features and variables

  /** {@code STRUCTURAL_FEATURE_NOT_ACCESSIBLE}. */
  void featureAccess(Item action, UmlChecks.Out out) {
    var feature = uml.follow(action, "structuralFeature");
    if (feature == null) return;
    if (!uml.is(uml.owner(feature), "Classifier"))
      out.add(
          "structuralFeature", "the structural feature has no featuring classifier", feature.id());
    var object = uml.part(action, "object");
    var type = object == null ? null : ref(object, "type");
    if (type != null
        && classification.allFeatures(type).stream().noneMatch(f -> f.id().equals(feature.id())))
      out.add(
          "structuralFeature",
          uml.name(feature.id()) + " is not a feature of " + uml.name(type),
          feature.id(),
          type);
    var context = activities.context(action);
    if (context != null
        && !literal(feature, "visibility").equals("public")
        && !literal(feature, "visibility").isEmpty()
        && classification.allFeatures(context.id()).stream()
            .noneMatch(f -> f.id().equals(feature.id())))
      out.add(
          "structuralFeature",
          uml.name(feature.id())
              + " is not visible to the action's context "
              + uml.name(context.id()),
          feature.id());
  }

  /** {@code VARIABLE_OUT_OF_SCOPE}: UML {@code VariableAction::scope_of_variable}. */
  void variableScope(Item action, UmlChecks.Out out) {
    var variable = uml.follow(action, "variable");
    if (variable != null && !activities.isAccessibleBy(variable, action))
      out.add(
          "variable",
          "variable " + text(variable, "name") + " is not in the scope of the action",
          variable.id());
  }

  // ---------------------------------------------------------------- links

  private List<UmlStructure.AssociationEnd> ends(Item action) {
    var association = uml.follow(action, "association");
    return association == null ? List.of() : UmlStructure.of(uml).associationEnds(association);
  }

  private static List<Struct> endData(Item action) {
    var out = new ArrayList<Struct>();
    if (action.values().get("endData") instanceof Many m)
      for (var v : m.values()) if (v instanceof Struct s) out.add(s);
    return out;
  }

  private static UUID field(Struct s, String key) {
    return s.fields().get(key) instanceof Ref r ? r.target() : null;
  }

  private static List<Struct> qualifierValues(Struct data) {
    var out = new ArrayList<Struct>();
    if (data.fields().get("qualifiers") instanceof Many m)
      for (var v : m.values()) if (v instanceof Struct s) out.add(s);
    return out;
  }

  /** {@code ReadLinkObjectEndAction::end}: the association end its number names, or null. */
  private UmlStructure.AssociationEnd endAt(Item action) {
    if (!(action.values().get("end") instanceof Int n)) return null;
    var ends = ends(action);
    int i = n.value().intValue() - 1;
    return i >= 0 && i < ends.size() ? ends.get(i) : null;
  }

  /** {@code LINK_END_DATA}. */
  void linkEndData(Item action, UmlChecks.Out out) {
    if (uml.is(action, "ReadLinkObjectEndAction")) {
      if (action.values().get("end") instanceof Int n
          && ref(action, "association") != null
          && endAt(action) == null) out.add("end", "the association has no end " + n.value());
      return;
    }
    if (uml.is(action, "ReadLinkObjectEndQualifierAction")) {
      var qualifier = uml.follow(action, "qualifier");
      var association = qualifier == null ? null : uml.owner(qualifier);
      if (qualifier == null) return;
      boolean named =
          uml.is(association, "Association")
              && UmlStructure.of(uml).associationEnds(association).stream()
                  .anyMatch(e -> e.qualifiers().contains(qualifier.id()));
      if (!named)
        out.add(
            "qualifier", "the qualifier is not a qualifier of an association end", qualifier.id());
      else if (!uml.is(association, "AssociationClass"))
        out.add(
            "qualifier",
            "the qualifier's association is not an association class",
            association.id());
      return;
    }
    var ends = ends(action);
    if (ends.isEmpty()) return;
    var data = endData(action);
    if (data.size() > ends.size())
      out.add(
          "endData", data.size() + " end data for the " + ends.size() + " ends of the association");
    var inputs = new ArrayList<UUID>();
    for (var p : uml.parts(action, "inputValue")) inputs.add(p.id());
    var named = new ArrayList<UUID>();
    for (int i = 0; i < Math.min(data.size(), ends.size()); i++) {
      var d = data.get(i);
      var end = ends.get(i);
      var path = "endData[" + i + "]";
      var value = field(d, "value");
      if (value != null) {
        named.add(value);
        var pin = uml.item(value).orElse(null);
        if (pin != null) {
          if (!conforms(ref(pin, "type"), end.type()))
            out.add(
                path + ".value",
                "the value pin of end " + (i + 1) + " does not conform to the end's type",
                value);
          if (!UmlClassification.is(pin, 1, 1))
            out.add(
                path + ".value",
                "the value pin of end " + (i + 1) + " must have multiplicity 1",
                value);
        }
      }
      for (var key : List.of("insertAt", "destroyAt"))
        if (field(d, key) != null) named.add(field(d, key));
      var qualifiers = qualifierValues(d);
      for (int j = 0; j < qualifiers.size(); j++) {
        var q = qualifiers.get(j);
        var qpath = path + ".qualifiers[" + j + "]";
        var qualifier = field(q, "qualifier");
        var qvalue = field(q, "value");
        if (qualifier != null && !end.qualifiers().contains(qualifier))
          out.add(
              qpath + ".qualifier",
              uml.name(qualifier) + " is not a qualifier of end " + (i + 1),
              qualifier);
        if (qvalue == null) continue;
        named.add(qvalue);
        if (qvalue.equals(value))
          out.add(qpath + ".value", "the end's value pin is also a qualifier value", qvalue);
        var pin = uml.item(qvalue).orElse(null);
        var q2 = uml.item(qualifier).orElse(null);
        if (pin != null && q2 != null && !conforms(ref(pin, "type"), ref(q2, "type")))
          out.add(
              qpath + ".value",
              "the qualifier value pin does not conform to the qualifier's type",
              qvalue);
        if (pin != null && !UmlClassification.is(pin, 1, 1))
          out.add(qpath + ".value", "the qualifier value pin must have multiplicity 1", qvalue);
      }
    }
    for (var id : named)
      if (!inputs.contains(id))
        out.add("endData", "an end data names a pin that is not an input value of the action", id);
    for (var id : inputs)
      if (!named.contains(id))
        out.add(
            "inputValue",
            "the input value pin " + uml.name(id) + " is not named by an end data",
            id);
    if (uml.is(action, "ReadLinkAction") && data.size() == ends.size())
      readLink(action, data, ends, out);
  }

  private void readLink(
      Item action, List<Struct> data, List<UmlStructure.AssociationEnd> ends, UmlChecks.Out out) {
    var open = new ArrayList<UmlStructure.AssociationEnd>();
    for (int i = 0; i < data.size(); i++)
      if (field(data.get(i), "value") == null) open.add(ends.get(i));
    if (open.size() != 1) {
      out.add("endData", "the read link action has " + open.size() + " open ends, not one");
      return;
    }
    var end = open.getFirst();
    if (!end.navigable())
      out.add("endData", "the open end " + (end.index() + 1) + " is not navigable");
    var result = uml.part(action, "result");
    if (result == null) return;
    if (!Objects.equals(ref(result, "type"), end.type()) || bool(result, "isOrdered"))
      out.add(
          "result", "the result pin does not have the open end's type and ordering", result.id());
    var bounds = UmlClassification.bounds(end.multiplicity());
    int upper = UmlClassification.upper(result);
    boolean within =
        UmlClassification.lower(result) <= bounds[0]
            && (upper == -1 || (bounds[1] != -1 && bounds[1] <= upper));
    if (!within)
      out.add(
          "result", "the result pin's multiplicity does not include the open end's", result.id());
  }

  // ---------------------------------------------------------------- other actions

  /** {@code READ_SELF_CONTEXT}: UML {@code ReadSelfAction::contained} and {@code not_static}. */
  void readSelf(Item action, UmlChecks.Out out) {
    if (activities.context(action) == null) {
      out.add("", "the read self action is not in a behavior with a context");
      return;
    }
    var behavior = activities.containingBehavior(action);
    var specification = behavior == null ? null : uml.follow(behavior, "specification");
    if (specification != null && bool(specification, "isStatic"))
      out.add("", "the behavior is the method of a static operation", specification.id());
  }

  /** {@code REDUCER_PARAMETERS}: UML {@code ReduceAction}'s constraints. */
  void reducer(Item action, UmlChecks.Out out) {
    var reducer = uml.follow(action, "reducer");
    if (reducer == null) return;
    var inputs = classification.inputParameters(reducer);
    var outputs = classification.outputParameters(reducer);
    if (inputs.size() != 2 || outputs.size() != 1) {
      out.add(
          "reducer",
          "the reducer does not have two input parameters and one output parameter",
          reducer.id());
      return;
    }
    var output = ref(outputs.getFirst(), "type");
    for (var i : inputs)
      if (!conforms(output, ref(i, "type")))
        out.add(
            "reducer",
            "the reducer's output type does not conform to its input types",
            reducer.id());
    var collection = uml.part(action, "collection");
    if (collection != null && UmlClassification.isMultivalued(collection))
      for (var i : inputs)
        if (!conforms(ref(collection, "type"), ref(i, "type")))
          out.add(
              "collection",
              "the collection's type does not conform to the reducer's inputs",
              collection.id());
    var result = uml.part(action, "result");
    if (result != null && !conforms(output, ref(result, "type")))
      out.add(
          "result", "the reducer's output type does not conform to the result pin's", result.id());
  }

  // ---------------------------------------------------------------- conditional and loop nodes

  private Set<UUID> executableNodes(Item node) {
    var out = new LinkedHashSet<UUID>();
    for (var n : uml.parts(node, "nodes")) if (uml.is(n, "ExecutableNode")) out.add(n.id());
    return out;
  }

  /** The outputs of the actions among nodes, through structured nodes. */
  private Set<UUID> outputs(Collection<UUID> nodes) {
    var out = new HashSet<UUID>();
    for (var id : nodes) {
      var n = uml.item(id).orElse(null);
      if (n == null) continue;
      for (var a : activities.allActions(n)) for (var p : activities.output(a)) out.add(p.id());
    }
    return out;
  }

  /** {@code CONDITIONAL_NODE_CLAUSES}. */
  void conditionalClauses(Item node, UmlChecks.Out out) {
    var clauses = uml.parts(node, "clause");
    var executable = executableNodes(node);
    var results = uml.parts(node, "structuredNodeOutput");
    var covered = new HashMap<UUID, Integer>();
    for (var c : clauses) {
      var test = refs(c, "test");
      var body = refs(c, "body");
      var parts = new LinkedHashSet<UUID>(test);
      parts.addAll(body);
      for (var n : parts) {
        covered.merge(n, 1, Integer::sum);
        if (!executable.contains(n))
          out.add(
              "clause",
              uml.name(n) + " is in a clause but not a node of the conditional node",
              c.id(),
              n);
      }
      var decider = ref(c, "decider");
      if (decider != null) {
        var pin = uml.item(decider).orElse(null);
        if (!outputs(test).contains(decider))
          out.add(
              "clause", "the decider of a clause is not an output of its test", c.id(), decider);
        else if (pin != null
            && (!primitive(ref(pin, "type"), "Boolean") || !UmlClassification.is(pin, 1, 1)))
          out.add(
              "clause",
              "the decider of a clause is not a Boolean with multiplicity 1",
              c.id(),
              decider);
      }
      var bodyOutput = refs(c, "bodyOutput");
      var bodyOutputs = outputs(body);
      for (var p : bodyOutput)
        if (!bodyOutputs.contains(p))
          out.add("clause", "a body output of a clause is not an output of its body", c.id(), p);
      matchOutputs(c, items(bodyOutput), results, "result", out);
    }
    for (var n : executable)
      if (covered.getOrDefault(n, 0) != 1)
        out.add(
            "clause",
            uml.name(n) + " is in " + covered.getOrDefault(n, 0) + " clauses, not one",
            n);
    // UML's clause_no_predecessor is read as intended: no clause is its own predecessor.
    for (var c : clauses)
      if (predecessors(c).contains(c.id()))
        out.add("clause", "a clause precedes itself through its predecessor clauses", c.id());
  }

  /** The clauses preceding a clause, transitively. */
  Set<UUID> predecessors(Item clause) {
    var out = new LinkedHashSet<UUID>();
    var queue = new ArrayDeque<UUID>(refs(clause, "predecessorClause"));
    while (!queue.isEmpty()) {
      var id = queue.poll();
      if (!out.add(id)) continue;
      uml.item(id).ifPresent(c -> queue.addAll(refs(c, "predecessorClause")));
    }
    return out;
  }

  /** Body outputs against results or loop variables: type, ordering, uniqueness, multiplicity. */
  private void matchOutputs(
      Item owner, List<Item> bodyOutput, List<Item> pins, String what, UmlChecks.Out out) {
    if (bodyOutput.size() != pins.size()) {
      out.add(
          "bodyOutput",
          bodyOutput.size() + " body outputs for " + pins.size() + " " + what + " pins",
          owner.id());
      return;
    }
    for (int i = 0; i < pins.size(); i++) {
      var b = bodyOutput.get(i);
      var p = pins.get(i);
      if (!conforms(ref(b, "type"), ref(p, "type"))
          || bool(b, "isOrdered") != bool(p, "isOrdered")
          || bool(b, "isUnique") != bool(p, "isUnique")
          || !UmlClassification.compatibleWith(b, p))
        out.add(
            "bodyOutput",
            "body output " + (i + 1) + " does not match " + what + " pin " + (i + 1),
            b.id(),
            p.id());
    }
  }

  private List<Item> items(List<UUID> ids) {
    var out = new ArrayList<Item>();
    for (var id : ids) uml.item(id).ifPresent(out::add);
    return out;
  }

  /** {@code LOOP_NODE_PARTS}. */
  void loopParts(Item loop, UmlChecks.Out out) {
    var executable = executableNodes(loop);
    var setup = refs(loop, "setupPart");
    var test = refs(loop, "test");
    var body = refs(loop, "bodyPart");
    var all = new HashMap<UUID, Integer>();
    for (var part : List.of(setup, test, body))
      for (var n : new LinkedHashSet<>(part)) all.merge(n, 1, Integer::sum);
    for (var e : all.entrySet()) {
      if (!executable.contains(e.getKey()))
        out.add(
            "", uml.name(e.getKey()) + " is in a part but not a node of the loop node", e.getKey());
      if (e.getValue() > 1)
        out.add(
            "",
            uml.name(e.getKey()) + " is in more than one of the setup, test and body parts",
            e.getKey());
    }
    for (var n : executable)
      if (!all.containsKey(n)) out.add("", uml.name(n) + " is in no part of the loop node", n);
    var bodyOutputs = outputs(body);
    var bodyOutput = refs(loop, "bodyOutput");
    for (var p : bodyOutput)
      if (!bodyOutputs.contains(p))
        out.add("bodyOutput", "a body output is not an output of the body part", p);
    var variables = uml.parts(loop, "loopVariable");
    matchOutputs(loop, items(bodyOutput), variables, "loop variable", out);
    same(variables, uml.parts(loop, "structuredNodeInput"), "loop variable input", out);
    same(variables, uml.parts(loop, "structuredNodeOutput"), "result", out);
    var owned = new HashSet<UUID>();
    for (var n : activities.allOwnedNodes(loop)) owned.add(n.id());
    for (var v : variables)
      for (var f : activities.outgoing(v)) {
        var target = ref(f, "target");
        if (target != null && !owned.contains(target))
          out.add(
              "loopVariable",
              "a flow leaves loop variable " + text(v, "name") + " for a node outside the loop",
              f.id());
      }
  }

  /** Loop variables against their inputs or the results: number, type, uniqueness, bounds. */
  private void same(List<Item> variables, List<Item> pins, String what, UmlChecks.Out out) {
    if (variables.size() != pins.size()) {
      out.add("", pins.size() + " " + what + " pins for " + variables.size() + " loop variables");
      return;
    }
    for (int i = 0; i < pins.size(); i++) {
      var v = variables.get(i);
      var p = pins.get(i);
      if (!Objects.equals(ref(v, "type"), ref(p, "type"))
          || bool(v, "isUnique") != bool(p, "isUnique")
          || UmlClassification.lower(v) != UmlClassification.lower(p)
          || UmlClassification.upper(v) != UmlClassification.upper(p))
        out.add(
            "",
            what + " pin " + (i + 1) + " does not match loop variable " + (i + 1),
            p.id(),
            v.id());
    }
  }
}
