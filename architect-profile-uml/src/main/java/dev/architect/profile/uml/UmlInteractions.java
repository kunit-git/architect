package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The queries and checks of UML interactions (clause 17) on generic items. Messages stay atomic
 * (UB-R13): a message owned by a lifeline or gate is sent there and received at its {@code
 * receiver}, so its send and receive occurrence specifications are derived. A message without a
 * receiver is lost; one owned by the interaction or operand it appears in has no sender and is
 * found. Gates belong to an interaction (formal), an interaction use (actual) or a combined
 * fragment. Interaction uses, state invariants, continuations and execution specifications are
 * fragments ordered with the messages and combined fragments of their interaction or operand.
 */
public final class UmlInteractions {
  private final Uml uml;
  private final UmlClassification classification;

  private UmlInteractions(Uml uml) {
    this.uml = uml;
    this.classification = UmlClassification.of(uml);
  }

  public static UmlInteractions of(Uml uml) {
    return new UmlInteractions(uml);
  }

  // ---------------------------------------------------------------- messages and gates

  /** {@code Message::messageKind}: complete, lost (no receiver), found (no sender) or unknown. */
  public String messageKind(Item message) {
    boolean sent = uml.is(uml.owner(message), "Lifeline") || uml.is(uml.owner(message), "Gate");
    boolean received = ref(message, "receiver") != null;
    return sent ? (received ? "complete" : "lost") : (received ? "found" : "unknown");
  }

  /** {@code MessageEnd::message} of a gate: the message sent from it, else the one received. */
  public Item gateMessage(Item gate) {
    var sent = uml.children(gate.id(), "Message");
    if (!sent.isEmpty()) return sent.getFirst();
    var received = uml.referrers(gate.id(), "receiver");
    return received.isEmpty() ? null : received.getFirst();
  }

  /** {@code MessageEnd::isSend()} of a gate. */
  public boolean isSend(Item gate) {
    return !uml.children(gate.id(), "Message").isEmpty();
  }

  public boolean isFormal(Item gate) {
    return uml.is(uml.owner(gate), "Interaction");
  }

  public boolean isActual(Item gate) {
    return uml.is(uml.owner(gate), "InteractionUse");
  }

  /** {@code Gate::isInsideCF()}: a gate of a combined fragment whose message is in an operand. */
  public boolean isInsideCF(Item gate) {
    var fragment = uml.owner(gate);
    var m = gateMessage(gate);
    if (!uml.is(fragment, "CombinedFragment") || m == null) return false;
    var enclosing = uml.item(ref(m, "enclosing")).orElse(null);
    return enclosing != null && fragment.id().equals(enclosing.ownerId());
  }

  /** {@code Gate::isOutsideCF()}: a gate of a combined fragment whose message is outside it. */
  public boolean isOutsideCF(Item gate) {
    return uml.is(uml.owner(gate), "CombinedFragment")
        && gateMessage(gate) != null
        && !isInsideCF(gate);
  }

  /** {@code Gate::getOperand()}: the operand an inside gate's message is in, or null. */
  public Item getOperand(Item gate) {
    return isInsideCF(gate) ? uml.item(ref(gateMessage(gate), "enclosing")).orElse(null) : null;
  }

  /** {@code Gate::getName()}: its name, else {@code in_} or {@code out_} and its message's. */
  public String getName(Item gate) {
    var name = text(gate, "name");
    if (!name.isEmpty()) return name;
    var m = gateMessage(gate);
    var messageName = m == null ? "" : text(m, "name");
    boolean outward = isActual(gate) || isOutsideCF(gate);
    return (isSend(gate) == outward ? "out_" : "in_") + messageName;
  }

  /** {@code Gate::matches(g)}: the same name, message sort, message name and signature. */
  public boolean matches(Item gate, Item other) {
    var a = gateMessage(gate);
    var b = gateMessage(other);
    if (a == null || b == null) return false;
    return getName(gate).equals(getName(other))
        && literal(a, "messageSort").equals(literal(b, "messageSort"))
        && text(a, "name").equals(text(b, "name"))
        && isSend(gate) != isSend(other)
        && Objects.equals(ref(a, "signature"), ref(b, "signature"));
  }

  // ---------------------------------------------------------------- coverage

  /**
   * {@code InteractionFragment::covered}: a message's lifelines, the stored lifelines of an
   * interaction use, state invariant, continuation or execution specification, the lifelines of an
   * interaction, and the lifelines covered by what a combined fragment or operand contains.
   */
  public Set<UUID> covered(Item fragment) {
    var out = new LinkedHashSet<UUID>();
    covered(fragment, out, new HashSet<>());
    return out;
  }

  private void covered(Item f, Set<UUID> out, Set<UUID> seen) {
    if (f == null || !seen.add(f.id())) return;
    if (uml.is(f, "Message")) {
      for (var end : Arrays.asList(f.ownerId(), ref(f, "receiver")))
        if (uml.is(end, "Lifeline")) out.add(end);
    } else if (uml.is(f, "Interaction")) {
      for (var l : uml.children(f.id(), "Lifeline")) out.add(l.id());
    } else if (uml.is(f, "CombinedFragment")) {
      for (var o : uml.operands(f.id())) covered(o, out, seen);
    } else if (uml.is(f, "InteractionOperand")) {
      for (var inner : uml.fragments(f.id())) covered(inner, out, seen);
    } else out.addAll(refs(f, "covered"));
  }

  /** {@code Lifeline::coveredBy}: the fragments of its interaction covering it, in order. */
  public List<Item> coveredBy(Item lifeline) {
    var out = new ArrayList<Item>();
    var interaction = uml.owner(lifeline);
    if (interaction == null) return out;
    collect(interaction.id(), lifeline.id(), out, new HashSet<>());
    return out;
  }

  private void collect(UUID owner, UUID lifeline, List<Item> out, Set<UUID> seen) {
    if (!seen.add(owner)) return;
    for (var f : uml.fragments(owner)) {
      if (covered(f).contains(lifeline)) out.add(f);
      for (var o : uml.operands(f.id())) collect(o.id(), lifeline, out, seen);
    }
  }

  /** The interaction or operand a fragment appears in: its owner, or a message's enclosing. */
  public Item enclosing(Item fragment) {
    return uml.is(fragment, "Message")
        ? uml.item(ref(fragment, "enclosing")).orElse(null)
        : uml.owner(fragment);
  }

  /** The interaction a fragment is in, through operands and combined fragments. */
  public Item interaction(Item element) {
    return uml.interactionOf(element.id()).flatMap(uml::item).orElse(null);
  }

  /** Whether two lifelines stand for the same participant: what they represent, or type. */
  public boolean common(Item a, Item b) {
    var ra = ref(a, "represents");
    var rb = ref(b, "represents");
    if (ra != null || rb != null) return Objects.equals(ra, rb);
    if (ref(a, "instance") != null || ref(b, "instance") != null)
      return Objects.equals(ref(a, "instance"), ref(b, "instance"));
    return ref(a, "type") != null && Objects.equals(ref(a, "type"), ref(b, "type"));
  }

  /** {@code OccurrenceSpecification::toBefore}: the general orderings ending at an occurrence. */
  public List<Item> generalOrderings(UUID message, String end, boolean after) {
    var out = new ArrayList<Item>();
    for (var i : uml.model.items())
      if (uml.is(i, "GeneralOrdering")
          && message.equals(ref(i, after ? "after" : "before"))
          && literal(i, after ? "afterEnd" : "beforeEnd").equals(end)) out.add(i);
    out.sort(Comparator.comparing(Item::id));
    return out;
  }

  // ---------------------------------------------------------------- checks

  /** {@code INTERACTION_REFERENCE_MISSING}. */
  void missingReferences(Item item, UmlChecks.Out out) {
    var missing = new ArrayList<String>();
    if (uml.is(item, "InteractionUse") && ref(item, "refersTo") == null)
      missing.add("the interaction it refers to");
    if ((uml.is(item, "StateInvariant") || uml.is(item, "ExecutionSpecification"))
        && ref(item, "covered") == null) missing.add("its lifeline");
    if (uml.is(item, "ExecutionSpecification")) {
      if (ref(item, "start") == null) missing.add("its start");
      if (ref(item, "finish") == null) missing.add("its finish");
    }
    if (uml.is(item, "ActionExecutionSpecification") && ref(item, "action") == null)
      missing.add("its action");
    if (uml.is(item, "GeneralOrdering")) {
      if (ref(item, "before") == null) missing.add("what comes before");
      if (ref(item, "after") == null) missing.add("what comes after");
    }
    if (!missing.isEmpty())
      out.add("", "the " + kindLabel(item) + " does not name " + String.join(" or ", missing));
  }

  private String kindLabel(Item item) {
    return uml.env.stereotype(item.stereotype()).map(s -> s.label().toLowerCase()).orElse("item");
  }

  /** {@code MESSAGE_SIGNATURE}: UML's signature and argument constraints of a message. */
  void signature(Item m, UmlChecks.Out out) {
    var signature = uml.follow(m, "signature");
    var sort = literal(m, "messageSort");
    var arguments = uml.parts(m, "argument");
    if (signature != null) {
      boolean operation = uml.is(signature, "Operation");
      boolean fits =
          operation
              ? Set.of("synchCall", "asynchCall", "reply").contains(sort)
              : sort.equals("asynchSignal");
      if (!fits)
        out.add(
            "signature",
            "a "
                + sort
                + " message cannot have "
                + (operation ? "an operation" : "a signal")
                + " as its signature",
            signature.id());
      else if (!text(m, "name").equals(text(signature, "name")))
        out.add(
            "name",
            "the message is not named after its signature " + text(signature, "name"),
            signature.id());
      List<Item> expected = null;
      if (operation && sort.equals("reply")) expected = classification.outputParameters(signature);
      else if (operation) expected = classification.inputParameters(signature);
      else if (sort.equals("asynchSignal")) expected = classification.allAttributes(signature.id());
      if (fits && expected != null) {
        if (arguments.size() != expected.size())
          out.add(
              "argument",
              arguments.size() + " arguments for the " + expected.size() + " the signature takes",
              signature.id());
        else
          for (int i = 0; i < arguments.size(); i++) {
            var type = ref(arguments.get(i), "type");
            var to = ref(expected.get(i), "type");
            if (type != null && to != null && !classification.conformsTo(type, to))
              out.add(
                  "argument",
                  "argument " + (i + 1) + " does not conform to " + uml.name(expected.get(i).id()),
                  arguments.get(i).id());
          }
      }
    }
    var allowed = argumentNames(m);
    for (var a : arguments) {
      var name = identifier(a);
      if (name != null && !allowed.contains(name))
        out.add(
            "argument",
            "argument "
                + name
                + " is not a constant, a parameter of the interaction or an attribute of the"
                + " sender or of the interaction's context",
            a.id());
    }
  }

  private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*");

  /** The name an opaque-expression argument consists of, or null for any other argument. */
  private static String identifier(Item argument) {
    if (!kind(argument).equals("OpaqueExpression")) return null;
    var body =
        argument.values().get("body") instanceof Many m && m.values().size() == 1
            ? m.values().getFirst() instanceof Text t ? t.value().strip() : ""
            : "";
    return IDENTIFIER.matcher(body).matches() && !Set.of("true", "false", "null").contains(body)
        ? body
        : null;
  }

  /**
   * The names a message or interaction use may pass: the interaction's parameters, the attributes
   * of its context and, for a message, of the sending lifeline's type.
   */
  private Set<String> argumentNames(Item element) {
    var names = new HashSet<String>();
    var interaction = interaction(element);
    if (interaction != null) {
      for (var p : uml.children(interaction.id(), "Parameter")) names.add(text(p, "name"));
      var context = UmlBehaviors.of(uml).context(interaction);
      if (context != null)
        for (var a : classification.allAttributes(context.id())) names.add(text(a, "name"));
    }
    if (uml.is(element, "Message") && uml.is(uml.owner(element), "Lifeline")) {
      var type = UmlInteractions.lifelineType(uml, uml.owner(element));
      if (type != null) for (var a : classification.allAttributes(type)) names.add(text(a, "name"));
    }
    return names;
  }

  static UUID lifelineType(Uml uml, Item lifeline) {
    var represents = uml.follow(lifeline, "represents");
    if (represents != null && ref(represents, "type") != null) return ref(represents, "type");
    return uml.lifelineType(lifeline);
  }

  /** {@code MESSAGE_CONNECTOR}: UML {@code Message::occurrence_specifications}. */
  void connector(Item m, UmlChecks.Out out) {
    var connector = uml.follow(m, "connector");
    var sender = uml.owner(m);
    var receiver = uml.follow(m, "receiver");
    if (connector == null || !uml.is(sender, "Lifeline") || !uml.is(receiver, "Lifeline")) return;
    var a = ref(sender, "represents");
    var b = ref(receiver, "represents");
    if (a == null || b == null) return;
    var roles = UmlStructure.of(uml).ends(connector).stream().map(UmlStructure.End::role).toList();
    if (!roles.contains(a) || !roles.contains(b))
      out.add(
          "connector",
          "connector "
              + text(connector, "name")
              + " does not join the parts the lifelines represent",
          connector.id());
  }

  /** {@code GATE_MATCHING}: UML's gate constraints. */
  void gate(Item gate, UmlChecks.Out out) {
    var owner = uml.owner(gate);
    if (owner == null) return;
    var name = getName(gate);
    var peers = uml.children(owner.id(), "Gate");
    if (isActual(gate)) {
      var refersTo = uml.follow(owner, "refersTo");
      if (refersTo != null && count(uml.children(refersTo.id(), "Gate"), gate) != 1)
        out.add(
            "",
            "the actual gate " + name + " matches no one formal gate of " + text(refersTo, "name"));
    }
    if (isInsideCF(gate)
        && peers.stream().filter(g -> isOutsideCF(g) && matches(g, gate)).count() != 1)
      out.add("", "the inside gate " + name + " matches no one outside gate of its fragment");
    if (isOutsideCF(gate)) {
      if (literal(owner, "interactionOperator").equals("alt")) {
        for (var operand : uml.operands(owner.id()))
          if (peers.stream()
                  .filter(
                      g ->
                          isInsideCF(g)
                              && getOperand(g) != null
                              && getOperand(g).id().equals(operand.id())
                              && matches(g, gate))
                  .count()
              != 1)
            out.add(
                "",
                "the outside gate " + name + " matches no one inside gate of an operand",
                operand.id());
      } else if (peers.stream().filter(g -> isInsideCF(g) && matches(g, gate)).count() != 1)
        out.add("", "the outside gate " + name + " matches no one inside gate of its fragment");
    }
    // Names are unique among formal gates, actual gates, outside gates, and inside gates of one
    // operand.
    var operand = getOperand(gate);
    long same =
        peers.stream()
            .filter(g -> getName(g).equals(name))
            .filter(
                g ->
                    !isInsideCF(gate)
                        || isInsideCF(g)
                            && Objects.equals(
                                Optional.ofNullable(getOperand(g)).map(Item::id).orElse(null),
                                operand == null ? null : operand.id()))
            .filter(g -> !isOutsideCF(gate) || isOutsideCF(g))
            .count();
    if (same > 1) out.add("name", "another gate here is also named " + name);
  }

  private long count(List<Item> candidates, Item gate) {
    return candidates.stream().filter(g -> matches(g, gate)).count();
  }

  /**
   * {@code GENERAL_ORDERING_CYCLE}: UML {@code GeneralOrdering::irreflexive_transitive_closure}.
   */
  void generalOrderingCycle(Item ordering, UmlChecks.Out out) {
    var before = ref(ordering, "before");
    var after = ref(ordering, "after");
    if (before == null || after == null) return;
    var start = before + "/" + literal(ordering, "beforeEnd");
    var queue = new ArrayDeque<String>(List.of(after + "/" + literal(ordering, "afterEnd")));
    var seen = new HashSet<String>();
    while (!queue.isEmpty()) {
      var at = queue.poll();
      if (at.equals(start)) {
        out.add("after", "the general orderings order an occurrence before itself");
        return;
      }
      if (!seen.add(at)) continue;
      int slash = at.indexOf('/');
      for (var g :
          generalOrderings(UUID.fromString(at.substring(0, slash)), at.substring(slash + 1), false))
        if (ref(g, "after") != null) queue.add(ref(g, "after") + "/" + literal(g, "afterEnd"));
    }
  }

  /** {@code COMBINED_FRAGMENT_BREAK}: UML {@code CombinedFragment::break}. */
  void breakCoverage(Item fragment, UmlChecks.Out out) {
    if (!literal(fragment, "interactionOperator").equals("break")) return;
    var enclosing = uml.owner(fragment);
    if (enclosing == null) return;
    var all = covered(enclosing);
    var mine = covered(fragment);
    for (var l : all)
      if (!mine.contains(l))
        out.add("", "the break fragment does not cover lifeline " + uml.name(l), l);
  }

  /** {@code CONTINUATION_PLACEMENT}: UML's continuation constraints. */
  void continuation(Item c, UmlChecks.Out out) {
    var operand = uml.owner(c);
    if (!uml.is(operand, "InteractionOperand")) {
      out.add("", "the continuation is not in an operand of a combined fragment");
      return;
    }
    var peers = uml.fragments(operand.id());
    if (!peers.getFirst().id().equals(c.id()) && !peers.getLast().id().equals(c.id()))
      out.add("", "the continuation is neither the first nor the last fragment of its operand");
    // An operand covers the lifelines of its combined fragment.
    var mine = new HashSet<>(refs(c, "covered"));
    for (var l : covered(uml.owner(operand)))
      if (!mine.contains(l))
        out.add("covered", "the continuation does not cover lifeline " + uml.name(l), l);
    var interaction = interaction(c);
    var name = text(c, "name");
    if (interaction == null || name.isEmpty()) return;
    for (var other : uml.model.items())
      if (uml.is(other, "Continuation")
          && !other.id().equals(c.id())
          && text(other, "name").equals(name)
          && interaction.equals(interaction(other))
          && !new HashSet<>(refs(other, "covered")).equals(mine))
        out.add(
            "covered",
            "continuation " + name + " covers other lifelines than its namesake",
            other.id());
  }

  /** {@code INTERACTION_USE_MISMATCH}: UML's interaction use constraints. */
  void interactionUse(Item use, UmlChecks.Out out) {
    var refersTo = uml.follow(use, "refersTo");
    var interaction = interaction(use);
    var covered = new HashSet<>(refs(use, "covered"));
    if (refersTo != null && interaction != null)
      for (var l : uml.children(interaction.id(), "Lifeline"))
        if (!covered.contains(l.id())
            && uml.children(refersTo.id(), "Lifeline").stream().anyMatch(r -> common(r, l)))
          out.add(
              "covered",
              "the interaction use does not cover lifeline "
                  + uml.lifelineName(l)
                  + ", which "
                  + text(refersTo, "name")
                  + " shares",
              l.id());
    var arguments = uml.parts(use, "argument");
    if (refersTo != null) {
      var parameters = classification.inputParameters(refersTo);
      if (arguments.size() != parameters.size())
        out.add(
            "argument",
            arguments.size()
                + " arguments for the "
                + parameters.size()
                + " parameters of "
                + text(refersTo, "name"));
      else
        for (int i = 0; i < arguments.size(); i++) {
          var type = ref(arguments.get(i), "type");
          var to = ref(parameters.get(i), "type");
          if (type != null && to != null && !classification.conformsTo(type, to))
            out.add(
                "argument",
                "argument " + (i + 1) + " does not conform to " + uml.name(parameters.get(i).id()),
                arguments.get(i).id());
        }
      var actual = uml.children(use.id(), "Gate");
      if (!actual.isEmpty()) {
        for (var formal : uml.children(refersTo.id(), "Gate"))
          if (count(actual, formal) != 1)
            out.add(
                "actualGate",
                "formal gate " + getName(formal) + " is not matched by one actual gate",
                formal.id());
      }
    }
    var allowed = argumentNames(use);
    for (var a : arguments) {
      var name = identifier(a);
      if (name != null && !allowed.contains(name))
        out.add(
            "argument",
            "argument "
                + name
                + " is not a constant, a parameter of the interaction or an attribute of its"
                + " context",
            a.id());
    }
    var recipient = uml.follow(use, "returnValueRecipient");
    if (recipient != null) {
      boolean reachable = false;
      for (var l : covered) {
        var lifeline = uml.item(l).orElse(null);
        var type = lifeline == null ? null : lifelineType(uml, lifeline);
        if (type != null
            && classification.allAttributes(type).stream()
                .anyMatch(p -> p.id().equals(recipient.id()))) reachable = true;
      }
      if (!reachable)
        out.add(
            "returnValueRecipient",
            "the return value recipient is not an attribute of a covered lifeline's type",
            recipient.id());
      var value = uml.part(use, "returnValue");
      var type = value == null ? null : ref(value, "type");
      if (type != null && !type.equals(ref(recipient, "type")))
        out.add("returnValue", "the return value does not have the recipient's type", value.id());
    }
  }

  /**
   * {@code ACTION_EXECUTION_ACTION}: UML {@code ActionExecutionSpecification::action_referenced}.
   */
  void actionExecution(Item spec, UmlChecks.Out out) {
    var action = uml.follow(spec, "action");
    var interaction = interaction(spec);
    if (action != null && (interaction == null || !interaction.id().equals(action.ownerId())))
      out.add(
          "action",
          "action " + text(action, "name") + " is not an action of the interaction",
          action.id());
  }

  /** {@code LIFELINE_REPRESENTS}: UML's lifeline constraints on what it represents. */
  void lifeline(Item lifeline, UmlChecks.Out out) {
    var represents = uml.follow(lifeline, "represents");
    var interaction = uml.owner(lifeline);
    if (represents != null && interaction != null) {
      var context = UmlBehaviors.of(uml).context(interaction);
      var namespaces = new HashSet<UUID>();
      var seen = new HashSet<UUID>();
      for (var at = uml.owner(represents); at != null && seen.add(at.id()); at = uml.owner(at))
        namespaces.add(at.id());
      if (context == null || !namespaces.contains(context.id()))
        out.add(
            "represents",
            text(represents, "name") + " is not an element of the interaction's context",
            represents.id());
      if (UmlClassification.isMultivalued(represents) && uml.part(lifeline, "selector") == null)
        out.add("selector", "the lifeline represents a multivalued element but has no selector");
    }
    // A lifeline of an interaction that one use refers to, common with a lifeline of another
    // use's interaction in the same enclosing interaction, is common with one of that interaction.
    if (interaction == null) return;
    var uses = new ArrayList<Item>();
    for (var i : uml.model.items()) if (uml.is(i, "InteractionUse")) uses.add(i);
    for (var use : uses) {
      if (!interaction.id().equals(ref(use, "refersTo"))) continue;
      var enclosing = interaction(use);
      if (enclosing == null) continue;
      for (var other : uses) {
        var referred = uml.follow(other, "refersTo");
        if (other.id().equals(use.id())
            || referred == null
            || !enclosing.equals(interaction(other))) continue;
        boolean shared =
            uml.children(referred.id(), "Lifeline").stream().anyMatch(l -> common(l, lifeline));
        boolean here =
            uml.children(enclosing.id(), "Lifeline").stream().anyMatch(l -> common(l, lifeline));
        if (shared && !here)
          out.add(
              "",
              "lifeline "
                  + uml.lifelineName(lifeline)
                  + " is shared by interactions that "
                  + text(enclosing, "name")
                  + " uses, but "
                  + text(enclosing, "name")
                  + " has no such lifeline",
              enclosing.id());
      }
    }
  }

  /**
   * {@code PART_DECOMPOSITION_PART}: UML {@code PartDecomposition::parts_of_internal_structures}.
   */
  void partDecomposition(Item decomposition, UmlChecks.Out out) {
    for (var l : uml.referrers(decomposition.id(), "decomposedAs")) {
      var represents = uml.follow(l, "represents");
      var owner = represents == null ? null : uml.owner(represents);
      if (represents == null
          || !uml.is(represents, "Property")
          || !uml.is(owner, "StructuredClassifier")
          || uml.is(owner, "Collaboration"))
        out.add(
            "",
            "lifeline "
                + uml.lifelineName(l)
                + " does not represent a part of an internal structure",
            l.id());
    }
  }
}
