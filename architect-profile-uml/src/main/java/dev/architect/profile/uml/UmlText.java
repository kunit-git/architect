package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Derivation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import java.util.*;

/**
 * Capability {@code org.architect.uml.text/1}: the derived values of the UML profile that its
 * notation shows and its rules read. Contract: for a derived property whose {@code derivation} is
 * this capability, given the snapshot and the item, the value below, or none; deterministic,
 * reading only the snapshot. These are the texts the format-1 notation computed in code (attribute
 * and operation signatures, keyword lines, lifeline and object labels, relationship labels) and the
 * derived component semantics (provided and required interfaces, connector kind).
 *
 * <ul>
 *   <li>{@code keywords}: «A, B», the applied UML stereotypes' names; none without applications.
 *   <li>{@code taggedValues}: one {tag=value} line per tagged value, in tag definition order.
 *   <li>{@code icon}: the icon of an applied stereotype ({@link UmlNamespaces#icon}).
 *   <li>{@code signature}: {@code + /name : Type [0..*] = default {readOnly, ordered}}
 *       (attributes), {@code + name(in p : T) : R [0..1] {query}} (operations, typed by their
 *       return parameter), {@code out p : T [*] {stream}} (parameters), {@code name : Type} (ports,
 *       {@code ~Type} when conjugated), {@code «signal» name(p : T)} (receptions), {@code attribute
 *       = value} (slots).
 *   <li>{@code label}: the text of a relationship line (a generalization's sets {@code name :
 *       Powertype {complete, disjoint}}, an information flow's {@code «flow»} and conveyed
 *       classifiers), a lifeline, an object, an object node, an operand, a part ({@code name : Type
 *       [m]}) or a collaboration use ({@code name : C}).
 *   <li>{@code provided}, {@code required}: interfaces of a component (its own realizations and
 *       usages) or a port (what its type provides and requires).
 *   <li>{@code kind}: a connector's {@code assembly} or {@code delegation} ({@link UmlStructure}).
 *   <li>{@code part}, {@code role}: a structured classifier's parts and roles; {@code superClass}:
 *       a class's general classes; {@code endType}: an association's end types; {@code sourceEnd}:
 *       the association end a link's source object plays.
 *   <li>{@code behaviors}: a state's {@code [invariant]}, {@code entry / …}, {@code do / …}, {@code
 *       exit / …} lines (the text of its behaviors, {@link UmlBehaviors#text}), its internal
 *       transitions and {@code trigger / defer} lines; {@code label} of a state: {@code name} or
 *       {@code name : Submachine}.
 *   <li>{@code isComposite}, {@code isOrthogonal}, {@code isSimple}, {@code isSubmachineState} of a
 *       state and {@code referred} of a protocol transition ({@link UmlStateMachines}).
 *   <li>{@code label} of a transition ({@code t1, t2 [guard] / effect}, {@code [pre] t / [post]}
 *       for a protocol transition) and a trigger ({@link UmlBehaviors#trigger}); {@code context}: a
 *       behavior's context; {@code method}: a behavioral feature's methods; {@code result}: an
 *       opaque expression's result parameter.
 *   <li>{@code called}: a call operation action's {@code (Owner::operation)}; {@code context}: an
 *       action's context ({@link UmlActivities#context}); {@code label} of an object node or pin:
 *       {@code name : Type [state]}, a value pin's {@code = value}.
 *   <li>{@code classifier}: an enumeration literal's owning enumeration, a redefinable template
 *       signature's owning classifier; {@code type}: an operation's return type; {@code default}: a
 *       parameter's default value as text.
 *   <li>{@code label} of a template parameter ({@code T : Integer > C = D}) and a template binding
 *       ({@code «bind» <T -> Integer>}); {@code templateParameters}: a templateable element's
 *       parameter labels, in order (its corner box); {@code bindings}: the template each of its
 *       bindings binds and that binding's label (its «bind» lines).
 *   <li>{@code label} of an interaction use ({@code Login(user)}, the interaction it refers to) and
 *       a state invariant ({@code {total > 0}}).
 *   <li>{@code label} of a value specification or constraint: its UML notation ({@link UmlValues});
 *       {@code context}: a constraint's owning namespace; {@code owningExpression}: a string
 *       expression's owning string expression.
 * </ul>
 */
final class UmlText implements Derivation {
  @Override
  public boolean showsChildProperty(
      ProfileEnvironment env, Item item, String key, Item child, String childKey) {
    return key.equals("signature")
        && childKey.equals("type")
        && env.isA(child.stereotype(), id("Parameter"))
        && (env.isA(item.stereotype(), id("Operation"))
            || env.isA(item.stereotype(), id("Reception")));
  }

  @Override
  public Value derive(ProfileEnvironment env, ItemLookup model, Item item, PropertyDescriptor p) {
    var uml = Uml.of(env, model);
    return switch (p.key()) {
      case "keywords" -> value(keywords(uml, item));
      case "taggedValues" -> lines(taggedValues(uml, item));
      case "signature" -> value(signature(uml, item));
      case "label" -> value(label(uml, item));
      case "provided", "required" -> interfaces(uml, item, p.key().equals("provided"));
      case "kind" -> uml.connectorKind(item).map(k -> (Value) new Literal(k)).orElse(null);
      case "provider" -> {
        var end = UmlStructure.of(uml).provider(item);
        yield end.isPresent() ? new Int(java.math.BigInteger.valueOf(end.getAsInt())) : null;
      }
      case "behaviors" -> lines(behaviors(uml, item));
      case "called" -> value(called(uml, item));
      case "classifier" -> {
        if (uml.is(item, "EnumerationLiteral") && uml.is(uml.owner(item), "Enumeration"))
          yield refs(List.of(item.ownerId()));
        yield uml.is(item, "RedefinableTemplateSignature") && uml.is(uml.owner(item), "Classifier")
            ? new Ref(item.ownerId())
            : null;
      }
      case "type" -> {
        var type = UmlClassification.of(uml).type(item);
        yield type == null ? null : new Ref(type);
      }
      case "default" -> value(UmlValues.notation(uml, uml.part(item, "defaultValue")));
      case "part" -> refs(UmlStructure.of(uml).parts(item.id()));
      case "role" -> refs(UmlStructure.of(uml).roles(item.id()));
      case "superClass" -> refs(UmlStructure.of(uml).superClasses(item.id()));
      case "endType" -> refs(UmlStructure.of(uml).endTypes(item));
      case "sourceEnd" -> sourceEnd(uml, item);
      case "icon" -> value(UmlNamespaces.of(uml).icon(item).orElse(null));
      case "templateParameters" ->
          lines(
              uml.parts(uml.part(item, "ownedTemplateSignature"), "ownedParameters").stream()
                  .map(parameter -> templateParameter(uml, parameter))
                  .filter(text -> !text.isEmpty())
                  .toList());
      case "bindings" -> bindings(uml, item);
      case "qualifiedName" -> value(UmlNamespaces.of(uml).qualifiedName(item).orElse(null));
      case "metaclasses" ->
          lines(
              UmlNamespaces.of(uml).extensions(item.id()).stream()
                  .map(
                      e -> join(literal(e, "metaclass"), bool(e, "isRequired") ? "{required}" : ""))
                  .toList());
      case "context" -> {
        if (uml.is(item, "Action")) {
          var context = UmlActivities.of(uml).context(item);
          yield context == null ? null : new Ref(context.id());
        }
        if (uml.is(item, "Behavior")) {
          var context = UmlBehaviors.of(uml).context(item);
          yield context == null ? null : new Ref(context.id());
        }
        yield uml.is(uml.owner(item), "Namespace") ? new Ref(item.ownerId()) : null;
      }
      case "method" -> refs(UmlBehaviors.of(uml).methods(item.id()));
      case "isComposite" -> new Bool(UmlStateMachines.of(uml).isComposite(item));
      case "isOrthogonal" -> new Bool(UmlStateMachines.of(uml).isOrthogonal(item));
      case "isSimple" -> new Bool(UmlStateMachines.of(uml).isSimple(item));
      case "isSubmachineState" -> new Bool(UmlStateMachines.of(uml).isSubmachineState(item));
      case "referred" -> refs(UmlStateMachines.of(uml).referred(item));
      case "result" -> {
        var result = UmlBehaviors.of(uml).result(item);
        yield result == null ? null : new Ref(result.id());
      }
      case "owningExpression" ->
          uml.is(uml.owner(item), "StringExpression")
                  && "subExpressions".equals(uml.env.ownerRole(uml.owner(item), item))
              ? new Ref(item.ownerId())
              : null;
      default -> null;
    };
  }

  /**
   * The association end, from 1, that a link's source object plays: the second when only the
   * reversed order fits the objects' classifiers, else the first (as format 1 drew links). An
   * object fits an end when it is unclassified or a classifier conforms to the end's type.
   */
  private static Value sourceEnd(Uml uml, Item link) {
    var association = uml.item(ref(link, "association")).orElse(null);
    if (association == null) return null;
    var ends = UmlStructure.of(uml).associationEnds(association);
    if (ends.size() != 2) return null;
    var types = List.of(ends.get(0).type(), ends.get(1).type());
    var source = uml.owner(link);
    var target = uml.item(ref(link, "target")).orElse(null);
    boolean straight = fits(uml, source, types.get(0)) && fits(uml, target, types.get(1));
    boolean reversed = fits(uml, source, types.get(1)) && fits(uml, target, types.get(0));
    return new Int(java.math.BigInteger.valueOf(!straight && reversed ? 2 : 1));
  }

  private static boolean fits(Uml uml, Item instance, UUID type) {
    if (instance == null) return false;
    if (type == null) return true;
    var classifiers = uml.classifiers(instance);
    var classification = UmlClassification.of(uml);
    return classifiers.isEmpty()
        || classifiers.stream().anyMatch(c -> classification.conformsTo(c, type));
  }

  private static Value value(String s) {
    return s == null || s.isEmpty() ? null : new Text(s);
  }

  private static Value lines(List<String> lines) {
    return lines.isEmpty() ? null : new Many(lines.stream().map(l -> (Value) new Text(l)).toList());
  }

  static String firstLine(String text) {
    int lf = text.indexOf('\n');
    return lf < 0 ? text : text.substring(0, lf) + "…";
  }

  static String visibility(String v) {
    return switch (v) {
      case "protected" -> "#";
      case "package" -> "~";
      case "private" -> "-";
      default -> "+";
    };
  }

  /** The applications of UML stereotypes to {@code item}, by ID. */
  static List<Item> applications(Uml uml, Item item) {
    return uml.children(item.id(), "StereotypeApplication");
  }

  static String keywords(Uml uml, Item item) {
    var names = new ArrayList<String>();
    for (var a : applications(uml, item)) names.add(uml.name(ref(a, "stereotype")));
    return names.isEmpty() ? "" : "«" + String.join(", ", names) + "»";
  }

  private static List<String> taggedValues(Uml uml, Item item) {
    var lines = new ArrayList<String>();
    for (var a : applications(uml, item)) {
      var values = new HashMap<UUID, String>();
      if (a.values().get("values") instanceof Many m)
        for (var v : m.values())
          if (v instanceof Struct s && s.fields().get("tag") instanceof Ref r)
            values.put(r.target(), s.fields().get("value") instanceof Text t ? t.value() : "");
      var stereotype = ref(a, "stereotype");
      if (stereotype == null) continue;
      for (var tag : uml.children(stereotype, "Property"))
        if (values.containsKey(tag.id()))
          lines.add("{" + text(tag, "name") + "=" + firstLine(values.get(tag.id())) + "}");
    }
    return lines;
  }

  private static String typed(Uml uml, Item item, String key) {
    var type = ref(item, key);
    return type == null ? "" : " : " + uml.name(type);
  }

  private static String multiplicity(Item item) {
    var m = text(item, "multiplicity");
    return m.isEmpty() || m.equals("1") ? "" : " [" + m + "]";
  }

  /** UML's {@code {…}} property string of non-default modifiers, or "". */
  private static String modifiers(List<String> modifiers) {
    return modifiers.isEmpty() ? "" : " {" + String.join(", ", modifiers) + "}";
  }

  /** The {@code ordered} and {@code nonunique} modifiers of a multiplicity element. */
  private static void collection(Item item, List<String> out) {
    if (bool(item, "isOrdered")) out.add("ordered");
    if (item.values().get("isUnique") instanceof Bool b && !b.value()) out.add("nonunique");
  }

  private static void redefinitions(Uml uml, Item item, String key, List<String> out) {
    for (var id : refs(item, key)) out.add("redefines " + uml.name(id));
  }

  private static String signature(Uml uml, Item item) {
    return switch (uml.metaclass(item)) {
      case "Property" -> {
        var s =
            new StringBuilder(visibility(literal(item, "visibility")))
                .append(' ')
                .append(bool(item, "isDerived") ? "/" : "")
                .append(text(item, "name"))
                .append(typed(uml, item, "type"))
                .append(multiplicity(item))
                .append(defaultValue(uml, item));
        var m = new ArrayList<String>();
        if (bool(item, "isID")) m.add("id");
        if (bool(item, "isReadOnly")) m.add("readOnly");
        if (bool(item, "isDerivedUnion")) m.add("union");
        for (var id : refs(item, "subsettedProperty")) m.add("subsets " + uml.name(id));
        redefinitions(uml, item, "redefinedProperty", m);
        collection(item, m);
        yield s.append(modifiers(m)).toString();
      }
      case "Operation" -> {
        var parameters = new ArrayList<String>();
        Item result = null;
        for (var parameter : uml.children(item.id(), "Parameter"))
          if (result == null && literal(parameter, "direction").equals("return"))
            result = parameter;
          else parameters.add(signature(uml, parameter));
        var m = new ArrayList<String>();
        if (bool(item, "isQuery")) m.add("query");
        redefinitions(uml, item, "redefinedOperation", m);
        if (result != null) collection(result, m);
        yield visibility(literal(item, "visibility"))
            + " "
            + text(item, "name")
            + "("
            + String.join(", ", parameters)
            + ")"
            + (result == null ? "" : typed(uml, result, "type") + multiplicity(result))
            + modifiers(m);
      }
      case "Parameter" -> {
        var direction = literal(item, "direction");
        var m = new ArrayList<String>();
        collection(item, m);
        if (bool(item, "isStream")) m.add("stream");
        if (bool(item, "isException")) m.add("exception");
        yield (direction.isEmpty() || direction.equals("in") ? "" : direction + " ")
            + text(item, "name")
            + typed(uml, item, "type")
            + multiplicity(item)
            + defaultValue(uml, item)
            + modifiers(m);
      }
      case "Port" -> {
        var type = ref(item, "type");
        yield text(item, "name")
            + (type == null ? "" : " : " + (bool(item, "isConjugated") ? "~" : "") + uml.name(type))
            + multiplicity(item);
      }
      case "Reception" ->
          "«signal» "
              + text(item, "name")
              + "("
              + String.join(
                  ", ",
                  uml.children(item.id(), "Parameter").stream()
                      .map(p -> signature(uml, p))
                      .toList())
              + ")";
      case "Slot" -> {
        var feature = uml.name(ref(item, "definingFeature"));
        var values =
            uml.parts(item, "values").stream().map(v -> UmlValues.notation(uml, v)).toList();
        yield values.isEmpty() ? feature : feature + " = " + firstLine(String.join(", ", values));
      }
      default -> "";
    };
  }

  /** " = value" of a property's or parameter's default value, or nothing. */
  private static String defaultValue(Uml uml, Item item) {
    var value = UmlValues.notation(uml, uml.part(item, "defaultValue"));
    return value.isEmpty() ? "" : " = " + firstLine(value);
  }

  /** The text of the guard (or condition) {@code item} owns in {@code role}, or "". */
  private static String guard(Uml uml, Item item, String role) {
    return UmlValues.constraintText(uml, uml.part(item, role));
  }

  private static String typeName(Uml uml, Item item) {
    var type = ref(item, "type");
    return type == null ? null : uml.name(type);
  }

  /** "name : Type", ":Type" when anonymous and typed, else the name. */
  private static String instanceText(String name, String type) {
    if (type == null) return name;
    return name.isEmpty() ? ":" + type : name + " : " + type;
  }

  /**
   * The generalization sets a generalization is in, as UML 9.7.4 labels each line of a set: {@code
   * name : Powertype {complete, disjoint}}, sets in name then ID order, separated by semicolons.
   */
  private static String generalizationSets(Uml uml, Item generalization) {
    var sets = new ArrayList<Item>();
    for (var i : uml.model.items())
      if (uml.is(i, "GeneralizationSet") && refs(i, "generalization").contains(generalization.id()))
        sets.add(i);
    sets.sort(Comparator.comparing((Item i) -> text(i, "name")).thenComparing(Item::id));
    var out = new ArrayList<String>();
    for (var set : sets) {
      var powertype = ref(set, "powertype");
      out.add(
          join(
              text(set, "name"),
              powertype == null ? "" : ": " + uml.name(powertype),
              "{"
                  + (bool(set, "isCovering") ? "complete" : "incomplete")
                  + ", "
                  + (bool(set, "isDisjoint") ? "disjoint" : "overlapping")
                  + "}"));
    }
    return String.join("; ", out);
  }

  private static String join(String... parts) {
    var out = new ArrayList<String>();
    for (var p : parts) if (p != null && !p.isEmpty()) out.add(p);
    return String.join(" ", out);
  }

  /** {@code name : Type [state, state]}: an object node, its type and the states it requires. */
  private static String objectNode(Uml uml, Item node) {
    var text =
        instanceText(
            text(node, "name"), ref(node, "type") == null ? null : uml.name(ref(node, "type")));
    var states = refs(node, "inState");
    if (states.isEmpty()) return text;
    return join(text, "[" + String.join(", ", states.stream().map(uml::name).toList()) + "]");
  }

  private static String label(Uml uml, Item item) {
    if (uml.is(item, "ValueSpecification")) return UmlValues.notation(uml, item);
    if (uml.is(item, "Constraint")) return UmlValues.constraintLabel(uml, item);
    if (uml.is(item, "InteractionUse")) {
      // UML 17.7: the referred interaction, its arguments in parentheses when it has any.
      var arguments =
          uml.parts(item, "argument").stream().map(a -> UmlValues.notation(uml, a)).toList();
      var refersTo = ref(item, "refersTo");
      var name = refersTo == null ? text(item, "name") : uml.name(refersTo);
      return arguments.isEmpty() ? name : name + "(" + String.join(", ", arguments) + ")";
    }
    if (uml.is(item, "StateInvariant")) {
      var text = UmlValues.constraintText(uml, uml.part(item, "invariant"));
      return text.isEmpty() ? "" : "{" + firstLine(text) + "}";
    }
    var keywords = keywords(uml, item);
    return switch (uml.metaclass(item)) {
      case "Lifeline" -> {
        var type = uml.lifelineType(item);
        yield instanceText(uml.lifelineName(item), type == null ? null : uml.name(type));
      }
      case "InstanceSpecification" -> {
        var classifiers = refs(item, "classifier");
        var text =
            instanceText(
                text(item, "name"),
                classifiers.isEmpty()
                    ? null
                    : String.join(", ", classifiers.stream().map(uml::name).toList()));
        yield text.isEmpty() ? ":" : text;
      }
      case "TemplateParameter",
          "ClassifierTemplateParameter",
          "OperationTemplateParameter",
          "ConnectableElementTemplateParameter" ->
          templateParameter(uml, item);
      case "TemplateBinding" -> {
        var substitutions = new ArrayList<String>();
        for (var s : uml.parts(item, "parameterSubstitutions")) {
          var formal = uml.follow(uml.follow(s, "formal"), "parameteredElement");
          substitutions.add(
              (formal == null ? "?" : text(formal, "name")) + " -> " + uml.name(ref(s, "actual")));
        }
        yield join(keywords, "«bind»", "<" + String.join(", ", substitutions) + ">");
      }
      case "Abstraction" ->
          join(keywords.isEmpty() ? "«abstraction»" : keywords, text(item, "name"));
      case "Realization" -> join(keywords, text(item, "name"));
      case "Substitution" -> join(keywords, "«substitute»", text(item, "name"));
      case "CentralBufferNode",
          "DataStoreNode",
          "ActivityParameterNode",
          "InputPin",
          "OutputPin",
          "ActionInputPin" ->
          objectNode(uml, item);
      case "ValuePin" -> {
        var value = UmlValues.notation(uml, uml.part(item, "value"));
        var node = objectNode(uml, item);
        yield value == null || value.isEmpty()
            ? node
            : node.isEmpty() ? value : node + " = " + value;
      }
      case "InteractionOperand" -> {
        var guard = guard(uml, item, "guard");
        yield guard.isEmpty() ? "" : "[" + firstLine(guard) + "]";
      }
      case "Generalization" -> join(keywords, generalizationSets(uml, item));
      case "InterfaceRealization" -> keywords;
      case "InformationFlow" ->
          join(
              keywords,
              "«flow»",
              String.join(", ", refs(item, "conveyed").stream().map(uml::name).toList()));
      case "Dependency", "Association", "AssociationClass", "CommunicationPath" ->
          join(keywords, text(item, "name"));
      case "ComponentRealization" -> join(keywords, "«realize»", text(item, "name"));
      case "Property" -> instanceText(text(item, "name"), typeName(uml, item)) + multiplicity(item);
      case "CollaborationUse" -> instanceText(text(item, "name"), typeName(uml, item));
      case "Usage" -> join(keywords, "«use»");
      case "Include" -> join(keywords, "«include»");
      case "PackageImport" ->
          join(keywords, literal(item, "visibility").equals("private") ? "«access»" : "«import»");
      case "ElementImport" ->
          join(
              keywords,
              literal(item, "visibility").equals("private") ? "«access»" : "«import»",
              text(item, "alias"));
      case "ProfileApplication" ->
          join(keywords, "«apply»", bool(item, "isStrict") ? "{strict}" : "");
      case "Extension" -> join(keywords, bool(item, "isRequired") ? "{required}" : "");
      case "PackageMerge" -> join(keywords, "«merge»");
      case "Deployment" -> join(keywords, "«deploy»");
      case "Manifestation" -> join(keywords, "«manifest»");
      case "Connector" ->
          join(
              keywords,
              uml.connectorKind(item).filter("delegation"::equals).isPresent() ? "«delegate»" : "",
              text(item, "name"));
      case "Extend" -> {
        var s = new StringBuilder("«extend»");
        var point = ref(item, "extensionLocation");
        if (point != null) s.append(" (").append(uml.name(point)).append(')');
        var condition = guard(uml, item, "condition");
        if (!condition.isEmpty()) s.append(" [").append(firstLine(condition)).append(']');
        yield join(keywords, s.toString());
      }
      case "ControlFlow", "ObjectFlow" -> {
        var guard = guard(uml, item, "guard");
        yield join(
            keywords, text(item, "name"), guard.isEmpty() ? "" : "[" + firstLine(guard) + "]");
      }
      case "Transition", "ProtocolTransition" -> {
        var text = transition(uml, item);
        yield join(keywords, text.isEmpty() ? text(item, "name") : text);
      }
      case "State", "FinalState" -> {
        var submachine = ref(item, "submachine");
        yield submachine == null
            ? text(item, "name")
            : instanceText(text(item, "name"), uml.name(submachine));
      }
      case "Trigger" -> join(keywords, UmlBehaviors.of(uml).trigger(item));
      case "Message" -> {
        var name = text(item, "name");
        var sort = literal(item, "messageSort");
        if (name.isEmpty() && sort.equals("createMessage")) name = "«create»";
        if (name.isEmpty() && sort.equals("deleteMessage")) name = "«destroy»";
        yield join(keywords, name);
      }
      case "Link" -> {
        var name = text(item, "name");
        var association = ref(item, "association");
        yield join(keywords, name.isEmpty() && association != null ? uml.name(association) : name);
      }
      default -> join(keywords, text(item, "name"));
    };
  }

  /**
   * One {@code template} and {@code label} per template binding of {@code item}, in order: the
   * template whose signature it binds and {@code «bind» <T -> Integer>}. A binding whose signature
   * has no owner is left out.
   */
  private static Value bindings(Uml uml, Item item) {
    var out = new ArrayList<Value>();
    for (var binding : uml.parts(item, "templateBindings")) {
      var template = uml.owner(uml.follow(binding, "signature"));
      if (template == null) continue;
      var fields = new TreeMap<String, Value>();
      fields.put("template", new Ref(template.id()));
      var text = label(uml, binding);
      if (text != null && !text.isEmpty()) fields.put("label", new Text(text));
      out.add(new Struct(null, fields));
    }
    return out.isEmpty() ? null : new Many(out);
  }

  /** {@code name : kind > constraining = default}, as UML writes a template parameter. */
  private static String templateParameter(Uml uml, Item parameter) {
    var element = uml.follow(parameter, "parameteredElement");
    if (element == null) return "";
    var s = new StringBuilder(text(element, "name"));
    if (!uml.is(element, "Classifier")) {
      var type = ref(element, "type");
      s.append(" : ").append(type != null ? uml.name(type) : uml.metaclass(element));
    }
    var constraining = refs(parameter, "constrainingClassifier");
    if (!constraining.isEmpty())
      s.append(" > ").append(String.join(", ", constraining.stream().map(uml::name).toList()));
    var fallback = ref(parameter, "default");
    if (fallback != null) s.append(" = ").append(uml.name(fallback));
    return s.toString();
  }

  private static Value interfaces(Uml uml, Item item, boolean provided) {
    var interfaces = uml.is(item, "Component") ? uml.direct(item.id()) : uml.interfaces(item.id());
    var ids = provided ? interfaces.provided() : interfaces.required();
    // Shown by name: sort by name, then ID, as the format-1 compartments did.
    var sorted = new ArrayList<>(ids);
    sorted.sort(Comparator.comparing(uml::name).thenComparing(id -> id));
    return refs(sorted);
  }

  /**
   * A transition as UML writes it: {@code t1, t2 [guard] / effect}; a protocol transition {@code
   * [precondition] t1 / [postcondition]}.
   */
  private static String transition(Uml uml, Item item) {
    var parts = new ArrayList<String>();
    var behaviors = UmlBehaviors.of(uml);
    var triggers = new ArrayList<String>();
    for (var trigger : uml.parts(item, "triggers")) {
      var t = behaviors.trigger(trigger);
      if (!t.isEmpty()) triggers.add(firstLine(t));
    }
    var guard = guard(uml, item, "guard");
    boolean protocol = uml.is(item, "ProtocolTransition");
    if (protocol && !guard.isEmpty()) parts.add("[" + firstLine(guard) + "]");
    if (!triggers.isEmpty()) parts.add(String.join(", ", triggers));
    if (!protocol && !guard.isEmpty()) parts.add("[" + firstLine(guard) + "]");
    var effect = behaviors.text(uml.part(item, "effect"));
    if (!effect.isEmpty()) parts.add("/ " + firstLine(effect));
    var post = UmlValues.constraintText(uml, uml.part(item, "postCondition"));
    if (protocol && !post.isEmpty()) parts.add("/ [" + firstLine(post) + "]");
    return String.join(" ", parts);
  }

  /**
   * The lines of a state's internal compartment: its invariant {@code [inv]}, {@code entry / …},
   * {@code do / …}, {@code exit / …}, its internal transitions and {@code trigger / defer} lines.
   */
  private static List<String> behaviors(Uml uml, Item state) {
    var out = new ArrayList<String>();
    var invariant = UmlValues.constraintText(uml, uml.part(state, "stateInvariant"));
    if (!invariant.isEmpty()) out.add("[" + firstLine(invariant) + "]");
    var behaviors = UmlBehaviors.of(uml);
    for (var part : List.of("entry", "doActivity", "exit")) {
      var value = behaviors.text(uml.part(state, part));
      if (!value.isEmpty())
        out.add((part.equals("doActivity") ? "do" : part) + " / " + firstLine(value));
    }
    for (var t : uml.children(state.id(), "Transition"))
      if (literal(t, "kind").equals("internal")) {
        var text = transition(uml, t);
        if (!text.isEmpty()) out.add(text);
      }
    for (var trigger : uml.parts(state, "deferrableTriggers")) {
      var t = behaviors.trigger(trigger);
      if (!t.isEmpty()) out.add(firstLine(t) + " / defer");
    }
    return out;
  }

  private static String called(Uml uml, Item action) {
    var operation = uml.follow(action, "operation");
    if (operation == null) return "";
    return "(" + uml.name(operation.ownerId()) + "::" + text(operation, "name") + ")";
  }
}
