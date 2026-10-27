package dev.architect.interchange;

import static dev.architect.model.ElementKind.*;

import dev.architect.commands.*;
import dev.architect.interchange.XmiDocument.Ref;
import dev.architect.interchange.XmiDocument.X;
import dev.architect.model.*;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import java.util.*;
import java.util.function.Supplier;

/**
 * Plans the import of an XMI file into a model without changing it (ADR 0008 §6). Planning maps
 * every XMI element to a native record or to a report entry, finds elements imported before by
 * their source and XMI ID ({@link ExternalIds}) so that they are updated instead of duplicated, and
 * validates the result: content that would make the model structurally invalid is left out and
 * reported. Applying the plan is one {@link ImportElements} transaction, one undo step.
 *
 * <p>The content of the file's root model (or package) is imported into the target package or the
 * model root; other top-level UML elements, such as a profile, become children of the target.
 * Nothing is ever deleted by an import, and nothing outside the imported elements changes.
 */
public final class XmiImport {
  /**
   * What an import would do.
   *
   * @param targetId the package or model root the file's root content goes into
   * @param records the element records to write: new elements and changed existing ones
   * @param report what was not imported, or imported differently, and why
   * @param diagnostics validation findings the import would add (semantic only: structural ones
   *     were avoided by leaving content out, each reported)
   * @param created how many elements the import creates
   * @param updated how many existing elements it changes
   * @param unchanged how many elements it finds again unchanged
   */
  public record Plan(
      UUID targetId,
      List<Element> records,
      List<Loss> report,
      List<Diagnostic> diagnostics,
      int created,
      int updated,
      int unchanged) {
    public Plan {
      records = List.copyOf(records);
      report = List.copyOf(report);
      diagnostics = List.copyOf(diagnostics);
    }

    /** The one transaction that applies the plan. */
    public ImportElements command(String description) {
      return new ImportElements(description, records);
    }

    public boolean changesModel() {
      return !records.isEmpty();
    }

    /** The plan as a JSON report: counts, report entries and new validation findings. */
    public JsonValue toJson() {
      var members = new LinkedHashMap<String, JsonValue>();
      members.put("targetId", new JsonValue.JsonString(targetId.toString()));
      members.put("created", new JsonValue.JsonNumber(Integer.toString(created)));
      members.put("updated", new JsonValue.JsonNumber(Integer.toString(updated)));
      members.put("unchanged", new JsonValue.JsonNumber(Integer.toString(unchanged)));
      members.put("report", Loss.toJson(report));
      var findings = new ArrayList<JsonValue>();
      for (var d : diagnostics) {
        var f = new LinkedHashMap<String, JsonValue>();
        f.put("severity", new JsonValue.JsonString(d.severity().name().toLowerCase(Locale.ROOT)));
        f.put("code", new JsonValue.JsonString(d.code()));
        f.put("message", new JsonValue.JsonString(d.message()));
        f.put(
            "ids",
            new JsonValue.JsonArray(
                d.ids().stream()
                    .map(id -> (JsonValue) new JsonValue.JsonString(id.toString()))
                    .toList()));
        findings.add(new JsonValue.JsonObject(f));
      }
      members.put("diagnostics", new JsonValue.JsonArray(findings));
      return new JsonValue.JsonObject(members);
    }
  }

  /** Roles whose elements are values of their owner, read by the owner's mapping. */
  private static final Set<String> VALUE_ROLES =
      Set.of(
          "ownedComment",
          "lowerValue",
          "upperValue",
          "defaultValue",
          "specification",
          "guard",
          "condition",
          "ownedRule",
          "trigger",
          "entry",
          "exit",
          "doActivity",
          "effect",
          "end",
          "ownedEnd",
          "metaclassReference",
          "metamodelReference",
          "profileApplication",
          "body",
          "weight",
          "type",
          "general",
          "contract",
          "client",
          "supplier",
          "value");

  private static final Set<String> OCCURRENCES =
      Set.of(
          "MessageOccurrenceSpecification",
          "DestructionOccurrenceSpecification",
          "OccurrenceSpecification");

  /** Unqualified attributes that carry nothing the native model lacks, whatever their value. */
  private static final Set<String> DERIVED =
      Set.of(
          "incoming",
          "outgoing",
          "coveredBy",
          "clientDependency",
          "implementingClassifier",
          "isComposite",
          "includingCase",
          "extension",
          "enclosingInteraction",
          "enclosingOperand",
          "interaction",
          "owningAssociation",
          "node",
          "edge",
          "partition",
          "group",
          "redefinitionContext");

  /** Attributes whose value is ignorable when it is UML's default. */
  private static final Map<String, Set<String>> DEFAULTS =
      Map.ofEntries(
          Map.entry("isAbstract", Set.of("false")),
          Map.entry("isReentrant", Set.of("true")),
          Map.entry("isLeaf", Set.of("false")),
          Map.entry("isStatic", Set.of("false")),
          Map.entry("isReadOnly", Set.of("false")),
          Map.entry("isDerived", Set.of("false")),
          Map.entry("isDerivedUnion", Set.of("false")),
          Map.entry("isOrdered", Set.of("false")),
          Map.entry("isUnique", Set.of("true")),
          Map.entry("isQuery", Set.of("false")),
          Map.entry("isActive", Set.of("false")),
          Map.entry("isFinalSpecialization", Set.of("false")),
          Map.entry("isSingleExecution", Set.of("false")),
          Map.entry("isLocallyReentrant", Set.of("false")),
          Map.entry("isControlType", Set.of("false")),
          Map.entry("isControl", Set.of("false")),
          Map.entry("ordering", Set.of("FIFO")),
          Map.entry("isSubstitutable", Set.of("true")),
          Map.entry("isException", Set.of("false")),
          Map.entry("isStream", Set.of("false")),
          Map.entry("aggregation", Set.of("none")),
          Map.entry("direction", Set.of("in")),
          Map.entry("concurrency", Set.of("sequential")),
          Map.entry("isIndirectlyInstantiated", Set.of("true")),
          Map.entry("kind", Set.of("external")),
          Map.entry("isBehavior", Set.of("false")),
          Map.entry("isService", Set.of("true")),
          Map.entry("isConjugated", Set.of("false")),
          Map.entry("isDimension", Set.of("false")),
          Map.entry("isExternal", Set.of("false")),
          Map.entry("isStrict", Set.of("false")),
          Map.entry("isID", Set.of("false")),
          Map.entry("visibility", Set.of("public")),
          Map.entry("messageKind", Set.of("complete")),
          Map.entry("isSynchronous", Set.of("true")));

  private static final OrderKey PLACEHOLDER = new OrderKey("V");

  /** An XMI element allocated to a native element, or a primitive type created for an href. */
  /**
   * Relationships owned by their source in the native format (ADR 0009) but by a namespace in UML:
   * they are staged under their XMI owner and built with their source as owner.
   */
  private static final Set<ElementKind> SOURCE_OWNED =
      EnumSet.of(
          DEPENDENCY,
          ASSOCIATION,
          COMMUNICATION_PATH,
          CONNECTOR,
          CONTROL_FLOW,
          OBJECT_FLOW,
          TRANSITION,
          MESSAGE,
          LINK,
          DEPLOYMENT);

  private static final class Staged {
    final X x;
    ElementKind kind;
    UUID id;

    /** The native owner's staging; null for the target. */
    Staged owner;

    /** An XMI element whose staging becomes the owner once all are allocated. */
    X deferredOwner;

    Element existing;
    boolean matchedByNativeId;
    Element record;
    boolean dropped;
    int position;
    String href;
    String hrefName;

    Staged(X x, ElementKind kind) {
      this.x = x;
      this.kind = kind;
    }
  }

  private final ModelSnapshot model;
  private final String source;
  private final boolean architectDocument;
  private final Element target;
  private final XmiDocument doc;
  private final Supplier<UUID> ids;
  private final List<Loss> report = new ArrayList<>();
  private final Map<X, Staged> staged = new LinkedHashMap<>();
  private final List<Staged> primitives = new ArrayList<>();
  private final List<X> helpers = new ArrayList<>();
  private final List<X> rootContainers = new ArrayList<>();
  private final List<X> applications = new ArrayList<>();
  private final Map<X, List<String>> docs = new HashMap<>();
  private final Set<X> memberEnds = new HashSet<>();
  private final Map<X, X> parts = new HashMap<>();
  private final Set<X> represents = new HashSet<>();
  private final Map<X, X> partitionOf = new HashMap<>();

  /**
   * Partitions that represent an object, class, component or actor and have no subpartitions:
   * swimlanes, imported as the {@code responsibleId} of their nodes rather than as elements (ADR
   * 0008 §14), by partition, with what they represent.
   */
  private final Map<X, X> lanes = new HashMap<>();

  private record ScopedId(String source, String id) {}

  private final Map<ScopedId, List<Element>> existingByExternalId = new HashMap<>();
  private final Map<String, List<Element>> existingByHref = new HashMap<>();
  private final Set<UUID> claimed = new HashSet<>();

  private XmiImport(
      ModelSnapshot model, Element target, XmiDocument doc, String source, Supplier<UUID> ids) {
    this.model = model;
    this.source = source;
    this.architectDocument =
        doc.root.children.stream()
            .anyMatch(
                x ->
                    Xmi.isXmi(x.dom.getNamespaceURI())
                        && x.role.equals("Documentation")
                        && Xmi.EXTENDER.equals(x.dom.getAttribute("exporter")));
    this.target = target;
    this.doc = doc;
    this.ids = ids;
  }

  /**
   * Plans importing {@code xmi} into {@code targetId}, a package or the model root.
   *
   * @param source stable document identity; disk callers use the normalized absolute file URI
   * @param ids the generator of native IDs for new elements
   * @throws XmiException if the bytes are not well-formed XML or contain no UML content
   * @throws IllegalArgumentException if the target is not a package or the model root
   */
  public static Plan plan(
      ModelSnapshot model, UUID targetId, byte[] xmi, String source, Supplier<UUID> ids)
      throws XmiException {
    if (source == null || source.isBlank())
      throw new IllegalArgumentException("An import source key is required");
    var target =
        model
            .element(targetId)
            .orElseThrow(() -> new IllegalArgumentException("No element has ID " + targetId));
    if (!UmlRules.CONTAINERS.contains(target.kind()))
      throw new IllegalArgumentException(
          "XMI is imported into a package or the model root, not a " + target.kind().jsonName());
    return new XmiImport(model, target, XmiDocument.parse(xmi), source, ids).run();
  }

  private Plan run() throws XmiException {
    if (doc.umlNamespace == null)
      throw new XmiException("The file has no UML content (no element of a UML namespace)");
    if (!Xmi.UML_NS.equals(doc.umlNamespace)
        || (doc.xmiNamespace != null && !Xmi.XMI_NS.equals(doc.xmiNamespace)))
      report.add(
          new Loss(
              "UNTESTED_DIALECT",
              null,
              null,
              "The file uses "
                  + doc.umlNamespace
                  + (doc.xmiNamespace == null ? "" : " and " + doc.xmiNamespace)
                  + "; only UML 2.5.1 in XMI 2.5.1 is tested, so check the result"));
    for (var duplicate : doc.duplicateIds) {
      loss(
          "DUPLICATE_XMI_ID",
          duplicate,
          "The XMI ID is used twice; the second element cannot be found again by a later import");
    }
    for (var e : model.elements().values()) {
      ExternalIds.of(e)
          .ifPresent(
              identity -> {
                if (identity.id() != null)
                  existingByExternalId
                      .computeIfAbsent(
                          new ScopedId(identity.source(), identity.id()), k -> new ArrayList<>())
                      .add(e);
                if (identity.href() != null)
                  existingByHref.computeIfAbsent(identity.href(), k -> new ArrayList<>()).add(e);
              });
    }
    existingByExternalId.values().forEach(l -> l.sort(Comparator.comparing(Element::id)));
    existingByHref.values().forEach(l -> l.sort(Comparator.comparing(Element::id)));

    prepare();
    var top = doc.root;
    var tops =
        Xmi.isXmi(top.dom.getNamespaceURI()) && top.role.equals("XMI")
            ? top.children
            : List.of(top);
    for (var x : tops) topLevel(x);
    if (staged.isEmpty() && applications.isEmpty() && rootContainers.isEmpty())
      throw new XmiException("The file contains no UML model, package or element");
    resolveDeferredOwners();
    match();
    for (var s : List.copyOf(staged.values())) if (!s.dropped) build(s);
    for (var x : applications) application(x);
    orders();
    consistency();
    var diagnostics = validate();
    reportDocumentation();
    leftovers();

    var records = new ArrayList<Element>();
    int created = 0, updated = 0, unchanged = 0;
    for (var s : all()) {
      if (s.dropped || s.record == null) continue;
      if (s.existing == null) {
        created++;
        records.add(s.record);
      } else if (!s.existing.equals(s.record)) {
        updated++;
        records.add(s.record);
      } else unchanged++;
    }
    report.sort(Loss.ORDER);
    return new Plan(target.id(), records, report, diagnostics, created, updated, unchanged);
  }

  private List<Staged> all() {
    var list = new ArrayList<>(primitives);
    list.addAll(staged.values());
    return list;
  }

  // Pre-pass: facts that decide how individual elements map.

  private void prepare() {
    for (var x : doc.all) {
      if (x.metaclass == null) continue;
      switch (x.metaclass) {
        case "Association", "CommunicationPath" -> {
          for (var ref : x.refs("memberEnd"))
            if (ref.idref() != null && doc.byId.containsKey(ref.idref()))
              memberEnds.add(doc.byId.get(ref.idref()));
        }
        case "Lifeline" -> {
          for (var ref : x.refs("represents"))
            if (ref.idref() != null && doc.byId.containsKey(ref.idref()))
              represents.add(doc.byId.get(ref.idref()));
        }
        case "ActivityPartition" -> {
          for (var ref : x.refs("node"))
            if (ref.idref() != null && doc.byId.containsKey(ref.idref()))
              partitionOf.putIfAbsent(doc.byId.get(ref.idref()), x);
          var represented = x.refs("represents");
          var target =
              represented.size() == 1 && represented.getFirst().idref() != null
                  ? doc.byId.get(represented.getFirst().idref())
                  : null;
          if (target != null
              && x.children("subpartition").isEmpty()
              && (Set.of("Class", "Component", "Actor").contains(target.metaclass)
                  || "InstanceSpecification".equals(target.metaclass)
                      && classify(target) == INSTANCE_SPECIFICATION)) lanes.put(x, target);
        }
        case "Property" -> {
          if (x.parent != null
              && "Component".equals(x.parent.metaclass)
              && x.role.equals("ownedAttribute")) {
            var type = x.refs("type");
            if (type.size() == 1 && type.getFirst().idref() != null) {
              var typed = doc.byId.get(type.getFirst().idref());
              if (typed != null && typed.parent == x.parent && "Component".equals(typed.metaclass))
                parts.put(x, typed);
            }
          }
          if (x.has("association")
              && x.parent != null
              && !"Association".equals(x.parent.metaclass)) {
            var association = doc.byId.get(x.attr("association"));
            if (association != null
                && ("Association".equals(association.metaclass)
                    || "CommunicationPath".equals(association.metaclass))) memberEnds.add(x);
          }
        }
        case "Comment" -> {
          x.accounted = true;
          var body = String.join("\n", x.texts("body"));
          var annotated = x.refs("annotatedElement");
          X target = x.parent;
          if (annotated.size() > 1) target = null;
          else if (annotated.size() == 1)
            target =
                annotated.getFirst().idref() == null
                    ? null
                    : doc.byId.get(annotated.getFirst().idref());
          if (target == null)
            loss(
                "COMMENT_NOT_IMPORTED",
                x,
                "A comment annotating "
                    + (annotated.isEmpty() ? "nothing" : annotated.size() + " element(s) elsewhere")
                    + " was not imported");
          else docs.computeIfAbsent(target, k -> new ArrayList<>()).add(text(body));
        }
        default -> {}
      }
    }
  }

  // Allocation: which XMI elements become which native elements, owned by what.

  private void topLevel(X x) {
    var namespace = x.dom.getNamespaceURI();
    if (Xmi.isXmi(namespace)) {
      x.accounted = true;
      switch (x.role) {
        case "Documentation" -> {}
        case "Extension" ->
            loss(
                "TOOL_EXTENSION_NOT_IMPORTED",
                x,
                "Tool-specific content of "
                    + Objects.requireNonNullElse(x.attr("extender"), "an unnamed tool")
                    + " (for example diagrams) was not imported");
        default -> loss("UNSUPPORTED_ELEMENT", x, "xmi:" + x.role + " was not imported");
      }
      return;
    }
    if (x.metaclass != null
        && (x.metaclass.equals("Model") || x.metaclass.equals("Package"))
        && (Xmi.isUml(namespace) || namespace == null)) {
      x.accounted = true;
      rootContainers.add(x);
      for (var child : x.children("profileApplication")) child.accounted = true;
      for (var child : x.children)
        if (Xmi.isXmi(child.dom.getNamespaceURI()) && child.role.equals("Extension")) {
          child.accounted = true;
          loss(
              "TOOL_EXTENSION_NOT_IMPORTED",
              child,
              "Tool-specific content of "
                  + Objects.requireNonNullElse(child.attr("extender"), "an unnamed tool")
                  + " (for example diagrams) was not imported");
        }
      allocateChildren(x, null);
      return;
    }
    if (x.metaclass != null) {
      allocate(x, null);
      return;
    }
    var attributes = x.dom.getAttributes();
    for (int i = 0; i < attributes.getLength(); i++) {
      var name = attributes.item(i).getLocalName();
      if (attributes.item(i).getNamespaceURI() == null
          && name != null
          && name.startsWith("base_")) {
        applications.add(x);
        return;
      }
    }
    x.accounted = true;
    var diagram =
        namespace != null
            && (namespace.contains("UMLDI")
                || namespace.contains("/DD/")
                || namespace.contains("/DI"));
    loss(
        diagram ? "DIAGRAM_NOT_IMPORTED" : "UNSUPPORTED_ELEMENT",
        x,
        diagram
            ? "Diagram interchange is not supported; the diagram was not imported"
            : x.dom.getNodeName() + " (" + namespace + ") was not imported");
  }

  private void allocateChildren(X parent, Staged owner) {
    for (var child : parent.children) {
      if (!child.isUnqualified()) continue;
      if (VALUE_ROLES.contains(child.role) || child.metaclass == null) continue;
      if (skip(child, owner)) continue;
      allocate(child, owner);
    }
  }

  /** Children read by their owner's mapping, or by another element's. */
  private boolean skip(X x, Staged owner) {
    var ownerKind = owner == null ? target.kind() : owner.kind;
    switch (x.metaclass) {
      case "Comment", "Extension", "ExtensionEnd", "ProfileApplication" -> {
        return true;
      }
      case "Property" -> {
        if (memberEnds.contains(x) || parts.containsKey(x)) return true;
        if (ownerKind == INTERACTION && represents.contains(x)) return true;
        if (ownerKind == STEREOTYPE) {
          var name = x.attr("name");
          return name != null && name.startsWith("base_");
        }
        return false;
      }
      case "Parameter" -> {
        return "return".equals(x.attr("direction"));
      }
      case "ActivityPartition" -> {
        // A swimlane is read by its nodes (responsibleId); it is not an element.
        if (!lanes.containsKey(x)) return false;
        x.accounted = true;
        x.attr("name");
        helpers.add(x);
        return true;
      }
      case "Slot" -> {
        // A link's slots are its ends, read by the link's mapping.
        return ownerKind == LINK;
      }
      case "ExecutionOccurrenceSpecification" -> {
        x.accounted = true;
        return true;
      }
      case "ActionExecutionSpecification", "BehaviorExecutionSpecification" -> {
        x.accounted = true;
        loss(
            "EXECUTION_NOT_IMPORTED",
            x,
            "Execution specifications are not imported; activations are derived from the messages");
        return true;
      }
      default -> {
        return OCCURRENCES.contains(x.metaclass);
      }
    }
  }

  private void allocate(X x, Staged owner) {
    var kind = classify(x);
    if (kind == null) return;
    var ownerKind = owner == null ? target.kind() : owner.kind;
    var s = new Staged(x, kind);
    s.owner = owner;
    if (x.parent != null) s.position = x.parent.children.indexOf(x);
    switch (kind) {
      case USAGE, INTERFACE_REALIZATION -> {
        if (!(UmlRules.canOwn(ownerKind, kind) && kind == INTERFACE_REALIZATION)) {
          var client = x.refs("client");
          s.deferredOwner = client.size() == 1 ? doc.byId.get(client.getFirst().idref()) : null;
          if (s.deferredOwner == null && !UmlRules.canOwn(ownerKind, kind)) {
            x.accounted = true;
            loss(
                "ELEMENT_NOT_IMPORTED",
                x,
                kind.jsonName() + " elements need one client class or component in the file");
            return;
          }
        }
      }
      case USE_CASE -> {
        var subjects = x.refs("subject");
        if (subjects.size() > 1)
          loss(
              "MULTIPLE_SUBJECTS",
              x,
              "Only one subject per use case is supported; '"
                  + Objects.requireNonNullElse(x.attr("name"), "use case")
                  + "' keeps its owner and none of its "
                  + subjects.size()
                  + " subjects");
        else if (subjects.size() == 1 && subjects.getFirst().idref() != null) {
          var subject = doc.byId.get(subjects.getFirst().idref());
          if (subject != null
              && ("Class".equals(subject.metaclass) || "Component".equals(subject.metaclass)))
            s.deferredOwner = subject;
          else
            loss(
                "SUBJECT_NOT_IMPORTED",
                x,
                "The subject is not a class or component of the file; the use case keeps its owner");
        }
      }
      case MESSAGE -> {
        var send = occurrence(x, "sendEvent");
        var receive = occurrence(x, "receiveEvent");
        var anchor = send != null ? send : receive;
        if (send == null || receive == null) {
          x.accounted = true;
          for (var property : List.of("sendEvent", "receiveEvent")) {
            var event = single(x, property);
            if (event != null) event.accounted = true;
          }
          loss(
              "UNSUPPORTED_MESSAGE",
              x,
              "Lost, found and gate messages are not supported; the message was not imported");
          return;
        }
        s.deferredOwner = anchor.parent;
        s.position = anchor.parent.children.indexOf(anchor);
      }
      default -> {}
    }
    if (s.deferredOwner == null
        && !SOURCE_OWNED.contains(kind)
        && !UmlRules.canOwn(ownerKind, kind)) {
      // Packageable elements move up to the nearest owner that may hold them; the target always
      // may, being a package or the model root.
      var candidate = owner;
      while (candidate != null && !UmlRules.canOwn(candidate.kind, kind))
        candidate = candidate.owner;
      if (!UmlRules.allowedOwners(kind).contains(PACKAGE)) {
        x.accounted = true;
        loss(
            "INVALID_OWNER",
            x,
            kind.jsonName()
                + " elements cannot be owned by "
                + ownerKind.jsonName()
                + " elements in Architect; it was not imported"
                + nested(x));
        return;
      }
      loss(
          "RELOCATED",
          x,
          "Imported into "
              + (candidate == null
                  ? "'" + target.label() + "'"
                  : "its enclosing " + candidate.kind.jsonName())
              + ": "
              + kind.jsonName()
              + " elements cannot be owned by "
              + ownerKind.jsonName()
              + " elements");
      s.owner = candidate;
    }
    x.accounted = true;
    staged.put(x, s);
    allocateChildren(x, s);
  }

  /** The native kind of an XMI element; null (reported) when the subset has none. */
  private ElementKind classify(X x) {
    var m = x.metaclass;
    switch (m) {
      case "Model" -> {
        loss("METACLASS_GENERALIZED", x, "A nested model was imported as a package");
        return PACKAGE;
      }
      case "Usage", "Realization", "Abstraction" -> {
        var client = single(x, "client");
        var supplier = single(x, "supplier");
        boolean classifierClient =
            client != null
                && ("Class".equals(client.metaclass) || "Component".equals(client.metaclass));
        boolean interfaceSupplier = supplier != null && "Interface".equals(supplier.metaclass);
        if (classifierClient && interfaceSupplier && m.equals("Usage")) return USAGE;
        if (classifierClient && interfaceSupplier && m.equals("Realization")) {
          loss(
              "METACLASS_CHANGED",
              x,
              "A realization of an interface by a classifier was imported as an interface realization");
          return INTERFACE_REALIZATION;
        }
        loss("METACLASS_GENERALIZED", x, m + " elements are imported as plain dependencies");
        return DEPENDENCY;
      }
      case "InterfaceRealization" -> {
        return INTERFACE_REALIZATION;
      }
      case "InstanceSpecification" -> {
        // An instance of an association is a link (ADR 0008 §13).
        var classifier = single(x, "classifier");
        return classifier != null && "Association".equals(classifier.metaclass)
            ? LINK
            : INSTANCE_SPECIFICATION;
      }
      default -> {}
    }
    var kind = Xmi.kindOf(m).orElse(null);
    if (kind == null || kind == MODEL || (kind == ATTRIBUTE && !m.equals("Property"))) {
      x.accounted = true;
      loss("UNSUPPORTED_METACLASS", x, m + " is not supported; it was not imported" + nested(x));
      return null;
    }
    if (kind == PSEUDOSTATE) {
      var pk = x.attr("kind");
      if ("entryPoint".equals(pk) || "exitPoint".equals(pk)) {
        x.accounted = true;
        loss(
            "UNSUPPORTED_METACLASS",
            x,
            "Entry and exit points are not supported; it was not imported");
        return null;
      }
    }
    if (kind == COMBINED_FRAGMENT) {
      var op = x.attr("interactionOperator");
      if ("ignore".equals(op) || "consider".equals(op)) {
        x.accounted = true;
        loss(
            "UNSUPPORTED_METACLASS",
            x,
            op + " fragments are not supported; it was not imported" + nested(x));
        return null;
      }
    }
    return kind;
  }

  private X single(X x, String property) {
    var refs = x.refs(property);
    return refs.size() == 1 && refs.getFirst().idref() != null
        ? doc.byId.get(refs.getFirst().idref())
        : null;
  }

  private X occurrence(X message, String property) {
    var event = single(message, property);
    if (event == null || !OCCURRENCES.contains(event.metaclass)) return null;
    var parent = event.parent;
    if (parent == null
        || !("Interaction".equals(parent.metaclass)
            || "InteractionOperand".equals(parent.metaclass))) return null;
    return event;
  }

  private void resolveDeferredOwners() {
    for (var s : staged.values()) {
      if (s.deferredOwner == null) continue;
      var owner = staged.get(s.deferredOwner);
      // A message's XMI owner encloses it; its native owner is its source lifeline (ADR 0009).
      if (owner != null
          && (s.kind == MESSAGE
              ? UmlRules.referenceTargets(MESSAGE, "enclosingId", null).contains(owner.kind)
              : UmlRules.canOwn(owner.kind, s.kind))) {
        s.owner = owner;
        continue;
      }
      if (s.kind == USE_CASE) {
        loss(
            "SUBJECT_NOT_IMPORTED",
            s.x,
            "The use case's subject was not imported; it keeps its owner");
        continue;
      }
      drop(
          s,
          "its owner (" + s.deferredOwner.what() + " " + s.deferredOwner.id + ") was not imported");
    }
  }

  // Identity: elements imported before are found again; others get fresh native IDs.

  private ExternalIds.Identity exportedIdentity(X x) {
    for (var child : x.children) {
      if (!Xmi.isXmi(child.dom.getNamespaceURI())
          || !child.role.equals("Extension")
          || !Xmi.EXTENDER.equals(child.dom.getAttribute("extender"))) continue;
      for (var value : child.children("extension")) {
        if (!ExternalIds.KEY.equals(value.dom.getAttribute("key"))) continue;
        try {
          return ExternalIds.fromJson(StrictJson.parse(value.dom.getTextContent())).orElse(null);
        } catch (JsonSyntaxException | IllegalArgumentException e) {
          // extensions() reports invalid values when building the record.
        }
      }
    }
    return null;
  }

  private Optional<UUID> nativeId(String id) {
    return architectDocument ? ExternalIds.parseNativeId(id) : Optional.empty();
  }

  private List<Element> existing(X x) {
    var identity = exportedIdentity(x);
    if (identity != null) {
      if (identity.href() != null) return existingByHref.getOrDefault(identity.href(), List.of());
      if (identity.id() != null)
        return existingByExternalId.getOrDefault(
            new ScopedId(identity.source(), identity.id()), List.of());
    }
    var scope = nativeId(x.id).isPresent() ? null : source;
    return existingByExternalId.getOrDefault(new ScopedId(scope, x.id), List.of());
  }

  private void match() {
    for (var s : staged.values()) {
      if (s.dropped) continue;
      Element found = null;
      if (s.x.id != null) {
        var byExternal = existing(s.x);
        if (byExternal.size() > 1)
          loss(
              "AMBIGUOUS_EXTERNAL_ID",
              s.x,
              byExternal.size()
                  + " elements were imported under this XMI ID; the first is updated");
        if (!byExternal.isEmpty()) found = byExternal.getFirst();
        else {
          var nativeId = nativeId(s.x.id);
          if (nativeId.isPresent()) {
            found = model.element(nativeId.get()).orElse(null);
            s.matchedByNativeId = found != null;
          }
        }
      }
      if (found != null && found.kind() != s.kind) {
        loss(
            "KIND_CHANGED",
            s.x,
            "The element was imported before as "
                + found.kind().jsonName()
                + "; a new element of kind "
                + s.kind.jsonName()
                + " is created");
        found = null;
        s.matchedByNativeId = false;
      }
      if (found != null && !claimed.add(found.id())) found = null;
      if (found != null) {
        s.existing = found;
        s.id = found.id();
      } else {
        s.matchedByNativeId = false;
        s.id = newId();
      }
    }
  }

  private UUID newId() {
    for (int attempt = 0; attempt < 100; attempt++) {
      var id = ids.get();
      if (!model.elements().containsKey(id)
          && !model.diagrams().containsKey(id)
          && !model.nodes().containsKey(id)
          && !model.edges().containsKey(id)
          && claimed.add(id)) return id;
    }
    throw new IllegalStateException("The ID generator keeps returning IDs that are in use");
  }

  // Building records.

  private UUID ownerId(Staged s) {
    return s.owner == null ? target.id() : s.owner.id;
  }

  private ElementKind ownerKind(Staged s) {
    return s.owner == null ? target.kind() : s.owner.kind;
  }

  private void build(Staged s) {
    var x = s.x;
    var id = s.id;
    var owner = ownerId(s);
    var name = name(s);
    var doc = documentation(s); // the element's documentation text
    var ext = extensions(s);
    Element record =
        switch (s.kind) {
          case PACKAGE -> new UmlPackage(id, owner, name, visibility(x), doc, ext);
          case CLASS ->
              new UmlClass(id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          case INTERFACE -> {
            x.attr("isAbstract");
            yield new UmlInterface(id, owner, name, visibility(x), doc, ext);
          }
          case PRIMITIVE_TYPE -> new UmlPrimitiveType(id, owner, name, visibility(x), doc, ext);
          case DATA_TYPE -> new UmlDataType(id, owner, name, visibility(x), doc, ext);
          case COMPONENT -> {
            for (var child : x.children)
              if (parts.containsKey(child)) {
                child.accounted = true;
                helpers.add(child);
                child.attr("name");
                child.attr("type");
                child.attr("aggregation");
              }
            yield new UmlComponent(id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          }
          case ATTRIBUTE ->
              new UmlAttribute(
                  id,
                  owner,
                  PLACEHOLDER,
                  name,
                  visibility(x),
                  ref(s, "type", "typeId", false),
                  multiplicity(s, x),
                  flag(x, "isStatic"),
                  defaultValue(s),
                  doc,
                  ext);
          case OPERATION -> {
            UUID returnType = null;
            var results =
                x.children("ownedParameter").stream()
                    .filter(p -> "return".equals(p.attr("direction")))
                    .toList();
            for (int i = 0; i < results.size(); i++) {
              var result = results.get(i);
              result.accounted = true;
              if (i > 0) {
                loss("MULTIPLE_VALUES", result, "Only the first return parameter was imported");
                continue;
              }
              helpers.add(result);
              result.attr("name");
              var refs = result.refs("type");
              if (!refs.isEmpty())
                returnType =
                    resolve(
                        s,
                        "type",
                        refs.getFirst(),
                        UmlRules.referenceTargets(OPERATION, "returnTypeId", ownerKind(s)));
              if (!multiplicity(s, result).equals(Multiplicity.ONE))
                loss("PROPERTY_NOT_IMPORTED", result, "The return multiplicity was not imported");
            }
            yield new UmlOperation(
                id,
                owner,
                PLACEHOLDER,
                name,
                visibility(x),
                returnType,
                flag(x, "isAbstract"),
                flag(x, "isStatic"),
                doc,
                ext);
          }
          case PARAMETER -> {
            var direction = ParameterDirection.IN;
            var d = x.attr("direction");
            if (d != null)
              try {
                direction = ParameterDirection.fromJson(d);
              } catch (IllegalArgumentException e) {
                loss(
                    "INVALID_VALUE",
                    x,
                    "Parameter direction " + d + " is not supported; 'in' was imported");
              }
            yield new UmlParameter(
                id,
                owner,
                PLACEHOLDER,
                name,
                direction,
                ref(s, "type", "typeId", false),
                multiplicity(s, x),
                doc,
                ext);
          }
          case PORT -> {
            if ("composite".equals(x.dom.getAttributeNS(null, "aggregation")))
              x.attr("aggregation");
            yield new UmlPort(
                id,
                owner,
                name,
                visibility(x),
                ref(s, "type", "typeId", false),
                multiplicity(s, x),
                doc,
                ext);
          }
          case GENERALIZATION -> {
            var general = ref(s, "general", "generalId", true);
            yield general == null ? null : new Generalization(id, owner, general, doc, ext);
          }
          case INTERFACE_REALIZATION -> {
            var refs = x.refs("contract");
            var contract =
                refs.isEmpty()
                    ? ref(s, "supplier", "contractId", true)
                    : ref(s, "contract", "contractId", true);
            x.attr("client");
            x.attr("supplier");
            yield contract == null ? null : new InterfaceRealization(id, owner, contract, doc, ext);
          }
          case DEPENDENCY -> {
            var client = source(s, "client");
            var supplier = ref(s, "supplier", "supplierId", true);
            yield client == null || supplier == null
                ? null
                : new Dependency(id, client, name, supplier, doc, ext);
          }
          case ASSOCIATION -> association(s, name, doc, ext);
          case USAGE -> {
            x.attr("client");
            var supplier = ref(s, "supplier", "supplierId", true);
            yield supplier == null ? null : new Usage(id, owner, supplier, doc, ext);
          }
          case CONNECTOR -> connector(s, name, doc, ext);
          case ACTOR ->
              new UmlActor(id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          case USE_CASE -> {
            x.attr("subject");
            yield new UmlUseCase(id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          }
          case EXTENSION_POINT -> new ExtensionPoint(id, owner, name, doc, ext);
          case INCLUDE -> {
            var addition = ref(s, "addition", "additionId", true);
            yield addition == null ? null : new Include(id, owner, addition, doc, ext);
          }
          case EXTEND -> {
            var extended = ref(s, "extendedCase", "extendedCaseId", true);
            var location = ref(s, "extensionLocation", "extensionPointId", false);
            if (location != null && extended != null && !extended.equals(nativeOwner(location))) {
              loss(
                  s,
                  "REFERENCE_CLEARED",
                  "The extension location is not an extension point of the extended use case; it was cleared");
              location = null;
            }
            var condition = x.child("condition");
            var text = condition == null ? "" : constraintText(s, condition);
            yield extended == null
                ? null
                : new Extend(id, owner, extended, location, text, doc, ext);
          }
          case PROFILE -> {
            x.attr("URI");
            for (var role :
                List.of("metaclassReference", "metamodelReference", "profileApplication"))
              for (var child : x.children(role)) child.accounted = true;
            for (var child : x.children("packagedElement"))
              if ("Extension".equals(child.metaclass)) child.accounted = true;
            for (var child : x.children("packageImport"))
              if (child.children("importedPackage").stream().anyMatch(c -> c.has("href")))
                child.accounted = true;
            yield new UmlProfile(id, owner, name, visibility(x), doc, ext);
          }
          case STEREOTYPE -> new UmlStereotype(id, owner, name, metaclasses(s), doc, ext);
          case PACKAGE_IMPORT -> {
            var imported = ref(s, "importedPackage", "importedPackageId", true);
            var visibility = visibility(x);
            if (visibility != Visibility.PUBLIC && visibility != Visibility.PRIVATE) {
              loss(
                  "INVALID_VALUE",
                  x,
                  "A package import is public or private; it was imported as public");
              visibility = Visibility.PUBLIC;
            }
            yield imported == null
                ? null
                : new PackageImport(id, owner, imported, visibility, doc, ext);
          }
          case PACKAGE_MERGE -> {
            var merged = ref(s, "mergedPackage", "mergedPackageId", true);
            yield merged == null ? null : new PackageMerge(id, owner, merged, doc, ext);
          }
          case NODE -> new UmlNode(id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          case DEVICE ->
              new UmlDevice(id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          case EXECUTION_ENVIRONMENT ->
              new UmlExecutionEnvironment(
                  id, owner, name, visibility(x), flag(x, "isAbstract"), doc, ext);
          case ARTIFACT -> {
            var fileName = x.attr("fileName");
            fileName =
                fileName == null ? "" : fileName.replaceAll("[\\x00-\\x1f\\x7f]", " ").strip();
            yield new UmlArtifact(id, owner, name, visibility(x), fileName, doc, ext);
          }
          case DEPLOYMENT -> {
            var artifact =
                x.refs("deployedArtifact").isEmpty()
                    ? source(s, "supplier")
                    : source(s, "deployedArtifact");
            // UML owns a deployment by its target; one written elsewhere names it as client.
            var location =
                UmlRules.DEPLOYMENT_TARGETS.contains(ownerKind(s))
                    ? owner
                    : ref(s, "client", "locationId", true);
            x.attr("client");
            x.attr("supplier");
            x.attr("location");
            yield artifact == null || location == null
                ? null
                : new Deployment(id, artifact, location, doc, ext);
          }
          case MANIFESTATION -> {
            var utilized =
                x.refs("utilizedElement").isEmpty()
                    ? ref(s, "supplier", "utilizedElementId", true)
                    : ref(s, "utilizedElement", "utilizedElementId", true);
            x.attr("client");
            x.attr("supplier");
            yield utilized == null ? null : new Manifestation(id, owner, utilized, doc, ext);
          }
          case COMMUNICATION_PATH -> communicationPath(s, name, doc, ext);
          case ACTIVITY -> new UmlActivity(id, owner, name, visibility(x), doc, ext);
          case ACTIVITY_PARTITION -> {
            x.refs("node");
            yield new ActivityPartition(id, owner, name, doc, ext);
          }
          case OPAQUE_ACTION ->
              new OpaqueAction(id, owner, name, partition(s), responsible(s), doc, ext);
          case CALL_BEHAVIOR_ACTION ->
              new CallBehaviorAction(
                  id,
                  owner,
                  name,
                  ref(s, "behavior", "behaviorId", false),
                  partition(s),
                  responsible(s),
                  doc,
                  ext);
          case CALL_OPERATION_ACTION ->
              new CallOperationAction(
                  id,
                  owner,
                  name,
                  ref(s, "operation", "operationId", false),
                  partition(s),
                  responsible(s),
                  doc,
                  ext);
          case INITIAL_NODE,
              ACTIVITY_FINAL_NODE,
              FLOW_FINAL_NODE,
              DECISION_NODE,
              MERGE_NODE,
              FORK_NODE,
              JOIN_NODE ->
              new ControlNode(id, s.kind, owner, name, partition(s), responsible(s), doc, ext);
          case CENTRAL_BUFFER_NODE, DATA_STORE_NODE ->
              new ObjectNode(
                  id,
                  s.kind,
                  owner,
                  name,
                  ref(s, "type", "typeId", false),
                  partition(s),
                  responsible(s),
                  doc,
                  ext);
          case CONTROL_FLOW, OBJECT_FLOW -> {
            var source = source(s, "source");
            var targetId = ref(s, "target", "targetId", true);
            var weight = x.child("weight");
            if (weight != null && "1".equals(weight.attr("value"))) weight.accounted = true;
            var guard = x.child("guard");
            var text = guard == null ? "" : valueText(s, guard);
            if (guard != null
                && guard.metaclass != null
                && guard.metaclass.equals("LiteralBoolean")
                && text.equals("true")) text = "";
            yield source == null || targetId == null
                ? null
                : new ActivityEdge(id, s.kind, source, name, targetId, text, doc, ext);
          }
          case STATE_MACHINE -> new UmlStateMachine(id, owner, name, visibility(x), doc, ext);
          case REGION -> new Region(id, owner, name, doc, ext);
          case STATE ->
              new UmlState(
                  id,
                  owner,
                  name,
                  behaviorText(s, x.child("entry")),
                  behaviorText(s, x.child("doActivity")),
                  behaviorText(s, x.child("exit")),
                  doc,
                  ext);
          case FINAL_STATE -> new FinalState(id, owner, name, doc, ext);
          case PSEUDOSTATE -> {
            var kind = PseudostateKind.INITIAL;
            var k = x.attr("kind");
            if (k != null)
              try {
                kind = PseudostateKind.fromJson(k);
              } catch (IllegalArgumentException e) {
                loss(
                    "INVALID_VALUE",
                    x,
                    "Pseudostate kind " + k + " is not supported; initial was imported");
              }
            yield new Pseudostate(id, owner, name, kind, doc, ext);
          }
          case TRANSITION -> transition(s, name, doc, ext);
          case INTERACTION -> {
            for (var child : x.children("ownedAttribute"))
              if (represents.contains(child)) {
                child.accounted = true;
                helpers.add(child);
                child.attr("name");
                child.attr("type");
              }
            yield new UmlInteraction(id, owner, name, visibility(x), doc, ext);
          }
          case LIFELINE -> {
            UUID type = null;
            var property = single(x, "represents");
            if (property != null) {
              var refs = property.refs("type");
              if (!refs.isEmpty())
                type =
                    resolve(
                        s,
                        "represents.type",
                        refs.getFirst(),
                        UmlRules.referenceTargets(LIFELINE, "typeId", ownerKind(s)));
            }
            UUID instance = null;
            var value = property == null ? null : property.child("defaultValue");
            if (value != null && "InstanceValue".equals(value.metaclass)) {
              value.accounted = true;
              helpers.add(value);
              var refs = value.refs("instance");
              if (!refs.isEmpty())
                instance =
                    resolve(
                        s,
                        "represents.defaultValue.instance",
                        refs.getFirst(),
                        EnumSet.of(INSTANCE_SPECIFICATION));
            }
            yield new Lifeline(id, owner, name, type, instance, doc, ext);
          }
          case INSTANCE_SPECIFICATION -> {
            if (x.child("specification") != null)
              loss(s, "PROPERTY_NOT_IMPORTED", "The specification of an object is not imported");
            yield new InstanceSpecification(
                id, owner, name, ref(s, "classifier", "classifierId", false), doc, ext);
          }
          case SLOT -> {
            var feature = ref(s, "definingFeature", "definingFeatureId", true);
            if (feature == null) yield null;
            var values = x.children("value");
            if (values.size() > 1)
              loss(
                  s,
                  "MULTIPLE_VALUES",
                  "The slot has " + values.size() + " values; only the first was imported");
            for (var extra : values) extra.accounted = true;
            yield new Slot(
                id,
                owner,
                feature,
                values.isEmpty() ? "" : valueText(s, values.getFirst()),
                doc,
                ext);
          }
          case LINK -> link(s, name, doc, ext);
          case MESSAGE -> message(s, name, doc, ext);
          case COMBINED_FRAGMENT -> {
            var operator = InteractionOperator.SEQ;
            var op = x.attr("interactionOperator");
            if (op != null)
              try {
                operator = InteractionOperator.fromJson(op);
              } catch (IllegalArgumentException e) {
                loss("INVALID_VALUE", x, "Operator " + op + " is not supported; seq was imported");
              }
            x.attr("covered");
            yield new CombinedFragment(id, owner, PLACEHOLDER, operator, doc, ext);
          }
          case INTERACTION_OPERAND -> {
            var guard = x.child("guard");
            var text = "";
            if (guard != null) {
              guard.accounted = true;
              text = constraintText(s, guard);
            }
            x.attr("covered");
            yield new InteractionOperand(id, owner, PLACEHOLDER, text, doc, ext);
          }
          case MODEL, STEREOTYPE_APPLICATION -> throw new IllegalStateException(s.kind.jsonName());
        };
    if (record == null) {
      drop(s, null);
      return;
    }
    s.record = record;
  }

  private Element association(Staged s, String name, String doc, Extensions ext) {
    var ends = endProperties(s);
    if (ends == null) return null;
    var navigable = new HashSet<String>();
    for (var ref : s.x.refs("navigableOwnedEnd"))
      if (ref.idref() != null) navigable.add(ref.idref());
    var existingEnds = s.existing instanceof Association a ? a.ends() : null;
    var result = new ArrayList<AssociationEnd>();
    var aggregation = new Aggregation[2];
    for (int i = 0; i < 2; i++) {
      var p = ends.get(i);
      var a = p.attr("aggregation");
      try {
        aggregation[i] = a == null ? Aggregation.NONE : Aggregation.fromJson(a);
      } catch (IllegalArgumentException e) {
        loss("INVALID_VALUE", p, "Aggregation " + a + " is not supported");
        aggregation[i] = Aggregation.NONE;
      }
    }
    for (int i = 0; i < 2; i++) {
      var p = ends.get(i);
      var type =
          endType(s, p, UmlRules.referenceTargets(s.kind, "ends[" + i + "].typeId", ownerKind(s)));
      if (type == null) return null;
      var endName = optionalName(s, p.attr("name"));
      var owned = p.parent == s.x;
      boolean isNavigable = !owned || navigable.contains(p.id);
      var endId = existingEnds != null ? existingEnds.get(i).id() : newId();
      // UML puts a whole's aggregation on the part's property, the opposite end.
      result.add(
          new AssociationEnd(
              endId, type, endName, multiplicity(s, p), aggregation[1 - i], isNavigable));
    }
    // Owned by the type of end 0, its source (ADR 0009).
    return new Association(s.id, result.get(0).typeId(), name, result, doc, ext);
  }

  /** The two member end properties of an association or communication path, or null (reported). */
  private List<X> endProperties(Staged s) {
    var refs = s.x.refs("memberEnd");
    var ends = new ArrayList<X>();
    for (var ref : refs) {
      var p = ref.idref() == null ? null : doc.byId.get(ref.idref());
      if (p != null) ends.add(p);
    }
    if (ends.size() != 2) {
      loss(
          "UNSUPPORTED_VALUE",
          s.x,
          "Only binary "
              + s.kind.jsonName()
              + "s are supported; this one has "
              + refs.size()
              + " member ends");
      return null;
    }
    for (var p : ends) {
      p.accounted = true;
      helpers.add(p);
      p.attr("association");
    }
    for (var child : s.x.children("ownedEnd"))
      if (!ends.contains(child)) {
        child.accounted = true;
        loss(
            "PROPERTY_NOT_IMPORTED",
            child,
            "An owned end that is not a member end was not imported");
      }
    return ends;
  }

  private UUID endType(Staged s, X p, Set<ElementKind> allowed) {
    var refs = p.refs("type");
    if (refs.isEmpty()) {
      loss("MISSING_VALUE", p, "The end has no type");
      return null;
    }
    return resolve(s, "memberEnd.type", refs.getFirst(), allowed);
  }

  private Element communicationPath(Staged s, String name, String doc, Extensions ext) {
    var ends = endProperties(s);
    if (ends == null) return null;
    var types = new ArrayList<UUID>();
    for (int i = 0; i < 2; i++) {
      var p = ends.get(i);
      var type =
          endType(
              s,
              p,
              i == 0
                  ? UmlRules.allowedOwners(s.kind)
                  : UmlRules.referenceTargets(s.kind, "targetId", ownerKind(s)));
      if (type == null) return null;
      types.add(type);
      var endName = p.attr("name");
      var m = multiplicity(s, p);
      if ((endName != null && !endName.isEmpty()) || !m.equals(Multiplicity.ONE))
        loss("PROPERTY_NOT_IMPORTED", p, "Communication path ends have no names or multiplicities");
      p.attr("aggregation");
    }
    s.x.refs("navigableOwnedEnd");
    return new CommunicationPath(s.id, types.get(0), name, types.get(1), doc, ext);
  }

  private Element connector(Staged s, String name, String doc, Extensions ext) {
    var ends = s.x.children("end");
    if (ends.size() != 2) {
      loss("UNSUPPORTED_VALUE", s.x, "A connector has two ends; this one has " + ends.size());
      return null;
    }
    var resolved = new ArrayList<UUID>();
    for (var end : ends) {
      end.accounted = true;
      helpers.add(end);
      var role = single(end, "role");
      end.attr("partWithPort");
      UUID native_ = null;
      if (role != null && parts.containsKey(role)) {
        var part = staged.get(parts.get(role));
        native_ = part == null || part.dropped ? null : part.id;
      } else if (role != null
          && staged.get(role) != null
          && staged.get(role).kind == PORT
          && !staged.get(role).dropped) native_ = staged.get(role).id;
      if (native_ == null) {
        loss(
            "UNSUPPORTED_VALUE",
            end,
            "A connector end must be a port or a part typed by a nested component of the file");
        return null;
      }
      resolved.add(native_);
    }
    s.x.attr("kind");
    return new Connector(s.id, resolved.get(0), name, resolved.get(1), doc, ext);
  }

  private Element transition(Staged s, String name, String doc, Extensions ext) {
    var x = s.x;
    var source = source(s, "source");
    var targetId = ref(s, "target", "targetId", true);
    var triggers = new ArrayList<String>();
    for (var trigger : x.children("trigger")) {
      trigger.accounted = true;
      var text = trigger.attr("name");
      if (text == null || text.isBlank()) {
        var event = single(trigger, "event");
        text = event == null ? null : event.attr("name");
      }
      if (text == null || text.isBlank())
        loss("PROPERTY_NOT_IMPORTED", trigger, "A trigger without a name was not imported");
      else triggers.add(text);
    }
    if (triggers.size() > 1)
      loss(
          "VALUES_JOINED",
          x,
          triggers.size() + " triggers were joined into one text: " + String.join(", ", triggers));
    var guard = "";
    var guardRef = single(x, "guard");
    if (guardRef != null) {
      guardRef.accounted = true;
      guard = constraintText(s, guardRef);
    } else {
      var child = x.child("guard");
      if (child != null) {
        child.accounted = true;
        guard =
            "Constraint".equals(child.metaclass) ? constraintText(s, child) : valueText(s, child);
      }
    }
    var effect = behaviorText(s, x.child("effect"));
    return source == null || targetId == null
        ? null
        : new Transition(
            s.id,
            source,
            name,
            targetId,
            text(String.join(", ", triggers)),
            guard,
            effect,
            doc,
            ext);
  }

  private Element message(Staged s, String name, String doc, Extensions ext) {
    var x = s.x;
    var sort = MessageSort.SYNCH_CALL;
    var value = x.attr("messageSort");
    if (value != null)
      try {
        sort = MessageSort.fromJson(value);
      } catch (IllegalArgumentException e) {
        loss(
            "INVALID_VALUE",
            x,
            "Message sort " + value + " is not supported; synchCall was imported");
      }
    var lifelines = new ArrayList<UUID>();
    for (var property : List.of("sendEvent", "receiveEvent")) {
      var occurrence = occurrence(x, property);
      occurrence.accounted = true;
      helpers.add(occurrence);
      occurrence.attr("message");
      occurrence.attr("event");
      var covered = occurrence.refs("covered");
      if (covered.isEmpty()) {
        loss("MISSING_VALUE", occurrence, "The occurrence covers no lifeline");
        return null;
      }
      var lifeline = resolve(s, property + ".covered", covered.getFirst(), EnumSet.of(LIFELINE));
      if (lifeline == null) return null;
      lifelines.add(lifeline);
    }
    x.attr("messageKind");
    // Owned by its sending lifeline; its XMI owner is the interaction or operand enclosing it.
    return new Message(
        s.id, lifelines.get(0), ownerId(s), PLACEHOLDER, name, sort, lifelines.get(1), doc, ext);
  }

  /**
   * A link: an instance specification classified by an association, whose two slots, defined by the
   * association's member ends, each hold one object (an {@code InstanceValue}). The first slot's
   * object is the source.
   */
  private Element link(Staged s, String name, String doc, Extensions ext) {
    var x = s.x;
    var association = ref(s, "classifier", "associationId", true);
    var slots = x.children("slot");
    var objects = new ArrayList<UUID>();
    for (var slot : slots) {
      slot.accounted = true;
      helpers.add(slot);
      slot.attr("definingFeature");
      var value = slot.child("value");
      for (var v : slot.children("value")) v.accounted = true;
      if (value == null || !"InstanceValue".equals(value.metaclass)) continue;
      helpers.add(value);
      var refs = value.refs("instance");
      if (refs.isEmpty()) continue;
      var object =
          resolve(s, "slot.value.instance", refs.getFirst(), EnumSet.of(INSTANCE_SPECIFICATION));
      if (object != null) objects.add(object);
    }
    if (association == null || slots.size() != 2 || objects.size() != 2) {
      loss(
          s,
          "UNSUPPORTED_LINK",
          "A link needs its association and two slots naming one object each; it was not imported");
      return null;
    }
    return new Link(s.id, objects.get(0), name, association, objects.get(1), doc, ext);
  }

  /** The owner a native element will have: its staged owner, else its owner in the model. */
  private UUID nativeOwner(UUID id) {
    for (var s : staged.values())
      if (id.equals(s.id)) return s.owner == null ? target.id() : s.owner.id;
    return model.element(id).map(Element::ownerId).orElse(null);
  }

  private UUID partition(Staged s) {
    var refs = s.x.refs("inPartition").stream().filter(r -> lane(r) == null).toList();
    if (refs.size() > 1)
      loss("MULTIPLE_VALUES", s.x, "A node is in one partition; only the first was imported");
    var allowed = EnumSet.of(ACTIVITY_PARTITION);
    if (!refs.isEmpty()) return resolve(s, "inPartition", refs.getFirst(), allowed);
    var partition = partitionOf.get(s.x);
    if (partition != null && lanes.containsKey(partition)) return null;
    var p = partition == null ? null : staged.get(partition);
    return p == null || p.dropped ? null : p.id;
  }

  /** The swimlane a partition reference names, or null when it names no lane. */
  private X lane(Ref ref) {
    var x = ref.idref() == null ? null : doc.byId.get(ref.idref());
    return x != null && lanes.containsKey(x) ? x : null;
  }

  /**
   * The object, class, component or actor responsible for a node: what the first swimlane it is in
   * represents (ADR 0008 §14); null when it is in none.
   */
  private UUID responsible(Staged s) {
    var lanesOfNode = new ArrayList<X>();
    for (var ref : s.x.refs("inPartition")) {
      var lane = lane(ref);
      if (lane != null) lanesOfNode.add(lane);
    }
    var listed = partitionOf.get(s.x);
    if (lanesOfNode.isEmpty() && listed != null && lanes.containsKey(listed))
      lanesOfNode.add(listed);
    if (lanesOfNode.isEmpty()) return null;
    if (lanesOfNode.size() > 1)
      loss(
          "MULTIPLE_VALUES",
          s.x,
          "A node is executed by one element; only the first swimlane was imported");
    var represented = lanes.get(lanesOfNode.getFirst());
    return resolve(s, "represents", new Ref(represented.id, null), UmlRules.LANE_KINDS);
  }

  private Set<ElementKind> metaclasses(Staged s) {
    var kinds = EnumSet.noneOf(ElementKind.class);
    for (var p : s.x.children("ownedAttribute")) {
      var name = p.has("name") ? p.dom.getAttribute("name") : "";
      if (!name.startsWith("base_")) continue;
      p.accounted = true;
      helpers.add(p);
      p.attr("name");
      p.attr("association");
      var metaclass = name.substring(5);
      for (var ref : p.refs("type"))
        if (ref.href() != null && ref.href().contains("#"))
          metaclass = ref.href().substring(ref.href().indexOf('#') + 1);
      var kind = Xmi.kindOf(metaclass).filter(UmlRules.STEREOTYPABLE::contains);
      if (kind.isPresent()) kinds.add(kind.get());
      else if (!Xmi.abstractMetaclass(metaclass).isEmpty()) {
        kinds.addAll(Xmi.abstractMetaclass(metaclass));
        loss(
            "METACLASS_EXPANDED",
            p,
            "The extension of " + metaclass + " was imported as the supported kinds it covers");
      } else
        loss(
            "UNSUPPORTED_METACLASS",
            p,
            "The stereotype cannot extend " + metaclass + " in Architect");
    }
    return kinds;
  }

  private String applicationName(String name) {
    return architectDocument ? Xmi.ncName(name) : name;
  }

  /** A stereotype application: a top-level element of a profile's namespace. */
  private void application(X x) {
    x.accounted = true;
    var namespace = x.dom.getNamespaceURI();
    var stereotypeName = x.dom.getLocalName();
    var profile = profileFor(namespace);
    if (profile == null) {
      loss(
          "UNSUPPORTED_PROFILE",
          x,
          "«"
              + stereotypeName
              + "» belongs to profile "
              + namespace
              + ", which is neither in the file nor in the model; the application was not imported");
      return;
    }
    UUID stereotype = null;
    var tags = new HashMap<String, UUID>();
    for (var child : childrenOf(profile))
      if (child.kind() == STEREOTYPE && applicationName(child.label()).equals(stereotypeName)) {
        stereotype = child.id();
        for (var tag : childrenOf(child))
          if (tag.kind() == ATTRIBUTE) tags.putIfAbsent(applicationName(tag.label()), tag.id());
        break;
      }
    if (stereotype == null) {
      loss(
          "UNSUPPORTED_PROFILE",
          x,
          "Profile '"
              + profile.label()
              + "' has no stereotype «"
              + stereotypeName
              + "»; the application was not imported");
      return;
    }
    UUID base = null;
    String baseName = null;
    var attributes = x.dom.getAttributes();
    for (int i = 0; i < attributes.getLength(); i++) {
      var a = attributes.item(i);
      if (a.getNamespaceURI() == null && a.getLocalName().startsWith("base_")) {
        baseName = a.getLocalName();
        var id = a.getNodeValue();
        var baseX = doc.byId.get(id);
        var s = baseX == null ? null : staged.get(baseX);
        if (rootContainers.contains(baseX)) base = target.id();
        else if (s != null && !s.dropped) base = s.id;
        else if (baseX == null)
          base = nativeId(id).flatMap(model::element).map(Element::id).orElse(null);
        x.used.add(baseName);
      }
    }
    if (base == null) {
      loss(
          "ELEMENT_NOT_IMPORTED",
          x,
          "The stereotyped element ("
              + baseName
              + ") was not imported, so «"
              + stereotypeName
              + "» was not applied");
      return;
    }
    var values = new TreeMap<UUID, String>();
    for (int i = 0; i < attributes.getLength(); i++) {
      var a = attributes.item(i);
      if (a.getNamespaceURI() != null || a.getLocalName().startsWith("base_")) continue;
      var tag = tags.get(a.getLocalName());
      x.used.add(a.getLocalName());
      if (tag == null)
        loss(
            "TAG_NOT_IMPORTED",
            x,
            "«"
                + stereotypeName
                + "» has no tag "
                + a.getLocalName()
                + "; its value was not imported");
      else values.put(tag, text(a.getNodeValue()));
    }
    for (var child : x.children) {
      if (Xmi.isXmi(child.dom.getNamespaceURI()) && child.role.equals("Extension")) continue;
      child.accounted = true;
      var tag = tags.get(child.role);
      if (tag != null && child.children.isEmpty() && !values.containsKey(tag))
        values.put(tag, text(child.dom.getTextContent()));
      else
        loss(
            "TAG_NOT_IMPORTED",
            x,
            "Value " + child.role + " is not a single text value of a tag; it was not imported");
    }
    var s = new Staged(x, STEREOTYPE_APPLICATION);
    staged.put(x, s);
    Element found = null;
    if (x.id != null) {
      var byExternal = existing(x);
      found =
          !byExternal.isEmpty()
              ? byExternal.getFirst()
              : nativeId(x.id).flatMap(model::element).orElse(null);
      s.matchedByNativeId = byExternal.isEmpty() && found != null;
    }
    if (found != null && (found.kind() != STEREOTYPE_APPLICATION || !claimed.add(found.id()))) {
      found = null;
      s.matchedByNativeId = false;
    }
    s.existing = found;
    s.id = found != null ? found.id() : newId();
    var base_ = base;
    s.owner =
        staged.values().stream()
            .filter(o -> o.id != null && o.id.equals(base_))
            .findFirst()
            .orElse(null);
    var ext = extensions(s);
    s.record =
        new StereotypeApplication(
            s.id, base, stereotype, values, found == null ? "" : found.documentation(), ext);
  }

  private Element profileFor(String namespace) {
    for (var s : staged.values())
      if (s.kind == PROFILE && s.record != null && !s.dropped) {
        var uri = s.x.dom.hasAttribute("URI") ? s.x.dom.getAttribute("URI") : null;
        if (namespace.equals(uri) || namespace.equals(Xmi.PROFILE_NS_PREFIX + s.x.id))
          return s.record;
      }
    var candidates =
        model.elements().values().stream()
            .filter(e -> e.kind() == PROFILE)
            .sorted(Comparator.comparing(Element::id))
            .toList();
    for (var e : candidates) {
      var identity = ExternalIds.of(e);
      var id = identity.map(ExternalIds.Identity::id).orElse(ExternalIds.nativeId(e.id()));
      var uri = identity.map(ExternalIds.Identity::uri).orElse(Xmi.PROFILE_NS_PREFIX + id);
      if (namespace.equals(uri)) return e;
    }
    return null;
  }

  /**
   * Children of a native element as the plan would leave them: staged records, else the model's.
   */
  private List<Element> childrenOf(Element owner) {
    var out = new ArrayList<Element>();
    var seen = new HashSet<UUID>();
    for (var s : staged.values())
      if (s.record != null && !s.dropped && s.record.ownerId().equals(owner.id())) {
        out.add(s.record);
        seen.add(s.id);
      }
    for (var e : model.children(owner.id())) if (seen.add(e.id())) out.add(e);
    out.sort(ModelSnapshot.TREE_ORDER);
    return out;
  }

  // Order keys: XMI order, keeping existing keys when they already give it.

  private void orders() {
    var groups = new LinkedHashMap<List<Object>, List<Staged>>();
    for (var s : staged.values())
      if (s.record instanceof Element.Ordered && !s.dropped)
        groups
            .computeIfAbsent(
                List.of(
                    ((Element.Ordered) s.record).orderScope(),
                    UmlRules.orderGroup(s.kind).iterator().next()),
                k -> new ArrayList<>())
            .add(s);
    var byScope = new HashMap<UUID, List<Element>>();
    for (var e : model.elements().values())
      if (e instanceof Element.Ordered o)
        byScope.computeIfAbsent(o.orderScope(), k -> new ArrayList<>()).add(e);
    for (var group : groups.values()) {
      group.sort(Comparator.comparingInt(s -> s.position));
      var scope = ((Element.Ordered) group.getFirst().record).orderScope();
      var kinds = UmlRules.orderGroup(group.getFirst().kind);
      boolean keep = true;
      OrderKey previous = null;
      for (var s : group) {
        if (!(s.existing instanceof Element.Ordered o) || !o.orderScope().equals(scope)) {
          keep = false;
          break;
        }
        if (previous != null && previous.compareTo(o.order()) >= 0) keep = false;
        previous = o.order();
      }
      List<OrderKey> keys;
      if (keep) keys = group.stream().map(s -> ((Element.Ordered) s.existing).order()).toList();
      else {
        var mine = new HashSet<UUID>();
        for (var s : group) mine.add(s.id);
        OrderKey last = null;
        for (var e : byScope.getOrDefault(scope, List.of()))
          if (kinds.contains(e.kind()) && !mine.contains(e.id())) {
            var key = ((Element.Ordered) e).order();
            if (last == null || key.compareTo(last) > 0) last = key;
          }
        if (last == null) keys = OrderKey.sequence(group.size());
        else {
          var list = new ArrayList<OrderKey>();
          for (int i = 0; i < group.size(); i++) list.add(last = OrderKey.between(last, null));
          keys = list;
        }
      }
      for (int i = 0; i < group.size(); i++)
        group.get(i).record = ElementProperties.withOrder(group.get(i).record, keys.get(i));
    }
  }

  // Repair: leave out what cannot stand, until the result is structurally sound.

  private static boolean optional(Element e, String field) {
    return switch (field) {
      case "typeId" -> !(e instanceof Association);
      case "returnTypeId",
          "extensionPointId",
          "partitionId",
          "behaviorId",
          "operationId",
          "classifierId",
          "instanceId",
          "responsibleId" ->
          true;
      case "associationId" -> e instanceof Link;
      default -> ElementProperties.tagDefinition(field).isPresent();
    };
  }

  private void consistency() {
    boolean changed = true;
    while (changed) {
      changed = false;
      var present = new HashSet<>(model.elements().keySet());
      for (var s : all()) if (!s.dropped && s.record != null) present.add(s.id);
      for (var s : all()) {
        if (s.dropped || s.record == null) continue;
        if (s.existing == null && !present.contains(s.record.ownerId())) {
          drop(s, "its owner was not imported");
          changed = true;
          continue;
        }
        for (var ref : s.record.references()) {
          if (present.contains(ref.targetId())) continue;
          if (optional(s.record, ref.field())) {
            s.record = ElementProperties.with(s.record, ref.field(), null);
            loss(
                s,
                "REFERENCE_CLEARED",
                ref.field() + " named an element that was not imported; it was cleared");
          } else drop(s, ref.field() + " names an element that was not imported");
          changed = true;
          break;
        }
      }
    }
  }

  private List<Diagnostic> validate() {
    var byId = new HashMap<UUID, Staged>();
    for (var s : all()) if (s.id != null) byId.put(s.id, s);
    for (int round = 0; round < 1000; round++) {
      var records = new ArrayList<Element>();
      for (var s : all())
        if (!s.dropped && s.record != null && !s.record.equals(s.existing)) records.add(s.record);
      if (records.isEmpty()) return List.of();
      try {
        return new ModelEditor(model)
            .preview(List.of(new ImportElements("Import XMI", records)))
            .newDiagnostics();
      } catch (CommandException e) {
        boolean progress = false;
        for (var problem : e.problems()) {
          for (var id : problem.ids()) {
            var s = byId.get(id);
            if (s == null || s.dropped || s.record == null || s.record.equals(s.existing)) continue;
            report.add(
                new Loss(
                    "INVALID_IN_TARGET",
                    s.x == null ? s.href : s.x.id,
                    s.x == null ? "PrimitiveType" : s.x.what(),
                    "Not imported: " + problem.code() + ": " + problem.message()));
            s.dropped = true;
            progress = true;
            break;
          }
          if (progress) break;
        }
        if (!progress) {
          for (var problem : e.problems())
            report.add(
                new Loss("IMPORT_REJECTED", null, null, problem.code() + ": " + problem.message()));
          for (var s : all()) s.dropped = true;
          return List.of();
        }
        consistency();
      }
    }
    throw new IllegalStateException("Import validation did not converge");
  }

  // Values.

  private String name(Staged s) {
    if (!UmlRules.hasName(s.kind)) return null;
    var raw = s.x.attr("name");
    var name = raw == null ? "" : raw;
    var clean = name.replaceAll("[\\x00-\\x1f\\x7f]", " ");
    if (!clean.equals(name))
      loss(s, "NAME_CHANGED", "Control characters in the name were replaced by spaces");
    if (clean.isBlank()) {
      if (UmlRules.requiresName(s.kind)) {
        loss(
            s,
            "NAME_ASSIGNED",
            "The element has no name; it was named '" + s.kind.jsonName() + "'");
        return s.kind.jsonName();
      }
      return "";
    }
    return clean;
  }

  private String optionalName(Staged s, String raw) {
    if (raw == null) return "";
    var clean = raw.replaceAll("[\\x00-\\x1f\\x7f]", " ");
    if (!clean.equals(raw))
      loss(s, "NAME_CHANGED", "Control characters in a name were replaced by spaces");
    return clean.isBlank() ? "" : clean;
  }

  private static String text(String value) {
    return value.replace("\r\n", "\n").replace('\r', '\n').replace("\0", "");
  }

  private Visibility visibility(X x) {
    var value = x.attr("visibility");
    if (value == null) return Visibility.PUBLIC;
    try {
      return Visibility.fromJson(value);
    } catch (IllegalArgumentException e) {
      loss("INVALID_VALUE", x, "Visibility " + value + " is not supported; public was imported");
      return Visibility.PUBLIC;
    }
  }

  private boolean flag(X x, String name) {
    var value = x.attr(name);
    if (value == null || value.equals("false")) return false;
    if (value.equals("true")) return true;
    loss("INVALID_VALUE", x, name + "=" + value + " is not a boolean; false was imported");
    return false;
  }

  private Multiplicity multiplicity(Staged s, X x) {
    Integer lower = bound(x, "lowerValue", false);
    Integer upper = bound(x, "upperValue", true);
    var lowerAttr = x.attr("lower");
    var upperAttr = x.attr("upper");
    try {
      if (lower == null && lowerAttr != null) lower = Integer.parseInt(lowerAttr);
      if (upper == null && upperAttr != null)
        upper =
            upperAttr.equals("*") || upperAttr.equals("-1")
                ? Multiplicity.UNBOUNDED
                : Integer.parseInt(upperAttr);
      return new Multiplicity(lower == null ? 1 : lower, upper == null ? 1 : upper);
    } catch (IllegalArgumentException e) {
      loss(
          "INVALID_VALUE",
          x,
          "The multiplicity is not valid (" + e.getMessage() + "); 1 was imported");
      return Multiplicity.ONE;
    }
  }

  private Integer bound(X x, String role, boolean upper) {
    var value = x.child(role);
    if (value == null) return null;
    value.accounted = true;
    var text = value.attr("value");
    if (text == null) {
      var bodies = value.texts("body");
      text = bodies.isEmpty() ? "0" : bodies.getFirst().strip();
    }
    if (upper && (text.equals("*") || text.equals("-1"))) return Multiplicity.UNBOUNDED;
    try {
      return Integer.parseInt(text.strip());
    } catch (NumberFormatException e) {
      loss("INVALID_VALUE", value, "Bound " + text + " is not a number; 1 was imported");
      return 1;
    }
  }

  private String defaultValue(Staged s) {
    var value = s.x.child("defaultValue");
    if (value == null) {
      var attribute = s.x.attr("default");
      return attribute == null ? null : text(attribute);
    }
    return valueText(s, value);
  }

  /** The text of a value specification; reported, and empty, when it has none. */
  private String valueText(Staged s, X value) {
    value.accounted = true;
    var m = Objects.requireNonNullElse(value.metaclass, "");
    var text =
        switch (m) {
          case "OpaqueExpression" -> {
            value.attr("language");
            yield String.join("\n", value.texts("body"));
          }
          case "LiteralString", "LiteralReal" ->
              Objects.requireNonNullElse(value.attr("value"), "");
          case "LiteralInteger", "LiteralUnlimitedNatural" ->
              Objects.requireNonNullElse(value.attr("value"), "0");
          case "LiteralBoolean" -> Objects.requireNonNullElse(value.attr("value"), "false");
          case "LiteralNull" -> "";
          case "Expression" -> Objects.requireNonNullElse(value.attr("symbol"), "");
          default -> null;
        };
    if (text == null) {
      loss(s, "PROPERTY_NOT_IMPORTED", value.what() + " values are not imported");
      return "";
    }
    return text(text);
  }

  private String constraintText(Staged s, X constraint) {
    constraint.accounted = true;
    var specification = constraint.child("specification");
    if (specification != null) return valueText(s, specification);
    var name = constraint.attr("name");
    return name == null ? "" : text(name);
  }

  private String behaviorText(Staged s, X behavior) {
    if (behavior == null) return "";
    behavior.accounted = true;
    if ("OpaqueBehavior".equals(behavior.metaclass)) {
      behavior.attr("language");
      var bodies = behavior.texts("body");
      if (!bodies.isEmpty()) return text(String.join("\n", bodies));
    } else
      loss(
          s,
          "BEHAVIOR_AS_TEXT",
          behavior.what()
              + " elements used as "
              + behavior.role
              + " are imported as their name only"
              + nested(behavior));
    var name = behavior.attr("name");
    return name == null ? "" : text(name);
  }

  private String documentation(Staged s) {
    var texts = docs.remove(s.x);
    if (texts == null) return "";
    if (texts.size() > 1)
      loss(s, "VALUES_JOINED", texts.size() + " comments were joined into the documentation");
    return String.join("\n\n", texts);
  }

  private void reportDocumentation() {
    for (var entry : docs.entrySet()) {
      var root = rootContainers.contains(entry.getKey());
      if (root && String.join("\n\n", entry.getValue()).equals(target.documentation())) continue;
      loss(
          "COMMENT_NOT_IMPORTED",
          entry.getKey(),
          root
              ? "The documentation of the file's root was not imported"
              : "A comment on an element that was not imported was not imported");
    }
  }

  /** Existing extensions, Architect's own extension values from the file, and the identity. */
  private Extensions extensions(Staged s) {
    var values = new TreeMap<String, JsonValue>();
    if (s.existing != null) values.putAll(s.existing.extensions().values());
    values.remove(ExternalIds.KEY);
    for (var child : s.x.children) {
      if (!Xmi.isXmi(child.dom.getNamespaceURI()) || !child.role.equals("Extension")) continue;
      child.accounted = true;
      var extender = child.attr("extender");
      if (!Xmi.EXTENDER.equals(extender)) {
        loss(
            "TOOL_EXTENSION_NOT_IMPORTED",
            s.x,
            "Tool-specific content of "
                + Objects.requireNonNullElse(extender, "an unnamed tool")
                + " was not imported");
        continue;
      }
      for (var value : child.children("extension")) {
        value.accounted = true;
        var key = value.attr("key");
        try {
          var json = StrictJson.parse(value.dom.getTextContent());
          Extensions.of(Map.of(key, json));
          values.put(key, json);
        } catch (JsonSyntaxException | IllegalArgumentException | NullPointerException e) {
          loss(
              "INVALID_VALUE",
              s.x,
              "Extension value " + key + " is not valid; it was not imported");
        }
      }
    }
    var identity = identity(s);
    var base = Extensions.of(values);
    return identity == null ? base : ExternalIds.with(base, identity);
  }

  private ExternalIds.Identity identity(Staged s) {
    if (s.x == null) return new ExternalIds.Identity(null, null, null, null, null, s.href);
    var exported = exportedIdentity(s.x);
    if (exported != null) return exported;
    if (s.x.id == null || doc.duplicateIds.contains(s.x)) return null;
    List<String> ends = null;
    if (s.kind == ASSOCIATION || s.kind == COMMUNICATION_PATH) {
      var refs = s.x.refs("memberEnd");
      if (refs.size() == 2 && refs.get(0).idref() != null && refs.get(1).idref() != null)
        ends = List.of(refs.get(0).idref(), refs.get(1).idref());
    }
    String uri = null;
    if (s.kind == PROFILE && s.x.has("URI")) {
      uri = s.x.dom.getAttribute("URI");
      if (uri.equals(Xmi.PROFILE_NS_PREFIX + s.x.id)) uri = null;
    }
    if (s.matchedByNativeId && s.x.uuid == null && uri == null) {
      boolean nativeEnds = true;
      if (ends != null) {
        if (s.existing instanceof Association a)
          nativeEnds =
              ends.equals(
                  List.of(
                      ExternalIds.nativeId(a.ends().get(0).id()),
                      ExternalIds.nativeId(a.ends().get(1).id())));
        else nativeEnds = ends.equals(List.of(s.x.id + "-source", s.x.id + "-target"));
      }
      if (nativeEnds) return null;
    }
    return new ExternalIds.Identity(
        s.x.id, s.x.uuid, ends, uri, nativeId(s.x.id).isPresent() ? null : source, null);
  }

  // References.

  /**
   * The source of a source-owned relationship (ADR 0009), named by {@code property}: an element the
   * relationship's kind may be owned by.
   */
  private UUID source(Staged s, String property) {
    var refs = s.x.refs(property);
    if (refs.isEmpty()) {
      loss(s, "MISSING_VALUE", property + " is missing");
      return null;
    }
    if (refs.size() > 1)
      loss(
          s,
          "MULTIPLE_VALUES",
          property + " has " + refs.size() + " values; only the first was imported");
    return resolve(s, property, refs.getFirst(), UmlRules.allowedOwners(s.kind));
  }

  private UUID ref(Staged s, String property, String field, boolean required) {
    var refs = s.x.refs(property);
    if (refs.isEmpty()) {
      if (required) loss(s, "MISSING_VALUE", property + " is missing");
      return null;
    }
    if (refs.size() > 1)
      loss(
          s,
          "MULTIPLE_VALUES",
          property + " has " + refs.size() + " values; only the first was imported");
    return resolve(
        s, property, refs.getFirst(), UmlRules.referenceTargets(s.kind, field, ownerKind(s)));
  }

  private UUID resolve(Staged s, String property, Ref ref, Set<ElementKind> allowed) {
    X targetX;
    if (ref.href() != null) {
      var href = ref.href();
      int hash = href.indexOf('#');
      var fragment = hash < 0 ? "" : href.substring(hash + 1);
      if (Xmi.STANDARD_PRIMITIVES.contains(fragment)
          && href.contains("PrimitiveTypes")
          && allowed.contains(PRIMITIVE_TYPE)) return primitive(fragment, href);
      targetX = hash == 0 ? doc.byId.get(fragment) : null;
      if (targetX == null) {
        loss(
            s,
            "EXTERNAL_REFERENCE",
            property
                + " refers to "
                + href
                + " in another document; the reference was not imported");
        return null;
      }
    } else targetX = doc.byId.get(ref.idref());
    if (targetX == null) {
      var existing = nativeId(ref.idref()).flatMap(model::element);
      var matches = existingByExternalId.getOrDefault(new ScopedId(source, ref.idref()), List.of());
      if (existing.isEmpty() && !matches.isEmpty()) existing = Optional.of(matches.getFirst());
      if (existing.isPresent() && allowed.contains(existing.get().kind()))
        return existing.get().id();
      loss(
          s,
          "UNRESOLVED_REFERENCE",
          property + " names " + ref.idref() + ", which is neither in the file nor in the model");
      return null;
    }
    var t = staged.get(targetX);
    if (t == null || t.dropped || t.id == null) {
      loss(
          s,
          "REFERENCE_NOT_IMPORTED",
          property
              + " names "
              + targetX.what()
              + " "
              + Objects.toString(targetX.id, "")
              + ", which was not imported");
      return null;
    }
    if (!allowed.contains(t.kind)) {
      loss(
          s,
          "INVALID_REFERENCE",
          property
              + " cannot name "
              + t.kind.jsonName()
              + " elements in Architect; allowed: "
              + allowed.stream().map(ElementKind::jsonName).sorted().toList());
      return null;
    }
    return t.id;
  }

  /** A UML standard primitive type: one imported before, one of that name, or a new one. */
  private UUID primitive(String name, String href) {
    for (var p : primitives) if (p.href.equals(href)) return p.id;
    var byExternal = existingByHref.getOrDefault(href, List.of());
    var existing = byExternal.stream().filter(e -> e.kind() == PRIMITIVE_TYPE).findFirst();
    if (existing.isEmpty()) {
      var named =
          model.elements().values().stream()
              .filter(e -> e.kind() == PRIMITIVE_TYPE && e.label().equals(name))
              .min(Comparator.comparing(Element::id));
      if (named.isPresent()) return named.get().id();
    }
    var p = new Staged(null, PRIMITIVE_TYPE);
    p.href = href;
    p.hrefName = name;
    if (existing.isPresent() && claimed.add(existing.get().id())) {
      p.existing = existing.get();
      p.id = existing.get().id();
    } else p.id = newId();
    var base = p.existing == null ? Extensions.NONE : p.existing.extensions();
    p.record =
        new UmlPrimitiveType(
            p.id,
            p.existing == null ? target.id() : p.existing.ownerId(),
            name,
            Visibility.PUBLIC,
            p.existing == null ? "" : p.existing.documentation(),
            ExternalIds.with(base, identity(p)));
    primitives.add(p);
    return p.id;
  }

  // Reporting.

  private void drop(Staged s, String reason) {
    s.dropped = true;
    s.record = null;
    if (reason != null)
      loss(
          s,
          "ELEMENT_NOT_IMPORTED",
          "'" + label(s) + "' was not imported: " + reason + nested(s.x));
    else
      loss(
          s,
          "ELEMENT_NOT_IMPORTED",
          "'" + label(s) + "' was not imported (see the other entries for it)" + nested(s.x));
  }

  private String label(Staged s) {
    if (s.x == null) return s.hrefName;
    var name = s.x.dom.getAttribute("name");
    return name.isEmpty() ? s.x.what() : name;
  }

  private String nested(X x) {
    if (x == null) return "";
    int n = x.nestedWithIds();
    return n == 0 ? "" : " (with " + n + " nested element(s))";
  }

  private void loss(String code, X x, String message) {
    report.add(new Loss(code, x == null ? null : x.id, x == null ? null : x.what(), message));
  }

  private void loss(Staged s, String code, String message) {
    if (s.x == null) report.add(new Loss(code, s.href, "PrimitiveType", message));
    else loss(code, s.x, message);
  }

  /** Reports attributes and children of imported elements that nothing read. */
  private void leftovers() {
    var checked = new ArrayList<X>();
    for (var s : staged.values()) if (!s.dropped && s.x != null) checked.add(s.x);
    checked.addAll(helpers);
    for (var x : checked) {
      var attributes = x.dom.getAttributes();
      for (int i = 0; i < attributes.getLength(); i++) {
        var a = attributes.item(i);
        var ns = a.getNamespaceURI();
        var name = a.getLocalName() == null ? a.getNodeName() : a.getLocalName();
        if ("http://www.w3.org/2000/xmlns/".equals(ns)) continue;
        if (ns != null) {
          if (Xmi.isXmi(ns)
              && Set.of("id", "type", "uuid", "version", "label", "idref").contains(name)) continue;
          loss(
              "PROPERTY_NOT_IMPORTED",
              x,
              a.getNodeName() + "=\"" + a.getNodeValue() + "\" was not imported");
          continue;
        }
        if (x.used.contains(name) || DERIVED.contains(name)) continue;
        if (DEFAULTS.getOrDefault(name, Set.of()).contains(a.getNodeValue())) continue;
        loss("PROPERTY_NOT_IMPORTED", x, name + "=\"" + a.getNodeValue() + "\" was not imported");
      }
      for (var child : x.children) {
        if (child.accounted || staged.containsKey(child)) continue;
        child.accounted = true;
        if (Xmi.isXmi(child.dom.getNamespaceURI()) && child.role.equals("Extension")) continue;
        loss(
            "UNSUPPORTED_ELEMENT",
            child,
            child.role
                + (child.metaclass == null ? "" : " (" + child.metaclass + ")")
                + " was not imported"
                + nested(child));
      }
    }
    for (var x : rootContainers)
      for (var child : x.children) {
        if (child.accounted || staged.containsKey(child)) continue;
        child.accounted = true;
        loss("UNSUPPORTED_ELEMENT", child, child.role + " was not imported" + nested(child));
      }
  }
}
