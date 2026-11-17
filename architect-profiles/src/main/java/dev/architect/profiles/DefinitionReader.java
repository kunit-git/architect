package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.Severity;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Ids;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Reads one definition file into descriptors, strictly: every object accepts only the keys listed
 * in {@link #KEYS} (plus {@code $schema}), required keys must be present, and every problem is
 * reported with the file and the JSON pointer of the offending value, as {@code
 * <package>/<file>#<pointer>}. Reading never throws; a descriptor with problems is left out and the
 * problems make compilation fail. Local names are qualified with the package namespace.
 *
 * <p>The published JSON Schemas ({@code profile-definition-<version>.schema.json}) describe the
 * same shapes; {@code CompilerTest} keeps each in step with {@link #keys(int)}. A key of a newer
 * schema version in an older package is {@code UNKNOWN_KEY} (ADR 0019 §1).
 */
final class DefinitionReader {
  /** The keys each kind of definition object accepts in schema version 1. */
  static final Map<String, Set<String>> KEYS =
      Map.ofEntries(
          Map.entry(
              "manifest",
              Set.of(
                  "id",
                  "label",
                  "packageVersion",
                  "schemaVersion",
                  "baseline",
                  "license",
                  "description",
                  "defaultFill",
                  "dependencies",
                  "rootStereotype",
                  "capabilities",
                  "entryPoints",
                  "files")),
          Map.entry("dependency", Set.of("id", "version")),
          Map.entry("capability", Set.of("id", "version")),
          Map.entry("entryPoints", Set.of("diagrams")),
          Map.entry(
              "files",
              Set.of(
                  "stereotypes",
                  "diagrams",
                  "rules",
                  "notation",
                  "assets",
                  "examples",
                  "libraries")),
          Map.entry(
              "stereotype",
              Set.of(
                  "id",
                  "label",
                  "treeIcon",
                  "abstract",
                  "specializes",
                  "properties",
                  "contains",
                  "orderScope",
                  "roles",
                  "viewContent")),
          Map.entry(
              "property",
              Set.of(
                  "key",
                  "label",
                  "type",
                  "multiplicity",
                  "ordered",
                  "default",
                  "derived",
                  "derivation",
                  "hint",
                  "sequence")),
          Map.entry("enumType", Set.of("enum")),
          Map.entry("referenceType", Set.of("reference", "onDelete", "onCopy")),
          Map.entry("structureType", Set.of("structure", "identified", "fields")),
          Map.entry("containment", Set.of("role", "targets", "multiplicity")),
          Map.entry("orderScope", Set.of("reference")),
          Map.entry(
              "role", Set.of("id", "owner", "property", "ends", "endpoint", "ownerFirst", "min")),
          Map.entry(
              "diagram",
              Set.of(
                  "id",
                  "label",
                  "treeIcon",
                  "owners",
                  "presentations",
                  "palette",
                  "recipes",
                  "nesting",
                  "layout",
                  "frame",
                  "subject",
                  "kind",
                  "table",
                  "matrix",
                  "text")),
          Map.entry("frame", Set.of("kind")),
          Map.entry("textView", Set.of("notation")),
          Map.entry("subject", Set.of("stereotype", "presentation", "nameProperty")),
          Map.entry("table", Set.of("rowTypes", "recursive", "columns")),
          Map.entry("matrix", Set.of("rowTypes", "columnTypes", "relationships", "recursive")),
          Map.entry("column", Set.of("id", "label", "property", "related", "direction", "custom")),
          Map.entry("paletteGroup", Set.of("label", "tools")),
          Map.entry("tool", Set.of("id", "label", "recipe")),
          Map.entry("recipe", Set.of("id", "label", "inputs", "steps")),
          Map.entry("input", Set.of("id", "label", "targets", "context", "min", "max")),
          Map.entry(
              "createStep", Set.of("create", "as", "owner", "ownerRole", "set", "reuse", "match")),
          Map.entry("placeStep", Set.of("place", "presentation")),
          Map.entry("nesting", Set.of("parent", "child", "ownsChild", "sets", "boundary")),
          Map.entry(
              "nodeNotation",
              Set.of(
                  "id",
                  "for",
                  "kind",
                  "shape",
                  "symbol",
                  "symbolPlacement",
                  "size",
                  "minimumSize",
                  "style",
                  "text",
                  "compartments",
                  "variants",
                  "links",
                  "stubs",
                  "icon",
                  "accessibility")),
          Map.entry(
              "edgeNotation",
              Set.of(
                  "id",
                  "for",
                  "kind",
                  "source",
                  "target",
                  "line",
                  "sourceEnd",
                  "targetEnd",
                  "middle",
                  "hub",
                  "hubFill",
                  "hubSize",
                  "label",
                  "stroke",
                  "variants",
                  "memberEnds",
                  "accessibility")),
          Map.entry("size", Set.of("width", "height")),
          Map.entry("style", Set.of("fill", "stroke", "border")),
          Map.entry("text", Set.of("template", "style", "placement")),
          Map.entry(
              "compartment",
              Set.of("id", "label", "property", "children", "template", "hideEmpty")),
          Map.entry("nodeVariant", Set.of("when", "shape", "symbol", "style", "text")),
          Map.entry(
              "edgeVariant", Set.of("when", "line", "sourceEnd", "targetEnd", "middle", "label")),
          Map.entry("memberEnds", Set.of("label", "decorations", "of", "sourceMember")),
          Map.entry(
              "link",
              Set.of("property", "owner", "self", "to", "label", "line", "sourceEnd", "targetEnd")),
          Map.entry("endDecoration", Set.of("when", "at", "decoration")),
          Map.entry("library", Set.of("id", "label", "description", "items", "resident")),
          Map.entry("stub", Set.of("property", "end")),
          Map.entry(
              "constraint",
              Set.of(
                  "code",
                  "category",
                  "severity",
                  "targets",
                  "rule",
                  "capability",
                  "message",
                  "fields")));

  /** The keys each kind of definition object accepts in schema version 2. */
  static final Map<String, Set<String>> KEYS_2 = schema2();

  private static Map<String, Set<String>> schema2() {
    var keys = new HashMap<>(KEYS);
    var property = new HashSet<>(KEYS.get("property"));
    property.add("role");
    keys.put("property", Set.copyOf(property));
    var diagram = new HashSet<>(KEYS.get("diagram"));
    diagram.add("inherits");
    keys.put("diagram", Set.copyOf(diagram));
    keys.put(
        "diagramExtension", Set.of("extend", "presentations", "palette", "recipes", "nesting"));
    var constraint = new HashSet<>(KEYS.get("constraint"));
    constraint.addAll(Set.of("scope", "modelRule"));
    keys.put("constraint", Set.copyOf(constraint));
    keys.put("modelRule", Set.of("uniqueBy", "within"));
    return Map.copyOf(keys);
  }

  /** The keys each kind of definition object accepts in {@code schemaVersion}. */
  static Map<String, Set<String>> keys(int schemaVersion) {
    return schemaVersion >= 2 ? KEYS_2 : KEYS;
  }

  /**
   * What a diagram file defines: a diagram type, possibly inheriting from {@code inherits}, or an
   * extension of a dependency's diagram type (ADR 0019 §2).
   */
  sealed interface DiagramDefinition {
    String source();

    /** A diagram type; {@code inherits} is its base type or null. */
    record Declared(DiagramType type, DiagramTypeId inherits) implements DiagramDefinition {
      @Override
      public String source() {
        return type.source();
      }
    }

    /**
     * Contributions to the diagram type {@code contribution.id()}: its presentations, palette,
     * recipes and nesting; nothing else is set.
     */
    record Extension(DiagramType contribution) implements DiagramDefinition {
      @Override
      public String source() {
        return contribution.source();
      }
    }
  }

  /** Operators of the rule language and the keys each accepts besides the operator. */
  static final Map<String, Set<String>> OPERATORS =
      Map.ofEntries(
          Map.entry("var", Set.of()),
          Map.entry("prop", Set.of("of")),
          Map.entry("follow", Set.of("of")),
          Map.entry("referrers", Set.of("of")),
          Map.entry("owner", Set.of()),
          Map.entry("ancestors", Set.of()),
          Map.entry("children", Set.of("role")),
          Map.entry("items", Set.of()),
          Map.entry("isA", Set.of("of")),
          Map.entry("count", Set.of()),
          Map.entry("length", Set.of()),
          Map.entry("unique", Set.of()),
          Map.entry("present", Set.of()),
          Map.entry("contains", Set.of()),
          Map.entry("eq", Set.of()),
          Map.entry("ne", Set.of()),
          Map.entry("lt", Set.of()),
          Map.entry("le", Set.of()),
          Map.entry("gt", Set.of()),
          Map.entry("ge", Set.of()),
          Map.entry("and", Set.of()),
          Map.entry("or", Set.of()),
          Map.entry("not", Set.of()),
          Map.entry("implies", Set.of()),
          Map.entry("select", Set.of("as", "where")),
          Map.entry("all", Set.of("as", "satisfies")),
          Map.entry("any", Set.of("as", "satisfies")),
          Map.entry("closure", Set.of("as", "step")));

  /** The operators of schema version 2: those of 1 and the operators of ADR 0019 §5. */
  static final Map<String, Set<String>> OPERATORS_2 = operators2();

  private static Map<String, Set<String>> operators2() {
    var ops = new HashMap<>(OPERATORS);
    ops.put("concat", Set.of());
    ops.put("join", Set.of("with"));
    ops.put("reverse", Set.of());
    ops.put("first", Set.of());
    ops.put("if", Set.of("then", "else"));
    ops.put("add", Set.of());
    ops.put("sub", Set.of());
    ops.put("mul", Set.of());
    return Map.copyOf(ops);
  }

  /** The rule-language operators of {@code schemaVersion} and the keys each accepts. */
  static Map<String, Set<String>> operators(int schemaVersion) {
    return schemaVersion >= 2 ? OPERATORS_2 : OPERATORS;
  }

  /** Rules larger than this many expression nodes are rejected (RULE_TOO_COMPLEX). */
  static final int MAX_RULE_NODES = 512;

  private static final Pattern MULTIPLICITY =
      Pattern.compile("\\*|(\\d{1,6})(?:\\.\\.(\\d{1,6}|\\*))?");
  private static final Pattern COLOUR = Pattern.compile("#[0-9a-f]{6}");
  private static final Set<String> HINTS = Set.of("multiline");
  private static final Expr SELF = new Expr.Var("self");

  private final String namespace;
  private final String file;
  private final List<Diagnostic> problems;
  private final int schemaVersion;
  private int ruleNodes;

  /**
   * @param namespace the package namespace local names are qualified with
   * @param file the reported location of the file, {@code <package>/<path>}
   * @param schemaVersion the package's schema version, which decides the accepted keys
   */
  DefinitionReader(String namespace, String file, List<Diagnostic> problems, int schemaVersion) {
    this.namespace = namespace;
    this.file = file;
    this.problems = problems;
    this.schemaVersion = schemaVersion;
  }

  DefinitionReader(String namespace, String file, List<Diagnostic> problems) {
    this(namespace, file, problems, 1);
  }

  // ---------------------------------------------------------------- manifest

  /** Reads a manifest; its namespace is its own {@code id}, so the reader's namespace is unused. */
  static ProfileManifest manifest(JsonValue json, String file, List<Diagnostic> problems) {
    var before = errorCount(problems);
    var probe = new DefinitionReader("invalid.invalid", file, problems);
    if (!(json instanceof JsonObject raw)) {
      probe.error("INVALID_DEFINITION", "", "expected an object");
      return null;
    }
    if (!(raw.members().get("id") instanceof JsonString idJson)) {
      probe.error("MISSING_KEY", "/id", "id is required and is a string");
      return null;
    }
    var id = idJson.value();
    if (!Ids.NAMESPACE.matcher(id).matches()) {
      probe.error("INVALID_ID", "/id", "a profile ID is a lowercase reverse-DNS name: " + id);
      return null;
    }
    var r = new DefinitionReader(id, file, problems);
    var o = r.object(json, "", "manifest");
    var label = o.string("label", true);
    var version = r.version(o.get("packageVersion"), "/packageVersion");
    var schema = o.integer("schemaVersion", true);
    var license = o.string("license", true);
    var dependencies = new ArrayList<ProfileManifest.Dependency>();
    for (var d : o.list("dependencies")) {
      var dep = r.object(d.json(), d.pointer(), "dependency");
      if (dep == null) continue;
      var depId = dep.string("id", true);
      var depVersion = r.version(dep.get("version"), d.pointer() + "/version");
      if (depId != null && !Ids.NAMESPACE.matcher(depId).matches())
        r.error("INVALID_ID", d.pointer() + "/id", "not a profile ID: " + depId);
      else if (depId != null && depVersion != null)
        dependencies.add(new ProfileManifest.Dependency(new ProfileId(depId), depVersion));
    }
    var capabilities = new ArrayList<ProfileManifest.CapabilityRef>();
    for (var c : o.list("capabilities")) {
      var cap = r.object(c.json(), c.pointer(), "capability");
      if (cap == null) continue;
      var capId = cap.string("id", true);
      var capVersion = cap.integer("version", true);
      if (capId != null && capVersion != null)
        capabilities.add(new ProfileManifest.CapabilityRef(capId, capVersion));
    }
    var entryDiagrams = new ArrayList<DiagramTypeId>();
    var entry = o.get("entryPoints");
    if (entry != null) {
      var e = r.object(entry, "/entryPoints", "entryPoints");
      if (e != null)
        for (var d : e.list("diagrams")) {
          var name = r.text(d);
          if (name != null)
            r.qualified(name, d.pointer(), Ids.NAME, "diagram type")
                .ifPresent(q -> entryDiagrams.add(DiagramTypeId.parse(q)));
        }
    }
    var root = o.string("rootStereotype", true);
    StereotypeId rootId = root == null ? null : r.stereotypeId(root, "/rootStereotype");
    var files = r.files(o.get("files"));
    var defaultFill = r.colour(o, "defaultFill");
    if (errorCount(problems) > before
        || label == null
        || version == null
        || schema == null
        || license == null
        || rootId == null
        || files == null) return null;
    return new ProfileManifest(
        new ProfileId(id),
        label,
        version,
        schema,
        o.string("baseline", false),
        license,
        o.string("description", false),
        dependencies,
        rootId,
        capabilities,
        entryDiagrams,
        files,
        defaultFill);
  }

  private ProfileManifest.Files files(JsonValue json) {
    if (json == null) {
      error("MISSING_KEY", "/files", "files is required");
      return null;
    }
    var o = object(json, "/files", "files");
    if (o == null) return null;
    Function<String, List<String>> paths =
        key -> {
          var list = new ArrayList<String>();
          for (var p : o.list(key)) {
            var path = text(p);
            if (path != null) list.add(path);
          }
          return list;
        };
    return new ProfileManifest.Files(
        paths.apply("stereotypes"),
        paths.apply("diagrams"),
        paths.apply("rules"),
        paths.apply("notation"),
        paths.apply("assets"),
        paths.apply("examples"),
        paths.apply("libraries"));
  }

  private Version version(JsonValue json, String pointer) {
    if (json == null) {
      error(
          "MISSING_KEY", pointer, pointer.substring(pointer.lastIndexOf('/') + 1) + " is required");
      return null;
    }
    var text = text(new At(json, pointer));
    if (text == null) return null;
    try {
      return Version.parse(text);
    } catch (IllegalArgumentException e) {
      error("INVALID_VERSION", pointer, e.getMessage());
      return null;
    }
  }

  private String treeIcon(Obj o) {
    var icon = o.string("treeIcon", false);
    if (icon != null && (icon.isBlank() || icon.codePointCount(0, icon.length()) > 3))
      error("INVALID_DEFINITION", "/treeIcon", "expected one to three visible characters");
    return icon;
  }

  // ---------------------------------------------------------------- stereotypes

  Stereotype stereotype(JsonValue json) {
    var before = errorCount(problems);
    var o = object(json, "", "stereotype");
    if (o == null) return null;
    var idText = o.string("id", true);
    var label = o.string("label", true);
    var treeIcon = treeIcon(o);
    var id = idText == null ? null : stereotypeId(idText, "/id");
    var specializes = new ArrayList<StereotypeId>();
    for (var s : o.list("specializes")) {
      var name = text(s);
      var parent = name == null ? null : stereotypeId(name, s.pointer());
      if (parent != null) specializes.add(parent);
    }
    var properties = new ArrayList<PropertyDescriptor>();
    for (var p : o.list("properties")) {
      var property = property(p.json(), p.pointer());
      if (property != null) properties.add(property);
    }
    var contains = new ArrayList<Containment>();
    for (var c : o.list("contains")) {
      var co = object(c.json(), c.pointer(), "containment");
      if (co == null) continue;
      var role = co.string("role", true);
      if (role != null && !Ids.KEY.matcher(role).matches())
        error("INVALID_ID", c.pointer() + "/role", "not a role key: " + role);
      var targets = stereotypes(co, "targets", true);
      var bounds = multiplicity(co, c.pointer(), 0, -1);
      if (role != null) contains.add(new Containment(role, targets, bounds[0], bounds[1]));
    }
    OrderScope scope = null;
    var scopeJson = o.get("orderScope");
    if (scopeJson instanceof JsonString s)
      switch (s.value()) {
        case "owner" -> scope = new OrderScope.ByOwner();
        case "ownerRole" -> scope = new OrderScope.ByOwnerRole();
        default ->
            error("INVALID_DEFINITION", "/orderScope", "expected owner, ownerRole or {reference}");
      }
    else if (scopeJson != null) {
      var so = object(scopeJson, "/orderScope", "orderScope");
      if (so != null) {
        var key = so.string("reference", true);
        if (key != null) scope = new OrderScope.ByReference(key);
      }
    }
    var roles = new ArrayList<Role>();
    for (var r : o.list("roles")) {
      var role = role(r.json(), r.pointer());
      if (role != null) roles.add(role);
    }
    var viewContent = o.string("viewContent", false);
    if (viewContent != null && !Ids.KEY.matcher(viewContent).matches())
      error("INVALID_ID", "/viewContent", "not a property key: " + viewContent);
    if (errorCount(problems) > before || id == null || label == null) return null;
    return new Stereotype(
        id,
        label,
        treeIcon,
        o.bool("abstract"),
        specializes,
        properties,
        contains,
        scope,
        roles,
        viewContent,
        file);
  }

  /**
   * The {@code multiplicity} of {@code o} as {lower, upper} (upper -1 for {@code *}; a bare {@code
   * *} is {@code 0..*}), or the defaults when it is absent or invalid.
   */
  private int[] multiplicity(Obj o, String pointer, int lower, int upper) {
    var multiplicity = o.string("multiplicity", false);
    if (multiplicity == null) return new int[] {lower, upper};
    var m = MULTIPLICITY.matcher(multiplicity);
    if (!m.matches()) {
      error("INVALID_MULTIPLICITY", pointer + "/multiplicity", "expected n, n..m, n..* or *");
      return new int[] {lower, upper};
    }
    if (m.group(1) == null) return new int[] {0, -1};
    int low = Integer.parseInt(m.group(1));
    int high =
        m.group(2) == null ? low : m.group(2).equals("*") ? -1 : Integer.parseInt(m.group(2));
    if (high != -1 && high < Math.max(low, 1)) {
      error("INVALID_MULTIPLICITY", pointer + "/multiplicity", multiplicity + " is empty");
      return new int[] {lower, upper};
    }
    return new int[] {low, high};
  }

  private PropertyDescriptor property(JsonValue json, String pointer) {
    var before = errorCount(problems);
    var o = object(json, pointer, "property");
    if (o == null) return null;
    var key = o.string("key", true);
    if (key != null && !Ids.KEY.matcher(key).matches())
      error(
          "INVALID_ID", pointer + "/key", "a property key starts with a lowercase letter: " + key);
    var label = o.string("label", true);
    var typeJson = o.get("type");
    ValueType type = null;
    if (typeJson == null) error("MISSING_KEY", pointer + "/type", "type is required");
    else type = type(typeJson, pointer + "/type");
    var bounds = multiplicity(o, pointer, 0, 1);
    int lower = bounds[0], upper = bounds[1];
    var hint = o.string("hint", false);
    if (hint != null && !HINTS.contains(hint))
      warning("UNKNOWN_EDITOR_HINT", pointer + "/hint", "ignored editor hint " + hint);
    var derived = o.bool("derived");
    var derivation = derivation(o.get("derivation"), pointer + "/derivation");
    if (derivation != null && !derived)
      error("INVALID_DEFINITION", pointer + "/derivation", "only a derived property has one");
    var sequence = o.string("sequence", false);
    if (sequence != null) {
      if (!Sequences.validFormat(sequence))
        error(
            "INVALID_DEFINITION",
            pointer + "/sequence",
            "a sequence has exactly one {n}, with no other braces: " + sequence);
      else if (derived || upper != 1 || type != ValueType.Primitive.TEXT)
        error(
            "INVALID_DEFINITION",
            pointer + "/sequence",
            "only a stored, single-valued text property has a sequence");
      else if (o.get("default") != null)
        error(
            "INVALID_DEFINITION",
            pointer + "/sequence",
            "a property with a sequence has no default");
    }
    PropertyRole role = null;
    var roleName = schemaVersion >= 2 ? o.string("role", false) : null;
    if (roleName != null) {
      role = PropertyRole.parse(roleName).orElse(null);
      if (role == null)
        error("INVALID_DEFINITION", pointer + "/role", "expected name, label or documentation");
      else if (upper != 1 || type != ValueType.Primitive.TEXT)
        error(
            "INVALID_DEFINITION",
            pointer + "/role",
            "a " + roleName + " is a single-valued text property");
      else if (role == PropertyRole.NAME && derived)
        error("INVALID_DEFINITION", pointer + "/role", "a name is stored, not derived");
    }
    var ordered = o.get("ordered") == null ? upper != 1 : o.bool("ordered");
    if (ordered && upper == 1)
      error("INVALID_DEFINITION", pointer + "/ordered", "a single-valued property is not ordered");
    if (errorCount(problems) > before || key == null || label == null || type == null) return null;
    Value defaultValue = null;
    var def = o.get("default");
    if (def != null) {
      if (derived) error("INVALID_DEFAULT", pointer + "/default", "a derived property has none");
      else if (containsReference(type))
        error("INVALID_DEFAULT", pointer + "/default", "references have no default");
      else
        try {
          var probe =
              new PropertyDescriptor(key, label, type, lower, upper, ordered, null, false, null);
          defaultValue = ValueCodec.decode(probe, def, key);
          checkDefault(probe, defaultValue, key);
        } catch (ValueFormatException e) {
          error("INVALID_DEFAULT", pointer + "/default", e.getMessage());
        }
    }
    return new PropertyDescriptor(
        key,
        label,
        type,
        lower,
        upper,
        ordered,
        defaultValue,
        derived,
        hint != null && HINTS.contains(hint) ? hint : null,
        derivation,
        sequence,
        role);
  }

  /**
   * A {@code derivation}: a capability ID, or in schema 2 {@code {"expr": e}} (ADR 0019 §5); null
   * when absent or invalid (reported).
   */
  private PropertyDescriptor.DerivedBy derivation(JsonValue json, String pointer) {
    if (json == null) return null;
    if (json instanceof JsonObject o && schemaVersion >= 2) {
      if (!o.members().keySet().equals(Set.of("expr"))) {
        error("INVALID_DEFINITION", pointer, "an expression derivation is {\"expr\": …}");
        return null;
      }
      var e = boundedExpr(o.members().get("expr"), pointer + "/expr");
      return e == null ? null : new PropertyDescriptor.DerivedBy.ByExpression(e);
    }
    var id = text(new At(json, pointer));
    if (id == null) return null;
    if (!Ids.NAMESPACE.matcher(id).matches()) {
      error("INVALID_ID", pointer, "not a capability ID: " + id);
      return null;
    }
    return new PropertyDescriptor.DerivedBy.ByCapability(id);
  }

  /**
   * Checks a decoded default as it will be instantiated: field defaults and generated IDs apply.
   */
  private static void checkDefault(PropertyDescriptor p, Value value, String path) {
    if (value == null) {
      if (p.lower() > 0 && !p.derived())
        throw new ValueFormatException(path, "required field has no value or default");
      return;
    }
    if (p.derived()) throw new ValueFormatException(path, "a derived field cannot be stored");
    if (p.many()) {
      var members = ((Value.Many) value).values();
      if (members.size() < p.lower() || (p.upper() != -1 && members.size() > p.upper()))
        throw new ValueFormatException(
            path, members.size() + " values outside " + p.multiplicity());
      for (int i = 0; i < members.size(); i++)
        checkDefaultMember(p.type(), members.get(i), path + "[" + i + "]");
    } else checkDefaultMember(p.type(), value, path);
  }

  private static void checkDefaultMember(ValueType type, Value value, String path) {
    if (!(type instanceof ValueType.Structure s)) return;
    var struct = (Value.Struct) value;
    if (!s.identified() && struct.memberId() != null)
      throw new ValueFormatException(path, "an unidentified structure cannot have a member ID");
    for (var f : s.fields())
      checkDefault(
          f, struct.fields().getOrDefault(f.key(), f.defaultValue()), path + "." + f.key());
  }

  private static boolean containsReference(ValueType type) {
    return switch (type) {
      case ValueType.Reference r -> true;
      case ValueType.Structure s -> s.fields().stream().anyMatch(f -> containsReference(f.type()));
      default -> false;
    };
  }

  private ValueType type(JsonValue json, String pointer) {
    if (json instanceof JsonString s)
      return switch (s.value()) {
        case "text" -> ValueType.Primitive.TEXT;
        case "boolean" -> ValueType.Primitive.BOOLEAN;
        case "integer" -> ValueType.Primitive.INTEGER;
        case "decimal" -> ValueType.Primitive.DECIMAL;
        default -> {
          error("UNKNOWN_TYPE", pointer, "unknown type " + s.value());
          yield null;
        }
      };
    if (!(json instanceof JsonObject raw)) {
      error("INVALID_DEFINITION", pointer, "expected a type name or object");
      return null;
    }
    if (raw.members().containsKey("enum")) {
      var o = object(json, pointer, "enumType");
      var literals = new ArrayList<String>();
      for (var l : o.list("enum")) {
        var name = text(l);
        if (name != null) literals.add(name);
      }
      return new ValueType.Enumeration(literals);
    }
    if (raw.members().containsKey("reference")) {
      var o = object(json, pointer, "referenceType");
      var targets = stereotypes(o, "reference", false);
      var policyName = o.string("onDelete", false);
      var policy = ValueType.ReferencePolicy.CLEAR;
      if (policyName != null)
        switch (policyName) {
          case "restrict" -> policy = ValueType.ReferencePolicy.RESTRICT;
          case "cascade" -> policy = ValueType.ReferencePolicy.CASCADE;
          case "clear" -> policy = ValueType.ReferencePolicy.CLEAR;
          default ->
              error(
                  "INVALID_DEFINITION",
                  pointer + "/onDelete",
                  "expected restrict, cascade or clear");
        }
      var copyName = o.string("onCopy", false);
      var copy = ValueType.CopyPolicy.KEEP;
      if (copyName != null)
        switch (copyName) {
          case "keep" -> copy = ValueType.CopyPolicy.KEEP;
          case "copy" -> copy = ValueType.CopyPolicy.COPY;
          default -> error("INVALID_DEFINITION", pointer + "/onCopy", "expected keep or copy");
        }
      return new ValueType.Reference(targets, policy, copy);
    }
    if (raw.members().containsKey("structure")) {
      var o = object(json, pointer, "structureType");
      var name = o.string("structure", true);
      var fields = new ArrayList<PropertyDescriptor>();
      var keys = new HashSet<String>();
      for (var f : o.list("fields")) {
        var field = property(f.json(), f.pointer());
        if (field == null) continue;
        if (!keys.add(field.key()))
          error(
              "DUPLICATE_PROPERTY",
              f.pointer() + "/key",
              "field " + field.key() + " declared twice");
        fields.add(field);
      }
      if (fields.isEmpty())
        error("INVALID_DEFINITION", pointer + "/fields", "a structure has fields");
      return name == null ? null : new ValueType.Structure(name, o.bool("identified"), fields);
    }
    error("UNKNOWN_TYPE", pointer, "expected enum, reference or structure");
    return null;
  }

  private Role role(JsonValue json, String pointer) {
    var o = object(json, pointer, "role");
    if (o == null) return null;
    var id = o.string("id", true);
    if (id == null) return null;
    if (!Ids.KEY.matcher(id).matches()) {
      error("INVALID_ID", pointer + "/id", "not a role key: " + id);
      return null;
    }
    var bindings = new ArrayList<String>();
    for (var key : List.of("owner", "property", "ends")) if (o.get(key) != null) bindings.add(key);
    if (bindings.size() != 1) {
      error("INVALID_ROLE", pointer, "a role is bound to exactly one of owner, property or ends");
      return null;
    }
    for (var key : List.of("endpoint", "ownerFirst", "min"))
      if (o.get(key) != null && !bindings.getFirst().equals("ends"))
        error("INVALID_DEFINITION", pointer + "/" + key, key + " belongs to an ends binding");
    return switch (bindings.getFirst()) {
      case "owner" -> new Role.Owner(id, stereotypes(o, "owner", false));
      case "property" -> {
        var key = o.string("property", true);
        yield key == null ? null : new Role.Property(id, key);
      }
      default -> {
        var key = o.string("ends", true);
        var endpoint = o.string("endpoint", true);
        var min = o.integer("min", false);
        // 0 lets a connection have no ends of its own (a SysML connection typed by a definition
        // whose end features connect it).
        if (min != null && min < 0) error("INVALID_ROLE", pointer + "/min", "a count of ends");
        yield key == null || endpoint == null
            ? null
            : new Role.Ends(id, key, endpoint, o.bool("ownerFirst"), min == null ? 2 : min);
      }
    };
  }

  // ---------------------------------------------------------------- diagrams and recipes

  /** A diagram file: a diagram type or, from schema 2, an extension of one. */
  DiagramDefinition diagramDefinition(JsonValue json) {
    if (schemaVersion >= 2
        && json instanceof JsonObject raw
        && raw.members().containsKey("extend")) {
      var extension = extension(json);
      return extension == null ? null : new DiagramDefinition.Extension(extension);
    }
    var before = errorCount(problems);
    var type = diagram(json);
    if (type == null) return null;
    var o = new Obj((JsonObject) json, "");
    var inherits = o.string("inherits", false);
    if (inherits == null) return new DiagramDefinition.Declared(type, null);
    var base =
        qualified(inherits, "/inherits", Ids.NAME, "diagram type")
            .map(DiagramTypeId::parse)
            .orElse(null);
    if (!type.graphical())
      error("INVALID_DEFINITION", "/inherits", "only a drawn diagram type inherits");
    if (errorCount(problems) > before || base == null) return null;
    return new DiagramDefinition.Declared(type, base);
  }

  private DiagramType extension(JsonValue json) {
    var before = errorCount(problems);
    var o = object(json, "", "diagramExtension");
    if (o == null) return null;
    var targetText = o.string("extend", true);
    var target =
        targetText == null
            ? null
            : qualified(targetText, "/extend", Ids.NAME, "diagram type")
                .map(DiagramTypeId::parse)
                .orElse(null);
    var presentations = presentations(o);
    var recipes = recipes(o);
    var palette = palette(o);
    var nesting = nesting(o);
    if (errorCount(problems) > before || target == null) return null;
    return new DiagramType(
        target,
        null,
        null,
        Set.of(),
        presentations,
        palette,
        recipes,
        nesting,
        null,
        null,
        null,
        DiagramType.DIAGRAM,
        null,
        null,
        null,
        file,
        List.of());
  }

  private List<String> presentations(Obj o) {
    var presentations = new ArrayList<String>();
    for (var p : o.list("presentations")) {
      var name = text(p);
      if (name != null)
        qualified(name, p.pointer(), Ids.LOCAL, "presentation").ifPresent(presentations::add);
    }
    return presentations;
  }

  private List<Recipe> recipes(Obj o) {
    var recipes = new ArrayList<Recipe>();
    for (var r : o.list("recipes")) {
      var recipe = recipe(r.json(), r.pointer());
      if (recipe != null) recipes.add(recipe);
    }
    return recipes;
  }

  private List<DiagramType.PaletteGroup> palette(Obj o) {
    var palette = new ArrayList<DiagramType.PaletteGroup>();
    for (var g : o.list("palette")) {
      var go = object(g.json(), g.pointer(), "paletteGroup");
      if (go == null) continue;
      var tools = new ArrayList<DiagramType.Tool>();
      for (var t : go.list("tools")) {
        var to = object(t.json(), t.pointer(), "tool");
        if (to == null) continue;
        var toolId = to.string("id", true);
        var toolLabel = to.string("label", true);
        var recipe = to.string("recipe", true);
        if (toolId != null && toolLabel != null && recipe != null)
          tools.add(new DiagramType.Tool(toolId, toolLabel, recipe));
      }
      var groupLabel = go.string("label", true);
      if (groupLabel != null) palette.add(new DiagramType.PaletteGroup(groupLabel, tools));
    }
    return palette;
  }

  private List<DiagramType.Nesting> nesting(Obj o) {
    var nesting = new ArrayList<DiagramType.Nesting>();
    for (var n : o.list("nesting")) {
      var no = object(n.json(), n.pointer(), "nesting");
      if (no == null) continue;
      var parent = no.string("parent", true);
      var child = no.string("child", true);
      var p = parent == null ? null : stereotypeId(parent, n.pointer() + "/parent");
      var c = child == null ? null : stereotypeId(child, n.pointer() + "/child");
      var sets = no.string("sets", false);
      if (sets != null && !Ids.KEY.matcher(sets).matches())
        error("INVALID_ID", n.pointer() + "/sets", "not a property key: " + sets);
      if (p != null && c != null)
        nesting.add(new DiagramType.Nesting(p, c, no.bool("ownsChild"), sets, no.bool("boundary")));
    }
    return nesting;
  }

  /** A diagram type; an inheriting one (schema 2) leaves an absent layout null. */
  DiagramType diagram(JsonValue json) {
    var before = errorCount(problems);
    var o = object(json, "", "diagram");
    if (o == null) return null;
    var inheriting = o.get("inherits") != null;
    var idText = o.string("id", true);
    var label = o.string("label", true);
    var treeIcon = treeIcon(o);
    var id =
        idText == null
            ? null
            : qualified(idText, "/id", Ids.NAME, "diagram type")
                .map(DiagramTypeId::parse)
                .orElse(null);
    var owners = stereotypes(o, "owners", false);
    var presentations = presentations(o);
    var recipes = recipes(o);
    var palette = palette(o);
    var nesting = nesting(o);
    var layout = o.string("layout", false);
    DiagramType.Frame frame = null;
    if (o.get("frame") != null) {
      var fo = object(o.get("frame"), "/frame", "frame");
      var kind = fo == null ? null : fo.string("kind", true);
      if (kind != null) frame = new DiagramType.Frame(kind);
    }
    var kind = o.string("kind", false);
    DiagramType.Subject subject = null;
    if (o.get("subject") != null) {
      var so = object(o.get("subject"), "/subject", "subject");
      if (so != null) {
        var stereotype = so.string("stereotype", true);
        var presentation = so.string("presentation", true);
        var nameProperty = so.string("nameProperty", true);
        var subjectType =
            stereotype == null ? null : stereotypeId(stereotype, "/subject/stereotype");
        var subjectPresentation =
            presentation == null
                ? null
                : qualified(presentation, "/subject/presentation", Ids.LOCAL, "presentation")
                    .orElse(null);
        if (subjectType != null && subjectPresentation != null && nameProperty != null)
          subject = new DiagramType.Subject(subjectType, subjectPresentation, nameProperty);
      }
    }
    if (kind == null) kind = DiagramType.DIAGRAM;
    DiagramType.Table table = null;
    DiagramType.Matrix matrix = null;
    DiagramType.Text text = null;
    switch (kind) {
      case DiagramType.DIAGRAM -> {
        for (var key : List.of("table", "matrix", "text"))
          if (o.get(key) != null)
            error("INVALID_DEFINITION", "/" + key, key + " belongs to a diagram of kind " + key);
      }
      case DiagramType.TABLE, DiagramType.MATRIX -> {
        for (var key :
            List.of("presentations", "palette", "recipes", "nesting", "layout", "frame", "subject"))
          if (o.get(key) != null)
            error("INVALID_DEFINITION", "/" + key, "a " + kind + " is not drawn and has no " + key);
        var other = kind.equals(DiagramType.TABLE) ? "matrix" : "table";
        for (var key : List.of(other, "text"))
          if (o.get(key) != null)
            error("INVALID_DEFINITION", "/" + key, key + " does not belong to a " + kind);
        if (o.get(kind) == null) error("MISSING_KEY", "/" + kind, kind + " is required");
        else if (kind.equals(DiagramType.TABLE)) table = table(o.get("table"));
        else matrix = matrix(o.get("matrix"));
      }
      case DiagramType.TEXT -> {
        for (var key :
            List.of(
                "presentations",
                "palette",
                "recipes",
                "nesting",
                "layout",
                "frame",
                "subject",
                "table",
                "matrix"))
          if (o.get(key) != null)
            error("INVALID_DEFINITION", "/" + key, "a text view is not drawn and has no " + key);
        if (o.get("text") == null) error("MISSING_KEY", "/text", "text is required");
        else {
          var to = object(o.get("text"), "/text", "textView");
          var notation = to == null ? null : to.string("notation", true);
          if (notation != null) text = new DiagramType.Text(notation);
        }
      }
      default ->
          error(
              "INVALID_DEFINITION",
              "/kind",
              "expected diagram, table, matrix or text, not " + kind);
    }
    if (errorCount(problems) > before || id == null || label == null) return null;
    return new DiagramType(
        id,
        label,
        treeIcon,
        owners,
        presentations,
        palette,
        recipes,
        nesting,
        layout == null && !inheriting ? DiagramType.FREE_LAYOUT : layout,
        frame,
        subject,
        kind,
        table,
        matrix,
        text,
        file,
        List.of());
  }

  private DiagramType.Table table(JsonValue json) {
    var o = object(json, "/table", "table");
    if (o == null) return null;
    var rowTypes = stereotypes(o, "rowTypes", true);
    var columns = new ArrayList<DiagramType.Column>();
    for (var c : o.list("columns")) {
      var column = column(c.json(), c.pointer());
      if (column != null) columns.add(column);
    }
    return new DiagramType.Table(rowTypes, o.bool("recursive"), columns);
  }

  private DiagramType.Column column(JsonValue json, String pointer) {
    var o = object(json, pointer, "column");
    if (o == null) return null;
    var id = o.string("id", true);
    var label = o.string("label", true);
    if (id != null && !Ids.KEY.matcher(id).matches())
      error("INVALID_ID", pointer + "/id", "not a column key: " + id);
    var sources = new ArrayList<String>();
    for (var key : List.of("property", "related", "custom"))
      if (o.get(key) != null) sources.add(key);
    if (sources.size() != 1) {
      error(
          "INVALID_DEFINITION", pointer, "a column has exactly one of property, related or custom");
      return null;
    }
    var direction = o.string("direction", false);
    if (direction != null && !sources.getFirst().equals("related"))
      error("INVALID_DEFINITION", pointer + "/direction", "direction belongs to a related column");
    if (id == null || label == null) return null;
    return switch (sources.getFirst()) {
      case "property" -> {
        var key = o.string("property", true);
        if (key != null && !Ids.KEY.matcher(key).matches()) {
          error("INVALID_ID", pointer + "/property", "not a property key: " + key);
          yield null;
        }
        yield key == null ? null : new DiagramType.Column.Property(id, label, key);
      }
      case "related" -> {
        var name = o.string("related", true);
        var relationship = name == null ? null : stereotypeId(name, pointer + "/related");
        if (direction != null && !direction.equals("outgoing") && !direction.equals("incoming")) {
          error("INVALID_DEFINITION", pointer + "/direction", "expected outgoing or incoming");
          yield null;
        }
        yield relationship == null
            ? null
            : new DiagramType.Column.Related(
                id, label, relationship, !"incoming".equals(direction));
      }
      default -> {
        if (!o.bool("custom")) {
          error("INVALID_DEFINITION", pointer + "/custom", "custom is true when present");
          yield null;
        }
        yield new DiagramType.Column.Custom(id, label);
      }
    };
  }

  private DiagramType.Matrix matrix(JsonValue json) {
    var o = object(json, "/matrix", "matrix");
    if (o == null) return null;
    var rows = stereotypes(o, "rowTypes", true);
    var columns = stereotypes(o, "columnTypes", true);
    // Declaration order matters: the first relationship is the one a cell creates.
    var relationships = new ArrayList<StereotypeId>();
    if (o.get("relationships") == null)
      error("MISSING_KEY", "/matrix/relationships", "relationships is required");
    for (var r : o.list("relationships")) {
      var name = text(r);
      var rid = name == null ? null : stereotypeId(name, r.pointer());
      if (rid == null) continue;
      if (relationships.contains(rid)) error("INVALID_DEFINITION", r.pointer(), "repeated " + rid);
      else relationships.add(rid);
    }
    if (o.get("relationships") != null && o.list("relationships").isEmpty())
      error("INVALID_DEFINITION", "/matrix/relationships", "a matrix shows a relationship");
    return new DiagramType.Matrix(rows, columns, relationships, o.bool("recursive"));
  }

  private Recipe recipe(JsonValue json, String pointer) {
    var o = object(json, pointer, "recipe");
    if (o == null) return null;
    var id = o.string("id", true);
    var label = o.string("label", true);
    var inputs = new ArrayList<Recipe.Input>();
    for (var i : o.list("inputs")) {
      var io = object(i.json(), i.pointer(), "input");
      if (io == null) continue;
      var inputId = io.string("id", true);
      var inputLabel = io.string("label", true);
      if (inputId != null && !Ids.KEY.matcher(inputId).matches())
        error("INVALID_ID", i.pointer() + "/id", "not an input key: " + inputId);
      var targets = stereotypes(io, "targets", false);
      var min = io.integer("min", false);
      if (min == null) min = 1;
      Integer max = min;
      if (io.get("max") instanceof JsonString star) {
        if (star.value().equals("*")) max = null;
        else error("INVALID_DEFINITION", i.pointer() + "/max", "expected an integer or \"*\"");
      } else if (io.get("max") != null) max = io.integer("max", false);
      if (min < 1) error("INVALID_RECIPE", i.pointer() + "/min", "an input binds at least one");
      else if (max != null && max < min)
        error("INVALID_RECIPE", i.pointer() + "/max", "max is less than min " + min);
      if (inputId != null && inputLabel != null)
        inputs.add(new Recipe.Input(inputId, inputLabel, targets, io.bool("context"), min, max));
    }
    var steps = new ArrayList<Recipe.Step>();
    for (var s : o.list("steps")) {
      var step = step(s.json(), s.pointer());
      if (step != null) steps.add(step);
    }
    if (steps.isEmpty()) error("INVALID_RECIPE", pointer + "/steps", "a recipe has steps");
    return id == null || label == null ? null : new Recipe(id, label, inputs, steps);
  }

  private Recipe.Step step(JsonValue json, String pointer) {
    if (json instanceof JsonObject raw && raw.members().containsKey("place")) {
      var o = object(json, pointer, "placeStep");
      String item = null;
      UUID existing = null;
      if (raw.members().get("place") instanceof JsonObject ref
          && ref.members().size() == 1
          && ref.members().get("$item") instanceof JsonString id) {
        try {
          existing = UUID.fromString(id.value());
        } catch (IllegalArgumentException e) {
          error("INVALID_RECIPE", pointer + "/place/$item", "not an item ID: " + id.value());
          return null;
        }
      } else item = o.string("place", true);
      var presentation = o.string("presentation", true);
      if ((item == null && existing == null) || presentation == null) return null;
      var placed = item;
      var at = existing;
      return qualified(presentation, pointer + "/presentation", Ids.LOCAL, "presentation")
          .map(p -> (Recipe.Step) new Recipe.Step.Place(placed, at, p))
          .orElse(null);
    }
    var o = object(json, pointer, "createStep");
    if (o == null) return null;
    var name = o.string("create", true);
    var as = o.string("as", true);
    if (as != null && !Ids.KEY.matcher(as).matches())
      error("INVALID_ID", pointer + "/as", "not a step key: " + as);
    var stereotype = name == null ? null : stereotypeId(name, pointer + "/create");
    var ownerJson = o.get("owner");
    Recipe.Placeholder owner = null;
    if (ownerJson != null) {
      owner = Recipe.Placeholder.of(ownerJson).orElse(null);
      if (owner == null)
        error(
            "INVALID_RECIPE", pointer + "/owner", "the owner is {\"$input\": …} or {\"$step\": …}");
    }
    var set = new TreeMap<String, JsonValue>();
    var setJson = o.get("set");
    if (setJson instanceof JsonObject so) set.putAll(so.members());
    else if (setJson != null) error("INVALID_DEFINITION", pointer + "/set", "expected an object");
    if (stereotype == null || as == null) return null;
    return new Recipe.Step.Create(
        as, stereotype, owner, o.string("ownerRole", false), set, o.bool("reuse"), o.bool("match"));
  }

  // ---------------------------------------------------------------- notation

  Notation notation(JsonValue json) {
    var before = errorCount(problems);
    if (!(json instanceof JsonObject raw)) {
      error("INVALID_DEFINITION", "", "expected an object");
      return null;
    }
    var kind = raw.members().get("kind") instanceof JsonString k ? k.value() : null;
    if (!"node".equals(kind) && !"edge".equals(kind)) {
      error("INVALID_DEFINITION", "/kind", "kind is node or edge");
      return null;
    }
    var o = object(json, "", kind + "Notation");
    var idText = o.string("id", true);
    var id =
        idText == null ? null : qualified(idText, "/id", Ids.LOCAL, "presentation").orElse(null);
    var forText = o.string("for", true);
    var stereotype = forText == null ? null : stereotypeId(forText, "/for");
    var accessibility = o.string("accessibility", false);
    if (kind.equals("node")) {
      var shape =
          o.get("shape") == null
              ? Notation.Shape.RECTANGLE
              : enumValue(o, "shape", Notation.Shape.values(), Notation.Shape::jsonName);
      var symbol = o.string("symbol", false);
      var size = size(o.get("size"), "/size");
      var minimum = size(o.get("minimumSize"), "/minimumSize");
      var style = style(o.get("style"), "/style");
      var text = texts(o);
      var compartments = new ArrayList<Notation.Compartment>();
      for (var c : o.list("compartments")) {
        var co = object(c.json(), c.pointer(), "compartment");
        if (co == null) continue;
        var cid = co.string("id", true);
        var clabel = co.string("label", false);
        var property = co.string("property", false);
        var children = co.string("children", false);
        if ((property == null) == (children == null)) {
          error(
              "INVALID_NOTATION",
              c.pointer(),
              "a compartment has exactly one of property and children");
          continue;
        }
        var template = co.string("template", true);
        if (cid != null && template != null)
          compartments.add(
              new Notation.Compartment(
                  cid, clabel, property, children, template, co.bool("hideEmpty")));
      }
      var variants = new ArrayList<Notation.NodeVariant>();
      for (var v : o.list("variants")) {
        var vo = object(v.json(), v.pointer(), "nodeVariant");
        if (vo == null) continue;
        var when = condition(vo);
        var variantShape =
            vo.get("shape") == null
                ? null
                : enumValue(vo, "shape", Notation.Shape.values(), Notation.Shape::jsonName);
        var variantStyle = style(vo.get("style"), v.pointer() + "/style");
        var variantText = vo.get("text") == null ? null : texts(vo);
        if (when != null)
          variants.add(
              new Notation.NodeVariant(
                  when, variantShape, vo.string("symbol", false), variantStyle, variantText));
      }
      var links = new ArrayList<Notation.Link>();
      for (var l : o.list("links")) {
        var lo = object(l.json(), l.pointer(), "link");
        if (lo == null) continue;
        var property = lo.string("property", false);
        boolean owner = lo.bool("owner");
        boolean self = lo.bool("self");
        if ((property != null ? 1 : 0) + (owner ? 1 : 0) + (self ? 1 : 0) != 1) {
          error(
              "INVALID_NOTATION",
              l.pointer(),
              "a link has exactly one of property, owner and self");
          continue;
        }
        var line = lo.get("line") == null ? null : line(lo);
        var linkSource =
            lo.get("sourceEnd") == null
                ? null
                : enumValue(
                    lo, "sourceEnd", Notation.Decoration.values(), Notation.Decoration::jsonName);
        var linkTarget =
            lo.get("targetEnd") == null
                ? null
                : enumValue(
                    lo, "targetEnd", Notation.Decoration.values(), Notation.Decoration::jsonName);
        links.add(
            new Notation.Link(
                property,
                lo.string("to", false),
                lo.string("label", false),
                line,
                owner,
                linkSource,
                linkTarget,
                self));
      }
      var stubs = new ArrayList<Notation.Stub>();
      for (var st : o.list("stubs")) {
        var so = object(st.json(), st.pointer(), "stub");
        if (so == null) continue;
        var stubProperty = so.string("property", true);
        var stubEnd = enumValue(so, "end", Notation.StubEnd.values(), Notation.StubEnd::jsonName);
        if (stubProperty != null && stubEnd != null)
          stubs.add(new Notation.Stub(stubProperty, stubEnd));
      }
      if (size != null
          && minimum != null
          && (size.width().compareTo(minimum.width()) < 0
              || size.height().compareTo(minimum.height()) < 0))
        error("INVALID_NOTATION", "/size", "the default size is below the minimum size");
      if (errorCount(problems) > before || id == null || stereotype == null) return null;
      return new Notation.Node(
          id,
          stereotype,
          shape,
          symbol,
          size == null ? new Notation.Size(new BigDecimal("120"), new BigDecimal("60")) : size,
          minimum == null ? new Notation.Size(new BigDecimal("40"), new BigDecimal("24")) : minimum,
          style,
          text,
          compartments,
          variants,
          links,
          stubs,
          o.get("symbolPlacement") == null
              ? null
              : enumValue(
                  o,
                  "symbolPlacement",
                  Notation.SymbolPlacement.values(),
                  Notation.SymbolPlacement::jsonName),
          o.string("icon", false),
          accessibility,
          file);
    }
    var line = o.get("line") == null ? Notation.LineStyle.SOLID : line(o);
    var sourceEnd =
        o.get("sourceEnd") == null
            ? Notation.Decoration.NONE
            : enumValue(
                o, "sourceEnd", Notation.Decoration.values(), Notation.Decoration::jsonName);
    var targetEnd =
        o.get("targetEnd") == null
            ? Notation.Decoration.NONE
            : enumValue(
                o, "targetEnd", Notation.Decoration.values(), Notation.Decoration::jsonName);
    var middle = middle(o);
    var hub =
        o.get("hub") == null
            ? Notation.Shape.DIAMOND
            : enumValue(o, "hub", Notation.Shape.values(), Notation.Shape::jsonName);
    var stroke = colour(o, "stroke");
    var hubFill = colour(o, "hubFill");
    var hubSize = o.get("hubSize") == null ? null : o.decimal("hubSize");
    if (hubSize != null && (hubSize.signum() <= 0 || hubSize.scale() > 2)) {
      error("INVALID_NOTATION", "/hubSize", "sizes are positive with at most two decimals");
      hubSize = null;
    }
    var variants = new ArrayList<Notation.EdgeVariant>();
    for (var v : o.list("variants")) {
      var vo = object(v.json(), v.pointer(), "edgeVariant");
      if (vo == null) continue;
      var when = condition(vo);
      var variantLine = vo.get("line") == null ? null : line(vo);
      var variantSource =
          vo.get("sourceEnd") == null
              ? null
              : enumValue(
                  vo, "sourceEnd", Notation.Decoration.values(), Notation.Decoration::jsonName);
      var variantTarget =
          vo.get("targetEnd") == null
              ? null
              : enumValue(
                  vo, "targetEnd", Notation.Decoration.values(), Notation.Decoration::jsonName);
      var variantMiddle = middle(vo);
      if (when != null)
        variants.add(
            new Notation.EdgeVariant(
                when,
                variantLine,
                variantSource,
                variantTarget,
                variantMiddle,
                vo.string("label", false)));
    }
    Notation.MemberEnds memberEnds = null;
    if (o.get("memberEnds") != null) {
      var mo = object(o.get("memberEnds"), "/memberEnds", "memberEnds");
      if (mo != null) {
        var decorations = new ArrayList<Notation.EndDecoration>();
        for (var d : mo.list("decorations")) {
          var dobj = object(d.json(), d.pointer(), "endDecoration");
          if (dobj == null) continue;
          var when = condition(dobj);
          var at =
              enumValue(
                  dobj, "at", Notation.EndPlacement.values(), Notation.EndPlacement::jsonName);
          var decoration =
              enumValue(
                  dobj, "decoration", Notation.Decoration.values(), Notation.Decoration::jsonName);
          if (when != null && at != null && decoration != null)
            decorations.add(new Notation.EndDecoration(when, at, decoration));
        }
        memberEnds =
            new Notation.MemberEnds(
                mo.string("label", false),
                decorations,
                mo.string("of", false),
                mo.string("sourceMember", false));
      }
    }
    if (errorCount(problems) > before || id == null || stereotype == null) return null;
    return new Notation.Edge(
        id,
        stereotype,
        o.string("source", false),
        o.string("target", false),
        line,
        sourceEnd,
        targetEnd,
        middle,
        hub,
        hubFill,
        hubSize,
        o.string("label", false),
        stroke,
        variants,
        memberEnds,
        accessibility,
        file);
  }

  /** A line's style; {@code none} is only a border, so a line is never invisible. */
  private Notation.Middle middle(Obj o) {
    return o.get("middle") == null
        ? null
        : enumValue(o, "middle", Notation.Middle.values(), Notation.Middle::jsonName);
  }

  private Notation.LineStyle line(Obj o) {
    var line = enumValue(o, "line", Notation.LineStyle.values(), Notation.LineStyle::jsonName);
    if (line != Notation.LineStyle.NONE) return line;
    error("INVALID_NOTATION", o.pointer() + "/line", "only a border may be none");
    return null;
  }

  private Notation.Style style(JsonValue json, String pointer) {
    if (json == null) return null;
    var so = object(json, pointer, "style");
    if (so == null) return null;
    var border =
        so.get("border") == null
            ? null
            : enumValue(so, "border", Notation.LineStyle.values(), Notation.LineStyle::jsonName);
    var fill =
        Notation.NO_FILL.equals(so.string("fill", false)) ? Notation.NO_FILL : colour(so, "fill");
    return new Notation.Style(fill, colour(so, "stroke"), border);
  }

  private List<Notation.Text> texts(Obj o) {
    var text = new ArrayList<Notation.Text>();
    for (var t : o.list("text")) {
      var to = object(t.json(), t.pointer(), "text");
      if (to == null) continue;
      var template = to.string("template", true);
      var textStyle =
          to.get("style") == null
              ? Notation.TextStyle.NORMAL
              : enumValue(to, "style", Notation.TextStyle.values(), Notation.TextStyle::jsonName);
      var placement =
          to.get("placement") == null
              ? Notation.TextPlacement.INSIDE
              : enumValue(
                  to,
                  "placement",
                  Notation.TextPlacement.values(),
                  Notation.TextPlacement::jsonName);
      if (template != null) text.add(new Notation.Text(template, textStyle, placement));
    }
    return text;
  }

  /** The {@code when} rule of a variant or decoration, counted against the rule size limit. */
  private Expr condition(Obj o) {
    var json = o.get("when");
    if (json == null) {
      error("MISSING_KEY", o.pointer() + "/when", "when is required");
      return null;
    }
    ruleNodes = 0;
    var rule = expr(json, o.pointer() + "/when");
    if (ruleNodes > MAX_RULE_NODES)
      error(
          "RULE_TOO_COMPLEX",
          o.pointer() + "/when",
          ruleNodes + " expression nodes, at most " + MAX_RULE_NODES);
    return rule;
  }

  private Notation.Size size(JsonValue json, String pointer) {
    if (json == null) return null;
    var o = object(json, pointer, "size");
    if (o == null) return null;
    var w = o.decimal("width");
    var h = o.decimal("height");
    if (w == null || h == null) return null;
    if (w.signum() <= 0 || h.signum() <= 0 || w.scale() > 2 || h.scale() > 2) {
      error("INVALID_NOTATION", pointer, "sizes are positive with at most two decimals");
      return null;
    }
    return new Notation.Size(w, h);
  }

  private String colour(Obj o, String key) {
    var value = o.string(key, false);
    if (value != null && !COLOUR.matcher(value).matches()) {
      error("INVALID_NOTATION", o.pointer() + "/" + key, "a colour is #rrggbb in lowercase");
      return null;
    }
    return value;
  }

  private <E extends Enum<E>> E enumValue(Obj o, String key, E[] values, Function<E, String> name) {
    var text = o.string(key, true);
    if (text == null) return null;
    for (var v : values) if (name.apply(v).equals(text)) return v;
    error(
        "INVALID_DEFINITION",
        o.pointer() + "/" + key,
        "expected one of " + Arrays.stream(values).map(name).toList());
    return null;
  }

  // ---------------------------------------------------------------- constraints and rules

  /** A library file before its items are decoded, which needs the compiled stereotypes. */
  record LibraryFile(
      String id, String label, String description, List<At> items, boolean resident) {}

  LibraryFile library(JsonValue json) {
    var before = errorCount(problems);
    var o = object(json, "", "library");
    if (o == null) return null;
    var name = o.string("id", true);
    if (name != null && !Ids.NAME.matcher(name).matches())
      error("INVALID_ID", "/id", "a library ID is an UpperCamel name: " + name);
    var label = o.string("label", true);
    var items = o.list("items");
    if (o.get("items") == null) error("MISSING_KEY", "/items", "items is required");
    boolean resident = false;
    if (o.get("resident") != null) {
      if (o.get("resident") instanceof JsonBoolean b) resident = b.value();
      else error("INVALID_DEFINITION", "/resident", "resident is true or false");
    }
    if (errorCount(problems) > before) return null;
    return new LibraryFile(
        namespace + ":" + name, label, o.string("description", false), items, resident);
  }

  Constraint constraint(JsonValue json) {
    var before = errorCount(problems);
    var o = object(json, "", "constraint");
    if (o == null) return null;
    var code = o.string("code", true);
    if (code != null && !Ids.CODE.matcher(code).matches())
      error("INVALID_ID", "/code", "a code is UPPER_SNAKE_CASE: " + code);
    Category category = null;
    var categoryName = o.string("category", true);
    if (categoryName != null)
      switch (categoryName) {
        case "structural" -> category = Category.STRUCTURAL;
        case "semantic" -> category = Category.SEMANTIC;
        default -> error("INVALID_DEFINITION", "/category", "expected structural or semantic");
      }
    Severity severity = null;
    var severityName = o.string("severity", true);
    if (severityName != null)
      switch (severityName) {
        case "error" -> severity = Severity.ERROR;
        case "warning" -> severity = Severity.WARNING;
        default -> error("INVALID_DEFINITION", "/severity", "expected error or warning");
      }
    var targets = stereotypes(o, "targets", true);
    var message = o.string("message", true);
    var fields = new ArrayList<String>();
    for (var f : o.list("fields")) {
      var path = text(f);
      if (path != null) fields.add(path);
    }
    Expr rule = null;
    String capability = null;
    Constraint.Unique unique = null;
    // In schema 1 both keys are UNKNOWN_KEY (reported by object()) and are not read further.
    var scope = schemaVersion >= 2 ? o.string("scope", false) : null;
    var modelRuleJson = schemaVersion >= 2 ? o.get("modelRule") : null;
    if (scope != null && !scope.equals("item") && !scope.equals("model"))
      error("INVALID_DEFINITION", "/scope", "expected item or model");
    if ("model".equals(scope)) {
      if (o.get("rule") != null || o.get("capability") != null)
        error(
            "INVALID_DEFINITION",
            "",
            "a model-scoped constraint has a modelRule, not a rule or capability");
      else if (modelRuleJson == null)
        error("MISSING_KEY", "/modelRule", "a model-scoped constraint has a modelRule");
      else unique = modelRule(modelRuleJson);
    } else if (modelRuleJson != null)
      error("INVALID_DEFINITION", "/modelRule", "only a constraint with scope model has one");
    else if ((o.get("rule") == null) == (o.get("capability") == null))
      error("INVALID_DEFINITION", "", "a constraint has exactly one of rule and capability");
    else if (o.get("rule") != null) rule = boundedExpr(o.get("rule"), "/rule");
    else capability = o.string("capability", true);
    if (targets.isEmpty() && o.get("targets") != null)
      error("INVALID_DEFINITION", "/targets", "a constraint targets at least one stereotype");
    if (errorCount(problems) > before || code == null || message == null) return null;
    return new Constraint(
        code, category, severity, targets, rule, capability, unique, message, fields, file);
  }

  /** A {@code modelRule}: {@code uniqueBy} and the optional {@code within}. */
  private Constraint.Unique modelRule(JsonValue json) {
    var o = object(json, "/modelRule", "modelRule");
    if (o == null) return null;
    if (o.get("uniqueBy") == null) {
      error("MISSING_KEY", "/modelRule/uniqueBy", "uniqueBy is required");
      return null;
    }
    var by = boundedExpr(o.get("uniqueBy"), "/modelRule/uniqueBy");
    var within = o.get("within") == null ? null : boundedExpr(o.get("within"), "/modelRule/within");
    if (by == null || (o.get("within") != null && within == null)) return null;
    return new Constraint.Unique(by, within);
  }

  /** An expression of at most {@link #MAX_RULE_NODES} nodes; null (reported) otherwise. */
  private Expr boundedExpr(JsonValue json, String pointer) {
    ruleNodes = 0;
    var e = expr(json, pointer);
    if (ruleNodes > MAX_RULE_NODES)
      error(
          "RULE_TOO_COMPLEX", pointer, ruleNodes + " expression nodes, at most " + MAX_RULE_NODES);
    return e;
  }

  private Expr expr(JsonValue json, String pointer) {
    ruleNodes++;
    switch (json) {
      case JsonString s -> {
        return new Expr.Const(new Value.Text(s.value()));
      }
      case JsonBoolean b -> {
        return new Expr.Const(new Value.Bool(b.value()));
      }
      case JsonNumber n -> {
        if (n.lexeme().matches("-?(0|[1-9][0-9]*)"))
          return new Expr.Const(new Value.Int(new java.math.BigInteger(n.lexeme())));
        if (n.lexeme().matches("-?(0|[1-9][0-9]*)\\.[0-9]+"))
          return new Expr.Const(new Value.Decimal(new BigDecimal(n.lexeme())));
        error("INVALID_RULE", pointer, "numbers in rules have no exponent");
        return null;
      }
      case JsonObject o -> {
        var known = operators(schemaVersion);
        var operators = o.members().keySet().stream().filter(known::containsKey).toList();
        if (operators.size() != 1) {
          error(
              "INVALID_RULE",
              pointer,
              "an expression object has exactly one operator: " + o.members().keySet());
          return null;
        }
        var op = operators.getFirst();
        for (var key : o.members().keySet())
          if (!key.equals(op) && !known.get(op).contains(key))
            error("UNKNOWN_KEY", pointer + "/" + escape(key), key + " is not allowed with " + op);
        return operator(op, o, pointer);
      }
      default -> {
        error("INVALID_RULE", pointer, "expected an expression");
        return null;
      }
    }
  }

  private Expr operator(String op, JsonObject o, String pointer) {
    var value = o.members().get(op);
    var at = pointer + "/" + op;
    Function<String, Expr> of =
        key ->
            o.members().containsKey(key) ? expr(o.members().get(key), pointer + "/" + key) : SELF;
    return switch (op) {
      case "var" -> {
        var name = text(new At(value, at));
        yield name == null ? null : new Expr.Var(name);
      }
      case "prop", "follow", "referrers" -> {
        var key = text(new At(value, at));
        var target = of.apply("of");
        if (key == null || target == null) yield null;
        yield switch (op) {
          case "prop" -> new Expr.Prop(key, target);
          case "follow" -> new Expr.Follow(key, target);
          default -> new Expr.Referrers(key, target);
        };
      }
      case "isA" -> {
        var name = text(new At(value, at));
        var stereotype = name == null ? null : stereotypeId(name, at);
        var target = of.apply("of");
        yield stereotype == null || target == null ? null : new Expr.IsA(stereotype, target);
      }
      case "items" -> {
        var name = text(new At(value, at));
        var stereotype = name == null ? null : stereotypeId(name, at);
        yield stereotype == null ? null : new Expr.Items(stereotype);
      }
      case "owner", "ancestors", "children", "count", "length", "unique", "present", "not" -> {
        var operand = expr(value, at);
        if (operand == null) yield null;
        yield switch (op) {
          case "owner" -> new Expr.Owner(operand);
          case "ancestors" -> new Expr.Ancestors(operand);
          case "children" -> {
            var role = o.members().get("role");
            if (role == null) yield new Expr.Children(operand, null);
            var key = text(new At(role, pointer + "/role"));
            if (key != null && !Ids.KEY.matcher(key).matches())
              error("INVALID_ID", pointer + "/role", "not a role key: " + key);
            yield key == null ? null : new Expr.Children(operand, key);
          }
          case "count" -> new Expr.Count(operand);
          case "length" -> new Expr.Length(operand);
          case "unique" -> new Expr.Unique(operand);
          case "present" -> new Expr.Present(operand);
          default -> new Expr.Not(operand);
        };
      }
      case "contains", "eq", "ne", "lt", "le", "gt", "ge", "implies" -> {
        var operands = operands(value, at, 2, 2);
        if (operands == null) yield null;
        var a = operands.get(0);
        var b = operands.get(1);
        yield switch (op) {
          case "contains" -> new Expr.Contains(a, b);
          case "implies" -> new Expr.Implies(a, b);
          default -> new Expr.Compare(Expr.Op.valueOf(op.toUpperCase(Locale.ROOT)), a, b);
        };
      }
      case "and", "or" -> {
        var operands = operands(value, at, 1, Integer.MAX_VALUE);
        if (operands == null) yield null;
        yield op.equals("and") ? new Expr.And(operands) : new Expr.Or(operands);
      }
      case "select", "all", "any", "closure" -> {
        var in = expr(value, at);
        var as =
            o.members().get("as") == null
                ? null
                : text(new At(o.members().get("as"), pointer + "/as"));
        if (as == null) error("MISSING_KEY", pointer + "/as", op + " binds a variable with as");
        else if (!Ids.KEY.matcher(as).matches() || as.equals("self"))
          error("INVALID_RULE", pointer + "/as", "not a variable name: " + as);
        var testKey =
            switch (op) {
              case "select" -> "where";
              case "closure" -> "step";
              default -> "satisfies";
            };
        if (!o.members().containsKey(testKey)) {
          error("MISSING_KEY", pointer + "/" + testKey, op + " needs " + testKey);
          yield null;
        }
        var test = expr(o.members().get(testKey), pointer + "/" + testKey);
        if (in == null || as == null || test == null) yield null;
        yield switch (op) {
          case "closure" -> new Expr.Closure(in, as, test);
          case "select" -> new Expr.Quantified(Expr.Quantifier.SELECT, in, as, test);
          case "all" -> new Expr.Quantified(Expr.Quantifier.ALL, in, as, test);
          default -> new Expr.Quantified(Expr.Quantifier.ANY, in, as, test);
        };
      }
      case "concat" -> {
        var operands = operands(value, at, 1, Integer.MAX_VALUE);
        yield operands == null ? null : new Expr.Concat(operands);
      }
      case "join" -> {
        var members = expr(value, at);
        var withJson = o.members().get("with");
        var with = withJson == null ? "" : text(new At(withJson, pointer + "/with"));
        yield members == null || with == null ? null : new Expr.Join(members, with);
      }
      case "reverse", "first" -> {
        var operand = expr(value, at);
        if (operand == null) yield null;
        yield op.equals("reverse") ? new Expr.Reverse(operand) : new Expr.First(operand);
      }
      case "if" -> {
        var condition = expr(value, at);
        Expr then = null, otherwise = null;
        for (var key : List.of("then", "else"))
          if (!o.members().containsKey(key))
            error("MISSING_KEY", pointer + "/" + key, "if needs then and else");
          else if (key.equals("then")) then = expr(o.members().get(key), pointer + "/" + key);
          else otherwise = expr(o.members().get(key), pointer + "/" + key);
        yield condition == null || then == null || otherwise == null
            ? null
            : new Expr.If(condition, then, otherwise);
      }
      case "add", "sub", "mul" -> {
        var operands = operands(value, at, 2, 2);
        if (operands == null) yield null;
        yield new Expr.Arithmetic(
            Expr.ArithmeticOp.valueOf(op.toUpperCase(Locale.ROOT)),
            operands.get(0),
            operands.get(1));
      }
      default -> throw new IllegalStateException(op);
    };
  }

  private List<Expr> operands(JsonValue json, String pointer, int min, int max) {
    if (!(json instanceof JsonArray a) || a.elements().size() < min || a.elements().size() > max) {
      error(
          "INVALID_RULE",
          pointer,
          max == min ? "expected " + min + " operands" : "expected at least " + min + " operand");
      return null;
    }
    var result = new ArrayList<Expr>();
    for (int i = 0; i < a.elements().size(); i++) {
      var e = expr(a.elements().get(i), pointer + "/" + i);
      if (e == null) return null;
      result.add(e);
    }
    return result;
  }

  // ---------------------------------------------------------------- shared helpers

  record At(JsonValue json, String pointer) {}

  /** A JSON object being read, with its pointer. */
  final class Obj {
    private final JsonObject o;
    private final String pointer;

    Obj(JsonObject o, String pointer) {
      this.o = o;
      this.pointer = pointer;
    }

    String pointer() {
      return pointer;
    }

    JsonValue get(String key) {
      return o.members().get(key);
    }

    String string(String key, boolean required) {
      var v = get(key);
      if (v == null) {
        if (required) error("MISSING_KEY", pointer + "/" + key, key + " is required");
        return null;
      }
      return text(new At(v, pointer + "/" + key));
    }

    Integer integer(String key, boolean required) {
      var v = get(key);
      if (v == null) {
        if (required) error("MISSING_KEY", pointer + "/" + key, key + " is required");
        return null;
      }
      if (v instanceof JsonNumber n && n.lexeme().matches("-?\\d{1,9}"))
        return Integer.parseInt(n.lexeme());
      error("INVALID_DEFINITION", pointer + "/" + key, "expected an integer");
      return null;
    }

    BigDecimal decimal(String key) {
      var v = get(key);
      if (v == null) {
        error("MISSING_KEY", pointer + "/" + key, key + " is required");
        return null;
      }
      if (v instanceof JsonNumber n && n.lexeme().matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?"))
        return new BigDecimal(n.lexeme());
      error("INVALID_DEFINITION", pointer + "/" + key, "expected a number");
      return null;
    }

    boolean bool(String key) {
      var v = get(key);
      if (v == null) return false;
      if (v instanceof JsonBoolean b) return b.value();
      error("INVALID_DEFINITION", pointer + "/" + key, "expected true or false");
      return false;
    }

    List<At> list(String key) {
      var v = get(key);
      if (v == null) return List.of();
      if (!(v instanceof JsonArray a)) {
        error("INVALID_DEFINITION", pointer + "/" + key, "expected an array");
        return List.of();
      }
      var result = new ArrayList<At>();
      for (int i = 0; i < a.elements().size(); i++)
        result.add(new At(a.elements().get(i), pointer + "/" + key + "/" + i));
      return result;
    }
  }

  /** The object at {@code pointer}, checking its keys; null (reported) if not an object. */
  Obj object(JsonValue json, String pointer, String kind) {
    if (!(json instanceof JsonObject o)) {
      error("INVALID_DEFINITION", pointer, "expected an object");
      return null;
    }
    var allowed = keys(schemaVersion).get(kind);
    for (var key : o.members().keySet())
      if (!allowed.contains(key) && !(pointer.isEmpty() && key.equals("$schema")))
        error("UNKNOWN_KEY", pointer + "/" + escape(key), "unknown key " + key);
    return new Obj(o, pointer);
  }

  private String text(At at) {
    if (at.json() instanceof JsonString s) return s.value();
    error("INVALID_DEFINITION", at.pointer(), "expected a string");
    return null;
  }

  private Set<StereotypeId> stereotypes(Obj o, String key, boolean required) {
    var result = new TreeSet<StereotypeId>();
    if (o.get(key) == null && required)
      error("MISSING_KEY", o.pointer() + "/" + key, key + " is required");
    for (var t : o.list(key)) {
      var name = text(t);
      var id = name == null ? null : stereotypeId(name, t.pointer());
      if (id != null && !result.add(id)) error("INVALID_DEFINITION", t.pointer(), "repeated " + id);
    }
    return result;
  }

  private StereotypeId stereotypeId(String name, String pointer) {
    return qualified(name, pointer, Ids.NAME, "stereotype").map(StereotypeId::parse).orElse(null);
  }

  private Optional<String> qualified(String name, String pointer, Pattern local, String what) {
    var q = Ids.qualify(namespace, name);
    if (Ids.isQualified(q, local)) return Optional.of(q);
    error("INVALID_ID", pointer, "not a " + what + " ID: " + name);
    return Optional.empty();
  }

  private void error(String code, String pointer, String message) {
    problems.add(Diagnostic.error(code, file + "#" + pointer, message));
  }

  private void warning(String code, String pointer, String message) {
    problems.add(Diagnostic.warning(code, file + "#" + pointer, message));
  }

  private static int errorCount(List<Diagnostic> problems) {
    return (int) problems.stream().filter(Diagnostic::isError).count();
  }

  /** JSON Pointer escaping of one reference token (RFC 6901). */
  static String escape(String token) {
    return token.replace("~", "~0").replace("/", "~1");
  }
}
