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

  /**
   * The items read, owners before what they own, the problems found, and notes: what was resolved
   * by a rule a reader should know about (a name several imports bring in).
   */
  public record Result(
      List<Item> items, List<Problem> problems, List<Problem> notes, Map<UUID, Span> spans) {
    public Result(List<Item> items, List<Problem> problems, List<Problem> notes) {
      this(items, problems, notes, Map.of());
    }

    public Result(List<Item> items, List<Problem> problems) {
      this(items, problems, List.of(), Map.of());
    }
  }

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

    /** Where the element was written; null for an implied item. */
    Span span;

    /** 0 prefix metadata, 1 cross feature, 2 specializations, 3 chains, 4 body members. */
    int category = 4;

    /**
     * The metadata annotations read so far: prefix ({@code #Security part p}) and unnamed body ones
     * ({@code part p { @Security; }}) share one sequence, so both forms key alike.
     */
    int metadata;

    int index;

    /**
     * A succession or transition written as a {@code then} shorthand: ordered before its target.
     */
    boolean shorthand;

    Item item(ProfileEnvironment env) {
      var v = new TreeMap<>(values);
      refs.forEach(
          (k, slots) -> {
            var targets = slots.stream().filter(s -> s.value != null).map(s -> s.value).toList();
            if (targets.isEmpty()) return;
            v.put(
                k,
                (SINGLE.contains(k)
                            || env.property(stereotype, k).map(p -> !p.many()).orElse(false))
                        && targets.size() == 1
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
  private final List<Problem> notes = new ArrayList<>();
  private final Set<String> keys = new HashSet<>();
  private String origin;
  private Dialect dialect;
  private Language language = Language.KERML;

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
    var kerml = Language.KERML;
    var language =
        new Language(
            kerml.name(),
            kerml.dialect(),
            kerml.kinds(),
            kerml.roles(),
            kerml.flags(),
            kerml.literals(),
            kerml.heads(),
            implicit);
    return read(env, language, context, sources, rootKey, ids);
  }

  /**
   * {@link #read(ProfileEnvironment, Implicit, ItemLookup, List, String, Function)} in a language.
   */
  public static Result read(
      ProfileEnvironment env,
      Language language,
      ItemLookup context,
      List<Source> sources,
      String rootKey,
      Function<String, UUID> ids) {
    return read(env, language, context, sources, rootKey, ids, null);
  }

  /**
   * {@link #read(ProfileEnvironment, Language, ItemLookup, List, String, Function)} as the members
   * of {@code owner}, an item of {@code context} that is not read: the items read are owned by it,
   * and their names resolve from it outward (a text view of a nested package).
   */
  public static Result read(
      ProfileEnvironment env,
      Language language,
      ItemLookup context,
      List<Source> sources,
      String rootKey,
      Function<String, UUID> ids,
      Item owner) {
    var r = new TextReader(env, language.implicit(), context, ids);
    r.language = language;
    Node scope = null;
    if (owner != null) {
      scope = new Node();
      scope.id = owner.id();
      scope.stereotype = owner.stereotype();
      scope.key = rootKey;
    }
    for (var source : sources) {
      r.origin = source.origin();
      r.dialect = source.dialect();
      r.members(scope, rootKey, source.root());
    }
    r.resolveAll();
    return r.result();
  }

  private Result result() {
    var items = new ArrayList<Item>();
    var spans = new HashMap<UUID, Span>();
    for (var n : nodes) {
      items.add(n.item(env));
      if (n.span != null && n.span != Span.NONE) spans.put(n.id, n.span);
    }
    return new Result(items, List.copyOf(problems), List.copyOf(notes), spans);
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
    var outerPrevious = previous;
    var outerName = previousName;
    previous = null;
    previousName = null;
    for (var e : body.members()) {
      int at = owner == null ? rootPosition++ : position++;
      if (language.dialect() == Dialect.SYSML && owner != null && shorthand(owner, ownerKey, e, at))
        continue;
      var before = nodes.size();
      element(owner, ownerKey, e, at);
      if (nodes.size() > before && isOccurrence(nodes.get(before))) {
        previous = nodes.get(before);
        previousName = null;
      }
    }
    previous = outerPrevious;
    previousName = outerName;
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

  private boolean isInterface(StereotypeId st) {
    for (var k : List.of("interface def", "interface")) {
      var i = language.kind(k);
      if (i != null && st != null && env.stereotype(st).isPresent() && env.isA(st, i)) return true;
    }
    return false;
  }

  private boolean isA(StereotypeId st, String kerml) {
    return env.stereotype(st).isPresent() && env.isA(st, s(kerml));
  }

  private void element(Node owner, String ownerKey, Element e, int position) {
    if (e.kind().startsWith("import") || e.kind().equals("expose")) {
      importElement(owner, ownerKey, e, position);
      return;
    }
    var kind = e.kind().replace(" all", "");
    String variantRole = null;
    if (kind.startsWith("variant ")) {
      // 'variant part x': a variant of the enclosing variation (SV2-11).
      kind = kind.substring("variant ".length());
      variantRole = "variants";
    }
    var stereotype = language.kind(kind);
    // 'action a accept s', 'action a send ...': the action is of the kind it embeds.
    if (stereotype != null && kind.endsWith("action"))
      for (var c : e.clauses())
        if (Set.of("accept", "send", "assign", "while", "loop", "for").contains(c.keyword())
            && language.kind(c.keyword()) != null) stereotype = language.kind(c.keyword());
    if (stereotype == null) {
      problem(e.span(), "'" + e.kind() + "' is not mapped to " + language.name() + " items");
      return;
    }
    if (kind.equals("package") && e.has("library")) stereotype = s("LibraryPackage");
    // 'snapshot t0 { … }', 'timeslice t { … }', 'individual a : C { … }': a portion of an
    // occurrence or an individual one (SysML 2.0 §8.2.2.8, PortionUsage and IndividualUsage).
    if (kind.isEmpty()
        && language.kind("occurrence") != null
        && e.modifiers().stream()
            .anyMatch(
                m ->
                    "snapshot".equals(m.keyword())
                        || "timeslice".equals(m.keyword())
                        || "individual".equals(m.keyword())))
      stereotype = language.kind("occurrence");
    // An interface's ends are port usages (SysML 2.0 §8.2.2.14: 'end p : ~FuelPort').
    if (kind.isEmpty() && e.has("end") && owner != null && isInterface(owner.stereotype))
      stereotype = language.kind("port");
    var name = e.id() == null ? null : e.id().name();
    Node n;
    if ((kind.equals("@") || kind.equals("metadata"))
        && e.id() == null
        && owner != null
        && ownerKey.equals(owner.key)) {
      // An unnamed annotation keys like a prefix one: the writer may give either form.
      n = aux(owner, "/meta#" + owner.metadata++, stereotype, 4);
      n.index = position;
    } else
      n =
          node(
              owner,
              ownerKey,
              name != null ? name : e.id() == null ? null : "<" + e.id().shortName() + ">",
              position,
              stereotype);
    n.role = variantRole != null ? variantRole : language.roles().get(kind);
    if (n.role == null && owner != null) n.role = generalRole(owner, stereotype);
    n.span = e.span();
    fill(n, e);
  }

  /**
   * The role an element of {@code stereotype} takes under {@code owner} when its phrase implies
   * none: null for the one default role, else, when it may be owned in several roles (a part under
   * a case: parts or actors) or by default in a role only its own phrase implies (a concern under a
   * requirement is not framed unless it says 'frame'), the kind's general role.
   */
  private String generalRole(Node owner, StereotypeId stereotype) {
    var roles = env.defaultRoles(owner.stereotype, stereotype);
    boolean special = roles.size() == 1 && language.roles().containsValue(roles.getFirst());
    if (roles.size() <= 1 && !special) return null;
    return env.ownerRoles(owner.stereotype, stereotype).stream()
        .filter(r -> !language.roles().containsValue(r))
        .filter(
            r -> !Set.of("members", "annotations", "chainFeatures").contains(r) || roles.size() > 1)
        .findFirst()
        .orElse(roles.getFirst());
  }

  /** The values, clauses and body of {@code e} on its item {@code n}. */
  private void fill(Node n, Element e) {
    var owner = n.owner;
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
    for (var m : e.modifiers()) {
      if (m.metadata() != null) {
        // The language's metadata kind: a SysML metadata usage, a KerML metadata feature.
        var kind = language.kind("@") != null ? language.kind("@") : s("MetadataFeature");
        var md = aux(n, "/meta#" + n.metadata++, kind, 0);
        md.role = generalRole(n, kind);
        pend(md, "types", m.metadata(), n.id, null);
        continue;
      }
      switch (m.keyword()) {
        case "library" -> {}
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
        default -> {
          var flagKey = language.flags().get(m.keyword());
          var literal = language.literals().get(m.keyword());
          if (flagKey != null) {
            // A derived flag (an attribute usage is always a reference) is not stored.
            if (env.property(n.stereotype, flagKey).map(p -> !p.derived()).orElse(false))
              flag(n, flagKey);
          } else if (literal != null)
            n.values.put(literal.getKey(), new Value.Literal(literal.getValue()));
          else
            problem(
                e.span(),
                "the modifier '"
                    + m.keyword()
                    + "' is not mapped to "
                    + language.name()
                    + " items");
        }
      }
    }
  }

  private static void flag(Node n, String key) {
    n.values.put(key, new Value.Bool(true));
  }

  private boolean feature(Node n) {
    return isA(n.stereotype, "Feature");
  }

  /** Clauses already read with the clause before them ('of ic : T': the ': T'). */
  private final Set<Clause> consumed = Collections.newSetFromMap(new IdentityHashMap<>());

  private void clause(Node n, Element e, Clause c, UUID ctx) {
    if (consumed.remove(c)) return;
    if (language.dialect() == Dialect.SYSML && sysmlClause(n, e, c, ctx)) return;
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
        var at = e.clauses().indexOf(c);
        var next = at >= 0 && at + 1 < e.clauses().size() ? e.clauses().get(at + 1) : null;
        if (isA(n.stereotype, "Flow")
            && next != null
            && next.keyword().equals(":")
            && c.args().size() == 1
            && c.args().getFirst() instanceof Name payload
            && payload.segments().size() == 1) {
          // 'of ignitionCmd : IgnitionCmd': a named payload with its types.
          n.values.put("payloadName", new Value.Text(payload.segments().getFirst()));
          refs(n, "payloadTypes", next, ctx, null);
          consumed.add(next);
        } else if (isA(n.stereotype, "Flow")) refs(n, "payloadTypes", c, ctx, null);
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
        var head = language.heads().get(e.kind());
        if (head != null) refs(n, head, c, ctx, null);
        else if (e.kind().equals("filter")) n.values.put("condition", text(c));
        else if (connector) ends(n, c, ctx);
        else if (isA(n.stereotype, "Dependency")) refs(n, "client", c, ctx, null);
        else if (isA(n.stereotype, "Relationship")) refs(n, specificKey(n), c, ctx, null);
        else problem(c.span(), "unexpected '" + e.kind() + "' target");
      }
      default -> problem(c.span(), "'" + k + "' is not mapped to KerML items");
    }
  }

  // ---- SysML statements
  // --------------------------------------------------------------------------

  /** The occurrence a {@code then} succeeds from, or the name {@code first x;} gave it. */
  private Node previous;

  private Expr previousName;

  private boolean isOccurrence(Node n) {
    return n.owner != null && isSysml(n, "OccurrenceUsage") && !isSysml(n, "TransitionUsage");
  }

  /**
   * SysML's target shorthands in a body (SysML 2.0 §8.2.2.17): {@code then X} (a succession from
   * the previous occurrence to X, which may be declared there), {@code first x;} (which only names
   * the occurrence the next {@code then} succeeds from), {@code if g then t;} and {@code accept s
   * then t;} (transitions from the previous occurrence). True when {@code e} was one.
   */
  private boolean shorthand(Node owner, String ownerKey, Element e, int at) {
    var kind = e.kind();
    if (kind.equals("first") && e.clause("then") == null && e.clauses().size() == 1) {
      previous = null;
      previousName = (Expr) endExpr(e.clauses().getFirst().args().getFirst());
      return true;
    }
    if (kind.equals("then") || kind.startsWith("then ")) {
      Expr targetName = null;
      Node target = null;
      if (kind.equals("then")) {
        var head = e.clauses().getFirst().args().getFirst();
        if (head instanceof Element inner) target = memberOf(owner, ownerKey, inner, at);
        else targetName = (Expr) endExpr(head);
      } else {
        var inner =
            new Element(
                e.span(),
                e.modifiers(),
                kind.substring("then ".length()),
                e.id(),
                e.clauses(),
                e.body(),
                e.text());
        target = memberOf(owner, ownerKey, inner, at);
      }
      var succession = shorthandNode(owner, ownerKey, at, "SuccessionAsUsage");
      if (target != null)
        succession.refs.computeIfAbsent("then", x -> new ArrayList<>()).add(fixed(target.id));
      else pend(succession, "then", targetName, owner.id, null);
      if (target != null) {
        previous = target;
        previousName = null;
      }
      return true;
    }
    boolean guarded = kind.equals("if") && e.clause("then") != null && e.clause("{") == null;
    boolean triggered = kind.equals("accept") && e.clause("then") != null;
    if (guarded || triggered) {
      var t = shorthandNode(owner, ownerKey, at, "TransitionUsage");
      if (guarded) {
        var guard = aux(t, "/guard", new StereotypeId(KermlProfile.NS, "BooleanExpression"), 1);
        guard.role = "guard";
        guard.values.put(
            "result",
            new Value.Text(expressionText((Expr) e.clauses().getFirst().args().getFirst())));
      } else {
        var trigger =
            new Element(
                e.span(),
                List.of(),
                "accept",
                null,
                e.clauses().stream()
                    .filter(c -> !Set.of("then", "if", "do").contains(c.keyword()))
                    .toList(),
                null,
                null);
        nested(t, "/trigger", trigger, "trigger");
        for (var c : e.clauses())
          if (c.keyword().equals("if") || c.keyword().equals("do")) clause(t, e, c, owner.id);
      }
      pend(t, "target", endExpr(e.clause("then").args().getFirst()), owner.id, null);
      return true;
    }
    return false;
  }

  /** A body member declared inside a shorthand; it becomes the previous occurrence. */
  private Node memberOf(Node owner, String ownerKey, Element e, int at) {
    var before = nodes.size();
    element(owner, ownerKey, e, at);
    return nodes.size() > before ? nodes.get(before) : null;
  }

  /** The succession or transition a shorthand implies, from the previous occurrence. */
  private Node shorthandNode(Node owner, String ownerKey, int at, String stereotype) {
    var n = new Node();
    n.owner = owner;
    n.stereotype = new StereotypeId(language.namespace(), stereotype);
    n.key = ownerKey + "#" + at + "/then";
    keys.add(n.key);
    n.id = ids.apply(n.key);
    n.index = at;
    n.shorthand = true;
    nodes.add(n);
    owner.children.add(n);
    flag(n, "isShorthand");
    var key = stereotype.equals("TransitionUsage") ? "source" : "first";
    if (previous != null)
      n.refs.computeIfAbsent(key, x -> new ArrayList<>()).add(fixed(previous.id));
    else if (previousName != null) pend(n, key, previousName, owner.id, null);
    else problem(Span.NONE, "a 'then' has no occurrence to succeed from");
    return n;
  }

  private boolean isSysml(Node n, String name) {
    return isA(n.stereotype, new StereotypeId(language.namespace(), name));
  }

  private boolean isA(StereotypeId st, StereotypeId general) {
    return env.stereotype(st).isPresent()
        && env.stereotype(general).isPresent()
        && env.isA(st, general);
  }

  /**
   * A statement nested in a clause of {@code owner}: an owned item in {@code role}, of the kind the
   * nested statement names, keyed by what it is for.
   */
  private Node nested(Node owner, String suffix, Element e, String role) {
    var kind = e.kind().isEmpty() ? null : e.kind();
    var stereotype = kind == null ? null : language.kind(kind);
    if (stereotype == null) {
      problem(e.span(), "'" + e.kind() + "' is not mapped to " + language.name() + " items");
      return null;
    }
    var n = aux(owner, suffix, stereotype, 1);
    n.role = role;
    fill(n, e);
    return n;
  }

  /** An action that only references what it does: {@code do providePower}. */
  private Node referencing(Node owner, String suffix, Expr target, String role, UUID ctx) {
    var n = aux(owner, suffix, new StereotypeId(language.namespace(), "ActionUsage"), 1);
    n.role = role;
    pend(n, "references", target, ctx, null);
    return n;
  }

  private String expressionText(Expr e) {
    return Printer.print(e, dialect);
  }

  /** The text of an element without its kind keyword: {@code cmd : Cmd via port}. */
  private String statementText(Element e) {
    var printed =
        Printer.print(
                new Body(
                    Span.NONE,
                    List.of(
                        new Element(
                            Span.NONE, List.of(), "accept", e.id(), e.clauses(), null, null)),
                    null),
                dialect)
            .strip();
    printed = printed.substring("accept".length()).strip();
    return printed.endsWith(";") ? printed.substring(0, printed.length() - 1) : printed;
  }

  /** Handles a SysML clause; false when the KerML mapping applies. */
  private boolean sysmlClause(Node n, Element e, Clause c, UUID ctx) {
    var k = c.keyword();
    var args = c.args();
    if (isSysml(n, "ActionUsage")
        && !isSysml(n, "TransitionUsage")
        && Set.of("accept", "send", "assign", "while", "loop", "for").contains(k)
        && args.getFirst() instanceof Element inner) {
      // 'action a accept s': the action is an accept action; the clauses are the action's own.
      for (var ic : inner.clauses()) clause(n, inner, ic, ctx);
      // The body after the embedded statement is the action's ('send es via p { in es; }').
      if (inner.body() != null) members(n, n.key, inner.body());
      return true;
    }
    if (isSysml(n, "SuccessionAsUsage") && (k.equals("first") || k.equals("then") || k.isEmpty())) {
      // Ends with a multiplicity or a name are connector ends; plain ones the first and then.
      if (args.stream().anyMatch(a -> a instanceof End) || !n.ends.isEmpty()) ends(n, c, ctx);
      else refs(n, k.equals("then") ? "then" : "first", c, ctx, null);
      return true;
    }
    if (isSysml(n, "TransitionUsage")) {
      switch (k) {
        case "", "first" -> refs(n, "source", c, ctx, null);
        case "then" -> refs(n, "target", c, ctx, null);
        case "accept" -> {
          if (args.getFirst() instanceof Element accept) nested(n, "/trigger", accept, "trigger");
        }
        case "if" -> {
          var guard = aux(n, "/guard", new StereotypeId(KermlProfile.NS, "BooleanExpression"), 1);
          guard.role = "guard";
          guard.values.put("result", new Value.Text(expressionText((Expr) args.getFirst())));
        }
        case "do" -> {
          if (args.getFirst() instanceof Element effect) nested(n, "/effect", effect, "effect");
          else referencing(n, "/effect", (Expr) args.getFirst(), "effect", ctx);
        }
        default -> {
          return false;
        }
      }
      return true;
    }
    if (isSysml(n, "AcceptActionUsage")) {
      switch (k) {
        case "" -> {
          if (args.getFirst() instanceof Element payload && payload.id() != null) {
            // A named payload is a parameter of its own (SysML: the accepted payload feature).
            var parameter =
                aux(n, "/payload", new StereotypeId(language.namespace(), "ReferenceUsage"), 1);
            parameter.role = "payloadParameter";
            fill(parameter, payload);
            return true;
          }
          var part = new Element(Span.NONE, List.of(), "accept", null, List.of(c), null, null);
          n.values.put("payload", new Value.Text(statementText(part)));
          return true;
        }
        case "at", "when", "after" -> {
          // The payload or change trigger is kept as text (SV2-06: resolved as an expression).
          var part = new Element(Span.NONE, List.of(), "accept", null, List.of(c), null, null);
          var text = statementText(part);
          var before = n.values.get("payload") instanceof Value.Text t ? t.value() + " " : "";
          n.values.put("payload", new Value.Text(before + text));
          return true;
        }
        case "via" -> {
          refs(n, "via", c, ctx, null);
          return true;
        }
        default -> {
          return false;
        }
      }
    }
    if (isSysml(n, "SendActionUsage")) {
      switch (k) {
        case "" -> n.values.put("payload", new Value.Text(expressionText((Expr) args.getFirst())));
        case "via" -> refs(n, "via", c, ctx, null);
        case "to" -> n.values.put("to", new Value.Text(expressionText(endExpr(args.getFirst()))));
        default -> {
          return false;
        }
      }
      return true;
    }
    if (isSysml(n, "AssignmentActionUsage") && k.equals(":=")) {
      n.values.put("assignedValue", new Value.Text(expressionText((Expr) args.getFirst())));
      return true;
    }
    if (isSysml(n, "IfActionUsage")) {
      switch (k) {
        case "" ->
            n.values.put("condition", new Value.Text(expressionText((Expr) args.getFirst())));
        case "{" -> bodyAction(n, "/then", (Body) args.getFirst(), "thenAction");
        case "else" -> {
          if (args.getFirst() instanceof Body b) bodyAction(n, "/else", b, "elseAction");
          else if (args.getFirst() instanceof Element nestedIf)
            nested(n, "/else", nestedIf, "elseAction");
        }
        case "then" -> refs(n, "references", c, ctx, null);
        default -> {
          return false;
        }
      }
      return true;
    }
    if (isSysml(n, "WhileLoopActionUsage")) {
      switch (k) {
        case "" ->
            n.values.put("condition", new Value.Text(expressionText((Expr) args.getFirst())));
        case "until" ->
            n.values.put("until", new Value.Text(expressionText((Expr) args.getFirst())));
        case "{" -> members(n, n.key, (Body) args.getFirst());
        default -> {
          return false;
        }
      }
      return true;
    }
    if (isSysml(n, "ForLoopActionUsage")) {
      switch (k) {
        case "" ->
            n.values.put("loopVariable", new Value.Text(statementText((Element) args.getFirst())));
        case "in" ->
            n.values.put("sequence", new Value.Text(expressionText((Expr) args.getFirst())));
        case "{" -> members(n, n.key, (Body) args.getFirst());
        default -> {
          return false;
        }
      }
      return true;
    }
    if (isSysml(n, "SatisfyRequirementUsage") && k.equals("by")) {
      // 'by' is a binding the satisfy usage owns: its names are the usage's.
      refs(n, "satisfyingFeature", c, n.id, null);
      return true;
    }
    if (k.equals("parallel")) {
      flag(n, "isParallel");
      return true;
    }
    if (isSysml(n, "ConnectorAsUsage")
        && (k.equals("connect") || k.equals("bind") || k.equals("allocate"))) {
      ends(n, c, ctx);
      return true;
    }
    return false;
  }

  private static Expr endExpr(Arg a) {
    return a instanceof End end ? end.target() : (Expr) a;
  }

  /** A body that is an action of its own: an if action's then and else parts. */
  private void bodyAction(Node owner, String suffix, Body body, String role) {
    var n = aux(owner, suffix, new StereotypeId(language.namespace(), "ActionUsage"), 1);
    n.role = role;
    members(n, n.key, body);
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
    if (key.equals("types")
        && e instanceof Op op
        && op.op().equals("~")
        && op.operands().size() == 1
        && n.stereotype != null
        && env.property(n.stereotype, "isConjugated").isPresent()) {
      // ': ~FuelPort' types a port usage by the conjugate of FuelPort (SysML ConjugatedPortTyping).
      n.values.put("isConjugated", new Value.Bool(true));
      e = op.operands().getFirst();
    }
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
    // A view's 'expose' is an import of what the view shows (SysML 2.0 §8.2.2.26.3).
    if (e.kind().equals("expose"))
      stereotype =
          new StereotypeId(
              language.namespace(), target.members() ? "NamespaceExpose" : "MembershipExpose");
    var n = node(owner, ownerKey, null, position, stereotype);
    n.span = e.span();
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
    for (var n : nodes) items.add(n.item(env));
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
              .thenComparing(
                  x ->
                      x.category == 4
                          ? String.format("%08d%s", x.index, x.shorthand ? "0" : "1")
                          : x.key));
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
    settle();
    assignOrders();
  }

  /**
   * Resolves every reference again against the complete model, until nothing changes: a name read
   * while some namespaces were incomplete then denotes what it denotes in the finished model, the
   * model a writer chooses names in, so text written from the items reads back to them.
   */
  private void settle() {
    for (int round = 0; round < 6; round++) {
      var lookup = ItemLookup.of(merge(snapshotItems()));
      var kerml = Kerml.reading(env, lookup, implicit, Set.of(), Set.of());
      var changes = new ArrayList<Runnable>();
      for (var p : pending) {
        var before = p.slots().stream().map(sl -> sl.value).toList();
        if (before.contains(null)) continue;
        var trial = new ArrayList<Slot>();
        for (int i = 0; i < p.slots().size(); i++) trial.add(new Slot());
        var probe =
            new Pending(
                p.origin(),
                p.span(),
                p.node(),
                p.property(),
                p.steps(),
                trial,
                p.context(),
                p.exclude());
        String outcome;
        try {
          outcome = resolve(kerml, probe, null);
        } catch (Kerml.Postponed x) {
          continue;
        }
        if (outcome != null) continue;
        var after = trial.stream().map(sl -> sl.value).toList();
        if (!after.equals(before))
          changes.add(
              () -> {
                for (int i = 0; i < after.size(); i++) p.slots().get(i).value = after.get(i);
              });
      }
      if (changes.isEmpty()) return;
      changes.forEach(Runnable::run);
    }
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
    if (p.property().equals("importedMembership") && p.steps().size() == 1) {
      var r = kerml.ignoring(self, () -> kerml.importTarget(p.steps().getFirst(), p.context()));
      if (!r.ok()) return r.problem();
      p.slots().getFirst().value = r.element();
      return null;
    }
    var first =
        kerml.ignoring(
            self,
            () ->
                Kerml.featureTarget(
                    kerml,
                    FEATURE_TARGETS.contains(p.property()) && p.steps().size() == 1,
                    p.steps().getFirst(),
                    p.context(),
                    p.exclude()));
    if (!first.ok() && first.candidates().isEmpty() && isA(p.node().stereotype, "CrossFeature"))
      first = crossTarget(kerml, p, first);
    if (!first.ok()) return first.problem();
    if (first.problem() != null) notes.add(new Problem(p.origin(), p.span(), first.problem()));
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
