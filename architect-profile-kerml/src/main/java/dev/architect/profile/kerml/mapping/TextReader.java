package dev.architect.profile.kerml.mapping;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.semantics.Implicit;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast.*;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;
import java.util.function.Function;

/**
 * Maps KerML textual notation to items (ADR 0018): each declaration, relationship statement, import
 * and comment becomes an item of the KerML profile, folded relationships become reference
 * properties, owned specializations become specialization items owned by their specific type, and
 * expressions are stored as their canonical text. References are resolved by {@link Kerml} after
 * every item exists: imports and generals first (they decide what names are visible), in passes
 * until nothing more resolves, so a name is never bound before the namespaces it may come from are
 * complete.
 *
 * <p>IDs come from {@code ids}, given an element's stable key: its owner's key and its name, or for
 * an unnamed element its owner's key and its position.
 */
public final class TextReader {
  /** A source text already parsed. */
  public record Source(String origin, Body root, Dialect dialect) {}

  /** A problem with a source: where, and what. */
  public record Problem(String origin, Span span, String message) {
    @Override
    public String toString() {
      return origin + "@" + (span == null ? "?" : span.start()) + ": " + message;
    }
  }

  /** The items read, owners before what they own, and the problems found. */
  public record Result(List<Item> items, List<Problem> problems) {}

  static final String NS = KermlProfile.NS;

  static StereotypeId s(String name) {
    return new StereotypeId(NS, name);
  }

  /** The KerML kind phrases and the stereotypes they create. */
  static final Map<String, String> KINDS =
      Map.ofEntries(
          Map.entry("namespace", "Namespace"),
          Map.entry("package", "Package"),
          Map.entry("type", "Type"),
          Map.entry("classifier", "Classifier"),
          Map.entry("datatype", "DataType"),
          Map.entry("class", "Class"),
          Map.entry("struct", "Structure"),
          Map.entry("assoc", "Association"),
          Map.entry("assoc struct", "AssociationStructure"),
          Map.entry("behavior", "Behavior"),
          Map.entry("interaction", "Interaction"),
          Map.entry("function", "Function"),
          Map.entry("predicate", "Predicate"),
          Map.entry("metaclass", "Metaclass"),
          Map.entry("", "Feature"),
          Map.entry("feature", "Feature"),
          Map.entry("step", "Step"),
          Map.entry("expr", "Expression"),
          Map.entry("bool", "BooleanExpression"),
          Map.entry("inv", "Invariant"),
          Map.entry("connector", "Connector"),
          Map.entry("binding", "BindingConnector"),
          Map.entry("succession", "Succession"),
          Map.entry("flow", "Flow"),
          Map.entry("succession flow", "SuccessionFlow"),
          Map.entry("multiplicity", "MultiplicityRange"),
          Map.entry("@", "MetadataFeature"),
          Map.entry("metadata", "MetadataFeature"),
          Map.entry("comment", "Comment"),
          Map.entry("doc", "Documentation"),
          Map.entry("rep", "TextualRepresentation"),
          Map.entry("language", "TextualRepresentation"),
          Map.entry("alias", "Membership"),
          Map.entry("dependency", "Dependency"),
          Map.entry("filter", "ElementFilter"),
          Map.entry("specialization", "Specialization"),
          Map.entry("subtype", "Specialization"),
          Map.entry("subclassifier", "Subclassification"),
          Map.entry("subset", "Subsetting"),
          Map.entry("redefinition", "Redefinition"),
          Map.entry("typing", "FeatureTyping"),
          Map.entry("disjoining", "Disjoining"),
          Map.entry("disjoint", "Disjoining"),
          Map.entry("conjugation", "Conjugation"),
          Map.entry("conjugate", "Conjugation"),
          Map.entry("inverting", "FeatureInverting"),
          Map.entry("inverse", "FeatureInverting"),
          Map.entry("featuring", "TypeFeaturing"));

  /** Reference properties whose targets decide what a type inherits. */
  static final Set<String> STRUCTURAL =
      Set.of(
          "types",
          "subsets",
          "redefines",
          "references",
          "conjugates",
          "chains",
          "general",
          "importedNamespace",
          "importedMembership");

  // ---- the items being built ------------------------------------------------------------------

  /** A reference being resolved, stored once resolved. */
  static final class Slot {
    UUID value;
  }

  /** A connector end being built. */
  record EndBuilder(UUID memberId, String name, String multiplicity, List<Slot> chain) {}

  static final class Node {
    UUID id;
    Node owner;
    String role;
    StereotypeId stereotype;
    final SortedMap<String, Value> values = new TreeMap<>();
    final Map<String, List<Slot>> refs = new LinkedHashMap<>();
    final List<EndBuilder> ends = new ArrayList<>();
    final List<Node> children = new ArrayList<>();
    String key;
    OrderKey order;

    /** 0 prefix metadata, 1 cross feature, 2 specializations, 3 chains, 4 body members. */
    int category = 4;

    int index;

    Item item() {
      var v = new TreeMap<>(values);
      refs.forEach(
          (k, slots) -> {
            var targets = slots.stream().filter(s -> s.value != null).map(s -> s.value).toList();
            if (targets.isEmpty()) return;
            v.put(
                k,
                SINGLE.contains(k) && targets.size() == 1
                    ? new Value.Ref(targets.getFirst())
                    : new Value.Many(targets.stream().map(t -> (Value) new Value.Ref(t)).toList()));
          });
      if (!ends.isEmpty()) {
        var list = new ArrayList<Value>();
        for (var e : ends) {
          var fields = new TreeMap<String, Value>();
          if (e.name() != null) fields.put("name", new Value.Text(e.name()));
          if (e.multiplicity() != null)
            fields.put("multiplicity", new Value.Text(e.multiplicity()));
          var chain =
              e.chain().stream()
                  .filter(s -> s.value != null)
                  .map(s -> (Value) new Value.Ref(s.value))
                  .toList();
          if (!chain.isEmpty()) fields.put("chain", new Value.Many(chain));
          list.add(new Value.Struct(e.memberId(), fields));
        }
        v.put("ends", new Value.Many(list));
      }
      return new Item(id, owner == null ? null : owner.id, role, order, stereotype, v, null);
    }
  }

  /** Feature relationships whose target may be a feature a general already redefined. */
  static final Set<String> FEATURE_TARGETS =
      Set.of("redefines", "subsets", "references", "crosses");

  /** Single-valued reference properties. */
  static final Set<String> SINGLE =
      Set.of(
          "references",
          "crosses",
          "conjugates",
          "general",
          "specific",
          "importedNamespace",
          "importedMembership",
          "memberElement",
          "conjugatedType",
          "originalType",
          "typeDisjoined",
          "disjoiningType",
          "featureInverted",
          "invertingFeature",
          "featureOfType",
          "featuringType");

  /** A pending resolution: a name or chain, where it is read, and what it decides. */
  record Pending(
      String origin,
      Span span,
      Node node,
      String property,
      List<List<String>> steps,
      List<Slot> slots,
      UUID context,
      UUID exclude) {
    boolean structural() {
      return STRUCTURAL.contains(property);
    }
  }

  private final ProfileEnvironment env;
  private final Implicit implicit;
  private final ItemLookup context;
  private final Function<String, UUID> ids;
  private final List<Node> nodes = new ArrayList<>();
  private final List<Pending> pending = new ArrayList<>();
  private final List<Problem> problems = new ArrayList<>();
  private final Set<String> keys = new HashSet<>();
  private String origin;
  private Dialect dialect;

  private TextReader(
      ProfileEnvironment env, Implicit implicit, ItemLookup context, Function<String, UUID> ids) {
    this.env = env;
    this.implicit = implicit;
    this.context = context;
    this.ids = ids;
  }

  /**
   * Reads {@code sources} as top-level items (each file's members are members of the global
   * namespace) keyed under {@code rootKey}; {@code context} holds the items they may refer to
   * besides each other (resident libraries are always seen).
   */
  public static Result read(
      ProfileEnvironment env,
      Implicit implicit,
      ItemLookup context,
      List<Source> sources,
      String rootKey,
      Function<String, UUID> ids) {
    var r = new TextReader(env, implicit, context, ids);
    for (var source : sources) {
      r.origin = source.origin();
      r.dialect = source.dialect();
      r.members(null, rootKey, source.root());
    }
    r.resolveAll();
    return r.result();
  }

  private Result result() {
    var items = new ArrayList<Item>();
    for (var n : nodes) items.add(n.item());
    return new Result(items, List.copyOf(problems));
  }

  private void problem(Pending p, String message) {
    problems.add(new Problem(p.origin(), p.span(), message));
  }

  private void problem(Span span, String message) {
    problems.add(new Problem(origin, span, message));
  }

  // ---- structure ------------------------------------------------------------------------------

  private int rootPosition;

  private void members(Node owner, String ownerKey, Body body) {
    int position = 0;
    for (var e : body.members())
      element(owner, ownerKey, e, owner == null ? rootPosition++ : position++);
    if (body.result() != null) {
      if (owner != null && env.property(owner.stereotype, "result").isPresent())
        owner.values.put("result", new Value.Text(Printer.print(body.result(), dialect)));
      else problem(body.result().span(), "a result expression is not allowed here");
    }
  }

  private Node node(Node owner, String ownerKey, String name, int position, StereotypeId st) {
    var n = new Node();
    n.owner = owner;
    n.stereotype = st;
    var key = ownerKey + (name != null ? "::" + name : "#" + position);
    if (!keys.add(key)) {
      key = ownerKey + "#" + position + (name == null ? "" : ":" + name);
      keys.add(key);
    }
    n.key = key;
    n.id = ids.apply(key);
    n.index = position;
    nodes.add(n);
    if (owner != null) owner.children.add(n);
    return n;
  }

  /**
   * An item that a clause or modifier of {@code owner} implies, keyed by what it is for rather than
   * by when it was read, so the order of clauses never changes an ID.
   */
  private Node aux(Node owner, String suffix, StereotypeId st, int category) {
    var n = new Node();
    n.owner = owner;
    n.stereotype = st;
    n.key = owner.key + suffix;
    keys.add(n.key);
    n.id = ids.apply(n.key);
    n.category = category;
    nodes.add(n);
    owner.children.add(n);
    return n;
  }

  private boolean isA(StereotypeId st, String kerml) {
    return env.stereotype(st).isPresent() && env.isA(st, s(kerml));
  }

  private void element(Node owner, String ownerKey, Element e, int position) {
    if (e.kind().startsWith("import")) {
      importElement(owner, ownerKey, e, position);
      return;
    }
    var kind = e.kind().replace(" all", "");
    var stereotypeName = KINDS.get(kind);
    if (stereotypeName == null) {
      problem(e.span(), "'" + e.kind() + "' is not KerML");
      return;
    }
    if (kind.equals("package") && e.has("library")) stereotypeName = "LibraryPackage";
    var name = e.id() == null ? null : e.id().name();
    var n =
        node(
            owner,
            ownerKey,
            name != null ? name : e.id() == null ? null : "<" + e.id().shortName() + ">",
            position,
            s(stereotypeName));
    if (e.id() != null) {
      if (e.id().name() != null) n.values.put("name", new Value.Text(e.id().name()));
      if (e.id().shortName() != null) n.values.put("shortName", new Value.Text(e.id().shortName()));
    }
    if (e.kind().endsWith(" all")) n.values.put("isSufficient", new Value.Bool(true));
    modifiers(n, e);
    if (e.text() != null) n.values.put("body", new Value.Text(String.join("\n", e.text())));
    var ctx = owner == null ? null : owner.id;
    // The end of a connector references a feature of the namespace that owns the connector.
    var endContext =
        owner != null && owner.owner != null && isA(owner.stereotype, "Connector") && e.has("end")
            ? owner.owner.id
            : null;
    for (var c : e.clauses())
      clause(
          n,
          e,
          c,
          endContext != null && (c.keyword().equals("::>") || c.keyword().equals("references"))
              ? endContext
              : ctx);
    if (e.body() != null) members(n, n.key, e.body());
  }

  private void modifiers(Node n, Element e) {
    int metadata = 0;
    for (var m : e.modifiers()) {
      if (m.metadata() != null) {
        var md = aux(n, "/meta#" + metadata++, s("MetadataFeature"), 0);
        pend(md, "types", m.metadata(), n.id, null);
        continue;
      }
      switch (m.keyword()) {
        case "private", "protected", "public" ->
            n.values.put("visibility", new Value.Literal(m.keyword()));
        case "abstract" -> flag(n, "isAbstract");
        case "composite" -> flag(n, "isComposite");
        case "portion" -> flag(n, "isPortion");
        case "derived" -> flag(n, "isDerived");
        case "var" -> flag(n, "isVariable");
        case "const" -> flag(n, "isConstant");
        case "return" -> flag(n, "isReturn");
        case "member" -> flag(n, "isNonFeatureMember");
        case "standard" -> flag(n, "isStandard");
        case "library" -> {}
        case "in", "out", "inout" -> n.values.put("direction", new Value.Literal(m.keyword()));
        case "end" -> {
          flag(n, "isEnd");
          if (m.cross() != null) {
            var cross = m.cross();
            var name = cross.id() == null ? null : cross.id().name();
            var c = aux(n, "/cross", s("CrossFeature"), 1);
            if (name != null) c.values.put("name", new Value.Text(name));
            for (var cl : cross.clauses())
              clause(c, cross, cl, n.owner == null ? null : n.owner.id);
          }
        }
        default -> problem(e.span(), "the modifier '" + m.keyword() + "' is not KerML");
      }
    }
  }

  private static void flag(Node n, String key) {
    n.values.put(key, new Value.Bool(true));
  }

  private boolean feature(Node n) {
    return isA(n.stereotype, "Feature");
  }

  private void clause(Node n, Element e, Clause c, UUID ctx) {
    var k = c.keyword();
    boolean connector = isA(n.stereotype, "Connector");
    switch (k) {
      case ":", "typed by" -> {
        if (feature(n)) refs(n, "types", c, ctx, null);
        else problem(c.span(), "only a feature is typed");
      }
      case ":>", "subsets", "specializes" -> {
        if (isA(n.stereotype, "Specialization")) {
          refs(n, "general", c, ctx, null);
        } else if (feature(n) && !k.equals("specializes")) refs(n, "subsets", c, ctx, n.id);
        else
          for (var a : c.args()) {
            var sp =
                aux(
                    n,
                    "/specializes#" + n.children.stream().filter(x -> x.category == 2).count(),
                    isA(n.stereotype, "Classifier") ? s("Subclassification") : s("Specialization"),
                    2);
            sp.refs.computeIfAbsent("specific", x -> new ArrayList<>()).add(fixed(n.id));
            pend(sp, "general", (Expr) a, ctx, n.id);
          }
      }
      case ":>>", "redefines" -> {
        if (isA(n.stereotype, "Specialization")) refs(n, "general", c, ctx, null);
        else refs(n, "redefines", c, ctx, n.id);
      }
      case "::>", "references" -> refs(n, "references", c, ctx, n.id);
      case "crosses", "=>" -> refs(n, "crosses", c, ctx, null);
      case "chains" -> refs(n, "chains", c, ctx, null);
      case "inverse of" -> refs(n, "inverseOf", c, ctx, null);
      case "featured by" -> refs(n, "featuredBy", c, ctx, null);
      case "conjugates", "~" ->
          refs(n, isA(n.stereotype, "Conjugation") ? "originalType" : "conjugates", c, ctx, null);
      case "disjoint from" -> refs(n, "disjointFrom", c, ctx, null);
      case "unions", "intersects", "differences" -> refs(n, k, c, ctx, null);
      case "about" -> refs(n, "about", c, ctx, null);
      case "for" -> refs(n, "memberElement", c, ctx, null);
      case "[" ->
          n.values.put(isA(n.stereotype, "MultiplicityRange") ? "range" : "multiplicity", text(c));
      case "ordered" -> flag(n, "isOrdered");
      case "nonunique" -> n.values.put("isUnique", new Value.Bool(false));
      case "locale" -> n.values.put("locale", literal(c));
      case "language" -> n.values.put("language", literal(c));
      case "=", ":=", "default", "default =", "default :=" -> {
        if (connector && k.equals("=")) {
          ends(n, c, ctx);
          return;
        }
        n.values.put("value", text(c));
        if (k.startsWith("default")) flag(n, "isDefault");
        if (k.endsWith(":=")) flag(n, "isInitial");
      }
      case "from", "to", "first", "then" -> {
        if (connector) ends(n, c, ctx);
        else if (isA(n.stereotype, "Dependency"))
          refs(n, k.equals("from") ? "client" : "supplier", c, ctx, null);
        else if (isA(n.stereotype, "Disjoining") && k.equals("from"))
          refs(n, "disjoiningType", c, ctx, null);
        else problem(c.span(), "'" + k + "' does not belong to a " + n.stereotype.name());
      }
      case "of" -> {
        if (isA(n.stereotype, "Flow")) refs(n, "payloadTypes", c, ctx, null);
        else if (connector) ends(n, c, ctx);
        else if (isA(n.stereotype, "FeatureInverting")) refs(n, "invertingFeature", c, ctx, null);
        else if (isA(n.stereotype, "TypeFeaturing")) refs(n, "featureOfType", c, ctx, null);
        else problem(c.span(), "'of' does not belong to a " + n.stereotype.name());
      }
      case "by" -> refs(n, "featuringType", c, ctx, null);
      case "subclassifier",
          "subtype",
          "subset",
          "redefinition",
          "typed",
          "conjugate",
          "disjoint",
          "inverse",
          "featuring" ->
          refs(n, specificKey(n), c, ctx, null);
      case "" -> {
        if (e.kind().equals("filter")) n.values.put("condition", text(c));
        else if (connector) ends(n, c, ctx);
        else if (isA(n.stereotype, "Dependency")) refs(n, "client", c, ctx, null);
        else if (isA(n.stereotype, "Relationship")) refs(n, specificKey(n), c, ctx, null);
        else problem(c.span(), "unexpected '" + e.kind() + "' target");
      }
      default -> problem(c.span(), "'" + k + "' is not mapped to KerML items");
    }
  }

  private String specificKey(Node n) {
    if (isA(n.stereotype, "Specialization")) return "specific";
    if (isA(n.stereotype, "Conjugation")) return "conjugatedType";
    if (isA(n.stereotype, "Disjoining")) return "typeDisjoined";
    if (isA(n.stereotype, "FeatureInverting")) return "featureInverted";
    return "featureOfType";
  }

  private Value text(Clause c) {
    return new Value.Text(Printer.print((Expr) c.args().getFirst(), dialect));
  }

  private Value literal(Clause c) {
    var a = c.args().getFirst();
    return new Value.Text(
        a instanceof Lit l && l.kind() == LitKind.STRING
            ? l.text()
            : Printer.print((Expr) a, dialect));
  }

  private static Slot fixed(UUID id) {
    var s = new Slot();
    s.value = id;
    return s;
  }

  private void refs(Node n, String key, Clause c, UUID ctx, UUID exclude) {
    for (var a : c.args()) {
      if (a instanceof Expr x) pend(n, key, x, ctx, exclude);
      else problem(c.span(), "expected a reference");
    }
  }

  /** The steps of a reference: one qualified name, or the names of a feature chain. */
  private List<List<String>> steps(Expr e) {
    return switch (e) {
      case Name nm -> new ArrayList<>(List.of(nm.segments()));
      case Op op when op.op().equals(".") && op.operands().size() == 2 -> {
        var left = steps(op.operands().get(0));
        if (left == null || !(op.operands().get(1) instanceof Name nm)) yield null;
        left.add(nm.segments());
        yield left;
      }
      default -> null;
    };
  }

  /** Adds a reference to {@code key}: a name, or a chain through an anonymous chain feature. */
  private void pend(Node n, String key, Expr e, UUID ctx, UUID exclude) {
    var steps = steps(e);
    if (steps == null) {
      problem(e.span(), "expected a name or a feature chain, not " + Printer.print(e, dialect));
      return;
    }
    var slot = new Slot();
    n.refs.computeIfAbsent(key, x -> new ArrayList<>()).add(slot);
    if (steps.size() == 1) {
      pending.add(new Pending(origin, e.span(), n, key, steps, List.of(slot), ctx, exclude));
      return;
    }
    var chain = aux(n, "/chain:" + key + "#" + (n.refs.get(key).size() - 1), s("ChainFeature"), 3);
    slot.value = chain.id;
    var slots = new ArrayList<Slot>();
    for (int i = 0; i < steps.size(); i++) slots.add(new Slot());
    chain.refs.put("chains", slots);
    pending.add(new Pending(origin, e.span(), chain, "chains", steps, slots, ctx, null));
  }

  private void ends(Node n, Clause c, UUID ctx) {
    for (var a : c.args()) {
      Expr target;
      String name = null, mult = null;
      if (a instanceof End end) {
        target = end.target();
        name = end.name();
        mult = end.multiplicity() == null ? null : Printer.print(end.multiplicity(), dialect);
      } else if (a instanceof Expr x) target = x;
      else {
        problem(c.span(), "expected a connector end");
        continue;
      }
      var steps = steps(target);
      if (steps == null) {
        problem(target.span(), "a connector end is a feature or a feature chain");
        continue;
      }
      var slots = new ArrayList<Slot>();
      for (int i = 0; i < steps.size(); i++) slots.add(new Slot());
      n.ends.add(new EndBuilder(StableIds.v5(n.id, "end" + n.ends.size()), name, mult, slots));
      pending.add(new Pending(origin, target.span(), n, "ends", steps, slots, ctx, null));
    }
  }

  private void importElement(Node owner, String ownerKey, Element e, int position) {
    var target =
        (dev.architect.profile.kerml.syntax.Ast.Import) e.clauses().getFirst().args().getFirst();
    var stereotype = target.members() ? s("NamespaceImport") : s("MembershipImport");
    var n = node(owner, ownerKey, null, position, stereotype);
    modifiers(n, e);
    if (target.recursive()) flag(n, "isRecursive");
    if (e.kind().endsWith("all")) flag(n, "isImportAll");
    if (!target.filters().isEmpty())
      n.values.put(
          "filters",
          new Value.Many(
              target.filters().stream()
                  .map(f -> (Value) new Value.Text(Printer.print(f, dialect)))
                  .toList()));
    pend(
        n,
        target.members() ? "importedNamespace" : "importedMembership",
        target.name(),
        owner == null ? null : owner.id,
        null);
    if (e.body() != null) members(n, n.key, e.body());
  }

  // ---- resolution -----------------------------------------------------------------------------

  private List<Item> snapshotItems() {
    assignOrders();
    var items = new ArrayList<Item>();
    for (var n : nodes) items.add(n.item());
    return items;
  }

  private void assignOrders() {
    var byOwner = new LinkedHashMap<Node, List<Node>>();
    var roots = new ArrayList<Node>();
    for (var n : nodes) {
      if (n.owner == null) roots.add(n);
      else byOwner.computeIfAbsent(n.owner, k -> new ArrayList<>()).add(n);
    }
    var keysFor = OrderKey.sequence(Math.max(1, roots.size()));
    for (int i = 0; i < roots.size(); i++) roots.get(i).order = keysFor.get(i);
    for (var e : byOwner.values()) {
      // Canonical order: what clauses imply first, then the body in its order.
      e.sort(
          Comparator.comparingInt((Node x) -> x.category)
              .thenComparing(x -> x.category == 4 ? String.format("%08d", x.index) : x.key));
      var seq = OrderKey.sequence(e.size());
      for (int i = 0; i < e.size(); i++) e.get(i).order = seq.get(i);
    }
  }

  /** What a pending reference decides the inheritance or imports of. */
  private UUID affected(Pending p) {
    if (p.property().equals("importedNamespace") || p.property().equals("importedMembership"))
      return p.node().owner == null ? null : p.node().owner.id;
    if (p.property().equals("general")) return p.node().owner == null ? null : p.node().owner.id;
    return p.node().id;
  }

  private void resolveAll() {
    var open = new ArrayList<>(pending);
    for (int pass = 0; !open.isEmpty(); pass++) {
      var unready = new HashSet<UUID>();
      var redefining = new HashSet<UUID>();
      for (var p : open) {
        if (p.structural()) unready.add(affected(p));
        if (p.property().equals("redefines")) redefining.add(p.node().id);
      }
      boolean last = pass > 200;
      if (last) {
        unready.clear();
        redefining.clear();
      }
      var lookup = ItemLookup.of(merge(snapshotItems()));
      var kerml = Kerml.reading(env, lookup, implicit, unready, redefining);
      var next = new ArrayList<Pending>();
      boolean progress = false;
      var order = new ArrayList<>(open);
      order.sort(Comparator.comparing(p -> !p.structural()));
      for (var p : order) {
        try {
          var outcome = resolve(kerml, p, affected(p));
          if (outcome == null) {
            progress = true;
            continue;
          }
          if (last) problem(p, outcome);
          else next.add(p);
        } catch (Kerml.Postponed x) {
          next.add(p);
        }
      }
      if (last) break;
      if (!progress) {
        // Nothing more resolves while some namespaces wait: resolve the rest without waiting.
        if (unready.isEmpty()) {
          for (var p : next) {
            var outcome = resolveQuietly(kerml, p);
            if (outcome != null) problem(p, outcome);
          }
          break;
        }
        var lenient = Kerml.reading(env, lookup, implicit, Set.of(), Set.of());
        var remaining = new ArrayList<Pending>();
        for (var p : next) {
          var outcome = resolveQuietly(lenient, p);
          if (outcome == null) progress = true;
          else remaining.add(p);
        }
        if (!progress) {
          for (var p : remaining) problem(p, resolveQuietly(lenient, p));
          break;
        }
        next = remaining;
      }
      open = next;
    }
    assignOrders();
  }

  private List<Item> merge(List<Item> own) {
    var all = new ArrayList<Item>(context.items());
    all.addAll(own);
    return all;
  }

  private String resolveQuietly(Kerml kerml, Pending p) {
    try {
      return resolve(kerml, p, null);
    } catch (Kerml.Postponed x) {
      return "could not be resolved";
    }
  }

  /**
   * A cross feature's names may also denote features of the other ends' types, which feature it
   * (KerML 1.0 cross features): the first of them that has the name.
   */
  private Kerml.Resolution crossTarget(Kerml kerml, Pending p, Kerml.Resolution failed) {
    var end = p.node().owner;
    var association = end == null ? null : end.owner;
    if (association == null) return failed;
    for (var other : association.children) {
      if (other == end || !(other.values.get("isEnd") instanceof Value.Bool b && b.value()))
        continue;
      // The other end inherits the features of its type (and of what it redefines).
      var r = kerml.member(other.id, p.steps().getFirst().getFirst(), null, null);
      if (r.ok()) return r;
    }
    return failed;
  }

  /** Resolves {@code p} into its slots; null when done, else the problem. */
  private String resolve(Kerml kerml, Pending p, UUID self) {
    var first =
        kerml.ignoring(
            self,
            () ->
                FEATURE_TARGETS.contains(p.property()) && p.steps().size() == 1
                    ? kerml.seeingRedefined(
                        () -> kerml.resolve(p.steps().getFirst(), p.context(), p.exclude()))
                    : kerml.resolve(p.steps().getFirst(), p.context(), p.exclude()));
    if (!first.ok() && first.candidates().isEmpty() && isA(p.node().stereotype, "CrossFeature"))
      first = crossTarget(kerml, p, first);
    if (!first.ok()) return first.problem();
    var found = new ArrayList<UUID>();
    found.add(first.element());
    var current = first.element();
    for (int i = 1; i < p.steps().size(); i++) {
      var step = p.steps().get(i);
      var r = kerml.member(current, step.getFirst(), p.context(), null);
      for (int j = 1; r.ok() && j < step.size(); j++)
        r = kerml.member(r.element(), step.get(j), p.context(), null);
      if (!r.ok()) return r.problem();
      current = r.element();
      found.add(current);
    }
    for (int i = 0; i < found.size(); i++) p.slots().get(i).value = found.get(i);
    return null;
  }
}
