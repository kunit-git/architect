package dev.architect.interchange.uml;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ImportItems;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.Loss;
import dev.architect.interchange.uml.XmiDocument.Ref;
import dev.architect.interchange.uml.XmiDocument.X;
import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.Uml;
import dev.architect.profiles.Finding;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ValueType;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/**
 * Plans the import of an XMI file into a UML-profile model without changing it (ADR 0008 §6).
 * Planning maps every XMI element to an item or to a report entry, finds items imported before by
 * their source and XMI ID ({@link ExternalIds}) so that they are updated instead of duplicated, and
 * validates the result: content that would add blocking problems is left out and reported. Applying
 * the plan is one {@link ImportItems} transaction, one undo step.
 *
 * <p>The content of the file's root model (or package) is imported into the target package or the
 * model root; other top-level UML elements, such as a profile, become children of the target.
 * Nothing is ever deleted by an import, and nothing outside the imported items changes.
 */
final class XmiReader {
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
          "changeExpression",
          "when",
          "end",
          "ownedEnd",
          "metaclassReference",
          "metamodelReference",
          "body",
          "weight",
          "type",
          "general",
          "contract",
          "client",
          "supplier",
          "value",
          "endData");

  private static final Set<String> OCCURRENCES =
      Set.of(
          "MessageOccurrenceSpecification",
          "DestructionOccurrenceSpecification",
          "OccurrenceSpecification");

  /** Unqualified attributes that carry nothing the model lacks, whatever their value. */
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
          "redefinitionContext",
          "generalizationSet",
          "powertypeExtent",
          "templateParameter",
          "owningTemplateParameter",
          "substitutingClassifier",
          "boundElement",
          "template",
          "toBefore",
          "toAfter");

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

  /**
   * Kinds whose items carry an order key; a message is ordered in its enclosing fragment owner, a
   * pin among its action's pins.
   */
  private static final Set<String> ORDERED =
      union(
          Set.of(
              "Property",
              "Reception",
              "Operation",
              "Parameter",
              "EnumerationLiteral",
              "Message",
              "CombinedFragment",
              "ConsiderIgnoreFragment",
              "InteractionOperand",
              "InteractionUse",
              "PartDecomposition",
              "StateInvariant",
              "Continuation",
              "ActionExecutionSpecification",
              "BehaviorExecutionSpecification",
              "TemplateParameter",
              "ClassifierTemplateParameter",
              "OperationTemplateParameter",
              "ConnectableElementTemplateParameter"),
          union(Kinds.VALUES, Kinds.PINS));

  /**
   * XMI roles whose UML name differs from the containment role that holds them other than by a
   * plural {@code s} ({@code ownedParameter} → {@code ownedParameters} is found without an entry).
   */
  private static final Map<String, String> PART_ROLES =
      Map.of(
          "ownedComment", "ownedComments",
          "ownedRule", "ownedRules",
          "value", "values",
          "operand", "operands",
          "subExpression", "subExpressions");

  private static Set<String> union(Set<String> a, Set<String> b) {
    var out = new HashSet<>(a);
    out.addAll(b);
    return Set.copyOf(out);
  }

  /**
   * Relationships owned by their source in the model (ADR 0009) but by a namespace in UML: they are
   * staged under their XMI owner and built with their source as owner.
   */
  private static final Set<String> SOURCE_OWNED =
      Set.of(
          "Dependency",
          "Abstraction",
          "Realization",
          "Substitution",
          "Association",
          "AssociationClass",
          "CommunicationPath",
          "ControlFlow",
          "ObjectFlow",
          "Transition",
          "ProtocolTransition",
          "Message",
          "Link",
          "Deployment");

  private static final Set<String> VISIBILITIES =
      Set.of("public", "protected", "package", "private");
  private static final Set<String> DIRECTIONS = Set.of("in", "out", "inout", "return");

  /**
   * Owner attributes naming one of its owned rules, and the containment role a rule they name is
   * held in: UML's {@code Transition::guard} and {@code Operation::precondition} subset {@code
   * ownedRule}.
   */
  private static final Map<String, String> RULE_ROLES =
      Map.of(
          "guard", "guard",
          "preCondition", "guard",
          "postCondition", "postCondition",
          "stateInvariant", "stateInvariant",
          "precondition", "preconditions",
          "postcondition", "postconditions",
          "bodyCondition", "bodyCondition");

  private static final Set<String> AGGREGATIONS = Set.of("none", "shared", "composite");
  private static final Set<String> TRANSITION_KINDS = Set.of("external", "internal", "local");
  private static final Set<String> PSEUDOSTATE_KINDS =
      Set.of(
          "initial",
          "deepHistory",
          "shallowHistory",
          "join",
          "fork",
          "junction",
          "choice",
          "entryPoint",
          "exitPoint",
          "terminate");
  private static final Set<String> MESSAGE_SORTS =
      Set.of("synchCall", "asynchCall", "asynchSignal", "reply", "createMessage", "deleteMessage");
  private static final Set<String> OPERATORS =
      Set.of(
          "alt",
          "opt",
          "loop",
          "break",
          "par",
          "strict",
          "seq",
          "critical",
          "neg",
          "assert",
          "consider",
          "ignore");

  /** An XMI element allocated to an item, or a primitive type created for an href. */
  private static final class Staged {
    final X x;
    String kind;
    UUID id;

    /** The owner's staging; null for the target. */
    Staged owner;

    /** The containment role of the item when its owner offers several for it. */
    String role;

    /** An XMI element whose staging becomes the owner once all are allocated. */
    X deferredOwner;

    Item existing;
    boolean matchedByNativeId;
    Item record;
    boolean dropped;
    int position;
    String href;
    String hrefName;

    Staged(X x, String kind) {
      this.x = x;
      this.kind = kind;
    }
  }

  private final Snapshot model;
  private final ProfileEnvironment env;
  private final String source;
  private final boolean architectDocument;
  private final Item target;
  private final XmiDocument doc;
  private final Supplier<UUID> ids;
  private final List<Loss> report = new ArrayList<>();
  private final Map<X, Staged> staged = new LinkedHashMap<>();
  private final List<Staged> primitives = new ArrayList<>();
  private final List<X> helpers = new ArrayList<>();
  private final List<X> rootContainers = new ArrayList<>();
  private final List<X> applications = new ArrayList<>();
  private final Map<X, List<String>> docs = new HashMap<>();

  /** Comments that are not documentation of the element owning them: imported as comments. */
  private final Set<X> comments = new HashSet<>();

  private final Set<X> memberEnds = new HashSet<>();
  private final Set<X> represents = new HashSet<>();
  private final Map<X, X> partitionOf = new HashMap<>();

  /**
   * Partitions that represent an object, class, component or actor and have no subpartitions:
   * swimlanes, imported as the {@code responsible} item of their nodes rather than as items (ADR
   * 0008 §14), by partition, with what they represent.
   */
  private final Map<X, X> lanes = new HashMap<>();

  private record ScopedId(String source, String id) {}

  private final Map<ScopedId, List<Item>> existingByExternalId = new HashMap<>();
  private final Map<String, List<Item>> existingByHref = new HashMap<>();
  private final Set<UUID> claimed = new HashSet<>();

  private XmiReader(
      Snapshot model, Item target, XmiDocument doc, String source, Supplier<UUID> ids) {
    this.model = model;
    this.env = model.environment();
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
   * @param ids the generator of IDs for new items
   * @throws XmiException if the bytes are not well-formed XML or contain no UML content
   * @throws IllegalArgumentException if the target is not a package or the model root
   */
  static ImportPlan plan(
      Snapshot model, UUID targetId, byte[] xmi, String source, Supplier<UUID> ids)
      throws XmiException {
    if (source == null || source.isBlank())
      throw new IllegalArgumentException("An import source key is required");
    var target =
        model
            .item(targetId)
            .orElseThrow(() -> new IllegalArgumentException("No item has ID " + targetId));
    if (!Kinds.CONTAINERS.contains(kind(target)))
      throw new IllegalArgumentException(
          "XMI is imported into a package or the model root, not a " + kind(target));
    return new XmiReader(model, target, XmiDocument.parse(xmi), source, ids).run();
  }

  private ImportPlan run() throws XmiException {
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
    for (var e : model.items()) {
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
    existingByExternalId.values().forEach(l -> l.sort(Comparator.comparing(Item::id)));
    existingByHref.values().forEach(l -> l.sort(Comparator.comparing(Item::id)));

    prepare();
    var umldiDiagrams = XmiDiagramReader.diagrams(doc);
    var top = doc.root;
    var tops =
        Xmi.isXmi(top.dom.getNamespaceURI()) && top.role.equals("XMI")
            ? top.children
            : List.of(top);
    for (var x : tops) if (!umldiDiagrams.contains(x)) topLevel(x);
    if (staged.isEmpty() && applications.isEmpty() && rootContainers.isEmpty())
      throw new XmiException("The file contains no UML model, package or element");
    resolveDeferredOwners();
    match();
    for (var s : List.copyOf(staged.values())) if (!s.dropped) build(s);
    for (var x : applications) application(x);
    diagramReader = new XmiDiagramReader(model, doc, source, target.id(), diagramContext());
    for (var d : umldiDiagrams) diagramReader.read(d);
    orders();
    consistency();
    var findings = validate();
    reportDocumentation();
    leftovers();

    var records = new ArrayList<Item>();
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
    return new ImportPlan(
        target.id(),
        records,
        report,
        findings,
        created,
        updated,
        unchanged,
        diagramReader.diagrams,
        diagramReader.nodes,
        diagramReader.edges);
  }

  private XmiDiagramReader diagramReader;

  /** The item reader's view of staged and existing items, for the UMLDI reader. */
  private XmiDiagramReader.Context diagramContext() {
    return new XmiDiagramReader.Context() {
      @Override
      public UUID item(XmiDocument.Ref ref) {
        if (ref.href() != null) {
          for (var library : env.libraries().values())
            for (var i : library.items())
              if (ref.href().equals(UmlLibraries.href(env, i.id()))) {
                if (model.item(i.id()).isPresent()) return i.id();
                for (var p : primitives) if (p.id.equals(i.id()) && !p.dropped) return i.id();
              }
          return null;
        }
        var x = doc.byId.get(ref.idref());
        if (x == null) return nativeId(ref.idref()).flatMap(model::item).map(Item::id).orElse(null);
        if (rootContainers.contains(x)) return target.id();
        var s = staged.get(x);
        if (s != null && !s.dropped && s.id != null && s.record != null) return s.id;
        return null;
      }

      @Override
      public Item record(UUID id) {
        for (var s : all()) if (id.equals(s.id) && !s.dropped && s.record != null) return s.record;
        return model.item(id).orElse(null);
      }

      @Override
      public UUID newId() {
        return XmiReader.this.newId();
      }

      @Override
      public void loss(String code, X x, String message) {
        XmiReader.this.loss(code, x, message);
      }
    };
  }

  private List<Staged> all() {
    var list = new ArrayList<>(primitives);
    list.addAll(staged.values());
    return list;
  }

  // The profile: kinds, ownership and reference targets.

  private static String kind(Item item) {
    return item.stereotype().name();
  }

  private boolean canOwn(String owner, String kind) {
    return env.canOwn(Uml.id(owner), Uml.id(kind));
  }

  /** The kinds whose items may own items of {@code kind}. */
  private Set<String> allowedOwners(String kind) {
    var out = new TreeSet<String>();
    for (var k : Kinds.ALL) if (canOwn(k, kind)) out.add(k);
    return out;
  }

  /** The kinds a reference property (or association end field {@code ends.type}) may name. */
  private Set<String> targets(String kind, String key) {
    var stereotype = Uml.id(kind);
    ValueType type;
    if (key.equals("ends.type"))
      type =
          env.property(stereotype, "ends")
              .map(p -> p.type())
              .filter(ValueType.Structure.class::isInstance)
              .flatMap(s -> ((ValueType.Structure) s).field("type"))
              .map(f -> f.type())
              .orElse(null);
    else type = env.property(stereotype, key).map(p -> p.type()).orElse(null);
    var out = new TreeSet<String>();
    if (type instanceof ValueType.Reference r)
      for (var k : Kinds.ALL) if (env.isAnyOf(Uml.id(k), r.targets())) out.add(k);
    return out;
  }

  // Pre-pass: facts that decide how individual elements map.

  private void prepare() {
    for (var x : doc.all) {
      if (x.metaclass == null) continue;
      switch (x.metaclass) {
        case "Association", "AssociationClass", "CommunicationPath" -> {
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
          for (var key : List.of("node", "edge"))
            for (var ref : x.refs(key))
              if (ref.idref() != null && doc.byId.containsKey(ref.idref()))
                partitionOf.putIfAbsent(doc.byId.get(ref.idref()), x);
          var represented = x.refs("represents");
          var target =
              represented.size() == 1 && represented.getFirst().idref() != null
                  ? doc.byId.get(represented.getFirst().idref())
                  : null;
          // An Architect document marks its lanes; its other partitions are items.
          if (target != null
              && (!architectDocument || x.id != null && x.id.contains("-lane-"))
              && x.children("subpartition").isEmpty()
              && (Set.of("Class", "Component", "Actor").contains(target.metaclass)
                  || "InstanceSpecification".equals(target.metaclass)
                      && "InstanceSpecification".equals(classify(target)))) lanes.put(x, target);
        }
        case "Property" -> {
          if (x.has("association")
              && x.parent != null
              && !"Association".equals(x.parent.metaclass)) {
            var association = doc.byId.get(x.attr("association"));
            if (association != null
                && ("Association".equals(association.metaclass)
                    || "AssociationClass".equals(association.metaclass)
                    || "CommunicationPath".equals(association.metaclass))) memberEnds.add(x);
          }
        }
        case "Comment" -> {
          // A comment annotating nothing but its owner is the owner's documentation; any other
          // is a comment item of its owner, annotating what it names.
          var annotated = x.refs("annotatedElement");
          boolean documentation =
              annotated.isEmpty()
                  || (annotated.size() == 1
                      && x.parent != null
                      && x.parent.id != null
                      && x.parent.id.equals(annotated.getFirst().idref()));
          if (documentation && x.parent != null) {
            x.accounted = true;
            docs.computeIfAbsent(x.parent, k -> new ArrayList<>())
                .add(text(String.join("\n", x.texts("body"))));
          } else comments.add(x);
        }
        default -> {}
      }
    }
  }

  // Allocation: which XMI elements become which items, owned by what.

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
      allocate(x, null, null);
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
      if (!child.isUnqualified() || child.metaclass == null) continue;
      String role = null;
      if (VALUE_ROLES.contains(child.role) && !isPin(child)) {
        role = partRole(child, owner);
        if (role == null) continue;
      } else role = containmentRole(child, owner);
      if (skip(child, owner)) continue;
      allocate(child, owner, role);
    }
  }

  /**
   * The containment role in which an owned comment, constraint or value specification is imported
   * as an item of its owner; null when the owner's mapping reads it instead (multiplicities,
   * operand guards, state behaviors) or the owner offers no such role.
   */
  private String partRole(X x, Staged owner) {
    var kind = Xmi.kindOf(x.metaclass).orElse(null);
    if (kind == null) return null;
    if (kind.equals("Comment")
        ? !comments.contains(x)
        : !Kinds.VALUES.contains(kind) && !Kinds.CONSTRAINTS.contains(kind)) return null;
    var ownerKind = owner == null ? kind(target) : owner.kind;
    var roles = env.ownerRoles(Uml.id(ownerKind), Uml.id(kind));
    // A rule the owner names in an attribute subsetting ownedRule is held in that role.
    if (x.role.equals("ownedRule") && x.id != null)
      for (var e : RULE_ROLES.entrySet())
        if (roles.contains(e.getValue())
            && x.parent.refs(e.getKey()).stream().anyMatch(r -> x.id.equals(r.idref())))
          return e.getValue();
    return role(x, roles);
  }

  /** The role of an XMI child among {@code roles}: its own name, a mapped one or its plural. */
  private static String role(X x, List<String> roles) {
    for (var candidate :
        List.of(
            x.role,
            PART_ROLES.getOrDefault(x.role, x.role),
            x.role + "s",
            REDEFINED_ROLES.getOrDefault(x.role, x.role)))
      if (roles.contains(candidate)) return candidate;
    return null;
  }

  /**
   * UML roles a specialization redefines, by the role holding them: a conditional or loop node's
   * results, a loop node's loop variable inputs, a send object action's request and a sequence
   * node's executable nodes.
   */
  private static final Map<String, String> REDEFINED_ROLES =
      Map.of(
          "result", "structuredNodeOutput",
          "loopVariableInput", "structuredNodeInput",
          "request", "argument",
          "executableNode", "nodes");

  private static boolean isPin(X x) {
    return x.metaclass != null && Kinds.PINS.contains(Xmi.kindOf(x.metaclass).orElse(""));
  }

  /** The containment role of any other child, when it is not its owner's default for its kind. */
  private String containmentRole(X x, Staged owner) {
    var kind = Xmi.kindOf(x.metaclass).orElse(null);
    if (kind == null) return null;
    var ownerKind = Uml.id(owner == null ? kind(target) : owner.kind);
    var roles = env.ownerRoles(ownerKind, Uml.id(kind));
    if (roles.size() < 2) return null;
    var role = role(x, roles);
    return role == null || role.equals(env.defaultRole(ownerKind, Uml.id(kind))) ? null : role;
  }

  /** Children read by their owner's mapping, or by another element's. */
  private boolean skip(X x, Staged owner) {
    var ownerKind = owner == null ? kind(target) : owner.kind;
    switch (x.metaclass) {
      case "Comment" -> {
        return !comments.contains(x);
      }
      case "Extension", "ExtensionEnd" -> {
        return true;
      }
      case "Image" -> {
        // A stereotype's icons are read by its mapping.
        return ownerKind.equals("Stereotype");
      }
      case "ElementImport", "PackageImport" -> {
        // A profile's references to metaclasses and metamodels are read by the profile.
        return x.role.equals("metaclassReference") || x.role.equals("metamodelReference");
      }
      case "ProfileApplication" -> {
        // Applications of profiles outside the file, such as UML's standard profile, are dropped,
        // and so is the one an export adds for a profile no package applies.
        var applied = x.refs("appliedProfile");
        if (applied.stream().allMatch(r -> r.href() != null)
            || applied.size() == 1
                && x.id != null
                && x.id.equals(applied.getFirst().idref() + "-application")) {
          x.accounted = true;
          x.attr("appliedProfile");
          return true;
        }
        return false;
      }
      case "Property" -> {
        if (memberEnds.contains(x)) return true;
        if (ownerKind.equals("Interaction") && represents.contains(x)) return true;
        if (ownerKind.equals("Stereotype")) {
          var name = x.attr("name");
          return name != null && name.startsWith("base_");
        }
        return false;
      }
      case "ActivityPartition" -> {
        // A swimlane is read by its nodes (responsible); it is not an item.
        if (!lanes.containsKey(x)) return false;
        x.accounted = true;
        x.attr("name");
        helpers.add(x);
        return true;
      }
      case "Dependency" -> {
        // A collaboration use's role bindings are read by its mapping.
        return ownerKind.equals("CollaborationUse") && x.role.equals("roleBinding");
      }
      case "Slot" -> {
        // A link's slots are its ends, read by the link's mapping.
        return ownerKind.equals("Link");
      }
      case "ExecutionOccurrenceSpecification" -> {
        x.accounted = true;
        return true;
      }
      default -> {
        return OCCURRENCES.contains(x.metaclass);
      }
    }
  }

  private void allocate(X x, Staged owner, String role) {
    allocate(x, classify(x), owner, role);
  }

  private void allocate(X x, String kind, Staged owner, String role) {
    if (kind == null) return;
    var ownerKind = owner == null ? kind(target) : owner.kind;
    var s = new Staged(x, kind);
    s.owner = owner;
    s.role = role;
    if (x.parent != null) s.position = x.parent.children.indexOf(x);
    switch (kind) {
      case "Usage", "InterfaceRealization" -> {
        if (!(canOwn(ownerKind, kind) && kind.equals("InterfaceRealization"))) {
          var client = x.refs("client");
          s.deferredOwner = client.size() == 1 ? doc.byId.get(client.getFirst().idref()) : null;
          if (s.deferredOwner == null && !canOwn(ownerKind, kind)) {
            x.accounted = true;
            loss(
                "ELEMENT_NOT_IMPORTED",
                x,
                kind + " elements need one client class or component in the file");
            return;
          }
        }
      }
      case "Message" -> {
        var send = occurrence(x, "sendEvent");
        var receive = occurrence(x, "receiveEvent");
        var anchor = send != null ? send : receive;
        if (single(x, "sendEvent") == null && single(x, "receiveEvent") == null) {
          x.accounted = true;
          loss(
              "UNSUPPORTED_MESSAGE",
              x,
              "A message with neither a send nor a receive event is not supported; the message"
                  + " was not imported");
          return;
        }
        // A message between gates is placed after the fragments of its interaction.
        s.deferredOwner = anchor != null ? anchor.parent : x.parent;
        s.position =
            anchor != null ? anchor.parent.children.indexOf(anchor) : x.parent.children.indexOf(x);
      }
      default -> {}
    }
    if (s.deferredOwner == null && !SOURCE_OWNED.contains(kind) && !canOwn(ownerKind, kind)) {
      // Packageable elements move up to the nearest owner that may hold them; the target always
      // may, being a package or the model root.
      var candidate = owner;
      while (candidate != null && !canOwn(candidate.kind, kind)) candidate = candidate.owner;
      if (!canOwn("Package", kind)) {
        x.accounted = true;
        loss(
            "INVALID_OWNER",
            x,
            kind
                + " elements cannot be owned by "
                + ownerKind
                + " elements in Architect; it was not imported"
                + nested(x));
        return;
      }
      loss(
          "RELOCATED",
          x,
          "Imported into "
              + (candidate == null ? "'" + label(target) + "'" : "its enclosing " + candidate.kind)
              + ": "
              + kind
              + " elements cannot be owned by "
              + ownerKind
              + " elements");
      s.owner = candidate;
    }
    x.accounted = true;
    staged.put(x, s);
    allocateChildren(x, s);
    // An association's qualifiers are owned by the association and named by the end they qualify.
    if (kind.equals("Association") || kind.equals("AssociationClass"))
      for (var ref : x.refs("memberEnd")) {
        var end = ref.idref() == null ? null : doc.byId.get(ref.idref());
        if (end != null)
          for (var q : end.children("qualifier"))
            if (q.metaclass != null) allocate(q, s, "qualifiers");
      }
    // A stereotype owns its extensions (UB-S3 decision); XMI has them in the profile, joined to
    // the stereotype by its base_ properties. Without the extension element, the property stands
    // for it.
    if (kind.equals("Stereotype"))
      for (var p : x.children("ownedAttribute")) {
        if (!p.dom.getAttribute("name").startsWith("base_")) continue;
        var extension = doc.byId.get(p.dom.getAttribute("association"));
        if (extension == null || !"Extension".equals(extension.metaclass)) extension = p;
        if (!staged.containsKey(extension)) allocate(extension, "Extension", s, null);
      }
  }

  /** The kind of an XMI element; null (reported) when the adapter maps none. */
  private String classify(X x) {
    var m = x.metaclass;
    switch (m) {
      case "Model" -> {
        loss("METACLASS_GENERALIZED", x, "A nested model was imported as a package");
        return "Package";
      }
      case "Usage", "Realization" -> {
        var client = single(x, "client");
        var supplier = single(x, "supplier");
        boolean classifierClient =
            client != null
                && ("Class".equals(client.metaclass) || "Component".equals(client.metaclass));
        boolean interfaceSupplier = supplier != null && "Interface".equals(supplier.metaclass);
        boolean classifierSupplier =
            supplier != null
                && ("Class".equals(supplier.metaclass) || "Component".equals(supplier.metaclass));
        if (classifierClient && (interfaceSupplier || classifierSupplier) && m.equals("Usage"))
          return "Usage";
        // A use from a required interface's usage to a provided interface's realization.
        if (m.equals("Usage")
            && client != null
            && "Usage".equals(client.metaclass)
            && supplier != null
            && "InterfaceRealization".equals(supplier.metaclass)) return "Usage";
        if (classifierClient && interfaceSupplier && m.equals("Realization")) {
          loss(
              "METACLASS_CHANGED",
              x,
              "A realization of an interface by a classifier was imported as an interface realization");
          return "InterfaceRealization";
        }
        if (m.equals("Realization")) return "Realization";
        loss("METACLASS_GENERALIZED", x, m + " elements are imported as plain dependencies");
        return "Dependency";
      }
      case "InterfaceRealization" -> {
        return "InterfaceRealization";
      }
      case "InstanceSpecification" -> {
        // An instance of an association is a link (ADR 0008 §13).
        var classifier = single(x, "classifier");
        return classifier != null && "Association".equals(classifier.metaclass)
            ? "Link"
            : "InstanceSpecification";
      }
      default -> {}
    }
    var kind = Xmi.kindOf(m).orElse(null);
    if (kind == null || kind.equals("Model")) {
      x.accounted = true;
      loss("UNSUPPORTED_METACLASS", x, m + " is not supported; it was not imported" + nested(x));
      return null;
    }
    if (kind.equals("CombinedFragment")) {
      var op = x.dom.getAttribute("interactionOperator");
      if (op.equals("ignore") || op.equals("consider")) {
        loss(
            "METACLASS_CHANGED",
            x,
            "A combined fragment with operator "
                + op
                + " was imported as a consider or ignore"
                + " fragment");
        return "ConsiderIgnoreFragment";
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

  /**
   * The message whose occurrence an execution specification's or general ordering's attribute
   * names; an occurrence of no message is reported.
   */
  private UUID occurrenceMessage(Staged s, String property) {
    var o = single(s.x, property);
    if (o == null) return null;
    var m = single(o, "message");
    var staged = m == null ? null : this.staged.get(m);
    if (staged == null || staged.dropped) {
      loss(s, "UNSUPPORTED_VALUE", property + " is not the occurrence of an imported message");
      return null;
    }
    return staged.id;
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
      // A message's XMI owner encloses it; its owner is its sending lifeline (ADR 0009).
      if (owner != null
          && (s.kind.equals("Message")
              ? targets("Message", "enclosing").contains(owner.kind)
              : canOwn(owner.kind, s.kind))) {
        s.owner = owner;
        continue;
      }
      drop(
          s,
          "its owner (" + s.deferredOwner.what() + " " + s.deferredOwner.id + ") was not imported");
    }
  }

  // Identity: items imported before are found again; others get fresh IDs.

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

  private List<Item> existing(X x) {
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
      Item found = null;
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
            found = model.item(nativeId.get()).orElse(null);
            s.matchedByNativeId = found != null;
          }
        }
      }
      if (found != null && !kind(found).equals(s.kind)) {
        loss(
            "KIND_CHANGED",
            s.x,
            "The element was imported before as "
                + kind(found)
                + "; a new element of kind "
                + s.kind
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
      if (!model.contains(id)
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

  /** The values of one item under construction; empty texts and null references stay absent. */
  private final class Draft {
    final TreeMap<String, Value> values = new TreeMap<>();

    /** The element read; its UML flags and references are read generically. */
    Staged from;

    Draft text(String key, String value) {
      if (value != null && !value.isEmpty()) values.put(key, new Text(value));
      return this;
    }

    /** A text that keeps the empty string (a default value distinct from none). */
    Draft textOrNull(String key, String value) {
      if (value != null) values.put(key, new Text(value));
      return this;
    }

    Draft literal(String key, String value) {
      if (value != null) values.put(key, new Literal(value));
      return this;
    }

    Draft bool(String key, boolean value) {
      values.put(key, new Bool(value));
      return this;
    }

    Draft ref(String key, UUID target) {
      if (target != null) values.put(key, new Value.Ref(target));
      return this;
    }

    Draft value(String key, Value value) {
      if (value != null) values.put(key, value);
      return this;
    }

    /** The item, with the declared defaults of properties it does not set. */
    Item item(UUID id, UUID owner, String kind, Extensions ext) {
      var stereotype = Uml.id(kind);
      if (from != null) generic(from, stereotype, values);
      for (var p : env.properties(stereotype))
        if (!p.derived() && p.defaultValue() != null) values.putIfAbsent(p.key(), p.defaultValue());
      var order = ORDERED.contains(kind) ? PLACEHOLDER : null;
      return new Item(id, owner, null, order, stereotype, values, ext);
    }
  }

  /**
   * The UML flags ({@link Kinds#FLAGS}) and references ({@link Kinds#REFERENCES}) the stereotype
   * declares that the kind's mapping did not read: attributes of the same name, an absent flag
   * being the declared default.
   */
  private void generic(Staged s, StereotypeId stereotype, Map<String, Value> values) {
    for (var p : env.properties(stereotype)) {
      var key = p.key();
      if (p.derived() || values.containsKey(key)) continue;
      // A lifeline's represents is read by its mapping.
      if (key.equals("represents") && s.kind.equals("Lifeline")) continue;
      if (Kinds.FLAGS.contains(key)) {
        var raw = s.x.attr(key);
        if (raw == null) continue;
        switch (p.type()) {
          case ValueType.Primitive t when t == ValueType.Primitive.BOOLEAN -> {
            if (raw.equals("true") || raw.equals("false"))
              values.put(key, new Bool(raw.equals("true")));
            else
              loss(
                  s,
                  "INVALID_VALUE",
                  key + "=" + raw + " is not a boolean; the default was imported");
          }
          case ValueType.Enumeration e -> {
            if (e.literals().contains(raw)) values.put(key, new Literal(raw));
            else
              loss(
                  s,
                  "INVALID_VALUE",
                  key + " " + raw + " is not supported; the default was imported");
          }
          default -> {}
        }
      } else if (Kinds.REFERENCES.contains(key) && p.type() instanceof ValueType.Reference) {
        if (p.many()) {
          // A state machine's redefined behaviors are the machines it extends.
          var attribute =
              key.equals("redefinedBehavior") && s.x.has("extendedStateMachine")
                  ? "extendedStateMachine"
                  : key;
          var refs = refList(s, attribute, key);
          if (refs != null) values.put(key, refs);
        } else {
          var target = ref(s, key, key, false);
          if (target != null) values.put(key, new Value.Ref(target));
        }
      }
    }
  }

  /** Name and documentation, the values every item kind starts with. */
  private Draft draft(String name, String documentation) {
    return new Draft().text("name", name).text("documentation", documentation);
  }

  private void build(Staged s) {
    var x = s.x;
    var id = s.id;
    var owner = ownerId(s);
    var name = name(s);
    var doc = documentation(s);
    var ext = extensions(s);
    var d = draft(name, doc);
    d.from = s;
    Item record =
        switch (s.kind) {
          case "Package" ->
              d.literal("visibility", visibility(x))
                  .text("uri", x.attr("URI"))
                  .item(id, owner, s.kind, ext);
          case "EnumerationLiteral" ->
              d.literal("visibility", visibility(x)).item(id, owner, s.kind, ext);
          case "Class",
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
              "Component",
              "Signal",
              "Collaboration" -> {
            if (Kinds.BEHAVIORS.contains(s.kind)) for (var attr : RULE_ROLES.keySet()) x.refs(attr);
            yield d.literal("visibility", visibility(x))
                .bool("isAbstract", flag(x, "isAbstract"))
                .item(id, owner, s.kind, ext);
          }
          case "Reception" -> d.literal("visibility", visibility(x)).item(id, owner, s.kind, ext);
          case "CollaborationUse" -> collaborationUse(s, d, ext);
          case "ComponentRealization" -> {
            x.refs("client");
            x.refs("abstraction");
            var supplier =
                x.has("realizingClassifier")
                    ? ref(s, "realizingClassifier", "supplier", true)
                    : ref(s, "supplier", "supplier", true);
            x.refs("supplier");
            yield supplier == null
                ? null
                : d.ref("supplier", supplier).item(id, owner, s.kind, ext);
          }
          case "Property" ->
              d.literal("visibility", visibility(x))
                  .ref("type", ref(s, "type", "type", false))
                  .text("multiplicity", multiplicity(s, x).toString())
                  .bool("isStatic", flag(x, "isStatic"))
                  .item(id, owner, s.kind, ext);
          case "Operation" -> {
            for (var attr : RULE_ROLES.keySet()) x.refs(attr);
            yield d.literal("visibility", visibility(x))
                .bool("isAbstract", flag(x, "isAbstract"))
                .bool("isStatic", flag(x, "isStatic"))
                .item(id, owner, s.kind, ext);
          }
          case "Parameter" -> {
            var direction = "in";
            var v = x.attr("direction");
            if (v != null) {
              if (DIRECTIONS.contains(v)) direction = v;
              else
                loss(
                    "INVALID_VALUE",
                    x,
                    "Parameter direction " + v + " is not a direction; 'in' was imported");
            }
            yield d.literal("direction", direction)
                .ref("type", ref(s, "type", "type", false))
                .text("multiplicity", multiplicity(s, x).toString())
                .item(id, owner, s.kind, ext);
          }
          case "Port" -> {
            if ("composite".equals(x.dom.getAttributeNS(null, "aggregation")))
              x.attr("aggregation");
            yield d.literal("visibility", visibility(x))
                .ref("type", ref(s, "type", "type", false))
                .text("multiplicity", multiplicity(s, x).toString())
                .item(id, owner, s.kind, ext);
          }
          case "Generalization" -> {
            var general = ref(s, "general", "general", true);
            yield general == null ? null : d.ref("general", general).item(id, owner, s.kind, ext);
          }
          case "InterfaceRealization" -> {
            var refs = x.refs("contract");
            var contract =
                refs.isEmpty()
                    ? ref(s, "supplier", "contract", true)
                    : ref(s, "contract", "contract", true);
            x.attr("client");
            x.attr("supplier");
            yield contract == null
                ? null
                : d.ref("contract", contract).item(id, owner, s.kind, ext);
          }
          case "Dependency" -> {
            var client = source(s, "client");
            var supplier = ref(s, "supplier", "supplier", true);
            yield client == null || supplier == null
                ? null
                : d.literal("visibility", visibility(x))
                    .ref("supplier", supplier)
                    .item(id, client, s.kind, ext);
          }
          case "Association", "AssociationClass" -> association(s, d, ext);
          case "Usage" -> {
            x.attr("client");
            var supplier = ref(s, "supplier", "supplier", true);
            yield supplier == null
                ? null
                : d.literal("visibility", visibility(x))
                    .ref("supplier", supplier)
                    .item(id, owner, s.kind, ext);
          }
          case "Connector" -> connector(s, d, ext);
          case "UseCase" -> {
            yield d.literal("visibility", visibility(x))
                .bool("isAbstract", flag(x, "isAbstract"))
                .item(id, owner, s.kind, ext);
          }
          case "ExtensionPoint",
              "Region",
              "FinalState",
              "State",
              "ConnectionPointReference",
              "ProtocolConformance" -> {
            x.refs("stateInvariant");
            yield d.item(id, owner, s.kind, ext);
          }
          case "OpaqueBehavior", "FunctionBehavior" -> {
            for (var attr : RULE_ROLES.keySet()) x.refs(attr);
            yield d.literal("visibility", visibility(x))
                .bool("isAbstract", flag(x, "isAbstract"))
                .value("body", texts(x.texts("body")))
                .value("language", texts(x.texts("language")))
                .item(id, owner, s.kind, ext);
          }
          case "Trigger" -> {
            // UML requires a trigger's event; a trigger naming none is reported, not imported.
            var event = ref(s, "event", "event", true);
            yield event == null ? null : d.ref("event", event).item(id, owner, s.kind, ext);
          }
          case "SignalEvent", "CallEvent" -> {
            var key = s.kind.equals("SignalEvent") ? "signal" : "operation";
            var target = ref(s, key, key, true);
            yield target == null
                ? null
                : d.literal("visibility", visibility(x))
                    .ref(key, target)
                    .item(id, owner, s.kind, ext);
          }
          case "AnyReceiveEvent", "ChangeEvent", "TimeEvent" ->
              d.literal("visibility", visibility(x)).item(id, owner, s.kind, ext);
          case "Include" -> {
            var addition = ref(s, "addition", "addition", true);
            yield addition == null
                ? null
                : d.ref("addition", addition).item(id, owner, s.kind, ext);
          }
          case "Extend" -> {
            var extended = ref(s, "extendedCase", "extendedCase", true);
            var location = ref(s, "extensionLocation", "extensionLocation", false);
            if (location != null && extended != null && !extended.equals(ownerOf(location))) {
              loss(
                  s,
                  "REFERENCE_CLEARED",
                  "The extension location is not an extension point of the extended use case; it was cleared");
              location = null;
            }
            yield extended == null
                ? null
                : d.ref("extendedCase", extended)
                    .ref("extensionLocation", location)
                    .item(id, owner, s.kind, ext);
          }
          case "Profile" -> {
            x.attr("URI");
            for (var role :
                List.of("metaclassReference", "metamodelReference", "profileApplication"))
              for (var child : x.children(role)) child.accounted = true;
            for (var child : x.children("packagedElement"))
              if ("Extension".equals(child.metaclass)) child.accounted = true;
            for (var child : x.children("packageImport"))
              if (child.children("importedPackage").stream().anyMatch(c -> c.has("href")))
                child.accounted = true;
            yield d.literal("visibility", visibility(x)).item(id, owner, s.kind, ext);
          }
          case "Stereotype" ->
              d.literal("visibility", visibility(x))
                  .bool("isAbstract", flag(x, "isAbstract"))
                  .value("icons", icons(s))
                  .item(id, owner, s.kind, ext);
          case "Extension" -> extension(s, d, ext);
          case "ElementImport" -> {
            var imported = ref(s, "importedElement", "importedElement", true);
            var visibility = visibility(x);
            if (!visibility.equals("public") && !visibility.equals("private")) {
              loss(
                  "INVALID_VALUE",
                  x,
                  "An element import is public or private; it was imported as public");
              visibility = "public";
            }
            yield imported == null
                ? null
                : d.ref("importedElement", imported)
                    .text("alias", x.attr("alias"))
                    .literal("visibility", visibility)
                    .item(id, owner, s.kind, ext);
          }
          case "ProfileApplication" -> {
            var profile = ref(s, "appliedProfile", "appliedProfile", true);
            yield profile == null
                ? null
                : d.ref("appliedProfile", profile)
                    .bool("isStrict", flag(x, "isStrict"))
                    .item(id, owner, s.kind, ext);
          }
          case "PackageImport" -> {
            var imported = ref(s, "importedPackage", "importedPackage", true);
            var visibility = visibility(x);
            if (!visibility.equals("public") && !visibility.equals("private")) {
              loss(
                  "INVALID_VALUE",
                  x,
                  "A package import is public or private; it was imported as public");
              visibility = "public";
            }
            yield imported == null
                ? null
                : d.ref("importedPackage", imported)
                    .literal("visibility", visibility)
                    .item(id, owner, s.kind, ext);
          }
          case "PackageMerge" -> {
            var merged = ref(s, "mergedPackage", "mergedPackage", true);
            yield merged == null
                ? null
                : d.ref("mergedPackage", merged).item(id, owner, s.kind, ext);
          }
          case "Artifact", "DeploymentSpecification" -> {
            var fileName = x.attr("fileName");
            fileName =
                fileName == null ? "" : fileName.replaceAll("[\\x00-\\x1f\\x7f]", " ").strip();
            if (s.kind.equals("DeploymentSpecification"))
              for (var key : List.of("deploymentLocation", "executionLocation")) {
                var location = x.attr(key);
                if (location != null) d.text(key, location.strip());
              }
            yield d.literal("visibility", visibility(x))
                .text("fileName", fileName)
                .item(id, owner, s.kind, ext);
          }
          // UML requires an information item to be abstract; a file that omits it means it.
          case "InformationItem" ->
              d.literal("visibility", visibility(x))
                  .bool("isAbstract", !"false".equals(x.attr("isAbstract")))
                  .item(id, owner, s.kind, ext);
          case "InformationFlow" ->
              d.literal("visibility", visibility(x)).item(id, owner, s.kind, ext);
          case "Deployment" -> {
            var artifact =
                x.refs("deployedArtifact").isEmpty()
                    ? source(s, "supplier")
                    : source(s, "deployedArtifact");
            // UML owns a deployment by its target; one written elsewhere names it as client.
            var location =
                Kinds.DEPLOYMENT_TARGETS.contains(ownerKind(s))
                        || "Property".equals(ownerKind(s))
                        || "InstanceSpecification".equals(ownerKind(s))
                    ? owner
                    : ref(s, "client", "location", true);
            x.attr("client");
            x.attr("supplier");
            x.attr("location");
            yield artifact == null || location == null
                ? null
                : d.ref("location", location).item(id, artifact, s.kind, ext);
          }
          case "Manifestation" -> {
            var utilized =
                x.refs("utilizedElement").isEmpty()
                    ? ref(s, "supplier", "utilizedElement", true)
                    : ref(s, "utilizedElement", "utilizedElement", true);
            x.attr("client");
            x.attr("supplier");
            yield utilized == null
                ? null
                : d.ref("utilizedElement", utilized).item(id, owner, s.kind, ext);
          }
          case "CommunicationPath" -> communicationPath(s, d, ext);
          case "ActivityPartition" -> {
            x.refs("node");
            x.refs("edge");
            yield d.item(id, owner, s.kind, ext);
          }
          case "OpaqueAction" ->
              d.value("partition", partitions(s))
                  .ref("responsible", responsible(s))
                  .value("body", texts(x.texts("body")))
                  .value("language", texts(x.texts("language")))
                  .item(id, owner, s.kind, ext);
          case "StructuredActivityNode",
              "InitialNode",
              "ActivityFinalNode",
              "FlowFinalNode",
              "DecisionNode",
              "MergeNode",
              "ForkNode",
              "JoinNode" ->
              d.value("partition", partitions(s))
                  .ref("responsible", responsible(s))
                  .item(id, owner, s.kind, ext);
          case "InputPin", "OutputPin", "ValuePin", "ActionInputPin" ->
              d.ref("type", ref(s, "type", "type", false))
                  .text("multiplicity", multiplicity(s, x).toString())
                  .value("partition", partitions(s))
                  .item(id, owner, s.kind, ext);
          case "ActivityParameterNode" ->
              d.ref("type", ref(s, "type", "type", false))
                  .value("partition", partitions(s))
                  .item(id, owner, s.kind, ext);
          case "Variable" ->
              d.ref("type", ref(s, "type", "type", false))
                  .text("multiplicity", multiplicity(s, x).toString())
                  .item(id, owner, s.kind, ext);
          case "InterruptibleActivityRegion", "ExceptionHandler" -> {
            x.refs("node");
            x.refs("interruptingEdge");
            x.refs("protectedNode");
            yield d.item(id, owner, s.kind, ext);
          }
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
              "ConditionalNode" ->
              node(s, d).item(id, owner, s.kind, ext);
          case "CreateObjectAction", "ReadExtentAction", "ReadIsClassifiedObjectAction" ->
              node(s, d)
                  .ref("classifier", ref(s, "classifier", "classifier", false))
                  .item(id, owner, s.kind, ext);
          case "ClearAssociationAction" ->
              node(s, d)
                  .ref("association", ref(s, "association", "association", false))
                  .item(id, owner, s.kind, ext);
          case "ReadLinkObjectEndQualifierAction" ->
              node(s, d)
                  .ref("qualifier", ref(s, "qualifier", "qualifier", false))
                  .item(id, owner, s.kind, ext);
          case "ReadLinkObjectEndAction" -> {
            var end = associationEnd(x.attr("end"));
            if (end != null)
              d.ref("association", end.association()).value("end", Int.of(end.index() + 1));
            yield node(s, d).item(id, owner, s.kind, ext);
          }
          case "ReadLinkAction",
              "CreateLinkAction",
              "CreateLinkObjectAction",
              "DestroyLinkAction" ->
              linkAction(s, node(s, d), owner, ext);
          case "LoopNode" ->
              node(s, d).value("test", refList(s, "test", "test")).item(id, owner, s.kind, ext);
          case "SequenceNode" ->
              node(s, d).value("executableNode", sequence(s)).item(id, owner, s.kind, ext);
          case "ExpansionRegion" -> {
            x.refs("inputElement");
            x.refs("outputElement");
            yield node(s, d).item(id, owner, s.kind, ext);
          }
          case "ExpansionNode" ->
              d.ref("type", ref(s, "type", "type", false))
                  .value("partition", partitions(s))
                  .ref("regionAsInput", region(s, "regionAsInput", "inputElement"))
                  .ref("regionAsOutput", region(s, "regionAsOutput", "outputElement"))
                  .item(id, owner, s.kind, ext);
          case "Clause" ->
              d.value("test", refList(s, "test", "test"))
                  .value("body", refList(s, "body", "body"))
                  .item(id, owner, s.kind, ext);
          case "CallBehaviorAction" ->
              d.ref("behavior", ref(s, "behavior", "behavior", false))
                  .value("partition", partitions(s))
                  .ref("responsible", responsible(s))
                  .item(id, owner, s.kind, ext);
          case "CallOperationAction" ->
              d.ref("operation", ref(s, "operation", "operation", false))
                  .value("partition", partitions(s))
                  .ref("responsible", responsible(s))
                  .item(id, owner, s.kind, ext);
          case "CentralBufferNode", "DataStoreNode" ->
              d.ref("type", ref(s, "type", "type", false))
                  .value("partition", partitions(s))
                  .ref("responsible", responsible(s))
                  .item(id, owner, s.kind, ext);
          case "ControlFlow", "ObjectFlow" -> {
            var source = source(s, "source");
            var targetId = ref(s, "target", "target", true);
            yield source == null || targetId == null
                ? null
                : d.ref("target", targetId)
                    .value("partition", partitions(s))
                    .item(id, source, s.kind, ext);
          }
          case "Pseudostate" -> {
            var kind = "initial";
            var k = x.attr("kind");
            if (k != null) {
              if (PSEUDOSTATE_KINDS.contains(k)) kind = k;
              else
                loss(
                    "INVALID_VALUE",
                    x,
                    "Pseudostate kind " + k + " is not supported; initial was imported");
            }
            yield d.literal("kind", kind).item(id, owner, s.kind, ext);
          }
          case "Transition", "ProtocolTransition" -> transition(s, d, ext);
          case "Interaction" -> {
            for (var child : x.children("ownedAttribute"))
              if (represents.contains(child)) {
                child.accounted = true;
                helpers.add(child);
                child.attr("name");
                child.attr("type");
              }
            for (var attr : RULE_ROLES.keySet()) x.refs(attr);
            yield d.literal("visibility", visibility(x))
                .bool("isAbstract", flag(x, "isAbstract"))
                .item(id, owner, s.kind, ext);
          }
          case "Lifeline" -> {
            UUID type = null;
            var property = single(x, "represents");
            boolean helper = property != null && "Interaction".equals(property.parent.metaclass);
            if (helper) {
              var refs = property.refs("type");
              if (!refs.isEmpty())
                type = resolve(s, "represents.type", refs.getFirst(), targets("Lifeline", "type"));
            }
            UUID instance = null;
            var value = helper ? property.child("defaultValue") : null;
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
                        Set.of("InstanceSpecification"));
            }
            // A property of the interaction stands for the lifeline's type or object; any other
            // connectable element is what it represents.
            if (property != null && !helper)
              d.ref(
                  "represents",
                  resolve(
                      s,
                      "represents",
                      x.refs("represents").getFirst(),
                      targets("Lifeline", "represents")));
            yield d.ref("type", type).ref("instance", instance).item(id, owner, s.kind, ext);
          }
          case "InstanceSpecification" ->
              d.value("classifier", refList(s, "classifier", "classifier"))
                  .item(id, owner, s.kind, ext);
          case "Slot" -> {
            var feature = ref(s, "definingFeature", "definingFeature", true);
            if (feature == null) yield null;
            yield d.ref("definingFeature", feature).item(id, owner, s.kind, ext);
          }
          case "Link" -> link(s, d, ext);
          case "Message" -> message(s, d, ext);
          case "CombinedFragment", "ConsiderIgnoreFragment" -> {
            var operator = s.kind.equals("ConsiderIgnoreFragment") ? "consider" : "seq";
            var op = x.attr("interactionOperator");
            if (op != null) {
              if (OPERATORS.contains(op)
                  && s.kind.equals("ConsiderIgnoreFragment")
                      == (op.equals("consider") || op.equals("ignore"))) operator = op;
              else
                loss("INVALID_VALUE", x, "Operator " + op + " is not supported; seq was imported");
            }
            x.attr("covered");
            yield d.literal("interactionOperator", operator).item(id, owner, s.kind, ext);
          }
          case "InteractionOperand" -> {
            x.attr("covered");
            yield d.item(id, owner, s.kind, ext);
          }
          case "Gate", "InteractionUse", "PartDecomposition", "StateInvariant", "Continuation" ->
              d.item(id, owner, s.kind, ext);
          case "ActionExecutionSpecification", "BehaviorExecutionSpecification" -> {
            d.ref("start", occurrenceMessage(s, "start"))
                .ref("finish", occurrenceMessage(s, "finish"));
            if (s.kind.equals("BehaviorExecutionSpecification"))
              d.ref("behavior", ref(s, "behavior", "behavior", false));
            yield d.item(id, owner, s.kind, ext);
          }
          case "GeneralOrdering" -> {
            for (var end : List.of("before", "after")) {
              var o = single(x, end);
              d.ref(end, occurrenceMessage(s, end));
              if (o != null) {
                var m = single(o, "message");
                var send =
                    m != null
                        && m.refs("sendEvent").stream()
                            .anyMatch(r -> o.id != null && o.id.equals(r.idref()));
                d.literal(end + "End", send ? "send" : "receive");
              }
            }
            yield d.item(id, owner, s.kind, ext);
          }
          case "Comment" ->
              d.text("body", textOrNull(String.join("\n", x.texts("body"))))
                  .value("annotatedElement", refList(s, "annotatedElement", "annotatedElement"))
                  .item(id, owner, s.kind, ext);
          case "Constraint",
              "IntervalConstraint",
              "TimeConstraint",
              "DurationConstraint",
              "InteractionConstraint" -> {
            d.literal("visibility", visibility(x))
                .value(
                    "constrainedElement", refList(s, "constrainedElement", "constrainedElement"));
            if (s.kind.equals("TimeConstraint") && x.has("firstEvent"))
              d.bool("firstEvent", !"false".equals(x.attr("firstEvent")));
            if (s.kind.equals("DurationConstraint"))
              d.value("firstEvent", booleans(s, "firstEvent"));
            yield d.item(id, owner, s.kind, ext);
          }
          case "TimeObservation" -> {
            var event = ref(s, "event", "event", true);
            yield event == null
                ? null
                : d.literal("visibility", visibility(x))
                    .ref("event", event)
                    .bool("firstEvent", !"false".equals(x.attr("firstEvent")))
                    .item(id, owner, s.kind, ext);
          }
          case "DurationObservation" -> {
            var events = refList(s, "event", "event");
            yield events == null
                ? null
                : d.literal("visibility", visibility(x))
                    .value("event", events)
                    .value("firstEvent", booleans(s, "firstEvent"))
                    .item(id, owner, s.kind, ext);
          }
          case "Abstraction", "Realization", "Substitution" -> {
            var client = source(s, "client");
            var supplier =
                s.kind.equals("Substitution") && x.has("contract")
                    ? ref(s, "contract", "supplier", true)
                    : ref(s, "supplier", "supplier", true);
            if (s.kind.equals("Substitution")) x.refs("supplier");
            yield client == null || supplier == null
                ? null
                : d.literal("visibility", visibility(x))
                    .ref("supplier", supplier)
                    .item(id, client, s.kind, ext);
          }
          case "GeneralizationSet", "ParameterSet" ->
              (s.kind.equals("ParameterSet") ? d : d.literal("visibility", visibility(x)))
                  .item(id, owner, s.kind, ext);
          case "TemplateSignature",
              "RedefinableTemplateSignature",
              "TemplateParameter",
              "ClassifierTemplateParameter",
              "OperationTemplateParameter",
              "ConnectableElementTemplateParameter",
              "TemplateBinding",
              "TemplateParameterSubstitution" -> {
            x.refs("parameter");
            yield d.item(id, owner, s.kind, ext);
          }
          default -> {
            if (!Kinds.VALUES.contains(s.kind)) throw new IllegalStateException(s.kind);
            yield value(s, d.literal("visibility", visibility(x)), ext);
          }
        };
    // The role is stored only when it is not the owner's default role for the item.
    if (record != null
        && s.role != null
        && !s.role.equals(
            env.defaultRole(
                Uml.id(s.owner == null ? kind(target) : s.owner.kind), record.stereotype())))
      record = record.withOwner(record.ownerId(), s.role);
    if (record == null) {
      drop(s, null);
      return;
    }
    s.record = record;
  }

  private String ownerKind(Staged s) {
    return s.owner == null ? kind(target) : s.owner.kind;
  }

  private Item association(Staged s, Draft d, Extensions ext) {
    var ends = endProperties(s);
    if (ends == null) return null;
    var navigable = new HashSet<String>();
    for (var ref : s.x.refs("navigableOwnedEnd"))
      if (ref.idref() != null) navigable.add(ref.idref());
    var existingEnds = new ArrayList<UUID>();
    if (s.existing != null && s.existing.values().get("ends") instanceof Many m)
      for (var v : m.values()) if (v instanceof Struct st) existingEnds.add(st.memberId());
    var members = new ArrayList<Value>();
    UUID owner = null;
    for (int i = 0; i < ends.size(); i++) {
      var p = ends.get(i);
      var a = p.attr("aggregation");
      var aggregation = a == null ? "none" : a;
      if (!AGGREGATIONS.contains(aggregation)) {
        loss("INVALID_VALUE", p, "Aggregation " + a + " is not supported");
        aggregation = "none";
      }
      var type = endType(s, p, targets("Association", "ends.type"));
      if (type == null) return null;
      if (i == 0) owner = type;
      var endName = optionalName(s, p.attr("name"));
      var owned = p.parent == s.x;
      boolean isNavigable = !owned || navigable.contains(p.id);
      var endId = memberId(p, existingEnds, i, ends.size());
      var fields = new TreeMap<String, Value>();
      // End 0's type is the owner (ADR 0009); the other ends store their type.
      if (i > 0) fields.put("type", new Value.Ref(type));
      if (!endName.isEmpty()) fields.put("name", new Text(endName));
      fields.put("multiplicity", new Text(multiplicity(s, p).toString()));
      // UML 2.5.1 §11.5.4: the aggregation is on the part's end, as the model stores it.
      fields.put("aggregation", new Literal(aggregation));
      fields.put("navigable", new Bool(isNavigable));
      var qualifiers = new ArrayList<Value>();
      for (var q : p.children("qualifier")) {
        var staged = this.staged.get(q);
        if (staged != null && !staged.dropped) qualifiers.add(new Value.Ref(staged.id));
      }
      if (!qualifiers.isEmpty()) fields.put("qualifiers", new Many(qualifiers));
      members.add(new Struct(endId, fields));
    }
    return d.literal("visibility", visibility(s.x))
        .bool("isAbstract", flag(s.x, "isAbstract"))
        .value("ends", new Many(members))
        .item(s.id, owner, s.kind, ext);
  }

  /**
   * The member end properties of an association (two or more) or communication path (two), or null
   * (reported).
   */
  private List<X> endProperties(Staged s) {
    var refs = s.x.refs("memberEnd");
    var ends = new ArrayList<X>();
    for (var ref : refs) {
      var p = ref.idref() == null ? null : doc.byId.get(ref.idref());
      if (p != null) ends.add(p);
    }
    boolean binary = s.kind.equals("CommunicationPath");
    if (binary ? ends.size() != 2 : ends.size() < 2) {
      loss(
          "UNSUPPORTED_VALUE",
          s.x,
          (binary
                  ? "Only binary " + s.kind + "s are supported"
                  : "An association has two or more ends")
              + "; this one has "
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

  private UUID endType(Staged s, X p, Set<String> allowed) {
    var refs = p.refs("type");
    if (refs.isEmpty()) {
      loss("MISSING_VALUE", p, "The end has no type");
      return null;
    }
    return resolve(s, "memberEnd.type", refs.getFirst(), allowed);
  }

  private Item communicationPath(Staged s, Draft d, Extensions ext) {
    var ends = endProperties(s);
    if (ends == null) return null;
    var types = new ArrayList<UUID>();
    for (int i = 0; i < 2; i++) {
      var p = ends.get(i);
      var type =
          endType(
              s,
              p,
              i == 0 ? allowedOwners("CommunicationPath") : targets("CommunicationPath", "target"));
      if (type == null) return null;
      types.add(type);
      var endName = p.attr("name");
      var m = multiplicity(s, p);
      if ((endName != null && !endName.isEmpty()) || !m.equals(Multiplicity.ONE))
        loss("PROPERTY_NOT_IMPORTED", p, "Communication path ends have no names or multiplicities");
      p.attr("aggregation");
    }
    s.x.refs("navigableOwnedEnd");
    return d.ref("target", types.get(1)).item(s.id, types.get(0), s.kind, ext);
  }

  private Item connector(Staged s, Draft d, Extensions ext) {
    var ends = s.x.children("end");
    if (ends.size() < 2) {
      loss(
          "UNSUPPORTED_VALUE",
          s.x,
          "A connector has two or more ends; this one has " + ends.size());
      return null;
    }
    var existingEnds = new ArrayList<UUID>();
    if (s.existing != null && s.existing.values().get("ends") instanceof Many m)
      for (var v : m.values()) if (v instanceof Struct st) existingEnds.add(st.memberId());
    var members = new ArrayList<Value>();
    for (int i = 0; i < ends.size(); i++) {
      var end = ends.get(i);
      end.accounted = true;
      helpers.add(end);
      var fields = new TreeMap<String, Value>();
      var role = connectable(end, "role");
      if (role == null) {
        loss(
            "UNSUPPORTED_VALUE",
            end,
            "A connector end is attached to a property, port or parameter of the file");
        return null;
      }
      fields.put("role", new Value.Ref(role));
      var part = connectable(end, "partWithPort");
      if (part != null) fields.put("partWithPort", new Value.Ref(part));
      if (end.child("lowerValue") != null || end.child("upperValue") != null)
        fields.put("multiplicity", new Text(multiplicity(s, end).toString()));
      members.add(new Struct(memberId(end, existingEnds, i, ends.size()), fields));
    }
    s.x.attr("kind");
    var type = ref(s, "type", "type", false);
    if (type != null) d.ref("type", type);
    var contract = refList(s, "contract", "contract");
    if (contract != null) d.value("contract", contract);
    return d.value("ends", new Many(members)).item(s.id, ownerId(s), s.kind, ext);
  }

  /**
   * The member ID of end {@code i} of {@code n}: the existing end's on re-import, the UUID of a
   * native XMI ID (an Architect export), else a new one.
   */
  private UUID memberId(X end, List<UUID> existing, int i, int n) {
    if (existing.size() == n) return existing.get(i);
    return end.id == null ? newId() : ExternalIds.parseNativeId(end.id).orElseGet(this::newId);
  }

  /** An action's partitions and responsible element. */
  private Draft node(Staged s, Draft d) {
    return d.value("partition", partitions(s)).ref("responsible", responsible(s));
  }

  /** An association end of the file: its association's item and its position among the ends. */
  private record EndRef(UUID association, int index) {}

  private EndRef associationEnd(String endId) {
    var end = endId == null ? null : doc.byId.get(endId);
    if (end == null) return null;
    var association =
        end.parent != null
                && ("Association".equals(end.parent.metaclass)
                    || "AssociationClass".equals(end.parent.metaclass))
            ? end.parent
            : doc.byId.get(Objects.requireNonNullElse(end.attr("association"), ""));
    if (association == null) return null;
    var members = association.refs("memberEnd").stream().map(Ref::idref).toList();
    var st = staged.get(association);
    int index = members.indexOf(endId);
    return st == null || st.dropped || index < 0 ? null : new EndRef(st.id, index);
  }

  /**
   * A link action's end data, end data {@code i} for association end {@code i}: ends without end
   * data in the file get empty ones.
   */
  private Item linkAction(Staged s, Draft d, UUID owner, Extensions ext) {
    var existing = new ArrayList<UUID>();
    if (s.existing != null && s.existing.values().get("endData") instanceof Many m)
      for (var v : m.values()) if (v instanceof Struct st) existing.add(st.memberId());
    var byIndex = new TreeMap<Integer, Struct>();
    UUID association = null;
    var data = s.x.children("endData");
    boolean creation = s.kind.startsWith("CreateLink");
    boolean destruction = s.kind.equals("DestroyLinkAction");
    for (int i = 0; i < data.size(); i++) {
      var x = data.get(i);
      x.accounted = true;
      helpers.add(x);
      var end = associationEnd(x.attr("end"));
      if (end == null || (association != null && !association.equals(end.association()))) {
        loss(
            s, "UNSUPPORTED_VALUE", "an end data does not name an end of the action's association");
        continue;
      }
      association = end.association();
      var fields = new TreeMap<String, Value>();
      for (var key : List.of("value", "insertAt", "destroyAt")) {
        var pin = pin(s, x, key);
        if (pin != null) fields.put(key, new Value.Ref(pin));
      }
      if (creation) fields.put("isReplaceAll", new Bool("true".equals(x.attr("isReplaceAll"))));
      if (destruction)
        fields.put("isDestroyDuplicates", new Bool("true".equals(x.attr("isDestroyDuplicates"))));
      var qualifiers = new ArrayList<Value>();
      var qs = x.children("qualifier");
      for (int j = 0; j < qs.size(); j++) {
        var q = qs.get(j);
        q.accounted = true;
        helpers.add(q);
        var qf = new TreeMap<String, Value>();
        var qualifier = single(q, "qualifier");
        var qualifierStaged = qualifier == null ? null : staged.get(qualifier);
        if (qualifierStaged != null && !qualifierStaged.dropped)
          qf.put("qualifier", new Value.Ref(qualifierStaged.id));
        var value = pin(s, q, "value");
        if (value != null) qf.put("value", new Value.Ref(value));
        qualifiers.add(new Struct(memberId(q, List.of(), j, qs.size()), qf));
      }
      if (!qualifiers.isEmpty()) fields.put("qualifiers", new Many(qualifiers));
      byIndex.put(end.index(), new Struct(memberId(x, existing, i, data.size()), fields));
    }
    if (association == null) return d.item(s.id, owner, s.kind, ext);
    int ends = 0;
    for (var st : staged.values())
      if (association.equals(st.id)) ends = st.x.refs("memberEnd").size();
    var members = new ArrayList<Value>();
    for (int i = 0; i < Math.max(ends, byIndex.isEmpty() ? 0 : byIndex.lastKey() + 1); i++) {
      var member = byIndex.get(i);
      if (member == null) {
        var fields = new TreeMap<String, Value>();
        if (creation) fields.put("isReplaceAll", new Bool(false));
        if (destruction) fields.put("isDestroyDuplicates", new Bool(false));
        member = new Struct(UUID.nameUUIDFromBytes((s.id + "-end-" + i).getBytes()), fields);
      }
      members.add(member);
    }
    return d.ref("association", association)
        .value("endData", new Many(members))
        .item(s.id, owner, s.kind, ext);
  }

  /** The staged input pin an end data or qualifier value attribute names, or null. */
  private UUID pin(Staged s, X x, String attribute) {
    var target = single(x, attribute);
    var p = target == null ? null : staged.get(target);
    if (p != null && !p.dropped && Kinds.PINS.contains(p.kind)) return p.id;
    if (x.has(attribute))
      loss(s, "UNSUPPORTED_VALUE", attribute + " of an end data does not name a pin of the file");
    return null;
  }

  /** A sequence node's executable nodes, in document order. */
  private Value sequence(Staged s) {
    var out = new ArrayList<Value>();
    for (var child : s.x.children) {
      var c = staged.get(child);
      if (c != null && !c.dropped && Kinds.ACTIONS.contains(c.kind)) out.add(new Value.Ref(c.id));
    }
    return out.isEmpty() ? null : new Many(out);
  }

  /**
   * The region an expansion node is the input or output of: its own attribute (read generically),
   * else the region listing it.
   */
  private UUID region(Staged s, String own, String listing) {
    if (s.x.has(own) || s.x.id == null) return null;
    for (var st : staged.values())
      if (!st.dropped
          && "ExpansionRegion".equals(st.kind)
          && st.x.refs(listing).stream().anyMatch(r -> s.x.id.equals(r.idref()))) return st.id;
    return null;
  }

  /** The staged property, port or parameter a connector end attribute names, or null. */
  private UUID connectable(X end, String attribute) {
    var x = single(end, attribute);
    var target = x == null ? null : staged.get(x);
    return target == null
            || target.dropped
            || !Set.of("Property", "Port", "Parameter").contains(target.kind)
        ? null
        : target.id;
  }

  /**
   * A collaboration use: its collaboration and role bindings (dependencies from element to role).
   */
  private Item collaborationUse(Staged s, Draft d, Extensions ext) {
    var bindings = new ArrayList<Value>();
    var roleBindings = s.x.children("roleBinding");
    for (var b : roleBindings) {
      b.accounted = true;
      helpers.add(b);
      var element = connectable(b, "client");
      var role = connectable(b, "supplier");
      if (element == null || role == null) {
        loss(
            "PROPERTY_NOT_IMPORTED",
            b,
            "A role binding binds one connectable element of the file to one role");
        continue;
      }
      bindings.add(
          new Struct(
              memberId(b, List.of(), bindings.size(), roleBindings.size()),
              new TreeMap<>(
                  Map.of("element", new Value.Ref(element), "role", new Value.Ref(role)))));
    }
    var type = ref(s, "type", "type", true);
    if (type == null) return null;
    if (!bindings.isEmpty()) d.value("roleBindings", new Many(bindings));
    return d.ref("type", type).item(s.id, ownerId(s), s.kind, ext);
  }

  private Item transition(Staged s, Draft d, Extensions ext) {
    var x = s.x;
    var source = source(s, "source");
    var targetId = ref(s, "target", "target", true);
    // The guard (a protocol transition's precondition) and postcondition are owned rules imported
    // in their roles (partRole); one owned elsewhere is not.
    for (var attr : List.of("guard", "preCondition", "postCondition")) {
      var rule = single(x, attr);
      if (rule != null && rule.parent != x)
        loss(
            s,
            "PROPERTY_NOT_IMPORTED",
            "The " + attr + " is not one of the transition's owned rules");
    }
    var kind = x.attr("kind");
    if (kind != null && !TRANSITION_KINDS.contains(kind)) {
      loss(
          s,
          "INVALID_VALUE",
          "Transition kind " + kind + " is not supported; external was imported");
      kind = null;
    }
    if (kind != null) d.literal("kind", kind);
    return source == null || targetId == null
        ? null
        : d.ref("target", targetId).item(s.id, source, s.kind, ext);
  }

  private Item message(Staged s, Draft d, Extensions ext) {
    var x = s.x;
    var sort = "synchCall";
    var value = x.attr("messageSort");
    if (value != null) {
      if (MESSAGE_SORTS.contains(value)) sort = value;
      else
        loss(
            "INVALID_VALUE",
            x,
            "Message sort " + value + " is not supported; synchCall was imported");
    }
    // Each end is an occurrence on a lifeline, a gate, or missing (lost and found messages).
    var ends = new ArrayList<UUID>();
    for (var property : List.of("sendEvent", "receiveEvent")) {
      var event = single(x, property);
      x.refs(property);
      if (event == null) {
        ends.add(null);
        continue;
      }
      if ("Gate".equals(event.metaclass)) {
        var gate = staged.get(event);
        if (gate == null || gate.dropped) {
          loss("REFERENCE_NOT_IMPORTED", x, property + " names a gate that was not imported");
          return null;
        }
        ends.add(gate.id);
        continue;
      }
      var occurrence = occurrence(x, property);
      if (occurrence == null) {
        loss(
            "UNSUPPORTED_MESSAGE",
            x,
            property + " is not an occurrence or a gate; the message was not imported");
        return null;
      }
      occurrence.accounted = true;
      helpers.add(occurrence);
      occurrence.attr("message");
      occurrence.attr("event");
      var covered = occurrence.refs("covered");
      if (covered.isEmpty()) {
        loss("MISSING_VALUE", occurrence, "The occurrence covers no lifeline");
        return null;
      }
      var lifeline = resolve(s, property + ".covered", covered.getFirst(), Set.of("Lifeline"));
      if (lifeline == null) return null;
      ends.add(lifeline);
    }
    x.attr("messageKind");
    // Owned by its sending lifeline or gate; a found message by the interaction or operand
    // enclosing it, which is its XMI owner.
    return d.literal("messageSort", sort)
        .ref("enclosing", ownerId(s))
        .ref("receiver", ends.get(1))
        .item(s.id, ends.get(0) != null ? ends.get(0) : ownerId(s), s.kind, ext);
  }

  /**
   * A link: an instance specification classified by an association, whose two slots, defined by the
   * association's member ends, each hold one object (an {@code InstanceValue}). The first slot's
   * object is the source.
   */
  private Item link(Staged s, Draft d, Extensions ext) {
    var x = s.x;
    var association = ref(s, "classifier", "association", true);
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
          resolve(s, "slot.value.instance", refs.getFirst(), Set.of("InstanceSpecification"));
      if (object != null) objects.add(object);
    }
    if (association == null || slots.size() != 2 || objects.size() != 2) {
      loss(
          s,
          "UNSUPPORTED_LINK",
          "A link needs its association and two slots naming one object each; it was not imported");
      return null;
    }
    return d.ref("association", association)
        .ref("target", objects.get(1))
        .item(s.id, objects.get(0), s.kind, ext);
  }

  /** The owner an item will have: its staged owner, else its owner in the model. */
  private UUID ownerOf(UUID id) {
    for (var s : staged.values())
      if (id.equals(s.id)) return s.owner == null ? target.id() : s.owner.id;
    return model.item(id).map(Item::ownerId).orElse(null);
  }

  /**
   * The partitions a node or flow is in, other than swimlanes: those it names, else the one that
   * lists it among its nodes.
   */
  private Value partitions(Staged s) {
    var refs = s.x.refs("inPartition").stream().filter(r -> lane(r) == null).toList();
    var allowed = Set.of("ActivityPartition");
    var out = new ArrayList<Value>();
    for (var ref : refs) {
      var id = resolve(s, "inPartition", ref, allowed);
      if (id != null && !out.contains(new Value.Ref(id))) out.add(new Value.Ref(id));
    }
    if (refs.isEmpty()) {
      var partition = partitionOf.get(s.x);
      var p = partition == null || lanes.containsKey(partition) ? null : staged.get(partition);
      if (p != null && !p.dropped) out.add(new Value.Ref(p.id));
    }
    return out.isEmpty() ? null : new Many(out);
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
    return resolve(s, "represents", new Ref(represented.id, null), Kinds.LANE_KINDS);
  }

  /**
   * An extension from its {@code uml:Extension} element or, without one, the stereotype's base_
   * property: the metaclass its base property is typed by and whether its stereotype end is
   * required (lower bound 1). The name an export gives an unnamed extension is not kept.
   */
  private Item extension(Staged s, Draft d, Extensions ext) {
    var x = s.x;
    X base = null;
    boolean required = false;
    if ("Extension".equals(x.metaclass)) {
      for (var ref : x.refs("memberEnd")) {
        var end = ref.idref() == null ? null : doc.byId.get(ref.idref());
        if (end != null && "Property".equals(end.metaclass)) base = end;
      }
      for (var end : x.children("ownedEnd")) {
        end.accounted = true;
        helpers.add(end);
        for (var attribute : List.of("name", "type", "aggregation", "association"))
          end.attr(attribute);
        for (var bound : List.of("lowerValue", "upperValue"))
          for (var v : end.children(bound)) {
            v.accounted = true;
            if (bound.equals("lowerValue") && "1".equals(v.dom.getAttribute("value")))
              required = true;
          }
      }
    } else base = x;
    if (base == null) {
      loss(s, "MISSING_VALUE", "The extension names no metaclass; it was not imported");
      return null;
    }
    base.accounted = true;
    helpers.add(base);
    base.attr("association");
    var name = base.has("name") ? base.dom.getAttribute("name") : "";
    base.attr("name");
    var metaclass = name.startsWith("base_") ? name.substring(5) : name;
    for (var ref : base.refs("type"))
      if (ref.href() != null && ref.href().contains("#"))
        metaclass = ref.href().substring(ref.href().indexOf('#') + 1);
    for (var bound : List.of("lowerValue", "upperValue"))
      for (var v : base.children(bound)) v.accounted = true;
    var kind = extendedKind(metaclass);
    if (kind == null) {
      loss(
          s,
          "UNSUPPORTED_METACLASS",
          "The stereotype cannot extend " + metaclass + " in Architect");
      return null;
    }
    var stereotype = s.owner == null ? null : s.owner.x;
    var generated =
        stereotype == null
            ? null
            : Xmi.extensionName(Xmi.ncName(stereotype.dom.getAttribute("name")), metaclass);
    if (x == base || d.values.get("name") instanceof Text t && t.value().equals(generated))
      d.values.remove("name");
    return d.literal("metaclass", kind)
        .bool("isRequired", required)
        .literal("visibility", x == base ? "public" : visibility(x))
        .item(s.id, ownerId(s), s.kind, ext);
  }

  /** The kind a stereotype extending {@code metaclass} extends, or null. */
  private String extendedKind(String metaclass) {
    var literals =
        env.property(Uml.id("Extension"), "metaclass")
            .map(p -> p.type())
            .filter(ValueType.Enumeration.class::isInstance)
            .map(t -> ((ValueType.Enumeration) t).literals())
            .orElse(List.of());
    return literals.contains(metaclass) ? metaclass : null;
  }

  /** A stereotype's icons. */
  private Value icons(Staged s) {
    var icons = s.x.children("icon");
    if (icons.isEmpty()) return null;
    var existing = new ArrayList<UUID>();
    if (s.existing != null && s.existing.values().get("icons") instanceof Many m)
      for (var v : m.values()) if (v instanceof Struct st) existing.add(st.memberId());
    var members = new ArrayList<Value>();
    for (int i = 0; i < icons.size(); i++) {
      var icon = icons.get(i);
      icon.accounted = true;
      helpers.add(icon);
      var fields = new TreeMap<String, Value>();
      for (var key : List.of("content", "format", "location")) {
        var v = icon.attr(key);
        if (v != null && !v.isEmpty()) fields.put(key, new Text(v));
      }
      members.add(new Struct(memberId(icon, existing, i, icons.size()), fields));
    }
    return new Many(members);
  }

  private String applicationName(String name) {
    return architectDocument ? Xmi.ncName(name) : name;
  }

  /** A stable member ID for one tagged value of an application. */
  static UUID memberId(UUID application, UUID tag) {
    return UUID.nameUUIDFromBytes((application + "/" + tag).getBytes(StandardCharsets.UTF_8));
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
      if (kind(child).equals("Stereotype")
          && applicationName(label(child)).equals(stereotypeName)) {
        stereotype = child.id();
        for (var tag : childrenOf(child))
          if (kind(tag).equals("Property")) tags.putIfAbsent(applicationName(label(tag)), tag.id());
        break;
      }
    if (stereotype == null) {
      loss(
          "UNSUPPORTED_PROFILE",
          x,
          "Profile '"
              + label(profile)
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
        else if (baseX == null) base = nativeId(id).flatMap(model::item).map(Item::id).orElse(null);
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
    var s = new Staged(x, "StereotypeApplication");
    staged.put(x, s);
    Item found = null;
    if (x.id != null) {
      var byExternal = existing(x);
      found =
          !byExternal.isEmpty()
              ? byExternal.getFirst()
              : nativeId(x.id).flatMap(model::item).orElse(null);
      s.matchedByNativeId = byExternal.isEmpty() && found != null;
    }
    if (found != null
        && (!kind(found).equals("StereotypeApplication") || !claimed.add(found.id()))) {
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
    var members = new ArrayList<Value>();
    for (var e : values.entrySet()) {
      var fields = new TreeMap<String, Value>();
      fields.put("tag", new Value.Ref(e.getKey()));
      fields.put("value", new Text(e.getValue()));
      members.add(new Struct(memberId(s.id, e.getKey()), fields));
    }
    s.record =
        new Draft()
            .text("documentation", found == null ? "" : Uml.text(found, "documentation"))
            .ref("stereotype", stereotype)
            .value("values", members.isEmpty() ? null : new Many(members))
            .item(s.id, base, "StereotypeApplication", ext);
  }

  private Item profileFor(String namespace) {
    for (var s : staged.values())
      if (s.kind.equals("Profile") && s.record != null && !s.dropped) {
        var uri = s.x.dom.hasAttribute("URI") ? s.x.dom.getAttribute("URI") : null;
        if (namespace.equals(uri) || namespace.equals(Xmi.PROFILE_NS_PREFIX + s.x.id))
          return s.record;
      }
    var candidates =
        model.items().stream()
            .filter(e -> kind(e).equals("Profile"))
            .sorted(Comparator.comparing(Item::id))
            .toList();
    for (var e : candidates) {
      var identity = ExternalIds.of(e);
      var id = identity.map(ExternalIds.Identity::id).orElse(ExternalIds.nativeId(e.id()));
      var uri =
          identity
              .map(ExternalIds.Identity::uri)
              .orElse(
                  Uml.text(e, "uri").isEmpty() ? Xmi.PROFILE_NS_PREFIX + id : Uml.text(e, "uri"));
      if (namespace.equals(uri)) return e;
    }
    // UML's standard profile, of this or an earlier release, is the bundled library.
    if (UmlLibraries.isStandardProfile(namespace)) {
      var library = env.library(UmlLibraries.STANDARD).orElse(null);
      if (library != null) {
        var root = library.roots().getFirst().id();
        var present = model.item(root);
        if (present.isPresent()) return present.get();
        stageLibrary(library);
        for (var s : primitives) if (s.id.equals(root)) return s.record;
      }
    }
    return null;
  }

  private final Set<String> stagedLibraries = new HashSet<>();

  /**
   * Adds the items of a library the model does not hold yet to the import, under the model root, as
   * adding the library does: the file refers to a standard library element (ADR 0008 §6).
   */
  private void stageLibrary(dev.architect.profiles.Library library) {
    if (!stagedLibraries.add(library.id())) return;
    var root = model.item(model.modelId()).orElseThrow();
    for (var item : library.items()) {
      if (model.item(item.id()).isPresent()) continue;
      var record = item;
      if (item.ownerId() == null) {
        var roles = env.ownerRoles(root.stereotype(), item.stereotype());
        var role =
            env.defaultRole(root.stereotype(), item.stereotype()) != null || roles.isEmpty()
                ? null
                : roles.getFirst();
        record =
            new Item(
                item.id(),
                root.id(),
                role,
                null,
                item.stereotype(),
                item.values(),
                item.extensions());
      }
      var s = new Staged(null, kind(item));
      s.id = item.id();
      s.href = library.id();
      s.hrefName = Uml.text(item, "name");
      s.record = record;
      primitives.add(s);
    }
  }

  /** Children of an item as the plan would leave them: staged records, else the model's. */
  private List<Item> childrenOf(Item owner) {
    var out = new ArrayList<Item>();
    var seen = new HashSet<UUID>();
    for (var s : all())
      if (s.record != null && !s.dropped && owner.id().equals(s.record.ownerId())) {
        out.add(s.record);
        seen.add(s.id);
      }
    for (var e : model.children(owner.id())) if (seen.add(e.id())) out.add(e);
    out.sort(TREE_ORDER);
    return out;
  }

  /** Ordered members first by key, then the others by name, then by ID. */
  private static final Comparator<Item> TREE_ORDER =
      Comparator.<Item, Boolean>comparing(i -> i.order() == null)
          .thenComparing(i -> i.order() == null ? "" : i.order().value())
          .thenComparing(i -> Uml.text(i, "name"))
          .thenComparing(Item::id);

  // Order keys: XMI order, keeping existing keys when they already give it.

  /** The item among whose members an ordered item is ordered: its owner, a message's fragment. */
  private static UUID orderScope(Item item) {
    return kind(item).equals("Message") ? Uml.ref(item, "enclosing") : item.ownerId();
  }

  private void orders() {
    var groups = new LinkedHashMap<List<Object>, List<Staged>>();
    for (var s : staged.values())
      if (s.record != null && s.record.order() != null && !s.dropped)
        groups
            .computeIfAbsent(
                List.of(orderScope(s.record), Kinds.group(s.kind)), k -> new ArrayList<>())
            .add(s);
    var byScope = new HashMap<UUID, List<Item>>();
    for (var e : model.items())
      if (e.order() != null && ORDERED.contains(kind(e)))
        byScope.computeIfAbsent(orderScope(e), k -> new ArrayList<>()).add(e);
    for (var group : groups.values()) {
      group.sort(Comparator.comparingInt(s -> s.position));
      var scope = orderScope(group.getFirst().record);
      var kindGroup = Kinds.group(group.getFirst().kind);
      boolean keep = true;
      OrderKey previous = null;
      for (var s : group) {
        if (s.existing == null
            || s.existing.order() == null
            || !Objects.equals(orderScope(s.existing), scope)) {
          keep = false;
          break;
        }
        if (previous != null && previous.compareTo(s.existing.order()) >= 0) keep = false;
        previous = s.existing.order();
      }
      List<OrderKey> keys;
      if (keep) keys = group.stream().map(s -> s.existing.order()).toList();
      else {
        var mine = new HashSet<UUID>();
        for (var s : group) mine.add(s.id);
        OrderKey last = null;
        for (var e : byScope.getOrDefault(scope, List.of()))
          if (Kinds.group(kind(e)) == kindGroup && !mine.contains(e.id())) {
            var key = e.order();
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
        group.get(i).record = group.get(i).record.withOrder(keys.get(i));
    }
  }

  // Repair: leave out what cannot stand, until the result is structurally sound.

  /** A reference of an item: its property key, the member it is in (or null), and the target. */
  private record Reference(String key, UUID member, UUID target) {}

  private static List<Reference> references(Item item) {
    var out = new ArrayList<Reference>();
    item.values()
        .forEach(
            (key, value) -> {
              switch (value) {
                case Value.Ref r -> out.add(new Reference(key, null, r.target()));
                case Many m -> {
                  for (var v : m.values())
                    if (v instanceof Struct s)
                      for (var f : s.fields().values())
                        if (f instanceof Value.Ref r)
                          out.add(new Reference(key, s.memberId(), r.target()));
                }
                default -> {}
              }
            });
    return out;
  }

  /** {@code item} without one reference: an optional property cleared, or the member removed. */
  private Item without(Item item, Reference ref) {
    if (ref.member() == null) return item.with(ref.key(), null);
    var m = (Many) item.values().get(ref.key());
    var rest =
        m.values().stream()
            .filter(v -> !(v instanceof Struct s && s.memberId().equals(ref.member())))
            .toList();
    return item.with(ref.key(), rest.isEmpty() ? null : new Many(rest));
  }

  /**
   * True when a missing target may simply be cleared: an optional single reference, or a tagged
   * value whose tag definition is missing (the value is dropped). Other references are required.
   */
  private boolean optional(Item item, Reference ref) {
    var p = env.property(item.stereotype(), ref.key()).orElse(null);
    if (p == null) return false;
    if (ref.member() != null) return kind(item).equals("StereotypeApplication");
    return p.lower() == 0;
  }

  private void consistency() {
    boolean changed = true;
    while (changed) {
      changed = false;
      var present = new HashSet<UUID>();
      for (var e : model.items()) present.add(e.id());
      for (var s : all()) if (!s.dropped && s.record != null) present.add(s.id);
      for (var s : all()) {
        if (s.dropped || s.record == null) continue;
        if (s.existing == null && !present.contains(s.record.ownerId())) {
          drop(s, "its owner was not imported");
          changed = true;
          continue;
        }
        for (var ref : references(s.record)) {
          if (present.contains(ref.target())) continue;
          if (optional(s.record, ref)) {
            s.record = without(s.record, ref);
            loss(
                s,
                "REFERENCE_CLEARED",
                ref.key() + " named an element that was not imported; it was cleared");
          } else drop(s, ref.key() + " names an element that was not imported");
          changed = true;
          break;
        }
      }
    }
  }

  private List<Finding> validate() {
    var byId = new HashMap<UUID, Staged>();
    for (var s : all()) if (s.id != null) byId.put(s.id, s);
    var checks = env.capabilities().checks();
    for (int round = 0; round < 1000; round++) {
      var records = new ArrayList<Item>();
      for (var s : all())
        if (!s.dropped && s.record != null && !s.record.equals(s.existing)) records.add(s.record);
      diagramReader.prune(this::imported, Set.of());
      var views = diagramReader;
      if (records.isEmpty()
          && views.diagrams.isEmpty()
          && views.nodes.isEmpty()
          && views.edges.isEmpty()) return List.of();
      try {
        return new Editor(model, UUID::randomUUID, 1, checks)
            .preview(
                List.of(
                    new ImportItems(
                        "Import XMI", records, views.diagrams, views.nodes, views.edges)))
            .newFindings();
      } catch (CommandException e) {
        boolean progress = false;
        var viewIds = views.viewIds();
        for (var problem : e.problems()) {
          for (var id : problem.ids()) {
            var s = byId.get(id);
            if (s != null && !s.dropped && s.record != null && !s.record.equals(s.existing)) {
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
            if (viewIds.contains(id)) {
              var x = views.elementOf.get(id);
              report.add(
                  new Loss(
                      "VIEW_NOT_IMPORTED",
                      x == null ? null : x.id,
                      x == null ? null : x.what(),
                      "Not drawn: " + problem.code() + ": " + problem.message()));
              views.prune(this::imported, Set.of(id));
              progress = true;
              break;
            }
          }
          if (progress) break;
        }
        if (!progress) {
          for (var problem : e.problems())
            report.add(
                new Loss("IMPORT_REJECTED", null, null, problem.code() + ": " + problem.message()));
          for (var s : all()) s.dropped = true;
          views.prune(id -> false, Set.of());
          return List.of();
        }
        consistency();
      }
    }
    throw new IllegalStateException("Import validation did not converge");
  }

  /** True if the import keeps the staged item {@code id}, or the model has it. */
  private boolean imported(UUID id) {
    if (id == null) return false;
    for (var s : all()) if (id.equals(s.id)) return !s.dropped && s.record != null;
    return model.item(id).isPresent();
  }

  // Values.

  private String name(Staged s) {
    if (!Kinds.hasName(s.kind)) return null;
    var raw = s.x.attr("name");
    var name = raw == null ? "" : raw;
    var clean = name.replaceAll("[\\x00-\\x1f\\x7f]", " ");
    if (!clean.equals(name))
      loss(s, "NAME_CHANGED", "Control characters in the name were replaced by spaces");
    if (clean.isBlank()) {
      if (Kinds.requiresName(s.kind)
          && !(s.kind.equals("Parameter") && "return".equals(s.x.attr("direction")))) {
        var assigned = s.kind.equals("Property") ? "Attribute" : s.kind;
        loss(s, "NAME_ASSIGNED", "The element has no name; it was named '" + assigned + "'");
        return assigned;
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

  private String visibility(X x) {
    var value = x.attr("visibility");
    if (value == null) return "public";
    if (VISIBILITIES.contains(value)) return value;
    loss("INVALID_VALUE", x, "Visibility " + value + " is not supported; public was imported");
    return "public";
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

  /** A value specification: its type and its value, bodies or references. */
  private Item value(Staged s, Draft d, Extensions ext) {
    var x = s.x;
    d.ref("type", ref(s, "type", "type", false));
    switch (s.kind) {
      case "LiteralBoolean" -> d.bool("value", flag(x, "value"));
      case "LiteralInteger" -> {
        var text = x.attr("value");
        try {
          d.value("value", new Int(new java.math.BigInteger(text == null ? "0" : text.strip())));
        } catch (NumberFormatException e) {
          loss(s, "INVALID_VALUE", "Integer " + text + " is not a number; 0 was imported");
        }
      }
      case "LiteralReal" -> {
        var text = x.attr("value");
        try {
          var value = new java.math.BigDecimal(text == null ? "0" : text.strip());
          if (value.scale() < 0) value = value.setScale(0);
          d.value("value", new Decimal(value));
        } catch (NumberFormatException e) {
          loss(s, "INVALID_VALUE", "Real " + text + " is not a number; 0 was imported");
        }
      }
      case "LiteralString" -> d.textOrNull("value", x.attr("value"));
      case "LiteralUnlimitedNatural" -> {
        var text = x.attr("value");
        if (text != null && text.strip().equals("-1")) text = "*";
        if (text != null && UNLIMITED_NATURAL.matcher(text.strip()).matches())
          d.text("value", text.strip());
        else if (text != null)
          loss(s, "INVALID_VALUE", "Unlimited natural " + text + " is not valid; 0 was imported");
      }
      case "OpaqueExpression" -> {
        d.value("body", texts(x.texts("body")));
        d.value("language", texts(x.texts("language")));
        d.ref("behavior", ref(s, "behavior", "behavior", false));
      }
      case "InstanceValue" -> {
        var instance = ref(s, "instance", "instance", true);
        if (instance == null) return null;
        d.ref("instance", instance);
      }
      case "Expression", "StringExpression" -> d.text("symbol", x.attr("symbol"));
      case "Interval", "DurationInterval", "TimeInterval" -> {
        var min = ref(s, "min", "min", true);
        var max = ref(s, "max", "max", true);
        if (min == null || max == null) return null;
        d.ref("min", min).ref("max", max);
      }
      case "Duration", "TimeExpression" ->
          d.value("observation", refList(s, "observation", "observation"));
      default -> {}
    }
    return d.item(s.id, ownerId(s), s.kind, ext);
  }

  private static final java.util.regex.Pattern UNLIMITED_NATURAL =
      java.util.regex.Pattern.compile("\\*|0|[1-9][0-9]*");

  /** Texts as a list value; null when there are none. */
  private Value texts(List<String> texts) {
    if (texts.isEmpty()) return null;
    return new Many(texts.stream().map(t -> (Value) new Text(text(t))).toList());
  }

  private static String textOrNull(String s) {
    return s.isEmpty() ? null : s;
  }

  /** The items a multi-valued XMI reference names, as a list value; null when it names none. */
  private Value refList(Staged s, String property, String key) {
    var out = new ArrayList<Value>();
    for (var ref : s.x.refs(property)) {
      var id = resolve(s, property, ref, targets(s.kind, key));
      if (id != null) out.add(new Value.Ref(id));
    }
    return out.isEmpty() ? null : new Many(out);
  }

  /** Booleans written as child elements ({@code <firstEvent>true</firstEvent>}). */
  private Value booleans(Staged s, String property) {
    var out = new ArrayList<Value>();
    for (var text : s.x.texts(property)) {
      var t = text.strip();
      if (!t.equals("true") && !t.equals("false"))
        loss(s, "INVALID_VALUE", property + " " + t + " is not a boolean; false was imported");
      out.add(new Bool(t.equals("true")));
    }
    return out.isEmpty() ? null : new Many(out);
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
      if (root && String.join("\n\n", entry.getValue()).equals(Uml.text(target, "documentation")))
        continue;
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
    if (s.kind.equals("Association") || s.kind.equals("CommunicationPath")) {
      var refs = s.x.refs("memberEnd");
      if (refs.size() == 2 && refs.get(0).idref() != null && refs.get(1).idref() != null)
        ends = List.of(refs.get(0).idref(), refs.get(1).idref());
    }
    String uri = null;
    if (s.kind.equals("Profile") && s.x.has("URI")) {
      uri = s.x.dom.getAttribute("URI");
      if (uri.equals(Xmi.PROFILE_NS_PREFIX + s.x.id)) uri = null;
    }
    if (s.matchedByNativeId && s.x.uuid == null && uri == null) {
      boolean nativeEnds = true;
      if (ends != null) {
        if (s.existing != null
            && kind(s.existing).equals("Association")
            && s.existing.values().get("ends") instanceof Many m
            && m.values().size() == 2)
          nativeEnds =
              ends.equals(
                  List.of(
                      ExternalIds.nativeId(((Struct) m.values().get(0)).memberId()),
                      ExternalIds.nativeId(((Struct) m.values().get(1)).memberId())));
        else nativeEnds = ends.equals(List.of(s.x.id + "-source", s.x.id + "-target"));
      }
      if (nativeEnds) return null;
    }
    return new ExternalIds.Identity(
        s.x.id, s.x.uuid, ends, uri, nativeId(s.x.id).isPresent() ? null : source, null);
  }

  // References.

  /**
   * The source of a source-owned relationship (ADR 0009), named by {@code property}: an item the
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
    return resolve(s, property, refs.getFirst(), allowedOwners(s.kind));
  }

  /** The item an XMI property names; {@code key} is the profile property it is stored in. */
  private UUID ref(Staged s, String property, String key, boolean required) {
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
    return resolve(s, property, refs.getFirst(), targets(s.kind, key));
  }

  private UUID resolve(Staged s, String property, Ref ref, Set<String> allowed) {
    X targetX;
    if (ref.href() != null) {
      var href = ref.href();
      int hash = href.indexOf('#');
      var fragment = hash < 0 ? "" : href.substring(hash + 1);
      if (Xmi.STANDARD_PRIMITIVES.contains(fragment)
          && href.contains("PrimitiveTypes")
          && allowed.contains("PrimitiveType")) return primitive(fragment, href);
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
      var existing = nativeId(ref.idref()).flatMap(model::item);
      var matches = existingByExternalId.getOrDefault(new ScopedId(source, ref.idref()), List.of());
      if (existing.isEmpty() && !matches.isEmpty()) existing = Optional.of(matches.getFirst());
      if (existing.isPresent() && allowed.contains(kind(existing.get())))
        return existing.get().id();
      loss(
          s,
          "UNRESOLVED_REFERENCE",
          property + " names " + ref.idref() + ", which is neither in the file nor in the model");
      return null;
    }
    var t = staged.get(targetX);
    // A primitive type a tool declares in its extension under a standard UML name (Enterprise
    // Architect's EAJava_String) is the library's.
    if (t == null
        && targetX.inToolExtension
        && "PrimitiveType".equals(targetX.metaclass)
        && allowed.contains("PrimitiveType")) {
      var name = standardPrimitive(targetX.dom.getAttribute("name"));
      if (name != null) return primitive(name, Xmi.UML_NS + "/PrimitiveTypes.xmi#" + name);
    }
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
              + t.kind
              + " elements in Architect; allowed: "
              + allowed.stream().sorted().toList());
      return null;
    }
    return t.id;
  }

  /**
   * The UML primitive type a name stands for, ignoring case ({@code boolean}) and what follows the
   * name (Enterprise Architect's {@code String [0..1]}), or null.
   */
  private static String standardPrimitive(String name) {
    if (name == null) return null;
    var m = java.util.regex.Pattern.compile("^\\s*([A-Za-z]+)").matcher(name);
    if (!m.find()) return null;
    for (var p : Xmi.STANDARD_PRIMITIVES) if (p.equalsIgnoreCase(m.group(1))) return p;
    return null;
  }

  /** A UML standard primitive type: one imported before, one of that name, or a new one. */
  private UUID primitive(String name, String href) {
    for (var p : primitives) if (p.href.equals(href)) return p.id;
    var byExternal = existingByHref.getOrDefault(href, List.of());
    var existing = byExternal.stream().filter(e -> kind(e).equals("PrimitiveType")).findFirst();
    // A model without a primitive imported earlier refers to the bundled library's.
    var library = env.library(UmlLibraries.PRIMITIVES).orElse(null);
    if (existing.isEmpty() && library != null) {
      var type = UmlLibraries.find(library, "PrimitiveType", name, null);
      if (type.isPresent()) {
        if (model.item(type.get().id()).isEmpty()) stageLibrary(library);
        return type.get().id();
      }
    }
    if (existing.isEmpty()) {
      var named =
          model.items().stream()
              .filter(e -> kind(e).equals("PrimitiveType") && label(e).equals(name))
              .min(Comparator.comparing(Item::id));
      if (named.isPresent()) return named.get().id();
    }
    var p = new Staged(null, "PrimitiveType");
    p.href = href;
    p.hrefName = name;
    if (existing.isPresent() && claimed.add(existing.get().id())) {
      p.existing = existing.get();
      p.id = existing.get().id();
    } else p.id = newId();
    var base = p.existing == null ? Extensions.NONE : p.existing.extensions();
    p.record =
        draft(name, p.existing == null ? "" : Uml.text(p.existing, "documentation"))
            .literal("visibility", "public")
            .item(
                p.id,
                p.existing == null ? target.id() : p.existing.ownerId(),
                "PrimitiveType",
                ExternalIds.with(base, identity(p)));
    primitives.add(p);
    return p.id;
  }

  // Reporting.

  /** An item's name, or its kind for an unnamed one. */
  private static String label(Item item) {
    var name = Uml.text(item, "name");
    return name.isEmpty() ? kind(item) : name;
  }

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
