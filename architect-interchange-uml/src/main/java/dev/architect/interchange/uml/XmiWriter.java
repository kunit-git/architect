package dev.architect.interchange.uml;

import dev.architect.interchange.Export;
import dev.architect.interchange.Loss;
import dev.architect.interchange.XmlNode;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.Uml;
import dev.architect.profile.uml.UmlStructure;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;

/**
 * Writes a UML-profile model as OMG XMI 2.5.1 (ADR 0008 §6). The output is derived, like an SVG
 * export: it never changes the model, and the same model always gives the same bytes. Items are
 * written in tree order under their XMI ID ({@link ExternalIds}); stereotype applications follow
 * the model as instances of their profile's namespace, and Architect's own extension values travel
 * in an {@code xmi:Extension}. Diagrams are not written (no diagram interchange); the report says
 * so.
 *
 * <p>Where UML needs elements the model derives, they are generated with IDs derived from their
 * item's XMI ID: a {@code -comment} for documentation, multiplicity bounds, a {@code -return}
 * parameter, {@code -represents} properties of typed lifelines (with an {@code InstanceValue}
 * default naming the object a lifeline represents), {@code -send} and {@code -receive} occurrences
 * of messages, the {@code -value} of a slot, the {@code -source} and {@code -target} slots of links
 * (ADR 0008 §13), and the extensions of stereotypes, an {@code -activity} holding activity nodes
 * and flows outside activities and {@code -lane-} partitions representing the items responsible for
 * activity nodes (ADR 0008 §14). A link is an instance specification classified by its association
 * whose two slots, defined by the association's member ends, hold the linked objects, source first;
 * a link of no association has no UML form and is reported instead.
 *
 * <p>Relationships are owned by their source in the model (ADR 0009); each is written where UML
 * owns it ({@link #umlOwner}): dependencies, associations, communication paths, links and the
 * usages of classes in the nearest package (or component), flows in their nodes' activity,
 * transitions in the innermost region holding both vertices, deployments in their target, and
 * messages in their enclosing interaction or operand.
 */
final class XmiWriter {
  private final Snapshot model;
  private final Uml uml;
  private final Map<UUID, String> ids = new HashMap<>();
  private final Set<String> usedIds = new HashSet<>();
  private final Map<List<String>, String> helperIds = new HashMap<>();
  private final Map<UUID, List<String>> memberEndIds = new HashMap<>();
  private final List<Loss> report = new ArrayList<>();
  private final List<Item> applications = new ArrayList<>();
  private final Map<UUID, List<Item>> relocated = new HashMap<>();
  private final Set<UUID> moved = new HashSet<>();
  private final Map<UUID, String> prefixes = new LinkedHashMap<>();
  private final Map<UUID, String> uris = new HashMap<>();
  private final Map<UUID, XmlNode> packageNodes = new HashMap<>();

  /** The XMI IDs given to library items, which are referenced by these hrefs, not written. */
  private final Map<String, XmlNode.Reference> hrefs = new HashMap<>();

  private XmiWriter(Snapshot model) {
    this.model = model;
    this.uml = Uml.of(model.environment(), model);
  }

  static Export write(Snapshot model) {
    return new XmiWriter(model).run();
  }

  private Export run() {
    var root = model.item(model.modelId()).orElseThrow();
    assignIds(root);
    relocate();
    for (var e : model.items())
      if (!ids.containsKey(e.id()))
        report.add(
            new Loss(
                "ELEMENT_NOT_EXPORTED",
                ExternalIds.nativeId(e.id()),
                kind(e),
                "'" + label(e) + "' is not contained in the model root and was not written"));

    var xmi = new XmlNode("xmi:XMI").attr("xmlns:xmi", Xmi.XMI_NS).attr("xmlns:uml", Xmi.UML_NS);
    for (var entry : prefixes.entrySet())
      xmi.attr("xmlns:" + entry.getValue(), uris.get(entry.getKey()));
    xmi.add("xmi:Documentation").attr("exporter", Xmi.EXTENDER);
    var top = xmi.add("uml:Model").attr("xmi:id", id(root.id()));
    uuid(top, root);
    name(top, root);
    if (!text(root, "viewpoint").isEmpty()) top.attr("viewpoint", text(root, "viewpoint"));
    documentation(top, root);
    packageNodes.put(root.id(), top);
    contents(top, root);
    var diagrams =
        new XmiDiagramWriter(
            model,
            uml,
            new XmiDiagramWriter.Ids() {
              @Override
              public String id(UUID item) {
                return ids.get(item);
              }

              @Override
              public String reserve(String preferred) {
                return XmiWriter.this.reserve(preferred);
              }

              @Override
              public List<String> memberEnds(UUID association) {
                return memberEndIds.getOrDefault(association, List.of());
              }

              @Override
              public String generatedActivity(UUID owner) {
                return ids.containsKey(owner)
                    ? helperIds.get(List.of(XmiWriter.this.id(owner), "-activity"))
                    : null;
              }
            },
            report);
    if (diagrams.write(packageNodes, root.id())) xmi.attr("xmlns:umldi", UmlDi.NS);
    // A profile whose stereotypes are applied needs a profile application in XMI; the model is
    // given one when no package applies the profile (PROFILE_NOT_APPLIED).
    var applied = new HashSet<UUID>();
    for (var e : model.items())
      if (kind(e).equals("ProfileApplication")) applied.add(ref(e, "appliedProfile"));
    var used = new TreeSet<UUID>();
    for (var a : applications) {
      var stereotype = item(ref(a, "stereotype"));
      if (stereotype != null && prefixes.containsKey(stereotype.ownerId()))
        used.add(stereotype.ownerId());
    }
    used.removeAll(applied);
    for (var profile : used)
      top.add("profileApplication")
          .attr("xmi:type", "uml:ProfileApplication")
          .attr("xmi:id", helper(id(profile), "-application"))
          .attr("appliedProfile", id(profile));
    extensions(top, root);
    for (var application : applications) application(xmi, application);

    xmi.externalReferences(hrefs);
    boolean[] replaced = {false};
    var text = xmi.document(replaced);
    if (replaced[0])
      report.add(
          new Loss(
              "CHARACTERS_REPLACED",
              null,
              null,
              "Characters XML 1.0 cannot represent were written as U+FFFD"));
    report.sort(Loss.ORDER);
    return new Export(text, report);
  }

  // Values of items.

  private static String kind(Item e) {
    return e.stereotype().name();
  }

  private boolean is(Item e, String kind) {
    return uml.is(e, kind);
  }

  private static String text(Item e, String key) {
    return Uml.text(e, key);
  }

  private static UUID ref(Item e, String key) {
    return Uml.ref(e, key);
  }

  private static String literal(Item e, String key) {
    return Uml.literal(e, key);
  }

  private Item item(UUID id) {
    return id == null ? null : model.item(id).orElse(null);
  }

  /** The item's name, or what the editor calls an unnamed item of its kind. */
  private String label(Item e) {
    var name = text(e, "name");
    if (!name.isEmpty()) return name;
    return switch (kind(e)) {
      case "Pseudostate" ->
          switch (literal(e, "kind")) {
            case "initial" -> "Initial pseudostate";
            case "deepHistory" -> "Deep history";
            case "shallowHistory" -> "Shallow history";
            case "join" -> "Join";
            case "fork" -> "Fork";
            case "junction" -> "Junction";
            case "choice" -> "Choice";
            case "entryPoint" -> "Entry point";
            case "exitPoint" -> "Exit point";
            case "terminate" -> "Terminate";
            default -> "Pseudostate";
          };
      case "InteractionOperand" -> "Operand";
      case "CombinedFragment" -> literal(e, "interactionOperator");
      case "InterfaceRealization" -> "InterfaceRealization";
      default -> model.environment().stereotype(e.stereotype()).map(s -> s.label()).orElse(kind(e));
    };
  }

  /** The two ends of an association: end 0 typed by the owner, end 1 by its stored type. */
  private record End(
      UUID id,
      UUID type,
      String name,
      String multiplicity,
      String aggregation,
      boolean navigable,
      List<UUID> qualifiers) {}

  private static List<End> ends(Item association) {
    var out = new ArrayList<End>();
    if (!(association.values().get("ends") instanceof Many m)) return out;
    for (int i = 0; i < m.values().size(); i++) {
      if (!(m.values().get(i) instanceof Struct s)) continue;
      var f = s.fields();
      out.add(
          new End(
              s.memberId(),
              i == 0 ? association.ownerId() : f.get("type") instanceof Ref r ? r.target() : null,
              f.get("name") instanceof Text t ? t.value() : "",
              f.get("multiplicity") instanceof Text t ? t.value() : "1",
              f.get("aggregation") instanceof Literal l ? l.name() : "none",
              f.get("navigable") instanceof Bool b && b.value(),
              f.get("qualifiers") instanceof Many q
                  ? q.values().stream()
                      .filter(Ref.class::isInstance)
                      .map(v -> ((Ref) v).target())
                      .toList()
                  : List.of()));
    }
    return out;
  }

  // Identity and namespaces.

  private void assignIds(Item root) {
    var queue = new ArrayDeque<Item>(List.of(root));
    while (!queue.isEmpty()) {
      var e = queue.poll();
      var stored = ExternalIds.of(e).map(ExternalIds.Identity::id).orElse(null);
      var href = ExternalIds.of(e).map(ExternalIds.Identity::href).orElse(null);
      var library = UmlLibraries.href(model.environment(), e.id());
      var id =
          library != null
              ? "_library_" + e.id()
              : stored != null
                  ? stored
                  : href != null
                      ? "_href_" + UUID.nameUUIDFromBytes(href.getBytes(StandardCharsets.UTF_8))
                      : ExternalIds.nativeId(e.id());
      if (library != null) {
        // A library item is the OMG's own element: referenced by href and never written.
        ids.put(e.id(), id);
        hrefs.put(id, new XmlNode.Reference(library, "uml:" + kind(e)));
        if (kind(e).equals("Profile")) {
          prefixes.put(e.id(), Xmi.ncName(text(e, "name")));
          uris.put(e.id(), text(e, "uri"));
        }
        queue.addAll(children(e.id()));
        continue;
      }
      if (!id.matches("[\\p{L}_][\\p{L}\\p{N}_.-]*")) {
        report.add(
            new Loss(
                "ID_CHANGED",
                id,
                kind(e),
                "The stored identity is not an XML ID; a valid local ID was assigned"));
        id = Xmi.ncName(id);
      }
      if (usedIds.contains(id)) {
        report.add(
            new Loss(
                "DUPLICATE_EXTERNAL_ID",
                id,
                kind(e),
                "'"
                    + label(e)
                    + "' shares its stored XMI ID with another element and was written under "
                    + ExternalIds.nativeId(e.id())));
        id = ExternalIds.nativeId(e.id());
      }
      id = reserve(id);
      ids.put(e.id(), id);
      if (kind(e).equals("Profile")) {
        var prefix = Xmi.ncName(text(e, "name"));
        if (prefix.regionMatches(true, 0, "xm", 0, 2) || prefix.equals("uml"))
          prefix = "p_" + prefix;
        var base = prefix;
        for (int n = 2; prefixes.containsValue(prefix); n++) prefix = base + n;
        prefixes.put(e.id(), prefix);
        uris.put(
            e.id(),
            ExternalIds.of(e)
                .map(ExternalIds.Identity::uri)
                .orElse(text(e, "uri").isEmpty() ? Xmi.PROFILE_NS_PREFIX + id : text(e, "uri")));
      }
      queue.addAll(children(e.id()));
    }
  }

  /** Records every exported item UML owns elsewhere than its owner. */
  private void relocate() {
    for (var e : model.items()) {
      if (!ids.containsKey(e.id())) continue;
      var at = umlOwner(e);
      if (at != null && !at.equals(e.ownerId()) && ids.containsKey(at)) {
        moved.add(e.id());
        relocated.computeIfAbsent(at, k -> new ArrayList<>()).add(e);
      }
    }
  }

  /**
   * Where UML owns {@code e}, when that differs from its owner (its source, for a relationship);
   * null to keep the owner.
   */
  private UUID umlOwner(Item e) {
    return switch (kind(e)) {
      case "Usage" -> {
        var owner = item(e.ownerId());
        // A use from a socket to a ball is owned by the socket's usage in Architect, by the
        // package or component around it in UML.
        yield owner != null && (kind(owner).equals("Class") || kind(owner).equals("Usage"))
            ? container(e.ownerId())
            : null;
      }
      case "Dependency",
          "Abstraction",
          "Realization",
          "Association",
          "AssociationClass",
          "CommunicationPath",
          "Link" ->
          container(e.ownerId());
      case "ControlFlow", "ObjectFlow" -> flowOwner(e);
      case "Transition", "ProtocolTransition" ->
          uml.transitionOwner(e.ownerId(), ref(e, "target"))
              .orElseGet(
                  () -> {
                    var source = item(e.ownerId());
                    return source == null ? null : source.ownerId();
                  });
      case "Deployment" -> ref(e, "location");
      case "Message" -> ref(e, "enclosing");
      default -> null;
    };
  }

  /**
   * The activity or structured activity node UML owns a flow in: the nearest one enclosing its
   * source (the action owning a pin is skipped) that also encloses its target.
   */
  private UUID flowOwner(Item flow) {
    var target = ref(flow, "target");
    var seen = new HashSet<UUID>();
    var source = item(flow.ownerId());
    for (var at = source == null ? null : item(source.ownerId());
        at != null && seen.add(at.id());
        at = item(at.ownerId())) {
      if (uml.is(at, "StructuredActivityNode") && encloses(at.id(), target)) return at.id();
      if (!uml.is(at, "Action")) return at.id();
    }
    return source == null ? null : source.ownerId();
  }

  private boolean encloses(UUID ancestor, UUID id) {
    var seen = new HashSet<UUID>();
    for (var at = item(id); at != null && seen.add(at.id()); at = item(at.ownerId()))
      if (at.ownerId() != null && at.ownerId().equals(ancestor)) return true;
    return false;
  }

  /** The nearest model, package or component owning {@code id} (or {@code id} itself). */
  private UUID container(UUID id) {
    var seen = new HashSet<UUID>();
    var current = item(id);
    while (current != null
        && !(Kinds.CONTAINERS.contains(kind(current)) || kind(current).equals("Component"))
        && seen.add(current.id())) current = item(current.ownerId());
    return current == null ? null : current.id();
  }

  private String reserve(String preferred) {
    var candidate = preferred;
    for (int n = 2; !usedIds.add(candidate); n++) candidate = preferred + "_" + n;
    return candidate;
  }

  private String helper(String owner, String role) {
    return helperIds.computeIfAbsent(List.of(owner, role), k -> reserve(owner + role));
  }

  /**
   * Owned items in tree order, except that ordered members are grouped by kind and ties are broken
   * by XMI ID rather than UUID, so that a model imported from this file writes it again
   * identically.
   */
  private List<Item> children(UUID ownerId) {
    return sorted(new ArrayList<>(model.children(ownerId)));
  }

  /**
   * What UML owns under {@code ownerId}, in the order of {@link #children}: its children except
   * those written elsewhere, and the items {@link #umlOwner} places under it.
   */
  private List<Item> members(UUID ownerId) {
    var list = new ArrayList<Item>();
    for (var child : model.children(ownerId)) if (!moved.contains(child.id())) list.add(child);
    list.addAll(relocated.getOrDefault(ownerId, List.of()));
    return sorted(list);
  }

  private List<Item> sorted(List<Item> list) {
    list.sort(
        Comparator.<Item>comparingInt(e -> e.order() != null ? 0 : 1)
            .thenComparingInt(e -> Kinds.group(kind(e)))
            .thenComparing(
                e -> e.order() != null ? e.order().value() : label(e), Comparator.naturalOrder())
            .thenComparing(
                e ->
                    ids.containsKey(e.id())
                        ? ids.get(e.id())
                        : ExternalIds.of(e)
                            .map(ExternalIds.Identity::id)
                            .orElse(ExternalIds.nativeId(e.id()))));
    return list;
  }

  private String id(UUID item) {
    return ids.get(item);
  }

  /** The XMI ID of a referenced item; a missing target is reported and written as null. */
  private String ref(Item from, String field, UUID target) {
    if (target == null) return null;
    var id = ids.get(target);
    if (id == null)
      report.add(
          new Loss(
              "DANGLING_REFERENCE",
              id(from.id()),
              kind(from),
              field + " names " + target + ", which is not exported; the reference was omitted"));
    return id;
  }

  private void uuid(XmlNode n, Item e) {
    n.attr("xmi:uuid", ExternalIds.of(e).map(ExternalIds.Identity::uuid).orElse(null));
  }

  // Elements.

  private XmlNode node(XmlNode parent, String role, Item e) {
    var n =
        parent
            .add(role)
            .attr("xmi:type", "uml:" + Xmi.metaclass(kind(e)))
            .attr("xmi:id", id(e.id()));
    uuid(n, e);
    return n;
  }

  /**
   * Owned items in tree order, except those written elsewhere. Activity nodes and flows outside an
   * activity are written in an activity generated for their owner, as UML needs one (ADR 0008 §14);
   * every activity gets a partition representing each item responsible for its nodes.
   */
  private void contents(XmlNode n, Item owner) {
    var outside = new ArrayList<Item>();
    var ownerKind = kind(owner);
    for (var child : sequenced(owner, members(owner.id()))) {
      var childKind = kind(child);
      if (model.environment().libraryOf(child.id()).isPresent()) continue;
      // An interaction's actions are its own (UML Interaction::action).
      if (!ownerKind.equals("Activity")
          && !uml.is(owner, "ActivityNode")
          && !ownerKind.equals("Interaction")
          && isActivityContent(child)) {
        outside.add(child);
        continue;
      }
      if (childKind.equals("StereotypeApplication")) {
        applications.add(child);
        continue;
      }
      if (childKind.equals("Message")) continue;
      // Extensions are written in the profile, with their stereotype's other extensions.
      if (childKind.equals("Extension")) continue;
      // Qualifiers are written inside the association end they qualify.
      if ("qualifiers".equals(model.environment().ownerRole(owner, child))
          && (ownerKind.equals("Association") || ownerKind.equals("AssociationClass"))) continue;
      if (childKind.equals("Link") && linkAssociation(child) == null) {
        report.add(
            new Loss(
                "LINK_NOT_EXPORTED",
                id(child.id()),
                "Link",
                "Link '"
                    + label(child)
                    + "' is not an instance of an association, which UML requires to write it"));
        continue;
      }
      if (ownerKind.equals("Interaction") || ownerKind.equals("InteractionOperand")) {
        if (childKind.equals("Lifeline") || Kinds.FRAGMENTS.contains(childKind)) continue;
      }
      element(n, child, role(owner, child));
    }
    if (ownerKind.equals("Activity")) lanes(n, owner.id(), members(owner.id()));
    if (outside.isEmpty()) return;
    var activity =
        n.add(role(ownerKind, "Activity"))
            .attr("xmi:type", "uml:Activity")
            .attr("xmi:id", helper(id(owner.id()), "-activity"))
            .attr("name", label(owner));
    for (var child : outside) element(activity, child, role("Activity", kind(child)));
    lanes(activity, owner.id(), outside);
    report.add(
        new Loss(
            "ACTIVITY_GENERATED",
            id(owner.id()),
            ownerKind,
            outside.size()
                + " activity node(s) and flow(s) of '"
                + label(owner)
                + "' are outside an activity, which UML requires; they were written in a generated"
                + " activity '"
                + label(owner)
                + "'"));
  }

  /** A sequence node's members with its executable nodes first, in their sequence. */
  private List<Item> sequenced(Item owner, List<Item> members) {
    if (!kind(owner).equals("SequenceNode")) return members;
    var order = Uml.refs(owner, "executableNode");
    var out = new ArrayList<>(members);
    out.sort(
        Comparator.comparingInt(
            c -> order.contains(c.id()) ? order.indexOf(c.id()) : order.size()));
    return out;
  }

  private static boolean isActivityContent(Item e) {
    var k = kind(e);
    return Kinds.ACTIVITY_NODES.contains(k) || k.equals("ControlFlow") || k.equals("ObjectFlow");
  }

  /**
   * The swimlanes of an activity (real or generated for {@code ownerId}): one partition per item
   * responsible for any of {@code content}, representing it, in order of first use.
   */
  private void lanes(XmlNode activity, UUID ownerId, List<Item> content) {
    var responsible = new LinkedHashSet<UUID>();
    for (var e : content) {
      var r = Kinds.ACTIVITY_NODES.contains(kind(e)) ? ref(e, "responsible") : null;
      if (r != null && ids.containsKey(r)) responsible.add(r);
    }
    for (var r : responsible)
      activity
          .add("group")
          .attr("xmi:type", "uml:ActivityPartition")
          .attr("xmi:id", laneId(ownerId, r))
          .attr("name", Optional.ofNullable(item(r)).map(this::label).orElse(null))
          .attr("represents", id(r));
  }

  private String laneId(UUID ownerId, UUID responsible) {
    return helper(id(ownerId), "-lane-" + id(responsible));
  }

  /** The partitions a node is in: its partitions and the lane of its responsible item. */
  private String inPartition(Item e) {
    var out = new ArrayList<String>();
    var partitions = refs(e, "partition");
    if (partitions != null) out.add(partitions);
    var responsible = ref(e, "responsible");
    if (ref(e, "responsibleId", responsible) != null) out.add(laneId(e.ownerId(), responsible));
    return out.isEmpty() ? null : String.join(" ", out);
  }

  /**
   * The XMI role of an owned comment, constraint or value specification: its containment role's UML
   * name (a transition's guard is one of its owned rules); other items by their kind.
   */
  /**
   * Containment roles written under another UML name: a singular, or {@code ownedRule} for the
   * rules UML's {@code Transition::guard} and {@code Operation::precondition} (and so on) subset.
   */
  private static final Map<String, String> ROLE_NAMES =
      Map.ofEntries(
          Map.entry("ownedComments", "ownedComment"),
          Map.entry("ownedRules", "ownedRule"),
          Map.entry("values", "value"),
          Map.entry("operands", "operand"),
          Map.entry("subExpressions", "subExpression"),
          Map.entry("packagedElements", "packagedElement"),
          Map.entry("templateBindings", "templateBinding"),
          Map.entry("parameterSubstitutions", "parameterSubstitution"),
          Map.entry("ownedParameterSets", "ownedParameterSet"),
          Map.entry("conditions", "condition"),
          Map.entry("substitutions", "substitution"),
          Map.entry("preconditions", "ownedRule"),
          Map.entry("postconditions", "ownedRule"),
          Map.entry("bodyCondition", "ownedRule"),
          Map.entry("nestedClassifiers", "nestedClassifier"),
          Map.entry("ownedReceptions", "ownedReception"),
          Map.entry("collaborationUses", "collaborationUse"),
          Map.entry("triggers", "trigger"),
          Map.entry("deferrableTriggers", "deferrableTrigger"),
          Map.entry("connectionPoints", "connectionPoint"),
          Map.entry("connections", "connection"),
          Map.entry("stateInvariant", "ownedRule"),
          Map.entry("postCondition", "ownedRule"),
          Map.entry("nodes", "node"),
          Map.entry("variables", "variable"),
          Map.entry("handlers", "handler"),
          Map.entry("interruptibleRegions", "group"),
          Map.entry("actions", "action"),
          Map.entry("nestedArtifacts", "nestedArtifact"));

  /** Containment roles whose name is UML's. */
  private static final Set<String> UML_ROLES =
      Set.of(
          "ownedTemplateSignature",
          "ownedParameteredElement",
          "ownedDefault",
          "ownedActual",
          "mapping",
          "specification",
          "defaultValue",
          "weight",
          "condition",
          "nameExpression",
          "min",
          "max",
          "expr",
          "entry",
          "doActivity",
          "exit",
          "effect",
          "changeExpression",
          "when",
          "protocol",
          "conformance",
          "upperBound",
          "joinSpec",
          "localPrecondition",
          "localPostcondition",
          "inputValue",
          "outputValue",
          "argument",
          "result",
          "target",
          "value",
          "fromAction",
          "structuredNodeInput",
          "structuredNodeOutput",
          "object",
          "insertAt",
          "removeAt",
          "first",
          "second",
          "collection",
          "exception",
          "returnInformation",
          "replyValue",
          "trigger",
          "loopVariable",
          "clause",
          "formalGate",
          "actualGate",
          "cfragmentGate",
          "returnValue",
          "invariant",
          "generalOrdering",
          "minint",
          "maxint",
          "selector",
          "configuration");

  private String role(Item owner, Item child) {
    var kind = kind(child);
    var role = model.environment().ownerRole(owner, child);
    if (role != null) {
      var redefined = redefinedRole(owner, role);
      if (redefined != null) return redefined;
      if (role.equals("guard")) return uml.is(owner, "Transition") ? "ownedRule" : "guard";
      if (role.equals("ownedParameters") && Kinds.TEMPLATES.contains(kind)) return "ownedParameter";
      if (ROLE_NAMES.containsKey(role)) return ROLE_NAMES.get(role);
      if (UML_ROLES.contains(role)) return role;
    }
    return role(kind(owner), kind);
  }

  /**
   * The UML name of a role a specialization redefines: a conditional or loop node's outputs are its
   * results, a loop node's inputs its loop variable inputs, a send object action's argument its
   * request, and a sequence node's nodes its executable nodes.
   */
  private String redefinedRole(Item owner, String role) {
    return switch (role) {
      case "structuredNodeOutput" ->
          uml.is(owner, "ConditionalNode") || uml.is(owner, "LoopNode") ? "result" : null;
      case "structuredNodeInput" -> uml.is(owner, "LoopNode") ? "loopVariableInput" : null;
      case "argument" -> uml.is(owner, "SendObjectAction") ? "request" : null;
      case "nodes" -> uml.is(owner, "SequenceNode") ? "executableNode" : null;
      default -> null;
    };
  }

  private static String role(String owner, String kind) {
    return switch (kind) {
      case "Property", "Port" -> "ownedAttribute";
      case "Operation" -> "ownedOperation";
      case "Parameter" -> "ownedParameter";
      case "EnumerationLiteral" -> "ownedLiteral";
      case "Generalization" -> "generalization";
      case "InterfaceRealization" -> "interfaceRealization";
      case "ComponentRealization" -> "realization";
      case "Reception" -> "ownedReception";
      case "CollaborationUse" -> "collaborationUse";
      case "Connector" -> "ownedConnector";
      case "ExtensionPoint" -> "extensionPoint";
      case "Include" -> "include";
      case "Extend" -> "extend";
      case "PackageImport" -> "packageImport";
      case "ElementImport" -> "elementImport";
      case "ProfileApplication" -> "profileApplication";
      case "PackageMerge" -> "packageMerge";
      case "Deployment" -> "deployment";
      case "Manifestation" -> "manifestation";
      case "ActivityPartition" -> owner.equals("Activity") ? "group" : "subpartition";
      case "ControlFlow", "ObjectFlow" -> "edge";
      case "Slot" -> "slot";
      case "Region" -> "region";
      case "Transition", "ProtocolTransition" -> "transition";
      case "Lifeline" -> "lifeline";
      case "CombinedFragment" -> "fragment";
      case "InteractionOperand" -> "operand";
      case "Message" -> "message";
      case "UseCase" -> Kinds.SUBJECTS.contains(owner) ? "ownedUseCase" : "packagedElement";
      case "Activity",
          "StateMachine",
          "ProtocolStateMachine",
          "Interaction",
          "OpaqueBehavior",
          "FunctionBehavior" ->
          Kinds.CONTAINERS.contains(owner) ? "packagedElement" : "ownedBehavior";
      case "Trigger" -> "trigger";
      case "Clause" -> "clause";
      case "Node", "Device", "ExecutionEnvironment" ->
          Kinds.DEPLOYMENT_TARGETS.contains(owner) ? "nestedNode" : "packagedElement";
      default -> {
        if (Kinds.ACTIVITY_NODES.contains(kind)) yield "node";
        if (Kinds.VERTICES.contains(kind)) yield "subvertex";
        yield "packagedElement";
      }
    };
  }

  private void element(XmlNode parent, Item e, String role) {
    var n = node(parent, role, e);
    name(n, e);
    var kind = kind(e);
    if (uml.is(e, "Package")) packageNodes.put(e.id(), n);
    switch (kind) {
      case "Package" -> {
        visibility(n, e);
        if (!text(e, "uri").isEmpty()) n.attr("URI", text(e, "uri"));
      }
      case "EnumerationLiteral" -> visibility(n, e);
      case "Class",
          "Component",
          "Actor",
          "Node",
          "Device",
          "ExecutionEnvironment",
          "Interface",
          "PrimitiveType",
          "DataType",
          "Enumeration",
          "Activity",
          "StateMachine",
          "ProtocolStateMachine",
          "Interaction",
          "Signal",
          "Collaboration",
          "AssociationClass" -> {
        visibility(n, e);
        flag(n, e, "isAbstract");
        if (Kinds.BEHAVIORS.contains(kind)) rules(n, e);
      }
      case "OpaqueBehavior", "FunctionBehavior" -> {
        visibility(n, e);
        flag(n, e, "isAbstract");
        rules(n, e);
      }
      case "Trigger" -> n.attr("event", ref(e, "event", ref(e, "event")));
      case "CallEvent" -> {
        visibility(n, e);
        n.attr("operation", ref(e, "operation", ref(e, "operation")));
      }
      case "SignalEvent", "AnyReceiveEvent", "ChangeEvent", "TimeEvent" -> visibility(n, e);
      case "Association" -> {
        if (!literal(e, "visibility").equals("public")) visibility(n, e);
        if (Uml.bool(e, "isAbstract")) flag(n, e, "isAbstract");
      }
      case "Reception" -> visibility(n, e);
      case "CollaborationUse" -> n.attr("type", ref(e, "type", ref(e, "type")));
      case "ComponentRealization" -> {
        var supplier = ref(e, "supplier", ref(e, "supplier"));
        n.attr("client", id(e.ownerId()))
            .attr("supplier", supplier)
            .attr("realizingClassifier", supplier);
      }
      case "Connector" -> {
        n.attr("type", ref(e, "type", ref(e, "type")));
        n.attr("contract", refs(e, "contract"));
      }
      case "Property" -> {
        visibility(n, e);
        flag(n, e, "isStatic");
        n.attr("type", ref(e, "typeId", ref(e, "type")));
      }
      case "Operation" -> {
        visibility(n, e);
        flag(n, e, "isAbstract");
        flag(n, e, "isStatic");
        rules(n, e);
      }
      case "Parameter" -> {
        n.attr("direction", literal(e, "direction"));
        n.attr("type", ref(e, "typeId", ref(e, "type")));
      }
      case "Port" -> {
        visibility(n, e);
        n.attr("aggregation", "composite");
        n.attr("type", ref(e, "typeId", ref(e, "type")));
      }
      case "Generalization" -> n.attr("general", ref(e, "generalId", ref(e, "general")));
      case "InterfaceRealization" -> {
        var contract = ref(e, "contractId", ref(e, "contract"));
        n.attr("client", id(e.ownerId())).attr("supplier", contract).attr("contract", contract);
      }
      case "Dependency", "Usage" -> {
        // Written only when it is not the default, so dependencies export as before.
        if (!literal(e, "visibility").equals("public")) visibility(n, e);
        n.attr("client", id(e.ownerId()))
            .attr("supplier", ref(e, "supplierId", ref(e, "supplier")));
      }
      case "UseCase" -> {
        visibility(n, e);
        flag(n, e, "isAbstract");
      }
      case "Include" -> n.attr("addition", ref(e, "additionId", ref(e, "addition")));
      case "Extend" ->
          n.attr("extendedCase", ref(e, "extendedCaseId", ref(e, "extendedCase")))
              .attr("extensionLocation", ref(e, "extensionPointId", ref(e, "extensionLocation")));
      case "Profile" -> {
        visibility(n, e);
        n.attr("URI", uris.get(e.id()));
      }
      case "PackageImport" -> {
        n.attr("importedPackage", ref(e, "importedPackageId", ref(e, "importedPackage")));
        var visibility = literal(e, "visibility");
        if (!visibility.isEmpty() && !visibility.equals("public")) n.attr("visibility", visibility);
      }
      case "ElementImport" -> {
        n.attr("importedElement", ref(e, "importedElement", ref(e, "importedElement")));
        if (!text(e, "alias").isEmpty()) n.attr("alias", text(e, "alias"));
        if (literal(e, "visibility").equals("private")) n.attr("visibility", "private");
      }
      case "ProfileApplication" -> {
        n.attr("appliedProfile", ref(e, "appliedProfile", ref(e, "appliedProfile")));
        flag(n, e, "isStrict");
      }
      case "PackageMerge" ->
          n.attr("mergedPackage", ref(e, "mergedPackageId", ref(e, "mergedPackage")));
      case "Artifact", "DeploymentSpecification" -> {
        visibility(n, e);
        var fileName = text(e, "fileName");
        if (!fileName.isEmpty()) n.attr("fileName", fileName);
        for (var key : List.of("deploymentLocation", "executionLocation"))
          if (!text(e, key).isEmpty()) n.attr(key, text(e, key));
      }
      case "InformationItem" -> {
        visibility(n, e);
        flag(n, e, "isAbstract");
      }
      case "InformationFlow" -> visibility(n, e);
      case "Deployment" ->
          n.attr("client", ref(e, "locationId", ref(e, "location")))
              .attr("supplier", id(e.ownerId()))
              .attr("deployedArtifact", id(e.ownerId()));
      case "Manifestation" -> {
        var utilized = ref(e, "utilizedElementId", ref(e, "utilizedElement"));
        n.attr("client", id(e.ownerId()))
            .attr("supplier", utilized)
            .attr("utilizedElement", utilized);
      }
      case "OpaqueAction",
          "StructuredActivityNode",
          "ConditionalNode",
          "SequenceNode",
          "InitialNode",
          "ActivityFinalNode",
          "FlowFinalNode",
          "DecisionNode",
          "MergeNode",
          "ForkNode",
          "JoinNode" ->
          n.attr("inPartition", inPartition(e));
      case "ActivityParameterNode",
          "InputPin",
          "OutputPin",
          "ValuePin",
          "ActionInputPin",
          "Variable" -> {
        n.attr("type", ref(e, "type", ref(e, "type")));
        if (!kind.equals("Variable")) n.attr("inPartition", inPartition(e));
        // UML pins are unique unless told otherwise; Architect's are not.
        if (Kinds.PINS.contains(kind) && !Uml.bool(e, "isUnique")) n.attr("isUnique", "false");
      }
      case "ExceptionHandler" -> {}
      case "ExpansionNode" ->
          n.attr("type", ref(e, "type", ref(e, "type"))).attr("inPartition", inPartition(e));
      case "Clause" -> n.attr("test", refs(e, "test")).attr("body", refs(e, "body"));
      case "CallBehaviorAction" ->
          n.attr("behavior", ref(e, "behaviorId", ref(e, "behavior")))
              .attr("inPartition", inPartition(e));
      case "LoopNode" -> n.attr("test", refs(e, "test")).attr("inPartition", inPartition(e));
      case "ExpansionRegion" ->
          n.attr("inputElement", expansionNodes(e, "regionAsInput"))
              .attr("outputElement", expansionNodes(e, "regionAsOutput"))
              .attr("inPartition", inPartition(e));
      case "CreateObjectAction", "ReadExtentAction", "ReadIsClassifiedObjectAction" ->
          n.attr("classifier", ref(e, "classifier", ref(e, "classifier")))
              .attr("inPartition", inPartition(e));
      case "ClearAssociationAction" ->
          n.attr("association", ref(e, "association", ref(e, "association")))
              .attr("inPartition", inPartition(e));
      case "ReadLinkObjectEndAction" -> {
        var association = item(ref(e, "association"));
        var index = e.values().get("end") instanceof Int i ? i.value().intValue() - 1 : -1;
        var ends = association == null ? List.<End>of() : ends(association);
        if (index >= 0 && index < ends.size())
          n.attr("end", endIds(association, ends.stream().map(End::id).toList()).get(index));
        n.attr("inPartition", inPartition(e));
      }
      case "ReadLinkObjectEndQualifierAction" ->
          n.attr("qualifier", ref(e, "qualifier", ref(e, "qualifier")))
              .attr("inPartition", inPartition(e));
      case "AcceptEventAction",
          "AcceptCallAction",
          "ReplyAction",
          "UnmarshallAction",
          "SendSignalAction",
          "BroadcastSignalAction",
          "SendObjectAction",
          "DestroyObjectAction",
          "ReadSelfAction",
          "ReclassifyObjectAction",
          "ReduceAction",
          "RaiseExceptionAction",
          "StartClassifierBehaviorAction",
          "StartObjectBehaviorAction",
          "TestIdentityAction",
          "ValueSpecificationAction",
          "ReadStructuralFeatureAction",
          "AddStructuralFeatureValueAction",
          "RemoveStructuralFeatureValueAction",
          "ClearStructuralFeatureAction",
          "ReadVariableAction",
          "AddVariableValueAction",
          "RemoveVariableValueAction",
          "ClearVariableAction",
          "ReadLinkAction",
          "CreateLinkAction",
          "CreateLinkObjectAction",
          "DestroyLinkAction" ->
          n.attr("inPartition", inPartition(e));
      case "CallOperationAction" ->
          n.attr("operation", ref(e, "operationId", ref(e, "operation")))
              .attr("inPartition", inPartition(e));
      case "CentralBufferNode", "DataStoreNode" ->
          n.attr("type", ref(e, "typeId", ref(e, "type"))).attr("inPartition", inPartition(e));
      case "ControlFlow", "ObjectFlow" -> {
        var target = ref(e, "target");
        n.attr("source", id(e.ownerId())).attr("target", ref(e, "targetId", target));
        n.attr("inPartition", refs(e, "partition"));
        var activityEnds =
            Stream.of(e.ownerId(), target)
                .map(this::item)
                .filter(end -> end != null && kind(end).equals("Activity"))
                .map(end -> "'" + label(end) + "'")
                .toList();
        if (!activityEnds.isEmpty())
          report.add(
              new Loss(
                  "FLOW_END_NOT_A_NODE",
                  id(e.id()),
                  kind,
                  label(e)
                      + " starts or ends at activity "
                      + String.join(" and ", activityEnds)
                      + "; UML flows join activity nodes, so other tools may expect a call"
                      + " behavior action there (written as is)"));
      }
      case "Pseudostate" -> n.attr("kind", literal(e, "kind"));
      case "Transition", "ProtocolTransition" -> {
        if (!literal(e, "kind").equals("external")) n.attr("kind", literal(e, "kind"));
        n.attr("source", id(e.ownerId())).attr("target", ref(e, "targetId", ref(e, "target")));
        // A protocol transition's precondition redefines the guard.
        var guard = uml.part(e, "guard");
        if (guard != null)
          n.attr(kind.equals("ProtocolTransition") ? "preCondition" : "guard", id(guard.id()));
        var post = uml.part(e, "postCondition");
        if (post != null) n.attr("postCondition", id(post.id()));
      }
      case "State", "FinalState" -> {
        var invariant = uml.part(e, "stateInvariant");
        if (invariant != null) n.attr("stateInvariant", id(invariant.id()));
      }
      case "Lifeline" -> {
        // A stored represents is written generically; else a property of the interaction stands
        // for the lifeline's type or object.
        if (represents(e)) n.attr("represents", helper(id(e.id()), "-represents"));
        var type = ref(e, "type");
        var instance = ref(e, "instance");
        if (type == null || !ids.containsKey(type)) ref(e, "typeId", type);
        if (instance == null || !ids.containsKey(instance)) ref(e, "instanceId", instance);
      }
      case "InstanceSpecification" -> n.attr("classifier", refs(e, "classifier"));
      case "Abstraction", "Realization", "Substitution" -> {
        if (!literal(e, "visibility").equals("public")) visibility(n, e);
        var supplier = ref(e, "supplierId", ref(e, "supplier"));
        n.attr("client", id(e.ownerId())).attr("supplier", supplier);
        if (kind.equals("Substitution")) n.attr("contract", supplier);
      }
      case "GeneralizationSet" -> visibility(n, e);
      case "Extension" -> {
        var stereotype = item(e.ownerId());
        if (text(e, "name").isEmpty() && stereotype != null)
          n.attr("name", Xmi.extensionName(Xmi.ncName(text(stereotype, "name")), metaclass(e)));
        if (!literal(e, "visibility").equals("public")) visibility(n, e);
        n.attr("memberEnd", helper(id(e.id()), "-end") + " " + helper(id(e.id()), "-base"));
      }
      case "Slot" ->
          n.attr("definingFeature", ref(e, "definingFeatureId", ref(e, "definingFeature")));
      case "Link" -> n.attr("classifier", id(ref(e, "association")));
      case "Message" -> {
        n.attr("messageSort", literal(e, "messageSort"));
        n.attr("sendEvent", messageEnd(e, true)).attr("receiveEvent", messageEnd(e, false));
      }
      case "CombinedFragment", "ConsiderIgnoreFragment" ->
          n.attr("interactionOperator", literal(e, "interactionOperator"));
      case "ActionExecutionSpecification", "BehaviorExecutionSpecification" -> {
        n.attr("start", occurrenceOn(item(Uml.ref(e, "start")), Uml.ref(e, "covered")))
            .attr("finish", occurrenceOn(item(Uml.ref(e, "finish")), Uml.ref(e, "covered")));
        if (kind.equals("BehaviorExecutionSpecification"))
          n.attr("behavior", ref(e, "behavior", ref(e, "behavior")));
      }
      case "GeneralOrdering" ->
          n.attr("before", occurrence(item(Uml.ref(e, "before")), literal(e, "beforeEnd")))
              .attr("after", occurrence(item(Uml.ref(e, "after")), literal(e, "afterEnd")));
      case "Comment" -> n.attr("annotatedElement", refs(e, "annotatedElement"));
      case "Constraint",
          "IntervalConstraint",
          "TimeConstraint",
          "DurationConstraint",
          "InteractionConstraint" -> {
        n.attr("constrainedElement", refs(e, "constrainedElement"));
        if (e.values().get("firstEvent") instanceof Bool b && !b.value())
          n.attr("firstEvent", "false");
      }
      case "TimeObservation" -> {
        n.attr("event", ref(e, "event", ref(e, "event")));
        if (!Uml.bool(e, "firstEvent")) n.attr("firstEvent", "false");
      }
      case "DurationObservation" -> n.attr("event", refs(e, "event"));
      default -> {
        if (Kinds.VALUES.contains(kind)) valueAttributes(n, e);
      }
    }
    generic(n, e);
    documentation(n, e);
    switch (kind) {
      case "Property" -> {
        multiplicity(n, e);
        contents(n, e);
      }
      case "Parameter", "Port" -> {
        multiplicity(n, e);
        contents(n, e);
      }
      case "Operation" -> contents(n, e);
      case "CollaborationUse" -> {
        if (e.values().get("roleBindings") instanceof Many m)
          for (int i = 0; i < m.values().size(); i++)
            if (m.values().get(i) instanceof Struct b)
              n.add("roleBinding")
                  .attr("xmi:type", "uml:Dependency")
                  .attr("xmi:id", helper(ExternalIds.nativeId(b.memberId()), ""))
                  .attr("client", ref(e, "roleBindings[" + i + "].element", field(b, "element")))
                  .attr("supplier", ref(e, "roleBindings[" + i + "].role", field(b, "role")));
        contents(n, e);
      }
      case "Association", "AssociationClass" -> {
        var ends = ends(e);
        var endIds = endIds(e, ends.stream().map(End::id).toList());
        n.attr("memberEnd", String.join(" ", endIds));
        var navigable = new ArrayList<String>();
        for (int i = 0; i < ends.size(); i++)
          if (ends.get(i).navigable()) navigable.add(endIds.get(i));
        if (!navigable.isEmpty()) n.attr("navigableOwnedEnd", String.join(" ", navigable));
        for (int i = 0; i < ends.size(); i++) {
          var end = ends.get(i);
          var p =
              n.add("ownedEnd")
                  .attr("xmi:type", "uml:Property")
                  .attr("xmi:id", endIds.get(i))
                  .attr("name", end.name().isEmpty() ? null : end.name())
                  .attr("type", ref(e, "ends[" + i + "].typeId", end.type()))
                  .attr("association", id(e.id()));
          // UML 2.5.1 §11.5.4: the aggregation is set on the part's end, as the model stores it.
          if (!end.aggregation().equals("none")) p.attr("aggregation", end.aggregation());
          multiplicity(p, endIds.get(i), end.multiplicity());
          for (var q : end.qualifiers()) {
            var qualifier = item(q);
            if (qualifier != null && ids.containsKey(q)) element(p, qualifier, "qualifier");
          }
        }
        contents(n, e);
      }
      case "CommunicationPath" -> {
        var endIds = endIds(e, List.of());
        n.attr("memberEnd", endIds.get(0) + " " + endIds.get(1));
        for (int i = 0; i < 2; i++)
          n.add("ownedEnd")
              .attr("xmi:type", "uml:Property")
              .attr("xmi:id", endIds.get(i))
              .attr("type", i == 0 ? id(e.ownerId()) : ref(e, "targetId", ref(e, "target")))
              .attr("association", id(e.id()));
        contents(n, e);
      }
      case "Connector" -> {
        // UML needs the part of a port on a part; an unambiguous one is inferred (UmlStructure).
        var structure = UmlStructure.of(uml);
        for (var end : structure.ends(e)) {
          var endId = helper(ExternalIds.nativeId(end.memberId()), "");
          var x =
              n.add("end")
                  .attr("xmi:type", "uml:ConnectorEnd")
                  .attr("xmi:id", endId)
                  .attr("role", ref(e, "ends[" + end.index() + "].role", end.role()))
                  .attr(
                      "partWithPort",
                      ref(
                          e,
                          "ends[" + end.index() + "].partWithPort",
                          structure.partWithPort(e, end)));
          if (end.multiplicity() != null) multiplicity(x, endId, end.multiplicity());
        }
        contents(n, e);
      }
      case "Profile" -> {
        var metaclasses = new TreeSet<String>();
        for (var child : children(e.id()))
          if (kind(child).equals("Stereotype"))
            for (var x : extensions(child)) metaclasses.add(metaclass(x));
        for (var metaclass : metaclasses)
          n.add("metaclassReference")
              .attr("xmi:type", "uml:ElementImport")
              .attr("xmi:id", helper(id(e.id()), "-metaclass_" + metaclass))
              .add("importedElement")
              .attr("xmi:type", "uml:Class")
              .attr("href", Xmi.UML_METAMODEL + "#" + metaclass);
        contents(n, e);
        for (var child : children(e.id()))
          if (kind(child).equals("Stereotype")) metaclassExtensions(n, child);
      }
      case "Stereotype" -> {
        // Visibility is written only when it is not the default, so stereotypes export as before.
        if (!literal(e, "visibility").equals("public")) visibility(n, e);
        flag(n, e, "isAbstract");
        var extensions = extensions(e);
        if (extensions.stream().anyMatch(x -> literal(x, "metaclass").equals("Link")))
          report.add(
              new Loss(
                  "METACLASS_GENERALIZED",
                  id(e.id()),
                  "Stereotype",
                  "Links are instance specifications in UML: the extension of Link is written as"
                      + " one of InstanceSpecification, which imports as extending objects"));
        for (var x : extensions) {
          var baseId = helper(id(x.id()), "-base");
          var base =
              n.add("ownedAttribute")
                  .attr("xmi:type", "uml:Property")
                  .attr("xmi:id", baseId)
                  .attr("name", "base_" + metaclass(x))
                  .attr("association", id(x.id()));
          base.add("type")
              .attr("xmi:type", "uml:Class")
              .attr("href", Xmi.UML_METAMODEL + "#" + metaclass(x));
          // Stereotype::base_property_multiplicity_single_extension and _multiple_extension.
          if (extensions.size() > 1) multiplicity(base, baseId, "0..1");
        }
        if (e.values().get("icons") instanceof Many icons)
          for (var v : icons.values())
            if (v instanceof Struct icon) {
              var image =
                  n.add("icon")
                      .attr("xmi:type", "uml:Image")
                      .attr("xmi:id", helper(ExternalIds.nativeId(icon.memberId()), ""));
              for (var key : List.of("content", "format", "location"))
                if (icon.fields().get(key) instanceof Text t && !t.value().isEmpty())
                  image.attr(key, t.value());
            }
        contents(n, e);
      }
      case "OpaqueBehavior", "FunctionBehavior" -> {
        for (var key : List.of("body", "language"))
          if (e.values().get(key) instanceof Many m)
            for (var v : m.values()) if (v instanceof Text t) n.add(key).text(t.value());
        contents(n, e);
      }
      case "Interaction" -> {
        for (var child : children(e.id()))
          if (kind(child).equals("Lifeline")) element(n, child, "lifeline");
        for (var child : children(e.id()))
          if (kind(child).equals("Lifeline") && represents(child)) {
            var type = ref(child, "type");
            var instance = ref(child, "instance");
            var name = text(child, "name");
            var property =
                n.add("ownedAttribute")
                    .attr("xmi:type", "uml:Property")
                    .attr("xmi:id", helper(id(child.id()), "-represents"))
                    .attr("name", name.isEmpty() ? null : name)
                    .attr("type", type == null ? null : id(type));
            if (instance != null && ids.containsKey(instance))
              property
                  .add("defaultValue")
                  .attr("xmi:type", "uml:InstanceValue")
                  .attr("xmi:id", helper(id(child.id()), "-instance"))
                  .attr("instance", id(instance));
          }
        fragments(n, e.id());
        contents(n, e);
        messages(n, e.id());
      }
      case "Comment" -> {
        if (e.values().get("body") instanceof Text t) n.add("body").text(t.value());
        contents(n, e);
      }
      case "OpaqueExpression", "OpaqueAction" -> {
        for (var language : texts(e, "language")) n.add("language").text(language);
        for (var body : texts(e, "body")) n.add("body").text(body);
        contents(n, e);
      }
      case "InputPin", "OutputPin", "ValuePin", "ActionInputPin", "Variable" -> {
        multiplicity(n, e);
        contents(n, e);
      }
      case "ReadLinkAction", "CreateLinkAction", "CreateLinkObjectAction", "DestroyLinkAction" -> {
        endData(n, e);
        contents(n, e);
      }
      case "DurationConstraint", "DurationObservation" -> {
        if (e.values().get("firstEvent") instanceof Many m)
          for (var v : m.values())
            if (v instanceof Bool b) n.add("firstEvent").text(Boolean.toString(b.value()));
        contents(n, e);
      }
      case "Link" -> {
        var association = linkAssociation(e);
        var ends = ends(association);
        var endIds = endIds(association, ends.stream().map(End::id).toList());
        int sourceEnd = uml.sourceEnd(e);
        linkSlot(n, e, "-source", endIds.get(sourceEnd), id(e.ownerId()));
        linkSlot(n, e, "-target", endIds.get(1 - sourceEnd), ref(e, "targetId", ref(e, "target")));
        contents(n, e);
      }
      case "Extension" -> {
        var stereotype = item(e.ownerId());
        var end =
            n.add("ownedEnd")
                .attr("xmi:type", "uml:ExtensionEnd")
                .attr("xmi:id", helper(id(e.id()), "-end"))
                .attr(
                    "name",
                    "extension_" + Xmi.ncName(stereotype == null ? "" : text(stereotype, "name")))
                .attr("type", stereotype == null ? null : id(stereotype.id()))
                .attr("aggregation", "composite")
                .attr("association", id(e.id()));
        // A required extension's stereotype end has multiplicity 1, an optional one 0..1.
        if (Uml.bool(e, "isRequired"))
          end.add("lowerValue")
              .attr("xmi:type", "uml:LiteralInteger")
              .attr("xmi:id", helper(id(e.id()), "-end-lower"))
              .attr("value", "1");
        contents(n, e);
      }
      case "InteractionOperand" -> {
        fragments(n, e.id());
        contents(n, e);
      }
      default -> contents(n, e);
    }
    extensions(n, e);
  }

  /**
   * A lifeline is written with a represented property when it is typed or represents an object that
   * is exported; the property carries the type and, as its default value, the object.
   */
  private boolean represents(Item lifeline) {
    if (ref(lifeline, "represents") != null) return false;
    var type = ref(lifeline, "type");
    var instance = ref(lifeline, "instance");
    return (type != null && ids.containsKey(type))
        || (instance != null && ids.containsKey(instance));
  }

  /** The exported association a link is an instance of; null when it has none. */
  private Item linkAssociation(Item link) {
    var association = ref(link, "association");
    if (association == null || !ids.containsKey(association)) return null;
    var a = item(association);
    return a != null && kind(a).equals("Association") && ends(a).size() == 2 ? a : null;
  }

  /** One end of a link: a slot defined by the association's member end, naming the object. */
  private void linkSlot(XmlNode n, Item link, String suffix, String memberEnd, String object) {
    var slot =
        n.add("slot")
            .attr("xmi:type", "uml:Slot")
            .attr("xmi:id", helper(id(link.id()), suffix))
            .attr("definingFeature", memberEnd);
    slot.add("value")
        .attr("xmi:type", "uml:InstanceValue")
        .attr("xmi:id", helper(id(link.id()), suffix + "-value"))
        .attr("instance", object);
  }

  private static UUID field(Struct s, String key) {
    return s.fields().get(key) instanceof Ref r ? r.target() : null;
  }

  /** The XMI IDs of a relationship's member ends: stored ones, else from the end member IDs. */
  private List<String> endIds(Item relationship, List<UUID> members) {
    return memberEndIds.computeIfAbsent(
        relationship.id(),
        unused -> {
          var stored =
              ExternalIds.of(relationship).map(ExternalIds.Identity::ends).orElse(List.of());
          var preferred =
              !members.isEmpty() && stored.size() == members.size()
                      || members.isEmpty() && stored.size() == 2
                  ? stored
                  : !members.isEmpty()
                      ? members.stream().map(ExternalIds::nativeId).toList()
                      : List.of(
                          id(relationship.id()) + "-source", id(relationship.id()) + "-target");
          return preferred.stream()
              .map(
                  value ->
                      reserve(
                          value.matches("[\\p{L}_][\\p{L}\\p{N}_.-]*") ? value : Xmi.ncName(value)))
              .toList();
        });
  }

  /** A stereotype's extensions, in order. */
  private List<Item> extensions(Item stereotype) {
    return children(stereotype.id()).stream().filter(c -> kind(c).equals("Extension")).toList();
  }

  /** The UML metaclass an extension extends. */
  private static String metaclass(Item extension) {
    return Xmi.metaclass(literal(extension, "metaclass"));
  }

  /**
   * The {@code uml:Extension} elements joining a stereotype to its metaclasses, written in the
   * profile; the stereotype owns them in Architect (UB-S3 decision).
   */
  private void metaclassExtensions(XmlNode profile, Item stereotype) {
    for (var x : extensions(stereotype)) element(profile, x, "packagedElement");
  }

  /** The messages and combined fragments of an owner, in order, as UML fragments. */
  private void fragments(XmlNode n, UUID ownerId) {
    for (var fragment : members(ownerId)) {
      switch (kind(fragment)) {
        case "Message" -> {
          // Gates are message ends of their own, and lost and found messages lack one end.
          if (uml.is(fragment.ownerId(), "Lifeline"))
            occurrence(
                n, fragment, "-send", fragment.ownerId(), "uml:MessageOccurrenceSpecification");
          if (uml.is(Uml.ref(fragment, "receiver"), "Lifeline"))
            occurrence(
                n,
                fragment,
                "-receive",
                ref(fragment, "receiver"),
                literal(fragment, "messageSort").equals("deleteMessage")
                    ? "uml:DestructionOccurrenceSpecification"
                    : "uml:MessageOccurrenceSpecification");
        }
        default -> {
          if (Kinds.FRAGMENTS.contains(kind(fragment))) element(n, fragment, "fragment");
        }
      }
    }
  }

  /**
   * A message's send or receive event: the occurrence on its lifeline, the gate it leaves or
   * reaches, or none for the missing end of a lost or found message.
   */
  private String messageEnd(Item m, boolean send) {
    var end = send ? m.ownerId() : Uml.ref(m, "receiver");
    if (uml.is(end, "Lifeline")) return helper(id(m.id()), send ? "-send" : "-receive");
    return uml.is(end, "Gate") ? id(end) : null;
  }

  /** The XMI ID of a message's send or receive occurrence, or null. */
  private String occurrence(Item m, String end) {
    return m == null ? null : messageEnd(m, end.equals("send"));
  }

  /** The occurrence of a message on a lifeline: its receive event there, else its send event. */
  private String occurrenceOn(Item m, UUID lifeline) {
    if (m == null) return null;
    return messageEnd(m, !(lifeline != null && lifeline.equals(Uml.ref(m, "receiver"))));
  }

  private void occurrence(XmlNode n, Item m, String suffix, UUID lifeline, String type) {
    n.add("fragment")
        .attr("xmi:type", type)
        .attr("xmi:id", helper(id(m.id()), suffix))
        .attr("covered", suffix.equals("-send") ? id(lifeline) : ref(m, "targetId", lifeline))
        .attr("message", id(m.id()));
  }

  /** Every message of an interaction, including those in operands, in tree order. */
  private void messages(XmlNode n, UUID ownerId) {
    for (var child : members(ownerId)) {
      var k = kind(child);
      if (k.equals("Message")) element(n, child, "message");
      if (k.equals("CombinedFragment") || k.equals("InteractionOperand")) messages(n, child.id());
    }
  }

  private void application(XmlNode xmi, Item a) {
    var stereotype = item(ref(a, "stereotype"));
    if (stereotype != null && !kind(stereotype).equals("Stereotype")) stereotype = null;
    var base = item(a.ownerId());
    if (stereotype == null || base == null || !prefixes.containsKey(stereotype.ownerId())) {
      report.add(
          new Loss(
              "DANGLING_REFERENCE",
              id(a.id()),
              "StereotypeApplication",
              "The application's stereotype is missing; the application was not written"));
      return;
    }
    var stereotypeName = text(stereotype, "name");
    var name = Xmi.ncName(stereotypeName);
    if (!name.equals(stereotypeName)) renamed(a, "stereotype '" + stereotypeName + "'", name);
    var n = xmi.add(prefixes.get(stereotype.ownerId()) + ":" + name).attr("xmi:id", id(a.id()));
    uuid(n, a);
    n.attr("base_" + Xmi.metaclass(kind(base)), id(base.id()));
    var values = taggedValues(a);
    var written = new HashSet<String>();
    for (var tag : children(stereotype.id())) {
      var value = values.get(tag.id());
      if (value == null) continue;
      var tagLabel = label(tag);
      var attribute = Xmi.ncName(tagLabel);
      if (attribute.startsWith("base_")
          || attribute.equals("xmlns")
          || attribute.startsWith("xmi")
          || !written.add(attribute)) {
        report.add(
            new Loss(
                "TAG_NOT_EXPORTED",
                id(a.id()),
                "StereotypeApplication",
                "Tag '" + tagLabel + "' cannot be written as attribute " + attribute));
        continue;
      }
      if (!attribute.equals(tagLabel)) renamed(a, "tag '" + tagLabel + "'", attribute);
      n.attr(attribute, value);
    }
    identityExtension(n, a);
    if (!text(a, "documentation").isEmpty() || hasForeignExtensions(a))
      report.add(
          new Loss(
              "APPLICATION_DETAILS_NOT_EXPORTED",
              id(a.id()),
              "StereotypeApplication",
              "Documentation and extensions of stereotype applications are not written"));
  }

  /** An application's tagged values by tag definition. */
  private static Map<UUID, String> taggedValues(Item application) {
    var out = new HashMap<UUID, String>();
    if (application.values().get("values") instanceof Many m)
      for (var v : m.values())
        if (v instanceof Struct s && s.fields().get("tag") instanceof Ref tag)
          out.put(tag.target(), s.fields().get("value") instanceof Text t ? t.value() : "");
    return out;
  }

  private void renamed(Item e, String what, String written) {
    report.add(
        new Loss(
            "NAME_CHANGED",
            id(e.id()),
            kind(e),
            "The " + what + " was encoded as XML name " + written));
  }

  // Values.

  private void name(XmlNode n, Item e) {
    if (!Kinds.hasName(kind(e))) return;
    var name = text(e, "name");
    if (!name.isEmpty()) n.attr("name", name);
  }

  private static void visibility(XmlNode n, Item e) {
    var v = literal(e, "visibility");
    n.attr("visibility", v.isEmpty() ? "public" : v);
  }

  /**
   * The UML flags ({@link Kinds#FLAGS}) that differ from their declared default and the UML
   * references ({@link Kinds#REFERENCES}) the item's stereotype declares.
   */
  private void generic(XmlNode n, Item e) {
    for (var p : model.environment().properties(e.stereotype())) {
      var key = p.key();
      if (p.derived()) continue;
      var value = e.values().get(key);
      if (Kinds.FLAGS.contains(key) && value != null && !value.equals(p.defaultValue()))
        n.attr(
            key,
            switch (value) {
              case Bool b -> Boolean.toString(b.value());
              case Literal l -> l.name();
              default -> null;
            });
      else if (Kinds.REFERENCES.contains(key) && value != null)
        n.attr(attribute(e, key), value instanceof Many ? refs(e, key) : ref(e, key, ref(e, key)));
    }
  }

  /** The XMI attribute of a reference: a state machine's redefined behaviors are extended. */
  private String attribute(Item e, String key) {
    return key.equals("redefinedBehavior") && uml.is(e, "StateMachine")
        ? "extendedStateMachine"
        : key;
  }

  private static void flag(XmlNode n, Item e, String name) {
    if (Uml.bool(e, name)) n.attr(name, "true");
  }

  private void multiplicity(XmlNode n, Item e) {
    var m = e.values().get("multiplicity") instanceof Text t ? t.value() : "1";
    multiplicity(n, id(e.id()), m);
  }

  private void multiplicity(XmlNode n, String id, String text) {
    var m = Multiplicity.parse(text);
    if (m.equals(Multiplicity.ONE)) return;
    n.add("lowerValue")
        .attr("xmi:type", "uml:LiteralInteger")
        .attr("xmi:id", helper(id, "-lower"))
        .attr("value", Integer.toString(m.lower()));
    n.add("upperValue")
        .attr("xmi:type", "uml:LiteralUnlimitedNatural")
        .attr("xmi:id", helper(id, "-upper"))
        .attr("value", m.upper() == Multiplicity.UNBOUNDED ? "*" : Integer.toString(m.upper()));
  }

  /** {@code ExpansionRegion::inputElement} or {@code outputElement}: the nodes naming it. */
  private String expansionNodes(Item region, String key) {
    var out = new ArrayList<String>();
    for (var i : model.items())
      if (kind(i).equals("ExpansionNode")
          && region.id().equals(Uml.ref(i, key))
          && id(i.id()) != null) out.add(id(i.id()));
    out.sort(null);
    return out.isEmpty() ? null : String.join(" ", out);
  }

  /**
   * The end data of a link action, end data {@code i} for association end {@code i}, with their
   * qualifier values.
   */
  private void endData(XmlNode n, Item e) {
    var association = item(Uml.ref(e, "association"));
    if (association == null || !(e.values().get("endData") instanceof Many m)) return;
    var endIds = endIds(association, ends(association).stream().map(End::id).toList());
    var type =
        switch (kind(e)) {
          case "CreateLinkAction", "CreateLinkObjectAction" -> "uml:LinkEndCreationData";
          case "DestroyLinkAction" -> "uml:LinkEndDestructionData";
          default -> "uml:LinkEndData";
        };
    for (int i = 0; i < Math.min(m.values().size(), endIds.size()); i++) {
      if (!(m.values().get(i) instanceof Struct d)) continue;
      var path = "endData[" + i + "]";
      var x =
          n.add("endData")
              .attr("xmi:type", type)
              .attr("xmi:id", helper(ExternalIds.nativeId(d.memberId()), ""))
              .attr("end", endIds.get(i))
              .attr("value", ref(e, path + ".value", field(d, "value")))
              .attr("insertAt", ref(e, path + ".insertAt", field(d, "insertAt")))
              .attr("destroyAt", ref(e, path + ".destroyAt", field(d, "destroyAt")));
      for (var flag : List.of("isReplaceAll", "isDestroyDuplicates"))
        if (d.fields().get(flag) instanceof Bool b && b.value()) x.attr(flag, "true");
      if (d.fields().get("qualifiers") instanceof Many q)
        for (int j = 0; j < q.values().size(); j++)
          if (q.values().get(j) instanceof Struct v)
            x.add("qualifier")
                .attr("xmi:type", "uml:QualifierValue")
                .attr("xmi:id", helper(ExternalIds.nativeId(v.memberId()), ""))
                .attr(
                    "qualifier",
                    ref(e, path + ".qualifiers[" + j + "].qualifier", field(v, "qualifier")))
                .attr("value", ref(e, path + ".qualifiers[" + j + "].value", field(v, "value")));
    }
  }

  /** The XMI IDs of a multi-valued reference, space-separated; null when it names nothing. */
  private String refs(Item e, String key) {
    var out = new ArrayList<String>();
    if (e.values().get(key) instanceof Many m)
      for (var v : m.values())
        if (v instanceof Ref r) {
          var id = ref(e, key, r.target());
          if (id != null) out.add(id);
        }
    return out.isEmpty() ? null : String.join(" ", out);
  }

  private static List<String> texts(Item e, String key) {
    var out = new ArrayList<String>();
    if (e.values().get(key) instanceof Many m)
      for (var v : m.values()) if (v instanceof Text t) out.add(t.value());
    return out;
  }

  /** The attributes of a value specification: its type and its value or references. */
  private void valueAttributes(XmlNode n, Item e) {
    n.attr("type", ref(e, "type", ref(e, "type")));
    switch (kind(e)) {
      case "LiteralBoolean" -> n.attr("value", Boolean.toString(Uml.bool(e, "value")));
      case "LiteralInteger" ->
          n.attr("value", e.values().get("value") instanceof Int i ? i.value().toString() : "0");
      case "LiteralReal" ->
          n.attr(
              "value",
              e.values().get("value") instanceof Decimal d ? d.value().toPlainString() : "0");
      case "LiteralString" -> {
        if (e.values().get("value") instanceof Text t) n.attr("value", t.value());
      }
      case "LiteralUnlimitedNatural" -> n.attr("value", text(e, "value"));
      case "OpaqueExpression" -> n.attr("behavior", ref(e, "behavior", ref(e, "behavior")));
      case "InstanceValue" -> n.attr("instance", ref(e, "instance", ref(e, "instance")));
      case "Expression", "StringExpression" -> {
        var symbol = text(e, "symbol");
        if (!symbol.isEmpty()) n.attr("symbol", symbol);
      }
      case "Interval", "DurationInterval", "TimeInterval" ->
          n.attr("min", ref(e, "min", ref(e, "min"))).attr("max", ref(e, "max", ref(e, "max")));
      case "Duration", "TimeExpression" -> n.attr("observation", refs(e, "observation"));
      default -> {}
    }
  }

  private static void expression(XmlNode n, String role, String id, String body) {
    n.add(role).attr("xmi:type", "uml:OpaqueExpression").attr("xmi:id", id).add("body").text(body);
  }

  /**
   * The owned rules an operation or behavior names as its preconditions, postconditions and body
   * condition: UML's attributes subsetting {@code ownedRule}.
   */
  private void rules(XmlNode n, Item e) {
    for (var rule : List.of("precondition", "postcondition", "bodyCondition")) {
      var ids = new ArrayList<String>();
      for (var c : uml.parts(e, rule.equals("bodyCondition") ? rule : rule + "s"))
        ids.add(id(c.id()));
      if (!ids.isEmpty()) n.attr(rule, String.join(" ", ids));
    }
  }

  private void documentation(XmlNode n, Item e) {
    var doc = text(e, "documentation");
    if (doc.isEmpty()) return;
    n.add("ownedComment")
        .attr("xmi:type", "uml:Comment")
        .attr("xmi:id", helper(id(e.id()), "-comment"))
        .attr("annotatedElement", id(e.id()))
        .add("body")
        .text(doc);
  }

  private static boolean hasForeignExtensions(Item e) {
    return e.extensions().values().keySet().stream().anyMatch(k -> !k.equals(ExternalIds.KEY));
  }

  /** Source identities survive exporting to another file, without treating hrefs as XML IDs. */
  private void identityExtension(XmlNode n, Item e) {
    var identity = ExternalIds.of(e).orElse(null);
    if (identity == null || (identity.source() == null && identity.href() == null)) return;
    n.add("xmi:Extension")
        .attr("extender", Xmi.EXTENDER)
        .add("extension")
        .attr("key", ExternalIds.KEY)
        .text(new String(StrictJson.write(identity.toJson()), StandardCharsets.UTF_8).strip());
  }

  /** Extension values other than the external identity, as an Architect {@code xmi:Extension}. */
  private void extensions(XmlNode n, Item e) {
    identityExtension(n, e);
    if (!hasForeignExtensions(e)) return;
    var ext = n.add("xmi:Extension").attr("extender", Xmi.EXTENDER);
    e.extensions()
        .values()
        .forEach(
            (key, value) -> {
              if (!key.equals(ExternalIds.KEY))
                ext.add("extension")
                    .attr("key", key)
                    .text(new String(StrictJson.write(value), StandardCharsets.UTF_8).strip());
            });
  }
}
