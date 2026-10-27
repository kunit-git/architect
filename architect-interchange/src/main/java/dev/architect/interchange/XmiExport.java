package dev.architect.interchange;

import static dev.architect.model.ElementKind.*;

import dev.architect.model.*;
import dev.architect.model.json.StrictJson;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;

/**
 * Writes a model as OMG XMI 2.5.1 (ADR 0008 §6). The output is derived, like an SVG export: it
 * never changes the model, and the same model always gives the same bytes. Elements are written in
 * tree order under their XMI ID ({@link ExternalIds}); stereotype applications follow the model as
 * instances of their profile's namespace, and Architect's own extension values travel in an {@code
 * xmi:Extension}. Diagrams are not written (no diagram interchange); the report says so.
 *
 * <p>Where UML needs elements the native format derives, they are generated with IDs derived from
 * their element's XMI ID: a {@code -comment} for documentation, multiplicity bounds, a {@code
 * -return} parameter, {@code -part} properties for parts joined by connectors, {@code -represents}
 * properties of typed lifelines (with an {@code InstanceValue} default naming the object a lifeline
 * represents), {@code -send} and {@code -receive} occurrences of messages, the {@code -value} of a
 * slot, the {@code -source} and {@code -target} slots of links (ADR 0008 §13), and the extensions
 * of stereotypes, an {@code -activity} holding activity nodes and flows outside activities and
 * {@code -lane-} partitions representing the elements responsible for activity nodes (ADR 0008
 * §14). A link is an instance specification classified by its association whose two slots, defined
 * by the association's member ends, hold the linked objects, source first; a link of no association
 * has no UML form and is reported instead.
 *
 * <p>Relationships are owned by their source in the native format (ADR 0009); each is written where
 * UML owns it ({@link #umlOwner}): dependencies, associations, communication paths, links and the
 * usages of classes in the nearest package (or component), connectors in the component whose
 * structure they join, flows in their nodes' activity, transitions in the innermost region holding
 * both vertices, deployments in their target, and messages in their enclosing interaction or
 * operand.
 */
public final class XmiExport {
  /** The XMI document and the report of model content it does not carry. */
  public record Result(String xmi, List<Loss> report) {
    public Result {
      report = List.copyOf(report);
    }

    public byte[] bytes() {
      return xmi.getBytes(StandardCharsets.UTF_8);
    }
  }

  private final ModelSnapshot model;
  private final Map<UUID, String> ids = new HashMap<>();
  private final Set<String> usedIds = new HashSet<>();
  private final Map<List<String>, String> helperIds = new HashMap<>();
  private final Map<UUID, List<String>> memberEndIds = new HashMap<>();
  private final List<Loss> report = new ArrayList<>();
  private final List<StereotypeApplication> applications = new ArrayList<>();
  private final Map<UUID, List<Element>> relocated = new HashMap<>();
  private final Set<UUID> moved = new HashSet<>();
  private ComponentRules.Lookup lookup;
  private final Set<UUID> parts = new HashSet<>();
  private final Map<UUID, String> prefixes = new LinkedHashMap<>();
  private final Map<UUID, String> uris = new HashMap<>();

  private XmiExport(ModelSnapshot model) {
    this.model = model;
  }

  public static Result write(ModelSnapshot model) {
    return new XmiExport(model).run();
  }

  private Result run() {
    var root = model.element(model.modelId()).orElseThrow();
    assignIds(root);
    relocate();
    for (var e : model.elements().values())
      if (!ids.containsKey(e.id()))
        report.add(
            new Loss(
                "ELEMENT_NOT_EXPORTED",
                ExternalIds.nativeId(e.id()),
                e.kind().jsonName(),
                "'" + e.label() + "' is not contained in the model root and was not written"));
    if (!model.diagrams().isEmpty())
      report.add(
          new Loss(
              "DIAGRAMS_NOT_EXPORTED",
              null,
              null,
              model.diagrams().size()
                  + " diagram(s) were not written: diagram interchange is not supported"));

    var xmi = new XmlNode("xmi:XMI").attr("xmlns:xmi", Xmi.XMI_NS).attr("xmlns:uml", Xmi.UML_NS);
    for (var entry : prefixes.entrySet())
      xmi.attr("xmlns:" + entry.getValue(), uris.get(entry.getKey()));
    xmi.add("xmi:Documentation").attr("exporter", Xmi.EXTENDER);
    var top = xmi.add("uml:Model").attr("xmi:id", id(root.id()));
    uuid(top, root);
    name(top, root);
    documentation(top, root);
    contents(top, root);
    for (var profile : prefixes.keySet())
      top.add("profileApplication")
          .attr("xmi:type", "uml:ProfileApplication")
          .attr("xmi:id", helper(id(profile), "-application"))
          .attr("appliedProfile", id(profile));
    extensions(top, root);
    for (var application : applications) application(xmi, application);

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
    return new Result(text, report);
  }

  // Identity and namespaces.

  private void assignIds(Element root) {
    var queue = new ArrayDeque<Element>(List.of(root));
    while (!queue.isEmpty()) {
      var e = queue.poll();
      var stored = ExternalIds.of(e).map(ExternalIds.Identity::id).orElse(null);
      var href = ExternalIds.of(e).map(ExternalIds.Identity::href).orElse(null);
      var id =
          stored != null
              ? stored
              : href != null
                  ? "_href_" + UUID.nameUUIDFromBytes(href.getBytes(StandardCharsets.UTF_8))
                  : ExternalIds.nativeId(e.id());
      if (!id.matches("[\\p{L}_][\\p{L}\\p{N}_.-]*")) {
        report.add(
            new Loss(
                "ID_CHANGED",
                id,
                e.kind().jsonName(),
                "The stored identity is not an XML ID; a valid local ID was assigned"));
        id = Xmi.ncName(id);
      }
      if (usedIds.contains(id)) {
        report.add(
            new Loss(
                "DUPLICATE_EXTERNAL_ID",
                id,
                e.kind().jsonName(),
                "'"
                    + e.label()
                    + "' shares its stored XMI ID with another element and was written under "
                    + ExternalIds.nativeId(e.id())));
        id = ExternalIds.nativeId(e.id());
      }
      id = reserve(id);
      ids.put(e.id(), id);
      switch (e) {
        case UmlProfile p -> {
          var prefix = Xmi.ncName(p.name());
          if (prefix.regionMatches(true, 0, "xm", 0, 2) || prefix.equals("uml"))
            prefix = "p_" + prefix;
          var base = prefix;
          for (int n = 2; prefixes.containsValue(prefix); n++) prefix = base + n;
          prefixes.put(p.id(), prefix);
          uris.put(
              p.id(),
              ExternalIds.of(p).map(ExternalIds.Identity::uri).orElse(Xmi.PROFILE_NS_PREFIX + id));
        }
        default -> {}
      }
      queue.addAll(children(e.id()));
    }
  }

  /**
   * Records every exported element UML owns elsewhere than its native owner, and the parts that
   * connectors join.
   */
  private void relocate() {
    for (var e : model.elements().values()) {
      if (!ids.containsKey(e.id())) continue;
      var at = umlOwner(e);
      if (at != null && !at.equals(e.ownerId()) && ids.containsKey(at)) {
        moved.add(e.id());
        relocated.computeIfAbsent(at, k -> new ArrayList<>()).add(e);
      }
      if (e instanceof Connector c && at != null)
        for (var end : List.of(c.ownerId(), c.targetId())) {
          var target = model.element(end).orElse(null);
          if (target instanceof UmlComponent) parts.add(end);
          else if (target instanceof UmlPort port && !port.ownerId().equals(at))
            parts.add(port.ownerId());
        }
    }
  }

  /**
   * Where UML owns {@code e}, when that differs from its native owner (its source, for a
   * relationship); null to keep the native owner.
   */
  private UUID umlOwner(Element e) {
    return switch (e) {
      case Usage u when model.element(u.ownerId()).map(Element::kind).orElse(null) == CLASS ->
          container(u.ownerId());
      case Dependency d -> container(d.ownerId());
      case Association a -> container(a.ownerId());
      case CommunicationPath c -> container(c.ownerId());
      case Link l -> container(l.ownerId());
      case Connector c ->
          ComponentRules.connectorOwner(lookup(), c.ownerId(), c.targetId())
              .orElseGet(() -> container(c.ownerId()));
      case ActivityEdge f -> model.element(f.ownerId()).map(Element::ownerId).orElse(null);
      case Transition t ->
          StateMachines.transitionOwner(lookup(), t.ownerId(), t.targetId())
              .orElseGet(() -> model.element(t.ownerId()).map(Element::ownerId).orElse(null));
      case Deployment d -> d.locationId();
      case Message m -> m.enclosingId();
      default -> null;
    };
  }

  /** The nearest model, package or component owning {@code id} (or {@code id} itself). */
  private UUID container(UUID id) {
    var seen = new HashSet<UUID>();
    var current = model.element(id).orElse(null);
    while (current != null
        && current.kind() != MODEL
        && current.kind() != PACKAGE
        && current.kind() != COMPONENT
        && seen.add(current.id())) current = model.element(current.ownerId()).orElse(null);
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
   * Owned elements in tree order, except that ordered members are grouped by kind and ties are
   * broken by XMI ID rather than native UUID, so that a model imported from this file writes it
   * again identically.
   */
  private List<Element> children(UUID ownerId) {
    return sorted(new ArrayList<>(model.children(ownerId)));
  }

  /**
   * What UML owns under {@code ownerId}, in the order of {@link #children}: its native children
   * except those written elsewhere, and the elements {@link #umlOwner} places under it.
   */
  private List<Element> members(UUID ownerId) {
    var list = new ArrayList<Element>();
    for (var child : model.children(ownerId)) if (!moved.contains(child.id())) list.add(child);
    list.addAll(relocated.getOrDefault(ownerId, List.of()));
    return sorted(list);
  }

  private List<Element> sorted(List<Element> list) {
    list.sort(
        Comparator.<Element>comparingInt(e -> e instanceof Element.Ordered ? 0 : 1)
            .thenComparingInt(e -> UmlRules.orderGroup(e.kind()).iterator().next().ordinal())
            .thenComparing(
                e -> e instanceof Element.Ordered o ? o.order().value() : e.label(),
                Comparator.naturalOrder())
            .thenComparing(
                e ->
                    ids.containsKey(e.id())
                        ? ids.get(e.id())
                        : ExternalIds.of(e)
                            .map(ExternalIds.Identity::id)
                            .orElse(ExternalIds.nativeId(e.id()))));
    return list;
  }

  private String id(UUID element) {
    return ids.get(element);
  }

  /** The XMI ID of a referenced element; a missing target is reported and written as null. */
  private String ref(Element from, String field, UUID target) {
    if (target == null) return null;
    var id = ids.get(target);
    if (id == null)
      report.add(
          new Loss(
              "DANGLING_REFERENCE",
              id(from.id()),
              from.kind().jsonName(),
              field + " names " + target + ", which is not exported; the reference was omitted"));
    return id;
  }

  private void uuid(XmlNode n, Element e) {
    n.attr("xmi:uuid", ExternalIds.of(e).map(ExternalIds.Identity::uuid).orElse(null));
  }

  // Elements.

  private XmlNode node(XmlNode parent, String role, Element e) {
    var n =
        parent
            .add(role)
            .attr("xmi:type", "uml:" + Xmi.metaclass(e.kind()))
            .attr("xmi:id", id(e.id()));
    uuid(n, e);
    return n;
  }

  /**
   * Owned elements in tree order, except those written elsewhere. Activity nodes and flows outside
   * an activity are written in an activity generated for their owner, as UML needs one (ADR 0008
   * §14); every activity gets a partition representing each element responsible for its nodes.
   */
  private void contents(XmlNode n, Element owner) {
    var outside = new ArrayList<Element>();
    for (var child : members(owner.id())) {
      if (!(owner instanceof UmlActivity) && isActivityContent(child)) {
        outside.add(child);
        continue;
      }
      if (child instanceof StereotypeApplication a) {
        applications.add(a);
        continue;
      }
      if (child instanceof Message) continue;
      if (child instanceof Link l && linkAssociation(l) == null) {
        report.add(
            new Loss(
                "LINK_NOT_EXPORTED",
                id(l.id()),
                LINK.jsonName(),
                "Link '"
                    + l.label()
                    + "' is not an instance of an association, which UML requires to write it"));
        continue;
      }
      if (owner instanceof UmlInteraction || owner instanceof InteractionOperand) {
        if (child instanceof Lifeline || child instanceof CombinedFragment) continue;
      }
      element(n, child, role(owner.kind(), child.kind()));
    }
    if (owner instanceof UmlActivity) lanes(n, owner.id(), members(owner.id()));
    if (outside.isEmpty()) return;
    var activity =
        n.add(role(owner.kind(), ACTIVITY))
            .attr("xmi:type", "uml:Activity")
            .attr("xmi:id", helper(id(owner.id()), "-activity"))
            .attr("name", owner.label());
    for (var child : outside) element(activity, child, role(ACTIVITY, child.kind()));
    lanes(activity, owner.id(), outside);
    report.add(
        new Loss(
            "ACTIVITY_GENERATED",
            id(owner.id()),
            owner.kind().jsonName(),
            outside.size()
                + " activity node(s) and flow(s) of '"
                + owner.label()
                + "' are outside an activity, which UML requires; they were written in a generated"
                + " activity '"
                + owner.label()
                + "'"));
  }

  private static boolean isActivityContent(Element e) {
    return UmlRules.ACTIVITY_NODES.contains(e.kind()) || e instanceof ActivityEdge;
  }

  /**
   * The swimlanes of an activity (real or generated for {@code ownerId}): one partition per element
   * responsible for any of {@code content}, representing it, in order of first use.
   */
  private void lanes(XmlNode activity, UUID ownerId, List<Element> content) {
    var responsible = new LinkedHashSet<UUID>();
    for (var e : content) {
      var r = Activities.responsible(e);
      if (r != null && ids.containsKey(r)) responsible.add(r);
    }
    for (var r : responsible)
      activity
          .add("group")
          .attr("xmi:type", "uml:ActivityPartition")
          .attr("xmi:id", laneId(ownerId, r))
          .attr("name", model.element(r).map(Element::label).orElse(null))
          .attr("represents", id(r));
  }

  private String laneId(UUID ownerId, UUID responsible) {
    return helper(id(ownerId), "-lane-" + id(responsible));
  }

  /**
   * The partitions a node is in: its (legacy) partition and the lane of its responsible element.
   */
  private String inPartition(Element e) {
    var out = new ArrayList<String>();
    var partition = ref(e, "partitionId", Activities.partition(e));
    if (partition != null) out.add(partition);
    var responsible = Activities.responsible(e);
    if (ref(e, "responsibleId", responsible) != null) out.add(laneId(e.ownerId(), responsible));
    return out.isEmpty() ? null : String.join(" ", out);
  }

  private static String role(ElementKind owner, ElementKind kind) {
    return switch (kind) {
      case ATTRIBUTE, PORT -> "ownedAttribute";
      case OPERATION -> "ownedOperation";
      case PARAMETER -> "ownedParameter";
      case GENERALIZATION -> "generalization";
      case INTERFACE_REALIZATION -> "interfaceRealization";
      case CONNECTOR -> "ownedConnector";
      case EXTENSION_POINT -> "extensionPoint";
      case INCLUDE -> "include";
      case EXTEND -> "extend";
      case PACKAGE_IMPORT -> "packageImport";
      case PACKAGE_MERGE -> "packageMerge";
      case DEPLOYMENT -> "deployment";
      case MANIFESTATION -> "manifestation";
      case ACTIVITY_PARTITION -> owner == ACTIVITY ? "group" : "subpartition";
      case CONTROL_FLOW, OBJECT_FLOW -> "edge";
      case SLOT -> "slot";
      case REGION -> "region";
      case TRANSITION -> "transition";
      case LIFELINE -> "lifeline";
      case COMBINED_FRAGMENT -> "fragment";
      case INTERACTION_OPERAND -> "operand";
      case MESSAGE -> "message";
      case USE_CASE -> UmlRules.SUBJECTS.contains(owner) ? "ownedUseCase" : "packagedElement";
      case ACTIVITY, STATE_MACHINE, INTERACTION ->
          UmlRules.CONTAINERS.contains(owner) ? "packagedElement" : "ownedBehavior";
      case NODE, DEVICE, EXECUTION_ENVIRONMENT ->
          UmlRules.DEPLOYMENT_TARGETS.contains(owner) ? "nestedNode" : "packagedElement";
      default -> {
        if (UmlRules.ACTIVITY_NODES.contains(kind)) yield "node";
        if (UmlRules.VERTICES.contains(kind)) yield "subvertex";
        yield "packagedElement";
      }
    };
  }

  private void element(XmlNode parent, Element e, String role) {
    var n = node(parent, role, e);
    name(n, e);
    switch (e) {
      case UmlPackage p -> visibility(n, p.visibility());
      case UmlClass c -> {
        visibility(n, c.visibility());
        flag(n, "isAbstract", c.isAbstract());
      }
      case UmlInterface i -> visibility(n, i.visibility());
      case UmlPrimitiveType t -> visibility(n, t.visibility());
      case UmlDataType t -> visibility(n, t.visibility());
      case UmlComponent c -> {
        visibility(n, c.visibility());
        flag(n, "isAbstract", c.isAbstract());
      }
      case UmlAttribute a -> {
        visibility(n, a.visibility());
        flag(n, "isStatic", a.isStatic());
        n.attr("type", ref(a, "typeId", a.typeId()));
      }
      case UmlOperation o -> {
        visibility(n, o.visibility());
        flag(n, "isAbstract", o.isAbstract());
        flag(n, "isStatic", o.isStatic());
      }
      case UmlParameter p -> {
        n.attr("direction", p.direction().jsonName());
        n.attr("type", ref(p, "typeId", p.typeId()));
      }
      case UmlPort p -> {
        visibility(n, p.visibility());
        n.attr("aggregation", "composite");
        n.attr("type", ref(p, "typeId", p.typeId()));
      }
      case Generalization g -> n.attr("general", ref(g, "generalId", g.generalId()));
      case InterfaceRealization r -> {
        var contract = ref(r, "contractId", r.contractId());
        n.attr("client", id(r.ownerId())).attr("supplier", contract).attr("contract", contract);
      }
      case Dependency d ->
          n.attr("client", id(d.ownerId())).attr("supplier", ref(d, "supplierId", d.supplierId()));
      case Association a -> {}
      case Usage u ->
          n.attr("client", id(u.ownerId())).attr("supplier", ref(u, "supplierId", u.supplierId()));
      case Connector c -> {}
      case UmlActor a -> {
        visibility(n, a.visibility());
        flag(n, "isAbstract", a.isAbstract());
      }
      case UmlUseCase u -> {
        visibility(n, u.visibility());
        flag(n, "isAbstract", u.isAbstract());
        if (role.equals("ownedUseCase")) n.attr("subject", id(u.ownerId()));
      }
      case ExtensionPoint p -> {}
      case Include i -> n.attr("addition", ref(i, "additionId", i.additionId()));
      case Extend x ->
          n.attr("extendedCase", ref(x, "extendedCaseId", x.extendedCaseId()))
              .attr("extensionLocation", ref(x, "extensionPointId", x.extensionPointId()));
      case UmlProfile p -> {
        visibility(n, p.visibility());
        n.attr("URI", uris.get(p.id()));
      }
      case UmlStereotype s -> {}
      case StereotypeApplication a -> {}
      case PackageImport i -> {
        n.attr("importedPackage", ref(i, "importedPackageId", i.importedPackageId()));
        if (i.visibility() != Visibility.PUBLIC) n.attr("visibility", i.visibility().jsonName());
      }
      case PackageMerge m ->
          n.attr("mergedPackage", ref(m, "mergedPackageId", m.mergedPackageId()));
      case UmlNode x -> {
        visibility(n, x.visibility());
        flag(n, "isAbstract", x.isAbstract());
      }
      case UmlDevice x -> {
        visibility(n, x.visibility());
        flag(n, "isAbstract", x.isAbstract());
      }
      case UmlExecutionEnvironment x -> {
        visibility(n, x.visibility());
        flag(n, "isAbstract", x.isAbstract());
      }
      case UmlArtifact a -> {
        visibility(n, a.visibility());
        if (!a.fileName().isEmpty()) n.attr("fileName", a.fileName());
      }
      case Deployment d ->
          n.attr("client", ref(d, "locationId", d.locationId()))
              .attr("supplier", id(d.ownerId()))
              .attr("deployedArtifact", id(d.ownerId()));
      case Manifestation m -> {
        var utilized = ref(m, "utilizedElementId", m.utilizedElementId());
        n.attr("client", id(m.ownerId()))
            .attr("supplier", utilized)
            .attr("utilizedElement", utilized);
      }
      case CommunicationPath c -> {}
      case UmlActivity a -> visibility(n, a.visibility());
      case ActivityPartition p -> {}
      case OpaqueAction a -> n.attr("inPartition", inPartition(a));
      case CallBehaviorAction a ->
          n.attr("behavior", ref(a, "behaviorId", a.behaviorId()))
              .attr("inPartition", inPartition(a));
      case CallOperationAction a ->
          n.attr("operation", ref(a, "operationId", a.operationId()))
              .attr("inPartition", inPartition(a));
      case ControlNode c -> n.attr("inPartition", inPartition(c));
      case ObjectNode o ->
          n.attr("type", ref(o, "typeId", o.typeId())).attr("inPartition", inPartition(o));
      case ActivityEdge f -> {
        n.attr("source", id(f.ownerId())).attr("target", ref(f, "targetId", f.targetId()));
        var activityEnds =
            Stream.of(f.ownerId(), f.targetId())
                .flatMap(end -> model.element(end).stream())
                .filter(end -> end instanceof UmlActivity)
                .map(end -> "'" + end.label() + "'")
                .toList();
        if (!activityEnds.isEmpty())
          report.add(
              new Loss(
                  "FLOW_END_NOT_A_NODE",
                  id(f.id()),
                  f.kind().jsonName(),
                  f.label()
                      + " starts or ends at activity "
                      + String.join(" and ", activityEnds)
                      + "; UML flows join activity nodes, so other tools may expect a call"
                      + " behavior action there (written as is)"));
      }
      case UmlStateMachine s -> visibility(n, s.visibility());
      case Region r -> {}
      case UmlState s -> {}
      case FinalState f -> {}
      case Pseudostate p -> n.attr("kind", p.pseudostateKind().jsonName());
      case Transition t -> {
        n.attr("source", id(t.ownerId())).attr("target", ref(t, "targetId", t.targetId()));
        if (!t.guard().isEmpty()) n.attr("guard", helper(id(t.id()), "-guard"));
      }
      case UmlInteraction i -> visibility(n, i.visibility());
      case Lifeline l -> {
        if (represents(l)) n.attr("represents", helper(id(l.id()), "-represents"));
        if (l.typeId() == null || !ids.containsKey(l.typeId())) ref(l, "typeId", l.typeId());
        if (l.instanceId() == null || !ids.containsKey(l.instanceId()))
          ref(l, "instanceId", l.instanceId());
      }
      case InstanceSpecification i ->
          n.attr("classifier", ref(i, "classifierId", i.classifierId()));
      case Slot s -> n.attr("definingFeature", ref(s, "definingFeatureId", s.definingFeatureId()));
      case Link l -> n.attr("classifier", id(l.associationId()));
      case Message m -> {
        n.attr("messageSort", m.messageSort().jsonName());
        n.attr("sendEvent", helper(id(m.id()), "-send"))
            .attr("receiveEvent", helper(id(m.id()), "-receive"));
      }
      case CombinedFragment f -> n.attr("interactionOperator", f.interactionOperator().jsonName());
      case InteractionOperand o -> {}
      case UmlModel m -> {}
    }
    documentation(n, e);
    switch (e) {
      case UmlAttribute a -> {
        multiplicity(n, a, a.multiplicity());
        if (a.defaultValue() != null)
          expression(n, "defaultValue", helper(id(a.id()), "-default"), a.defaultValue());
        contents(n, e);
      }
      case UmlParameter p -> {
        multiplicity(n, p, p.multiplicity());
        contents(n, e);
      }
      case UmlPort p -> {
        multiplicity(n, p, p.multiplicity());
        contents(n, e);
      }
      case UmlOperation o -> {
        contents(n, e);
        if (o.returnTypeId() != null)
          n.add("ownedParameter")
              .attr("xmi:type", "uml:Parameter")
              .attr("xmi:id", helper(id(o.id()), "-return"))
              .attr("direction", "return")
              .attr("type", ref(o, "returnTypeId", o.returnTypeId()));
      }
      case UmlComponent c -> {
        for (var child : children(c.id()))
          if (parts.contains(child.id()))
            n.add("ownedAttribute")
                .attr("xmi:type", "uml:Property")
                .attr("xmi:id", helper(id(child.id()), "-part"))
                .attr("name", child.label())
                .attr("aggregation", "composite")
                .attr("type", id(child.id()));
        contents(n, e);
      }
      case Association a -> {
        var endIds = endIds(a, a.ends().get(0).id(), a.ends().get(1).id());
        n.attr("memberEnd", endIds.get(0) + " " + endIds.get(1));
        var navigable = new ArrayList<String>();
        for (int i = 0; i < 2; i++) if (a.ends().get(i).navigable()) navigable.add(endIds.get(i));
        if (!navigable.isEmpty()) n.attr("navigableOwnedEnd", String.join(" ", navigable));
        for (int i = 0; i < 2; i++) {
          var end = a.ends().get(i);
          var p =
              n.add("ownedEnd")
                  .attr("xmi:type", "uml:Property")
                  .attr("xmi:id", endIds.get(i))
                  .attr("name", end.name().isEmpty() ? null : end.name())
                  .attr("type", ref(a, "ends[" + i + "].typeId", end.typeId()))
                  .attr("association", id(a.id()));
          // UML puts a whole's aggregation on the opposite end, the part's property.
          var whole = a.ends().get(1 - i).aggregation();
          if (whole != Aggregation.NONE) p.attr("aggregation", whole.jsonName());
          multiplicity(p, endIds.get(i), end.multiplicity());
        }
        contents(n, e);
      }
      case CommunicationPath c -> {
        var endIds = endIds(c, null, null);
        n.attr("memberEnd", endIds.get(0) + " " + endIds.get(1));
        var types = List.of(c.ownerId(), c.targetId());
        for (int i = 0; i < 2; i++)
          n.add("ownedEnd")
              .attr("xmi:type", "uml:Property")
              .attr("xmi:id", endIds.get(i))
              .attr("type", i == 0 ? id(c.ownerId()) : ref(c, "targetId", types.get(i)))
              .attr("association", id(c.id()));
        contents(n, e);
      }
      case Connector c -> {
        var ends = List.of(c.ownerId(), c.targetId());
        var component = umlOwner(c);
        for (int i = 0; i < 2; i++) {
          var end =
              n.add("end")
                  .attr("xmi:type", "uml:ConnectorEnd")
                  .attr("xmi:id", helper(id(c.id()), "-end" + i));
          var target = model.element(ends.get(i)).orElse(null);
          if (target instanceof UmlComponent) end.attr("role", helper(id(target.id()), "-part"));
          else if (target instanceof UmlPort port) {
            end.attr("role", id(port.id()));
            if (!port.ownerId().equals(component))
              end.attr("partWithPort", helper(id(port.ownerId()), "-part"));
          } else ref(c, i == 0 ? "sourceId" : "targetId", ends.get(i));
        }
        contents(n, e);
      }
      case Extend x -> {
        if (!x.condition().isEmpty())
          constraint(n, "condition", helper(id(x.id()), "-condition"), x.condition());
        contents(n, e);
      }
      case UmlProfile p -> {
        var metaclasses = new TreeSet<String>();
        for (var child : children(p.id()))
          if (child instanceof UmlStereotype s)
            for (var kind : s.metaclasses()) metaclasses.add(Xmi.metaclass(kind));
        for (var metaclass : metaclasses)
          n.add("metaclassReference")
              .attr("xmi:type", "uml:ElementImport")
              .attr("xmi:id", helper(id(p.id()), "-metaclass_" + metaclass))
              .add("importedElement")
              .attr("href", Xmi.UML_METAMODEL + "#" + metaclass);
        contents(n, e);
        for (var child : children(p.id())) if (child instanceof UmlStereotype s) extensions(n, s);
      }
      case UmlStereotype s -> {
        if (s.metaclasses().contains(LINK))
          report.add(
              new Loss(
                  "METACLASS_GENERALIZED",
                  id(s.id()),
                  STEREOTYPE.jsonName(),
                  "Links are instance specifications in UML: the extension of Link is written as"
                      + " one of InstanceSpecification, which imports as extending objects"));
        for (var metaclass : metaclassNames(s))
          n.add("ownedAttribute")
              .attr("xmi:type", "uml:Property")
              .attr("xmi:id", helper(id(s.id()), "-base_" + metaclass))
              .attr("name", "base_" + metaclass)
              .attr("association", helper(id(s.id()), "-extension_" + metaclass))
              .add("type")
              .attr("href", Xmi.UML_METAMODEL + "#" + metaclass);
        contents(n, e);
      }
      case ActivityEdge f -> {
        if (!f.guard().isEmpty()) expression(n, "guard", helper(id(f.id()), "-guard"), f.guard());
        contents(n, e);
      }
      case UmlState s -> {
        behavior(n, "entry", s, s.entry());
        behavior(n, "doActivity", s, s.doActivity());
        behavior(n, "exit", s, s.exit());
        contents(n, e);
      }
      case Transition t -> {
        if (!t.trigger().isEmpty())
          n.add("trigger")
              .attr("xmi:type", "uml:Trigger")
              .attr("xmi:id", helper(id(t.id()), "-trigger"))
              .attr("name", t.trigger());
        if (!t.guard().isEmpty())
          constraint(n, "ownedRule", helper(id(t.id()), "-guard"), t.guard());
        behavior(n, "effect", t, t.effect());
        contents(n, e);
      }
      case UmlInteraction i -> {
        for (var child : children(i.id()))
          if (child instanceof Lifeline l) element(n, l, "lifeline");
        for (var child : children(i.id()))
          if (child instanceof Lifeline l && represents(l)) {
            var property =
                n.add("ownedAttribute")
                    .attr("xmi:type", "uml:Property")
                    .attr("xmi:id", helper(id(l.id()), "-represents"))
                    .attr("name", l.name().isEmpty() ? null : l.name())
                    .attr("type", l.typeId() == null ? null : id(l.typeId()));
            if (l.instanceId() != null && ids.containsKey(l.instanceId()))
              property
                  .add("defaultValue")
                  .attr("xmi:type", "uml:InstanceValue")
                  .attr("xmi:id", helper(id(l.id()), "-instance"))
                  .attr("instance", id(l.instanceId()));
          }
        fragments(n, i.id());
        contents(n, e);
        messages(n, i.id());
      }
      case CombinedFragment f -> contents(n, e);
      case Slot s -> {
        if (!s.value().isEmpty()) expression(n, "value", helper(id(s.id()), "-value"), s.value());
        contents(n, e);
      }
      case Link l -> {
        var association = linkAssociation(l);
        var ends =
            endIds(association, association.ends().get(0).id(), association.ends().get(1).id());
        int sourceEnd = Instances.sourceEnd(lookup(), l);
        linkSlot(n, l, "-source", ends.get(sourceEnd), id(l.ownerId()));
        linkSlot(n, l, "-target", ends.get(1 - sourceEnd), ref(l, "targetId", l.targetId()));
        contents(n, e);
      }
      case InteractionOperand o -> {
        if (!o.guard().isEmpty()) {
          var guard =
              n.add("guard")
                  .attr("xmi:type", "uml:InteractionConstraint")
                  .attr("xmi:id", helper(id(o.id()), "-guard"));
          expression(guard, "specification", helper(id(o.id()), "-guard-spec"), o.guard());
        }
        fragments(n, o.id());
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
  private boolean represents(Lifeline l) {
    return (l.typeId() != null && ids.containsKey(l.typeId()))
        || (l.instanceId() != null && ids.containsKey(l.instanceId()));
  }

  /** The exported association a link is an instance of; null when it has none. */
  private Association linkAssociation(Link l) {
    if (l.associationId() == null || !ids.containsKey(l.associationId())) return null;
    return model.element(l.associationId()).orElse(null) instanceof Association a ? a : null;
  }

  /** One end of a link: a slot defined by the association's member end, naming the object. */
  private void linkSlot(XmlNode n, Link l, String suffix, String memberEnd, String object) {
    var slot =
        n.add("slot")
            .attr("xmi:type", "uml:Slot")
            .attr("xmi:id", helper(id(l.id()), suffix))
            .attr("definingFeature", memberEnd);
    slot.add("value")
        .attr("xmi:type", "uml:InstanceValue")
        .attr("xmi:id", helper(id(l.id()), suffix + "-value"))
        .attr("instance", object);
  }

  private ComponentRules.Lookup lookup() {
    if (lookup == null) {
      var indexed = ComponentRules.lookup(model, ModelIndex.of(model));
      lookup =
          new ComponentRules.Lookup() {
            @Override
            public Optional<Element> element(UUID id) {
              return model.element(id);
            }

            @Override
            public List<Element> children(UUID ownerId) {
              return model.children(ownerId);
            }

            @Override
            public List<Element> referrers(UUID targetId, String field) {
              return indexed.referrers(targetId, field);
            }
          };
    }
    return lookup;
  }

  private List<String> endIds(Element relationship, UUID end0, UUID end1) {
    return memberEndIds.computeIfAbsent(
        relationship.id(),
        unused -> {
          var stored =
              ExternalIds.of(relationship).map(ExternalIds.Identity::ends).orElse(List.of());
          var preferred =
              stored.size() == 2
                  ? stored
                  : end0 != null
                      ? List.of(ExternalIds.nativeId(end0), ExternalIds.nativeId(end1))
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

  private static SortedSet<String> metaclassNames(UmlStereotype s) {
    var names = new TreeSet<String>();
    for (var kind : s.metaclasses()) names.add(Xmi.metaclass(kind));
    return names;
  }

  /** The {@code uml:Extension} elements joining a stereotype to its metaclasses. */
  private void extensions(XmlNode profile, UmlStereotype s) {
    for (var metaclass : metaclassNames(s)) {
      var extension = helper(id(s.id()), "-extension_" + metaclass);
      var ext =
          profile
              .add("packagedElement")
              .attr("xmi:type", "uml:Extension")
              .attr("xmi:id", extension)
              .attr("name", "E_" + Xmi.ncName(s.name()) + "_" + metaclass)
              .attr(
                  "memberEnd",
                  helper(extension, "-end") + " " + helper(id(s.id()), "-base_" + metaclass));
      ext.add("ownedEnd")
          .attr("xmi:type", "uml:ExtensionEnd")
          .attr("xmi:id", helper(extension, "-end"))
          .attr("name", "extension_" + Xmi.ncName(s.name()))
          .attr("type", id(s.id()))
          .attr("aggregation", "composite")
          .attr("association", extension);
    }
  }

  /** The messages and combined fragments of an owner, in order, as UML fragments. */
  private void fragments(XmlNode n, UUID ownerId) {
    for (var fragment : members(ownerId)) {
      switch (fragment) {
        case Message m -> {
          occurrence(n, m, "-send", m.ownerId(), "uml:MessageOccurrenceSpecification");
          occurrence(
              n,
              m,
              "-receive",
              m.targetId(),
              m.messageSort() == MessageSort.DELETE_MESSAGE
                  ? "uml:DestructionOccurrenceSpecification"
                  : "uml:MessageOccurrenceSpecification");
        }
        case CombinedFragment f -> element(n, f, "fragment");
        default -> {}
      }
    }
  }

  private void occurrence(XmlNode n, Message m, String suffix, UUID lifeline, String type) {
    n.add("fragment")
        .attr("xmi:type", type)
        .attr("xmi:id", helper(id(m.id()), suffix))
        .attr("covered", suffix.equals("-send") ? id(lifeline) : ref(m, "targetId", lifeline))
        .attr("message", id(m.id()));
  }

  /** Every message of an interaction, including those in operands, in tree order. */
  private void messages(XmlNode n, UUID ownerId) {
    for (var child : members(ownerId)) {
      if (child instanceof Message m) element(n, m, "message");
      if (child instanceof CombinedFragment || child instanceof InteractionOperand)
        messages(n, child.id());
    }
  }

  private void application(XmlNode xmi, StereotypeApplication a) {
    var stereotype =
        model.element(a.stereotypeId()).filter(s -> s instanceof UmlStereotype).orElse(null);
    var base = model.element(a.ownerId()).orElse(null);
    if (stereotype == null || base == null || !prefixes.containsKey(stereotype.ownerId())) {
      report.add(
          new Loss(
              "DANGLING_REFERENCE",
              id(a.id()),
              STEREOTYPE_APPLICATION.jsonName(),
              "The application's stereotype is missing; the application was not written"));
      return;
    }
    var name = Xmi.ncName(((UmlStereotype) stereotype).name());
    if (!name.equals(((UmlStereotype) stereotype).name()))
      renamed(a, "stereotype '" + ((UmlStereotype) stereotype).name() + "'", name);
    var n = xmi.add(prefixes.get(stereotype.ownerId()) + ":" + name).attr("xmi:id", id(a.id()));
    uuid(n, a);
    n.attr("base_" + Xmi.metaclass(base.kind()), id(base.id()));
    var written = new HashSet<String>();
    for (var tag : children(stereotype.id())) {
      var value = a.values().get(tag.id());
      if (value == null) continue;
      var attribute = Xmi.ncName(tag.label());
      if (attribute.startsWith("base_")
          || attribute.equals("xmlns")
          || attribute.startsWith("xmi")
          || !written.add(attribute)) {
        report.add(
            new Loss(
                "TAG_NOT_EXPORTED",
                id(a.id()),
                STEREOTYPE_APPLICATION.jsonName(),
                "Tag '" + tag.label() + "' cannot be written as attribute " + attribute));
        continue;
      }
      if (!attribute.equals(tag.label())) renamed(a, "tag '" + tag.label() + "'", attribute);
      n.attr(attribute, value);
    }
    identityExtension(n, a);
    if (!a.documentation().isEmpty() || hasForeignExtensions(a))
      report.add(
          new Loss(
              "APPLICATION_DETAILS_NOT_EXPORTED",
              id(a.id()),
              STEREOTYPE_APPLICATION.jsonName(),
              "Documentation and extensions of stereotype applications are not written"));
  }

  private void renamed(Element e, String what, String written) {
    report.add(
        new Loss(
            "NAME_CHANGED",
            id(e.id()),
            e.kind().jsonName(),
            "The " + what + " was encoded as XML name " + written));
  }

  // Values.

  private void name(XmlNode n, Element e) {
    if (!UmlRules.hasName(e.kind())) return;
    var name = (String) ElementProperties.get(e, "name");
    if (!name.isEmpty()) n.attr("name", name);
  }

  private static void visibility(XmlNode n, Visibility visibility) {
    n.attr("visibility", visibility.jsonName());
  }

  private static void flag(XmlNode n, String name, boolean value) {
    if (value) n.attr(name, "true");
  }

  private void multiplicity(XmlNode n, Element e, Multiplicity m) {
    multiplicity(n, id(e.id()), m);
  }

  private void multiplicity(XmlNode n, String id, Multiplicity m) {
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

  private static void expression(XmlNode n, String role, String id, String body) {
    n.add(role).attr("xmi:type", "uml:OpaqueExpression").attr("xmi:id", id).add("body").text(body);
  }

  private void constraint(XmlNode n, String role, String id, String body) {
    var c = n.add(role).attr("xmi:type", "uml:Constraint").attr("xmi:id", id);
    expression(c, "specification", helper(id, "-spec"), body);
  }

  private void behavior(XmlNode n, String role, Element e, String body) {
    if (body.isEmpty()) return;
    n.add(role)
        .attr("xmi:type", "uml:OpaqueBehavior")
        .attr("xmi:id", helper(id(e.id()), "-" + role))
        .add("body")
        .text(body);
  }

  private void documentation(XmlNode n, Element e) {
    if (e.documentation().isEmpty()) return;
    n.add("ownedComment")
        .attr("xmi:type", "uml:Comment")
        .attr("xmi:id", helper(id(e.id()), "-comment"))
        .attr("annotatedElement", id(e.id()))
        .add("body")
        .text(e.documentation());
  }

  private static boolean hasForeignExtensions(Element e) {
    return e.extensions().values().keySet().stream().anyMatch(k -> !k.equals(ExternalIds.KEY));
  }

  /** Source identities survive exporting to another file, without treating hrefs as XML IDs. */
  private void identityExtension(XmlNode n, Element e) {
    var identity = ExternalIds.of(e).orElse(null);
    if (identity == null || (identity.source() == null && identity.href() == null)) return;
    n.add("xmi:Extension")
        .attr("extender", Xmi.EXTENDER)
        .add("extension")
        .attr("key", ExternalIds.KEY)
        .text(new String(StrictJson.write(identity.toJson()), StandardCharsets.UTF_8).strip());
  }

  /** Extension values other than the external identity, as an Architect {@code xmi:Extension}. */
  private void extensions(XmlNode n, Element e) {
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
