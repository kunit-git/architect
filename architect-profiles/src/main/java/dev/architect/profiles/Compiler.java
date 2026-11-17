package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Ids;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.ValuePath;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import java.util.*;
import java.util.function.Function;

/**
 * Compiles a resolved profile closure into a {@link ProfileEnvironment} (ADR 0012 §4). It reads
 * every definition file, then checks what JSON shape cannot: identities and namespaces, references
 * to stereotypes, properties, roles, presentations, recipes and assets, inheritance (C3
 * linearization, cycles, ambiguous and incompatible declarations, invalid narrowing), rules,
 * recipes, notation templates and capabilities. Declaration order never chooses a winner: a member
 * inherited from two unrelated declarations is ambiguous unless a more specific stereotype
 * redeclares it. Every problem has a stable code and the {@code <package>/<file>#<pointer>} of the
 * offending definition (docs/profile-definition.md lists the codes).
 */
public final class Compiler {
  /** The environment, or null when there are errors, and every problem found. */
  public record Compiled(ProfileEnvironment environment, List<Diagnostic> problems) {
    public Compiled {
      problems = problems.stream().sorted(Diagnostic.ORDER).toList();
    }

    public boolean ok() {
      return environment != null;
    }
  }

  private final Resolver.Resolution resolution;
  private final Capabilities capabilities;
  private final List<Diagnostic> problems = new ArrayList<>();
  private final Map<ProfileId, Set<String>> visible = new HashMap<>();
  private final Map<String, ProfilePackage> packageOfFile = new HashMap<>();
  private final SortedMap<StereotypeId, Stereotype> stereotypes = new TreeMap<>();
  private final SortedMap<DiagramTypeId, DiagramType> diagrams = new TreeMap<>();
  private final SortedMap<String, Notation> notations = new TreeMap<>();
  private final List<Constraint> constraints = new ArrayList<>();
  private final Map<StereotypeId, List<StereotypeId>> linearization = new HashMap<>();
  private final Map<StereotypeId, List<PropertyDescriptor>> properties = new HashMap<>();
  private final Map<StereotypeId, List<Role>> roles = new HashMap<>();
  private final Map<StereotypeId, List<Containment>> containments = new HashMap<>();
  private final Map<StereotypeId, OrderScope> orderScopes = new HashMap<>();
  private final Set<StereotypeId> cyclic = new HashSet<>();

  private Compiler(Resolver.Resolution resolution, Capabilities capabilities) {
    this.resolution = resolution;
    this.capabilities = capabilities;
    problems.addAll(resolution.problems());
  }

  public static Compiled compile(Resolver.Resolution resolution, Capabilities capabilities) {
    if (!resolution.ok()) return new Compiled(null, resolution.problems());
    return new Compiler(resolution, capabilities).run();
  }

  private Compiled run() {
    for (var p : resolution.packages()) {
      var namespaces = new HashSet<String>(Set.of(p.id().value()));
      for (var d : p.manifest().dependencies())
        namespaces.addAll(visible.getOrDefault(d.id(), Set.of()));
      visible.put(p.id(), namespaces);
      packageOfFile.put(p.key() + "/" + ProfileManifest.FILE, p);
      read(p);
    }
    resolveDiagrams();
    for (var p : resolution.packages()) checkCapabilities(p);
    checkOneVersionPerCapability(resolution.packages());
    inheritance();
    for (var s : stereotypes.values()) checkStereotype(s);
    for (var s : stereotypes.values()) if (!cyclic.contains(s.id())) checkRoles(s);
    derivationCycles();
    for (var p : resolution.packages()) checkRoot(p);
    for (var n : notations.values()) checkNotation(n);
    for (var d : diagramDefinitions)
      switch (d) {
        case DefinitionReader.DiagramDefinition.Declared declared ->
            checkDiagram(declared.type(), diagrams.get(declared.type().id()));
        case DefinitionReader.DiagramDefinition.Extension e -> {
          if (applied.contains(e))
            checkDiagram(e.contribution(), diagrams.get(e.contribution().id()));
        }
      }
    var codes = new HashSet<String>();
    for (var c : constraints) {
      if (!codes.add(c.code()))
        error(
            "DUPLICATE_ID",
            c.source() + "#/code",
            "constraint code " + c.code() + " is declared twice");
      if (Conformance.CODES.contains(c.code()))
        error("RESERVED_CODE", c.source() + "#/code", c.code() + " is a built-in diagnostic code");
      checkConstraint(c);
    }
    var root = resolution.root();
    var entry = new ArrayList<>(root.manifest().entryDiagrams());
    for (int i = 0; i < entry.size(); i++)
      if (!diagrams.containsKey(entry.get(i)) || !visibleFrom(root, entry.get(i).namespace()))
        error(
            "UNKNOWN_DIAGRAM_TYPE",
            root.key() + "/" + ProfileManifest.FILE + "#/entryPoints/diagrams/" + i,
            "no diagram type " + entry.get(i));
    if (entry.isEmpty())
      diagrams.keySet().stream()
          .filter(d -> d.namespace().equals(root.id().value()))
          .forEach(entry::add);
    if (problems.stream().anyMatch(Diagnostic::isError)) return new Compiled(null, problems);
    var environment =
        new ProfileEnvironment(
            resolution.lock(),
            resolution.packages(),
            stereotypes,
            linearization,
            properties,
            roles,
            containments,
            orderScopes,
            diagrams,
            entry,
            notations,
            constraints,
            capabilities);
    var libraries = libraries(environment);
    existingPlacements(libraries);
    if (problems.stream().anyMatch(Diagnostic::isError)) return new Compiled(null, problems);
    return new Compiled(environment.withLibraries(libraries), problems);
  }

  // ---------------------------------------------------------------- reading

  private void read(ProfilePackage p) {
    var files = p.manifest().files();
    for (var path : files.stereotypes())
      parse(p, path)
          .map(r -> r.stereotype(json(p, path)))
          .ifPresent(
              s -> {
                if (own(p, s.id().namespace(), s.source() + "#/id")
                    && stereotypes.putIfAbsent(s.id(), s) != null)
                  error(
                      "DUPLICATE_ID",
                      s.source() + "#/id",
                      "stereotype " + s.id() + " is declared twice");
              });
    for (var path : files.diagrams())
      parse(p, path)
          .map(r -> r.diagramDefinition(json(p, path)))
          .ifPresent(
              definition -> {
                if (definition instanceof DefinitionReader.DiagramDefinition.Declared declared) {
                  var d = declared.type();
                  if (!own(p, d.id().namespace(), d.source() + "#/id")) return;
                  if (diagrams.putIfAbsent(d.id(), d) != null)
                    error(
                        "DUPLICATE_ID",
                        d.source() + "#/id",
                        "diagram type " + d.id() + " is declared twice");
                  else diagramDefinitions.add(definition);
                } else diagramDefinitions.add(definition);
              });
    for (var path : files.notation())
      parse(p, path)
          .map(r -> r.notation(json(p, path)))
          .ifPresent(
              n -> {
                if (own(p, Ids.namespaceOf(n.id()), n.source() + "#/id")
                    && notations.putIfAbsent(n.id(), n) != null)
                  error(
                      "DUPLICATE_ID",
                      n.source() + "#/id",
                      "presentation " + n.id() + " is declared twice");
              });
    for (var path : files.rules())
      parse(p, path).map(r -> r.constraint(json(p, path))).ifPresent(constraints::add);
    for (var path : files.libraries())
      parse(p, path)
          .map(r -> r.library(json(p, path)))
          .ifPresent(l -> libraryFiles.add(Map.entry(p.key() + "/" + path, l)));
  }

  private final List<Map.Entry<String, DefinitionReader.LibraryFile>> libraryFiles =
      new ArrayList<>();

  // ---------------------------------------------------------------- diagram extension (ADR 0019)

  /** Every diagram file's definition, in closure order and then file order. */
  private final List<DefinitionReader.DiagramDefinition> diagramDefinitions = new ArrayList<>();

  /** The extensions merged into their target; the others have a diagnostic. */
  private final Set<DefinitionReader.DiagramDefinition.Extension> applied = new HashSet<>();

  /**
   * Merges extensions and inheriting types into {@link #diagrams}, package by package in closure
   * order: a package's extensions in file order, then its inheriting types, then the qualified
   * recipe references of its tools (ADR 0019 §2).
   */
  private void resolveDiagrams() {
    for (var p : resolution.packages()) {
      var mine = diagramDefinitions.stream().filter(d -> packageOf(d.source()) == p).toList();
      for (var d : mine)
        if (d instanceof DefinitionReader.DiagramDefinition.Extension e) extend(p, e);
      var inheriting = new LinkedHashMap<DiagramTypeId, DiagramTypeId>();
      for (var d : mine)
        if (d instanceof DefinitionReader.DiagramDefinition.Declared declared
            && declared.inherits() != null)
          inheriting.put(declared.type().id(), declared.inherits());
      var done = new HashSet<DiagramTypeId>();
      for (var id : inheriting.keySet()) inherit(p, id, inheriting, done, new HashSet<>());
      if (p.manifest().schemaVersion() >= 2)
        for (var d : mine)
          if (d instanceof DefinitionReader.DiagramDefinition.Declared declared)
            diagrams.computeIfPresent(declared.type().id(), (id, t) -> withReferencedRecipes(p, t));
    }
  }

  /** The diagram type {@code id} if it exists and {@code p} sees it; reports otherwise. */
  private DiagramType baseType(ProfilePackage p, DiagramTypeId id, String where) {
    var base = diagrams.get(id);
    if (base == null || !visibleFrom(p, id.namespace())) {
      error("UNKNOWN_DIAGRAM_TYPE", where, "no diagram type " + id);
      return null;
    }
    if (!base.graphical()) {
      error("INVALID_DEFINITION", where, id + " is not drawn and cannot be extended or inherited");
      return null;
    }
    return base;
  }

  private void extend(ProfilePackage p, DefinitionReader.DiagramDefinition.Extension e) {
    var c = e.contribution();
    var at = c.source() + "#";
    if (c.id().namespace().equals(p.id().value())) {
      error("INVALID_DEFINITION", at + "/extend", "a package extends its dependencies' types");
      return;
    }
    var base = baseType(p, c.id(), at + "/extend");
    if (base == null) return;
    var presentations = new ArrayList<>(base.presentations());
    for (var id : c.presentations()) if (!presentations.contains(id)) presentations.add(id);
    var nesting = new ArrayList<>(base.nesting());
    for (var n : c.nesting()) if (!nesting.contains(n)) nesting.add(n);
    var recipes = new ArrayList<>(base.recipes());
    for (int i = 0; i < c.recipes().size(); i++) {
      var r = c.recipes().get(i);
      if (base.recipe(r.id()).isPresent())
        error(
            "DUPLICATE_ID",
            at + "/recipes/" + i + "/id",
            "recipe " + r.id() + " is already in " + base.id());
      else recipes.add(r);
    }
    var toolIds = new HashSet<String>();
    for (var g : base.palette()) for (var t : g.tools()) toolIds.add(t.id());
    var palette = new ArrayList<>(base.palette());
    for (int g = 0; g < c.palette().size(); g++) {
      var group = c.palette().get(g);
      var tools = new ArrayList<DiagramType.Tool>();
      for (int i = 0; i < group.tools().size(); i++) {
        var t = group.tools().get(i);
        if (toolIds.contains(t.id()))
          error(
              "DUPLICATE_ID",
              at + "/palette/" + g + "/tools/" + i + "/id",
              "tool " + t.id() + " is already in " + base.id());
        else tools.add(t);
      }
      var existing = -1;
      for (int i = 0; i < palette.size(); i++)
        if (palette.get(i).label().equals(group.label())) existing = i;
      if (existing < 0) palette.add(new DiagramType.PaletteGroup(group.label(), tools));
      else {
        var merged = new ArrayList<>(palette.get(existing).tools());
        merged.addAll(tools);
        palette.set(existing, new DiagramType.PaletteGroup(group.label(), merged));
      }
    }
    var contributions = new ArrayList<>(base.contributions());
    contributions.add(c.source());
    var merged =
        base.with(
            base.owners(),
            presentations,
            palette,
            recipes,
            nesting,
            base.layout(),
            base.frame(),
            base.subject(),
            contributions);
    diagrams.put(base.id(), withReferencedRecipes(p, merged));
    applied.add(e);
  }

  /** Resolves the inheriting type {@code id} of {@code p}, its base first when {@code p} has it. */
  private void inherit(
      ProfilePackage p,
      DiagramTypeId id,
      Map<DiagramTypeId, DiagramTypeId> inheriting,
      Set<DiagramTypeId> done,
      Set<DiagramTypeId> visiting) {
    if (done.contains(id)) return;
    var own = diagrams.get(id);
    var at = own.source() + "#/inherits";
    if (!visiting.add(id)) {
      error("INVALID_DEFINITION", at, id + " inherits from itself");
      done.add(id);
      return;
    }
    var baseId = inheriting.get(id);
    if (inheriting.containsKey(baseId)) inherit(p, baseId, inheriting, done, visiting);
    done.add(id);
    var base = baseType(p, baseId, at);
    if (base == null) return;
    var presentations = new ArrayList<>(base.presentations());
    for (var x : own.presentations()) if (!presentations.contains(x)) presentations.add(x);
    var nesting = new ArrayList<>(base.nesting());
    for (var n : own.nesting()) if (!nesting.contains(n)) nesting.add(n);
    var recipes = new ArrayList<>(base.recipes());
    for (int i = 0; i < own.recipes().size(); i++) {
      var r = own.recipes().get(i);
      if (base.recipe(r.id()).isPresent())
        error(
            "DUPLICATE_ID",
            own.source() + "#/recipes/" + i + "/id",
            "recipe " + r.id() + " is inherited from " + base.id());
      else recipes.add(r);
    }
    var ownFrame = own.frame() != null || own.subject() != null;
    var contributions = new ArrayList<String>();
    contributions.add(base.source());
    contributions.addAll(base.contributions());
    diagrams.put(
        id,
        own.with(
            own.owners().isEmpty() ? base.owners() : own.owners(),
            presentations,
            own.palette(),
            recipes,
            nesting,
            own.layout() == null ? base.layout() : own.layout(),
            ownFrame ? own.frame() : base.frame(),
            ownFrame ? own.subject() : base.subject(),
            contributions));
  }

  /**
   * {@code type} with a copy of each recipe its tools name as {@code <diagram type>#<recipe>},
   * under that name, from a diagram type that {@code p} sees. Unresolved names are left for {@link
   * #checkDiagram} to report.
   */
  private DiagramType withReferencedRecipes(ProfilePackage p, DiagramType type) {
    if (p.manifest().schemaVersion() < 2) return type;
    var recipes = new ArrayList<>(type.recipes());
    for (var g : type.palette())
      for (var t : g.tools()) {
        var hash = t.recipe().lastIndexOf('#');
        if (hash < 0 || type.recipe(t.recipe()).isPresent()) continue;
        if (recipes.stream().anyMatch(r -> r.id().equals(t.recipe()))) continue;
        var typeName = Ids.qualify(p.id().value(), t.recipe().substring(0, hash));
        if (!Ids.isQualified(typeName, Ids.NAME)) continue;
        var source = DiagramTypeId.parse(typeName);
        var from = source.equals(type.id()) ? type : diagrams.get(source);
        if (from == null || !visibleFrom(p, source.namespace())) continue;
        from.recipe(t.recipe().substring(hash + 1))
            .ifPresent(r -> recipes.add(new Recipe(t.recipe(), r.label(), r.inputs(), r.steps())));
      }
    if (recipes.size() == type.recipes().size()) return type;
    return type.with(
        type.owners(),
        type.presentations(),
        type.palette(),
        recipes,
        type.nesting(),
        type.layout(),
        type.frame(),
        type.subject(),
        type.contributions());
  }

  /**
   * Decodes every library's items against the compiled stereotypes and checks them: known concrete
   * stereotypes visible to the package, values of the right shape and no derived ones, unique IDs,
   * owners that are earlier items of the same library and may own them, and references that stay
   * within the libraries the package sees.
   */
  private SortedMap<String, Library> libraries(ProfileEnvironment env) {
    var out = new TreeMap<String, Library>();
    var owners = new HashMap<UUID, String>();
    var pointers = new HashMap<UUID, String>();
    for (var entry : libraryFiles) {
      var file = entry.getKey();
      var definition = entry.getValue();
      var p = packageOf(file);
      var items = new ArrayList<dev.architect.model.generic.Item>();
      var byId = new HashMap<UUID, dev.architect.model.generic.Item>();
      var lastOrder = new HashMap<UUID, dev.architect.model.OrderKey>();
      for (var at : definition.items()) {
        var where = file + "#" + at.pointer();
        dev.architect.model.generic.Item item;
        try {
          item = ValueCodec.decode(env, at.json());
        } catch (IllegalArgumentException e) {
          error("INVALID_LIBRARY", where, e.getMessage());
          continue;
        }
        var stereotype = env.stereotype(item.stereotype()).orElseThrow();
        if (!visibleFrom(p, item.stereotype().namespace()))
          error("NOT_IN_CLOSURE", where + "/stereotype", item.stereotype() + " is not visible");
        if (stereotype.isAbstract())
          error("ABSTRACT_STEREOTYPE", where + "/stereotype", item.stereotype() + " is abstract");
        for (var key : item.values().keySet())
          if (env.property(item.stereotype(), key).map(PropertyDescriptor::derived).orElse(false))
            error("DERIVED_STORED", where + "/properties/" + key, key + " is derived");
        if (owners.putIfAbsent(item.id(), definition.id()) != null) {
          error("DUPLICATE_ID", where + "/id", "library item " + item.id() + " is declared twice");
          continue;
        }
        if (item.ownerId() == null) {
          if (item.ownerRole() != null || item.order() != null)
            error(
                "INVALID_LIBRARY",
                where,
                "a top-level library item takes its owner role and order from where it is added");
        } else {
          var owner = byId.get(item.ownerId());
          if (owner == null)
            error(
                "INVALID_LIBRARY",
                where + "/ownerId",
                "the owner of a library item is an earlier item of the same library");
          else if (!env.canOwn(owner.stereotype(), item.stereotype()))
            error(
                "OWNER_NOT_ALLOWED",
                where + "/ownerId",
                owner.stereotype() + " cannot own " + item.stereotype());
          else if (item.ownerRole() != null
              && !env.ownerRoles(owner.stereotype(), item.stereotype()).contains(item.ownerRole()))
            error(
                "INVALID_OWNER_ROLE",
                where + "/ownerRole",
                owner.stereotype() + " holds no " + item.stereotype() + " in " + item.ownerRole());
        }
        // A nested item of an ordered stereotype without a key follows its earlier siblings.
        if (item.ownerId() != null
            && item.order() == null
            && env.orderScope(item.stereotype()).isPresent()) {
          var owner = item.ownerId();
          var last = lastOrder.get(owner);
          item = item.withOrder(dev.architect.model.OrderKey.between(last, null));
        }
        if (item.ownerId() != null && item.order() != null)
          lastOrder.put(item.ownerId(), item.order());
        byId.put(item.id(), item);
        pointers.put(item.id(), where);
        items.add(item);
      }
      out.put(
          definition.id(),
          new Library(
              definition.id(),
              definition.label(),
              definition.description(),
              items,
              file,
              definition.resident()));
    }
    // References may name items of the library itself or of libraries the package can see.
    for (var library : out.values()) {
      var p = packageOf(library.source());
      for (var item : library.items()) {
        for (var r : Values.references(env, item)) {
          var target = owners.get(r.target());
          if (target == null || !visibleFrom(p, target.substring(0, target.indexOf(':'))))
            error(
                "DANGLING_REFERENCE",
                pointers.get(item.id()) + "/properties/" + r.path(),
                "a library item refers only to library items, not " + r.target());
        }
      }
    }
    return out;
  }

  private final Map<String, JsonValue> parsed = new HashMap<>();

  private Optional<DefinitionReader> parse(ProfilePackage p, String path) {
    var file = p.key() + "/" + path;
    packageOfFile.put(file, p);
    try {
      parsed.put(file, StrictJson.parse(p.bytes(path).orElseThrow()));
      return Optional.of(
          new DefinitionReader(p.id().value(), file, problems, p.manifest().schemaVersion()));
    } catch (JsonSyntaxException e) {
      error("INVALID_JSON", file, e.getMessage());
      return Optional.empty();
    }
  }

  private JsonValue json(ProfilePackage p, String path) {
    return parsed.get(p.key() + "/" + path);
  }

  private boolean own(ProfilePackage p, String namespace, String where) {
    if (namespace.equals(p.id().value())) return true;
    error(
        "FOREIGN_NAMESPACE",
        where,
        p.id() + " can only declare IDs in its own namespace, not " + namespace);
    return false;
  }

  private boolean visibleFrom(ProfilePackage p, String namespace) {
    return visible.get(p.id()).contains(namespace);
  }

  private ProfilePackage packageOf(String source) {
    return packageOfFile.get(source);
  }

  /** True if {@code id} names a stereotype visible from the package of {@code source}. */
  private boolean known(StereotypeId id, String source, String where) {
    if (!stereotypes.containsKey(id)) {
      error("UNKNOWN_STEREOTYPE", where, "no stereotype " + id);
      return false;
    }
    var p = packageOf(source);
    if (p != null && !visibleFrom(p, id.namespace())) {
      error("NOT_IN_CLOSURE", where, id + " is not in the dependencies of " + p.id());
      return false;
    }
    return true;
  }

  // ---------------------------------------------------------------- inheritance

  private void inheritance() {
    for (var s : stereotypes.values())
      for (int i = 0; i < s.specializes().size(); i++)
        known(s.specializes().get(i), s.source(), s.source() + "#/specializes/" + i);
    for (var id : stereotypes.keySet()) {
      var seen = new HashSet<StereotypeId>();
      var queue = new ArrayDeque<>(parents(id));
      while (!queue.isEmpty()) {
        var next = queue.poll();
        if (next.equals(id)) {
          cyclic.add(id);
          error(
              "INHERITANCE_CYCLE",
              stereotypes.get(id).source() + "#/specializes",
              id + " specializes itself");
          break;
        }
        if (seen.add(next)) queue.addAll(parents(next));
      }
    }
    for (var id : stereotypes.keySet()) linearize(id);
    for (var id : stereotypes.keySet()) {
      properties.put(
          id,
          members(
              id, s -> s.properties(), PropertyDescriptor::key, "AMBIGUOUS_PROPERTY", "property"));
      roles.put(id, members(id, Stereotype::roles, Role::id, "AMBIGUOUS_ROLE", "role"));
      containments.put(
          id,
          members(
              id,
              Stereotype::contains,
              Containment::role,
              "AMBIGUOUS_CONTAINMENT",
              "containment role"));
      for (var s : linearization.get(id))
        if (stereotypes.get(s).orderScope() != null) {
          orderScopes.put(id, stereotypes.get(s).orderScope());
          break;
        }
    }
  }

  private List<StereotypeId> parents(StereotypeId id) {
    var s = stereotypes.get(id);
    return s == null
        ? List.of()
        : s.specializes().stream().filter(stereotypes::containsKey).toList();
  }

  /** C3 linearization, most specific first; a failure is INCONSISTENT_HIERARCHY. */
  private List<StereotypeId> linearize(StereotypeId id) {
    var done = linearization.get(id);
    if (done != null) return done;
    if (cyclic.contains(id) || parents(id).stream().anyMatch(cyclic::contains)) {
      linearization.put(id, List.of(id));
      return linearization.get(id);
    }
    var sequences = new ArrayList<List<StereotypeId>>();
    for (var parent : parents(id)) sequences.add(new ArrayList<>(linearize(parent)));
    sequences.add(new ArrayList<>(parents(id)));
    var result = new ArrayList<StereotypeId>(List.of(id));
    while (sequences.stream().anyMatch(l -> !l.isEmpty())) {
      StereotypeId head = null;
      for (var l : sequences) {
        if (l.isEmpty()) continue;
        var candidate = l.getFirst();
        if (sequences.stream().noneMatch(o -> o.indexOf(candidate) > 0)) {
          head = candidate;
          break;
        }
      }
      if (head == null) {
        error(
            "INCONSISTENT_HIERARCHY",
            stereotypes.get(id).source() + "#/specializes",
            "no consistent linearization of " + id + "'s specializations (C3)");
        for (var l : sequences) for (var s : l) if (!result.contains(s)) result.add(s);
        break;
      }
      result.add(head);
      for (var l : sequences) if (!l.isEmpty() && l.getFirst().equals(head)) l.removeFirst();
    }
    linearization.put(id, List.copyOf(result));
    return linearization.get(id);
  }

  /**
   * The effective members of one kind: for each key, the declaration of the most specific declarer,
   * which must specialize every other declarer; ordered most general declarer first.
   */
  private <T> List<T> members(
      StereotypeId id,
      Function<Stereotype, List<T>> declared,
      Function<T, String> key,
      String ambiguous,
      String what) {
    var lin = linearization.get(id);
    var declarers = new LinkedHashMap<String, List<StereotypeId>>();
    for (var s : lin.reversed())
      for (var m : declared.apply(stereotypes.get(s)))
        declarers.computeIfAbsent(key.apply(m), k -> new ArrayList<>()).add(s);
    var result = new ArrayList<T>();
    for (var e : declarers.entrySet()) {
      var candidates = e.getValue();
      StereotypeId winner = null;
      for (var c : candidates)
        if (candidates.stream().allMatch(o -> linearization.get(c).contains(o))) winner = c;
      if (winner == null) {
        var ambiguousInParent =
            parents(id).stream().anyMatch(p -> unresolved(p, e.getKey(), declared, key));
        if (!ambiguousInParent)
          error(
              ambiguous,
              stereotypes.get(id).source() + "#/specializes",
              id
                  + " inherits "
                  + what
                  + " "
                  + e.getKey()
                  + " from both "
                  + candidates.get(0)
                  + " and "
                  + candidates.get(1)
                  + "; redeclare it to resolve");
        winner = candidates.getFirst();
      }
      var w = winner;
      declared.apply(stereotypes.get(w)).stream()
          .filter(m -> key.apply(m).equals(e.getKey()))
          .findFirst()
          .ifPresent(result::add);
    }
    return List.copyOf(result);
  }

  private <T> boolean unresolved(
      StereotypeId id, String k, Function<Stereotype, List<T>> declared, Function<T, String> key) {
    var candidates = new ArrayList<StereotypeId>();
    for (var s : linearization.get(id))
      if (declared.apply(stereotypes.get(s)).stream().anyMatch(m -> key.apply(m).equals(k)))
        candidates.add(s);
    if (candidates.isEmpty()) return false;
    return candidates.stream()
        .noneMatch(c -> candidates.stream().allMatch(o -> linearization.get(c).contains(o)));
  }

  // ---------------------------------------------------------------- stereotypes

  private void checkStereotype(Stereotype s) {
    var at = s.source() + "#";
    var own = s.properties();
    for (int i = 0; i < own.size(); i++) {
      var p = own.get(i);
      var where = at + "/properties/" + i;
      checkType(s.source(), where + "/type", p.type());
      switch (p.derivation()) {
        case null -> {}
        case PropertyDescriptor.DerivedBy.ByCapability c ->
            declaredCapability(packageOf(s.source()), c.id(), where + "/derivation");
        case PropertyDescriptor.DerivedBy.ByExpression e ->
            checkExpr(e.expr(), Set.of("self"), packageOf(s.source()), where + "/derivation/expr");
      }
      for (var ancestor : linearization.get(s.id()).subList(1, linearization.get(s.id()).size()))
        for (var q : stereotypes.get(ancestor).properties())
          if (q.key().equals(p.key())) checkOverride(where, p, q, ancestor);
    }
    var effective = properties.get(s.id());
    if (s.viewContent() != null
        && effective.stream()
            .noneMatch(
                p ->
                    p.key().equals(s.viewContent())
                        && p.many()
                        && p.type() instanceof ValueType.Reference))
      error(
          "UNKNOWN_PROPERTY",
          at + "/viewContent",
          s.id() + " has no many-valued reference property " + s.viewContent());
    for (int i = 0; i < s.roles().size(); i++)
      checkRole(s, effective, s.roles().get(i), at + "/roles/" + i);
    for (int i = 0; i < s.contains().size(); i++) {
      var c = s.contains().get(i);
      var targets = new ArrayList<>(c.targets());
      for (int j = 0; j < targets.size(); j++)
        known(targets.get(j), s.source(), at + "/contains/" + i + "/targets/" + j);
      if (c.targets().isEmpty())
        error(
            "INVALID_DEFINITION",
            at + "/contains/" + i + "/targets",
            "a containment role has targets");
    }
    if (s.orderScope() instanceof OrderScope.ByReference r) {
      var p = effective.stream().filter(d -> d.key().equals(r.key())).findFirst();
      if (p.isEmpty() || p.get().many() || !(p.get().type() instanceof ValueType.Reference))
        error(
            "INVALID_ORDER_SCOPE",
            at + "/orderScope",
            r.key() + " is not a single reference property");
    }
  }

  private void checkType(String source, String where, ValueType type) {
    switch (type) {
      case ValueType.Reference r -> {
        var targets = new ArrayList<>(r.targets());
        for (int i = 0; i < targets.size(); i++)
          known(targets.get(i), source, where + "/reference/" + i);
      }
      case ValueType.Structure st -> {
        for (int i = 0; i < st.fields().size(); i++)
          checkType(source, where + "/fields/" + i + "/type", st.fields().get(i).type());
      }
      case ValueType.Enumeration e -> {
        if (e.literals().isEmpty() || new HashSet<>(e.literals()).size() != e.literals().size())
          error("INVALID_ENUMERATION", where + "/enum", "literals are empty or repeated");
      }
      case ValueType.Primitive p -> {}
    }
  }

  private void checkOverride(
      String where, PropertyDescriptor p, PropertyDescriptor q, StereotypeId ancestor) {
    var base = ancestor + "/" + q.key();
    // A specialization may compute an inherited stored value, but cannot make a derived
    // value writable. Its value type and multiplicity must still narrow the inherited ones.
    if (p.role() != null && q.role() != null && p.role() != q.role()) {
      error(
          "INCOMPATIBLE_OVERRIDE",
          where + "/role",
          "redeclares " + base + " with the role " + p.role().jsonName());
      return;
    }
    if ((q.derived() && !p.derived()) || p.many() != q.many() || !sameKind(p.type(), q.type())) {
      error(
          "INCOMPATIBLE_OVERRIDE",
          where,
          "redeclares " + base + " with another type, cardinality or derivation");
      return;
    }
    var narrower =
        p.lower() >= q.lower() && (q.upper() == -1 || (p.upper() != -1 && p.upper() <= q.upper()));
    var typeNarrower =
        switch (p.type()) {
          case ValueType.Enumeration e ->
              new HashSet<>(((ValueType.Enumeration) q.type()).literals())
                  .containsAll(e.literals());
          case ValueType.Reference r -> {
            var general = ((ValueType.Reference) q.type()).targets();
            yield general.isEmpty()
                || (!r.targets().isEmpty()
                    && r.targets().stream()
                        .allMatch(t -> general.stream().anyMatch(g -> isA(t, g))));
          }
          default -> true;
        };
    if (!narrower || !typeNarrower)
      error(
          "INVALID_NARROWING",
          where,
          "widens " + base + " (" + q.multiplicity() + "); a redeclaration may only narrow it");
  }

  private boolean isA(StereotypeId id, StereotypeId general) {
    return linearization.getOrDefault(id, List.of(id)).contains(general);
  }

  private static boolean sameKind(ValueType a, ValueType b) {
    return switch (a) {
      case ValueType.Primitive p -> p == b;
      case ValueType.Enumeration e -> b instanceof ValueType.Enumeration;
      case ValueType.Reference r -> b instanceof ValueType.Reference;
      case ValueType.Structure s -> s.equals(b);
    };
  }

  private void checkRole(
      Stereotype s, List<PropertyDescriptor> effective, Role role, String where) {
    switch (role) {
      case Role.Owner o -> {
        var targets = new ArrayList<>(o.targets());
        for (int i = 0; i < targets.size(); i++)
          known(targets.get(i), s.source(), where + "/owner/" + i);
      }
      case Role.Property p -> {
        var property = effective.stream().filter(d -> d.key().equals(p.key())).findFirst();
        if (property.isEmpty() || !(property.get().type() instanceof ValueType.Reference))
          error("INVALID_ROLE", where + "/property", p.key() + " is not a reference property");
      }
      case Role.Ends e -> {
        var property = effective.stream().filter(d -> d.key().equals(e.key())).findFirst();
        var valid =
            property.isPresent()
                && property.get().many()
                && property.get().type() instanceof ValueType.Structure st
                && st.identified()
                && st.field(e.typeField())
                    .map(f -> f.type() instanceof ValueType.Reference)
                    .orElse(false);
        if (!valid)
          error(
              "INVALID_ROLE",
              where + "/ends",
              e.key() + " is not a list of identified ends with a reference " + e.typeField());
      }
    }
  }

  private void checkRoot(ProfilePackage p) {
    var root = p.manifest().rootStereotype();
    var where = p.key() + "/" + ProfileManifest.FILE + "#/rootStereotype";
    if (!known(root, p.key() + "/" + ProfileManifest.FILE, where)) return;
    if (stereotypes.get(root).isAbstract() || !roles.get(root).isEmpty())
      error("ROOT_STEREOTYPE", where, root + " is abstract or a connection");
    // Schema 2 only, so a schema 1 package compiles with the same problems as before.
    if (cyclic.contains(root) || p.manifest().schemaVersion() < 2) return;
    if (roleProperty(root, PropertyRole.NAME).isEmpty())
      problems.add(
          Diagnostic.warning(
              "ROOT_WITHOUT_NAME",
              where,
              root + " has no name property, so new models and the model tree have no name"));
  }

  /** As {@link ProfileEnvironment#roleProperty}, over the compiler's tables. */
  private Optional<PropertyDescriptor> roleProperty(StereotypeId id, PropertyRole role) {
    for (var s : linearization.get(id))
      for (var p : stereotypes.get(s).properties())
        if (p.role() == role)
          return properties.get(id).stream().filter(q -> q.key().equals(p.key())).findFirst();
    if (role.defaultKey() == null) return Optional.empty();
    return properties.get(id).stream()
        .filter(q -> q.key().equals(role.defaultKey()))
        .filter(
            q ->
                !q.many()
                    && q.type() == ValueType.Primitive.TEXT
                    && (role != PropertyRole.NAME || !q.derived()))
        .findFirst();
  }

  /**
   * A role is declared on at most one property of a stereotype's linearization, unless the most
   * specific declarer specializes every other one (ADR 0019 §4).
   */
  private void checkRoles(Stereotype s) {
    for (var role : PropertyRole.values()) {
      var declarers = new ArrayList<StereotypeId>();
      var keys = new TreeSet<String>();
      for (var d : linearization.get(s.id()))
        for (var p : stereotypes.get(d).properties())
          if (p.role() == role) {
            if (!declarers.contains(d)) declarers.add(d);
            keys.add(d + "/" + p.key());
          }
      if (keys.size() < 2) continue;
      var sameStereotype =
          declarers.stream()
              .anyMatch(
                  d ->
                      stereotypes.get(d).properties().stream().filter(p -> p.role() == role).count()
                          > 1);
      var winner =
          declarers.stream()
              .filter(c -> declarers.stream().allMatch(o -> linearization.get(c).contains(o)))
              .findFirst();
      if (sameStereotype || winner.isEmpty())
        error(
            "AMBIGUOUS_PROPERTY",
            s.source() + "#",
            s.id() + " has the role " + role.jsonName() + " on more than one property: " + keys);
    }
  }

  // ---------------------------------------------------------------- notation

  /**
   * A link follows a multi-valued reference, or a reference field {@code to} of a list of
   * structures; its label is a template over the structure's fields.
   */
  private void checkLink(Notation n, Notation.Link link, String at, int i) {
    var where = at + "/links/" + i;
    if (link.self()) {
      if (link.to() != null)
        error("INVALID_NOTATION", where + "/to", "a link to its own line has no field to follow");
      if (roles.get(n.stereotype()).isEmpty())
        error(
            "INVALID_NOTATION",
            where + "/self",
            n.stereotype() + " is not a connection stereotype, so it has no line of its own");
      checkTemplate(
          link.label(),
          properties.get(n.stereotype()).stream().map(PropertyDescriptor::key).toList(),
          where + "/label");
      return;
    }
    if (link.owner()) {
      if (link.to() != null)
        error("INVALID_NOTATION", where + "/to", "a link to the owner has no field to follow");
      checkTemplate(
          link.label(),
          properties.get(n.stereotype()).stream().map(PropertyDescriptor::key).toList(),
          where + "/label");
      return;
    }
    var p =
        properties.get(n.stereotype()).stream()
            .filter(d -> d.key().equals(link.property()))
            .findFirst()
            .orElse(null);
    if (p == null || !p.many()) {
      error("INVALID_NOTATION", where + "/property", link.property() + " is not multi-valued");
      return;
    }
    if (p.type() instanceof ValueType.Structure st) {
      var to = st.fields().stream().filter(f -> f.key().equals(link.to())).findFirst();
      if (to.isEmpty() || !(to.get().type() instanceof ValueType.Reference) || to.get().many())
        error(
            "INVALID_NOTATION",
            where + "/to",
            link.to() + " is not a single reference field of " + link.property());
      checkTemplate(
          link.label(),
          st.fields().stream().map(PropertyDescriptor::key).toList(),
          where + "/label");
    } else if (!(p.type() instanceof ValueType.Reference) || link.to() != null)
      error(
          "INVALID_NOTATION",
          where + "/property",
          link.property() + " is not a reference or a list of structures with a reference field");
    else checkTemplate(link.label(), List.of(), where + "/label");
  }

  private void checkNotation(Notation n) {
    var at = n.source() + "#";
    if (!known(n.stereotype(), n.source(), at + "/for")) return;
    var keys = properties.get(n.stereotype()).stream().map(PropertyDescriptor::key).toList();
    checkTemplate(n.accessibility(), keys, at + "/accessibility");
    switch (n) {
      case Notation.Node node -> {
        for (int i = 0; i < node.text().size(); i++)
          checkTemplate(node.text().get(i).template(), keys, at + "/text/" + i + "/template");
        for (int i = 0; i < node.compartments().size(); i++) {
          var c = node.compartments().get(i);
          var where = at + "/compartments/" + i;
          if (c.children() != null) {
            var role =
                containments.get(n.stereotype()).stream()
                    .filter(r -> r.role().equals(c.children()))
                    .findFirst();
            if (role.isEmpty()) {
              error(
                  "INVALID_NOTATION",
                  where + "/children",
                  n.stereotype() + " has no containment role " + c.children());
              continue;
            }
            checkTemplate(c.template(), keysOf(role.get().targets()), where + "/template");
            continue;
          }
          var p =
              properties.get(n.stereotype()).stream()
                  .filter(d -> d.key().equals(c.property()))
                  .findFirst();
          if (p.isEmpty() || !p.get().many()) {
            error(
                "INVALID_NOTATION",
                where + "/property",
                c.property() + " is not a multi-valued property");
            continue;
          }
          var fields =
              p.get().type() instanceof ValueType.Structure st
                  ? st.fields().stream().map(PropertyDescriptor::key).toList()
                  : List.of("value");
          checkTemplate(c.template(), fields, where + "/template");
        }
        for (int i = 0; i < node.links().size(); i++) checkLink(n, node.links().get(i), at, i);
        for (int i = 0; i < node.stubs().size(); i++) {
          var stub = node.stubs().get(i);
          var p =
              properties.get(n.stereotype()).stream()
                  .filter(d -> d.key().equals(stub.property()))
                  .findFirst();
          if (p.isEmpty() || !p.get().many() || !(p.get().type() instanceof ValueType.Reference))
            error(
                "INVALID_NOTATION",
                at + "/stubs/" + i + "/property",
                stub.property() + " is not a multi-valued reference property");
        }
        if (node.icon() != null) {
          var icon =
              properties.get(n.stereotype()).stream()
                  .filter(d -> d.key().equals(node.icon()))
                  .findFirst();
          if (icon.isEmpty() || icon.get().many() || icon.get().type() != ValueType.Primitive.TEXT)
            error("INVALID_NOTATION", at + "/icon", node.icon() + " is not a single text property");
        }
        checkSymbol(n, node.symbol(), at + "/symbol");
        for (int i = 0; i < node.variants().size(); i++) {
          var v = node.variants().get(i);
          var where = at + "/variants/" + i;
          checkExpr(v.when(), Set.of("self"), packageOf(n.source()), where + "/when");
          checkSymbol(n, v.symbol(), where + "/symbol");
          if (v.text() != null)
            for (int j = 0; j < v.text().size(); j++)
              checkTemplate(v.text().get(j).template(), keys, where + "/text/" + j + "/template");
        }
      }
      case Notation.Edge edge -> {
        var r = roles.get(n.stereotype());
        if (r.isEmpty()) {
          error(
              "INVALID_NOTATION", at + "/for", n.stereotype() + " is not a connection stereotype");
          return;
        }
        for (var end : new String[] {edge.sourceRole(), edge.targetRole()})
          if (end != null && r.stream().noneMatch(x -> x.id().equals(end)))
            error(
                "UNKNOWN_ROLE",
                at + "/" + (end.equals(edge.sourceRole()) ? "source" : "target"),
                n.stereotype() + " has no role " + end);
        checkTemplate(edge.label(), keys, at + "/label");
        var p = packageOf(n.source());
        for (int i = 0; i < edge.variants().size(); i++) {
          var v = edge.variants().get(i);
          var where = at + "/variants/" + i;
          checkExpr(v.when(), Set.of("self"), p, where + "/when");
          checkTemplate(v.label(), keys, where + "/label");
        }
        if (edge.memberEnds() != null) {
          var shown = n.stereotype();
          var of = edge.memberEnds().of();
          if (of != null) {
            var ref =
                properties.get(n.stereotype()).stream()
                    .filter(d -> d.key().equals(of) && !d.many())
                    .map(PropertyDescriptor::type)
                    .filter(ValueType.Reference.class::isInstance)
                    .map(ValueType.Reference.class::cast)
                    .findFirst();
            if (ref.isEmpty() || ref.get().targets().size() != 1) {
              error(
                  "INVALID_NOTATION",
                  at + "/memberEnds/of",
                  of + " is not a single reference to one stereotype");
              return;
            }
            shown = ref.get().targets().iterator().next();
            var position = edge.memberEnds().sourceMember();
            if (position != null
                && properties.get(n.stereotype()).stream()
                    .noneMatch(
                        d ->
                            d.key().equals(position)
                                && !d.many()
                                && d.type() == ValueType.Primitive.INTEGER))
              error(
                  "INVALID_NOTATION",
                  at + "/memberEnds/sourceMember",
                  position + " is not a single integer property");
          } else if (edge.memberEnds().sourceMember() != null)
            error("INVALID_NOTATION", at + "/memberEnds/sourceMember", "sourceMember needs of");
          var target = shown;
          var ends =
              roles.getOrDefault(shown, List.of()).stream()
                  .filter(Role.Ends.class::isInstance)
                  .map(Role.Ends.class::cast)
                  .findFirst();
          if (ends.isEmpty()) {
            error(
                "INVALID_NOTATION",
                at + "/memberEnds",
                shown + " has no role bound to member ends");
            return;
          }
          var fields =
              properties.get(target).stream()
                  .filter(d -> d.key().equals(ends.get().key()))
                  .findFirst()
                  .map(PropertyDescriptor::type)
                  .filter(ValueType.Structure.class::isInstance)
                  .map(
                      t ->
                          ((ValueType.Structure) t)
                              .fields().stream().map(PropertyDescriptor::key).toList())
                  .orElse(List.of());
          checkTemplate(edge.memberEnds().label(), fields, at + "/memberEnds/label");
          var decorations = edge.memberEnds().decorations();
          for (int i = 0; i < decorations.size(); i++)
            checkExpr(
                decorations.get(i).when(),
                Set.of("self", "end"),
                p,
                at + "/memberEnds/decorations/" + i + "/when");
        }
      }
    }
  }

  private void checkSymbol(Notation n, String symbol, String where) {
    if (symbol == null) return;
    var p = packageOf(n.source());
    if (!p.manifest().files().assets().contains(symbol))
      error("UNKNOWN_ASSET", where, symbol + " is not an asset of " + p.id());
    else if (symbol.toLowerCase(Locale.ROOT).endsWith(".svg")) {
      var parsed = VectorSymbol.parse(p.bytes(symbol).orElseThrow());
      if (!parsed.ok())
        problems.add(
            Diagnostic.error(
                "UNSUPPORTED_SYMBOL", where, symbol + " cannot be drawn: " + parsed.problem()));
    }
  }

  /** Property keys of the stereotypes that are or specialize one of {@code targets}. */
  private List<String> keysOf(Set<StereotypeId> targets) {
    var keys = new TreeSet<String>();
    for (var s : stereotypes.keySet())
      if (targets.stream().anyMatch(t -> isA(s, t)))
        for (var p : properties.get(s)) keys.add(p.key());
    return List.copyOf(keys);
  }

  private void checkTemplate(String template, List<String> keys, String where) {
    if (template == null) return;
    try {
      for (var key : Templates.placeholders(template))
        if (!keys.contains(key))
          error("UNKNOWN_PROPERTY", where, "{" + key + "} is not one of " + keys);
    } catch (IllegalArgumentException e) {
      error("INVALID_TEMPLATE", where, e.getMessage());
    }
  }

  // ---------------------------------------------------------------- diagrams and recipes

  /**
   * Checks what one diagram file declares ({@code declared}) from its own package, against the type
   * it contributes to as merged ({@code merged}): an extension's or inheriting type's recipes are
   * checked against the presentations of the result, and its tools may run any of its recipes.
   */
  private void checkDiagram(DiagramType declared, DiagramType merged) {
    var d = declared;
    var at = d.source() + "#";
    var effective = merged.from(d.source());
    var owners = new ArrayList<>(d.owners());
    for (int i = 0; i < owners.size(); i++) known(owners.get(i), d.source(), at + "/owners/" + i);
    var p = packageOf(d.source());
    for (int i = 0; i < d.presentations().size(); i++) {
      var id = d.presentations().get(i);
      if (!notations.containsKey(id) || !visibleFrom(p, Ids.namespaceOf(id)))
        error("UNKNOWN_PRESENTATION", at + "/presentations/" + i, "no presentation " + id);
    }
    var recipeIds = new HashSet<String>();
    for (int i = 0; i < d.recipes().size(); i++) {
      var r = d.recipes().get(i);
      if (!recipeIds.add(r.id()))
        error(
            "DUPLICATE_ID",
            at + "/recipes/" + i + "/id",
            "recipe " + r.id() + " is declared twice");
      checkRecipe(effective, r, at + "/recipes/" + i);
    }
    var toolIds = new HashSet<String>();
    for (int g = 0; g < d.palette().size(); g++) {
      var tools = d.palette().get(g).tools();
      for (int i = 0; i < tools.size(); i++) {
        var where = at + "/palette/" + g + "/tools/" + i;
        var tool = tools.get(i);
        if (!toolIds.add(tool.id()))
          error("DUPLICATE_ID", where + "/id", "tool " + tool.id() + " is declared twice");
        var recipe = effective.recipe(tool.recipe());
        if (recipe.isEmpty())
          error(
              "UNKNOWN_RECIPE", where + "/recipe", "no recipe " + tool.recipe() + " in " + d.id());
        else if (!recipeIds.contains(tool.recipe()) && tool.recipe().indexOf('#') >= 0)
          // A recipe named from another type is checked against this one's presentations.
          checkRecipe(effective, recipe.get(), where + "/recipe");
      }
    }
    for (int i = 0; i < d.nesting().size(); i++) {
      var n = d.nesting().get(i);
      var where = at + "/nesting/" + i;
      if (!known(n.parent(), d.source(), where + "/parent")
          || !known(n.child(), d.source(), where + "/child")) continue;
      if (n.ownsChild() && !canOwn(n.parent(), n.child()))
        error("NESTING_NOT_CONTAINED", where, n.parent() + " cannot own " + n.child());
      if (n.sets() != null) {
        var property =
            properties.get(n.child()).stream().filter(q -> q.key().equals(n.sets())).findFirst();
        if (property.isEmpty()
            || property.get().derived()
            || !(property.get().type() instanceof ValueType.Reference ref))
          error(
              "INVALID_NESTING",
              where + "/sets",
              n.sets() + " is not a stored reference property of " + n.child());
        else if (!ref.targets().isEmpty()
            && ref.targets().stream().noneMatch(t -> isA(n.parent(), t)))
          error(
              "INVALID_NESTING",
              where + "/sets",
              n.sets() + " of " + n.child() + " cannot refer to " + n.parent());
      }
    }
    if (d.layout() != null && !DiagramType.builtInLayout(d.layout())) {
      declaredCapability(p, d.layout(), at + "/layout");
      layoutService(p, d.layout(), at + "/layout");
    }
    if (d.table() != null) checkTable(d, d.table(), at + "/table");
    if (d.matrix() != null) checkMatrix(d, d.matrix(), at + "/matrix");
    if (d.text() != null) declaredCapability(p, d.text().notation(), at + "/text/notation");
    if (d.subject() != null) checkSubject(effective, at + "/subject");
  }

  private void checkSubject(DiagramType d, String at) {
    var subject = d.subject();
    if (d.frame() != null)
      error("INVALID_DEFINITION", at, "a subject supplies the diagram's frame");
    if (!known(subject.stereotype(), d.source(), at + "/stereotype")) return;
    if (stereotypes.get(subject.stereotype()).isAbstract())
      error("ABSTRACT_STEREOTYPE", at + "/stereotype", "a diagram subject must be concrete");
    if (d.owners().stream().noneMatch(t -> isA(subject.stereotype(), t)))
      error(
          "INVALID_DEFINITION", at + "/stereotype", "the subject must be an allowed diagram owner");
    for (var owner : d.owners())
      if (stereotypes.containsKey(owner)
          && !isA(owner, subject.stereotype())
          && !canOwn(owner, subject.stereotype()))
        error(
            "INVALID_DEFINITION",
            at + "/stereotype",
            owner + " cannot contain the diagram subject");
    var notation = notations.get(subject.presentation());
    if (!(notation instanceof Notation.Node)
        || !isA(subject.stereotype(), notation.stereotype())
        || !d.presentations().contains(subject.presentation()))
      error(
          "INVALID_DEFINITION",
          at + "/presentation",
          "the subject needs an allowed node presentation");
    var name =
        properties.get(subject.stereotype()).stream()
            .filter(p -> p.key().equals(subject.nameProperty()))
            .findFirst()
            .orElse(null);
    if (name == null || name.derived() || name.many() || name.type() != ValueType.Primitive.TEXT)
      error(
          "INVALID_DEFINITION",
          at + "/nameProperty",
          "the subject name must be a stored text property");
  }

  private void checkTable(DiagramType d, DiagramType.Table t, String at) {
    var rowTypes = new ArrayList<>(t.rowTypes());
    var known = true;
    for (int i = 0; i < rowTypes.size(); i++)
      known &= known(rowTypes.get(i), d.source(), at + "/rowTypes/" + i);
    if (rowTypes.isEmpty()) error("INVALID_DEFINITION", at + "/rowTypes", "a table has row types");
    var ids = new HashSet<String>();
    for (int i = 0; i < t.columns().size(); i++) {
      var c = t.columns().get(i);
      var where = at + "/columns/" + i;
      if (!ids.add(c.id()))
        error("DUPLICATE_COLUMN", where + "/id", "column " + c.id() + " is declared twice");
      switch (c) {
        case DiagramType.Column.Property p -> {
          if (!known) continue;
          for (var r : rowTypes)
            if (properties.get(r).stream().noneMatch(q -> q.key().equals(p.key())))
              error("UNKNOWN_PROPERTY", where + "/property", r + " has no property " + p.key());
        }
        case DiagramType.Column.Related r -> {
          if (!known(r.relationship(), d.source(), where + "/related")) continue;
          if (!relationship(r.relationship(), where + "/related") || !known) continue;
          var role = roles.get(r.relationship()).get(r.outgoing() ? 0 : 1);
          if (!eligibleAny(r.relationship(), role, t.rowTypes()))
            error(
                "ROLE_TARGET",
                where,
                "no row type can be the "
                    + (r.outgoing() ? "source" : "target")
                    + " of "
                    + r.relationship());
        }
        case DiagramType.Column.Custom ignored -> {}
      }
    }
  }

  private void checkMatrix(DiagramType d, DiagramType.Matrix m, String at) {
    var known = true;
    var rows = new ArrayList<>(m.rowTypes());
    for (int i = 0; i < rows.size(); i++)
      known &= known(rows.get(i), d.source(), at + "/rowTypes/" + i);
    var columns = new ArrayList<>(m.columnTypes());
    for (int i = 0; i < columns.size(); i++)
      known &= known(columns.get(i), d.source(), at + "/columnTypes/" + i);
    if (rows.isEmpty()) error("INVALID_DEFINITION", at + "/rowTypes", "a matrix has row types");
    if (columns.isEmpty())
      error("INVALID_DEFINITION", at + "/columnTypes", "a matrix has column types");
    for (int i = 0; i < m.relationships().size(); i++) {
      var r = m.relationships().get(i);
      var where = at + "/relationships/" + i;
      if (!known(r, d.source(), where) || !relationship(r, where) || !known) continue;
      if (!eligibleAny(r, roles.get(r).get(0), m.rowTypes()))
        error("ROLE_TARGET", where, "no row type can be the source of " + r);
      if (!eligibleAny(r, roles.get(r).get(1), m.columnTypes()))
        error("ROLE_TARGET", where, "no column type can be the target of " + r);
    }
  }

  /** True (else reported) if {@code id} is a connection with a source and a target role. */
  private boolean relationship(StereotypeId id, String where) {
    if (roles.get(id).size() >= 2) return true;
    error("NOT_A_RELATIONSHIP", where, id + " is not a relationship with a source and a target");
    return false;
  }

  /**
   * True if some concrete kind of one of {@code types} can be an endpoint of {@code role}: types
   * and role targets overlap when either specializes the other.
   */
  private boolean eligibleAny(StereotypeId connection, Role role, Set<StereotypeId> types) {
    var targets =
        switch (role) {
          case Role.Owner o -> o.targets();
          case Role.Property q ->
              properties.get(connection).stream()
                  .filter(x -> x.key().equals(q.key()))
                  .findFirst()
                  .map(
                      x ->
                          x.type() instanceof ValueType.Reference r
                              ? r.targets()
                              : Set.<StereotypeId>of())
                  .orElse(Set.of());
          case Role.Ends e -> endTargetsOf(connection, e);
        };
    if (targets.isEmpty()) return true;
    for (var type : types)
      for (var target : targets) {
        if (isA(type, target) || isA(target, type)) return true;
      }
    return false;
  }

  private List<String> ownerRoles(StereotypeId owner, StereotypeId child) {
    return containments.get(owner).stream()
        .filter(c -> c.targets().stream().anyMatch(t -> isA(child, t)))
        .map(Containment::role)
        .toList();
  }

  private boolean canOwn(StereotypeId owner, StereotypeId child) {
    if (!ownerRoles(owner, child).isEmpty()) return true;
    for (var role : roles.get(child)) {
      if (role instanceof Role.Owner o && o.targets().stream().anyMatch(t -> isA(owner, t)))
        return true;
      if (role instanceof Role.Ends e && e.firstIsOwner()) {
        var targets = endTargetsOf(child, e);
        if (targets.isEmpty() || targets.stream().anyMatch(t -> isA(owner, t))) return true;
      }
    }
    return false;
  }

  private Set<StereotypeId> endTargetsOf(StereotypeId stereotype, Role.Ends e) {
    return properties.get(stereotype).stream()
        .filter(p -> p.key().equals(e.key()))
        .findFirst()
        .map(PropertyDescriptor::type)
        .filter(ValueType.Structure.class::isInstance)
        .flatMap(s -> ((ValueType.Structure) s).field(e.typeField()))
        .map(f -> f.type() instanceof ValueType.Reference r ? r.targets() : Set.<StereotypeId>of())
        .orElse(Set.of());
  }

  /** Placements of existing items, checked once the libraries are read. */
  private final List<Map.Entry<String, Recipe.Step.Place>> existing = new ArrayList<>();

  /**
   * A placed existing item is a library item its presentation can show. Not checked for a package
   * compiled without libraries of its own: one compiled to generate them.
   */
  private void existingPlacements(SortedMap<String, Library> libraries) {
    var items = new HashMap<UUID, dev.architect.model.generic.Item>();
    var withLibraries = new HashSet<Object>();
    for (var l : libraries.values()) {
      withLibraries.add(packageOf(l.source()));
      for (var i : l.items()) items.put(i.id(), i);
    }
    for (var raw : existing) {
      var source = raw.getKey().substring(0, raw.getKey().indexOf('\n'));
      var e = Map.entry(raw.getKey().substring(raw.getKey().indexOf('\n') + 1), raw.getValue());
      if (!withLibraries.contains(packageOf(source))) continue;
      var item = items.get(e.getValue().existing());
      var n = notations.get(e.getValue().presentation());
      if (item == null)
        error(
            "INVALID_RECIPE",
            e.getKey() + "/place",
            "no library item " + e.getValue().existing() + " to place");
      else if (n != null && !isA(item.stereotype(), n.stereotype()))
        error(
            "INVALID_RECIPE",
            e.getKey() + "/presentation",
            e.getValue().presentation() + " cannot show " + item.stereotype());
    }
  }

  private void checkRecipe(DiagramType d, Recipe r, String at) {
    var inputs = new HashMap<String, Set<StereotypeId>>();
    var repeating = new HashSet<String>();
    for (int i = 0; i < r.inputs().size(); i++) {
      var input = r.inputs().get(i);
      if (inputs.put(input.id(), input.targets()) != null)
        error(
            "DUPLICATE_ID",
            at + "/inputs/" + i + "/id",
            "input " + input.id() + " is declared twice");
      if (input.repeating()) {
        repeating.add(input.id());
        if (input.context())
          error(
              "INVALID_RECIPE",
              at + "/inputs/" + i + "/context",
              "a context input binds one element");
      }
      var targets = new ArrayList<>(input.targets());
      for (int j = 0; j < targets.size(); j++)
        known(targets.get(j), d.source(), at + "/inputs/" + i + "/targets/" + j);
    }
    var created = new HashMap<String, StereotypeId>();
    for (int i = 0; i < r.steps().size(); i++) {
      var where = at + "/steps/" + i;
      switch (r.steps().get(i)) {
        case Recipe.Step.Create c -> {
          if (!known(c.stereotype(), d.source(), where + "/create")) continue;
          if (stereotypes.get(c.stereotype()).isAbstract())
            error("ABSTRACT_STEREOTYPE", where + "/create", c.stereotype() + " is abstract");
          if (c.owner() == null)
            error("INVALID_RECIPE", where + "/owner", "a created item has an owner");
          else {
            // Unknown input types already have a diagnostic; dependent checks need a descriptor.
            if (c.owner().input() && repeating.contains(c.owner().name()))
              error(
                  "INVALID_RECIPE",
                  where + "/owner",
                  "repeating input " + c.owner().name() + " cannot be an owner");
            var owners =
                targetsOf(c.owner(), inputs, created, where + "/owner").stream()
                    .filter(stereotypes::containsKey)
                    .toList();
            for (var owner : owners)
              if (!canOwn(owner, c.stereotype()))
                error("INVALID_RECIPE", where + "/owner", owner + " cannot own " + c.stereotype());
            if (c.ownerRole() != null
                && !owners.isEmpty()
                && owners.stream()
                    .noneMatch(o -> ownerRoles(o, c.stereotype()).contains(c.ownerRole())))
              error(
                  "INVALID_RECIPE",
                  where + "/ownerRole",
                  "no owner offers containment role " + c.ownerRole());
          }
          for (var e : c.set().entrySet())
            checkSet(
                c,
                e.getKey(),
                e.getValue(),
                inputs,
                repeating,
                created,
                where + "/set/" + DefinitionReader.escape(e.getKey()));
          if (created.put(c.as(), c.stereotype()) != null)
            error("DUPLICATE_ID", where + "/as", "step " + c.as() + " is declared twice");
        }
        case Recipe.Step.Place pl -> {
          if (pl.existing() != null) {
            // The item's kind is checked once the libraries are read (existingPlacements).
            if (notations.get(pl.presentation()) == null)
              error(
                  "UNKNOWN_PRESENTATION",
                  where + "/presentation",
                  "no presentation " + pl.presentation());
            else if (!d.presentations().contains(pl.presentation()))
              error(
                  "PRESENTATION_NOT_ALLOWED",
                  where + "/presentation",
                  d.id() + " does not show " + pl.presentation());
            else existing.add(Map.entry(d.source() + "\n" + where, pl));
            continue;
          }
          var stereotype = created.get(pl.item());
          if (stereotype == null) {
            error("INVALID_RECIPE", where + "/place", "no earlier step creates " + pl.item());
            continue;
          }
          var n = notations.get(pl.presentation());
          if (n == null)
            error(
                "UNKNOWN_PRESENTATION",
                where + "/presentation",
                "no presentation " + pl.presentation());
          else if (!isA(stereotype, n.stereotype()))
            error(
                "INVALID_RECIPE",
                where + "/presentation",
                pl.presentation() + " cannot show " + stereotype);
          else if (!d.presentations().contains(pl.presentation()))
            error(
                "PRESENTATION_NOT_ALLOWED",
                where + "/presentation",
                d.id() + " does not show " + pl.presentation());
        }
      }
    }
  }

  /** The stereotypes a placeholder may stand for; reports unknown names when {@code where}. */
  private Set<StereotypeId> targetsOf(
      Recipe.Placeholder p,
      Map<String, Set<StereotypeId>> inputs,
      Map<String, StereotypeId> created,
      String where) {
    if (p.input() ? !inputs.containsKey(p.name()) : !created.containsKey(p.name())) {
      if (where != null)
        error(
            "UNKNOWN_RECIPE_INPUT",
            where,
            (p.input() ? "no input " : "no earlier step ") + p.name());
      return Set.of();
    }
    return p.input() ? inputs.get(p.name()) : Set.of(created.get(p.name()));
  }

  /**
   * Checks a value to set by decoding it against the property's type, with each placeholder
   * replaced by a stand-in ID: every reference must come from a placeholder whose element can be
   * its target, and every placeholder must land in a reference. A repeating input is used only
   * inside an {@code $each} over it, which is checked as one copy of its template.
   */
  private void checkSet(
      Recipe.Step.Create c,
      String key,
      JsonValue json,
      Map<String, Set<StereotypeId>> inputs,
      Set<String> repeating,
      Map<String, StereotypeId> created,
      String where) {
    var p = properties.get(c.stereotype()).stream().filter(d -> d.key().equals(key)).findFirst();
    if (p.isEmpty()) {
      error("UNKNOWN_PROPERTY", where, c.stereotype() + " has no property " + key);
      return;
    }
    if (p.get().derived()) {
      error("INVALID_RECIPE", where, key + " is derived");
      return;
    }
    if (p.get().sequence() != null) {
      error("INVALID_RECIPE", where, key + " is assigned by its sequence " + p.get().sequence());
      return;
    }
    var standIns = new HashMap<UUID, Recipe.Placeholder>();
    for (var each : Recipe.Each.in(json)) {
      if (!repeating.contains(each.input()))
        error(
            "INVALID_RECIPE",
            where,
            inputs.containsKey(each.input())
                ? "{\"$each\": \"" + each.input() + "\"} names an input that binds one element"
                : "no input " + each.input());
      var ph = new Recipe.Placeholder(true, each.input());
      standIns.put(standIn(ph), ph);
    }
    json = Recipe.Each.expand(json, input -> List.of(standIn(new Recipe.Placeholder(true, input))));
    for (var ph : Recipe.Placeholder.in(json)) {
      targetsOf(ph, inputs, created, where);
      if (ph.input() && repeating.contains(ph.name()))
        error(
            "INVALID_RECIPE",
            where,
            "repeating input " + ph.name() + " is used outside {\"$each\": \"" + ph.name() + "\"}");
      standIns.put(standIn(ph), ph);
    }
    var substituted = Recipe.Placeholder.substitute(json, Compiler::standIn);
    if (p.get().many() && !(substituted instanceof JsonValue.JsonArray))
      substituted = new JsonValue.JsonArray(List.of(substituted));
    Value value;
    try {
      value = ValueCodec.decode(p.get(), substituted, key);
    } catch (ValueFormatException e) {
      error("INVALID_VALUE", where, e.getMessage());
      return;
    }
    var references = new ArrayList<Map.Entry<ValueType.Reference, UUID>>();
    collectReferences(p.get(), value, references);
    var used = new HashSet<UUID>();
    for (var r : references) {
      var ph = standIns.get(r.getValue());
      if (ph == null) {
        error("INVALID_RECIPE", where, "references come from {\"$input\": …} or {\"$step\": …}");
        continue;
      }
      used.add(r.getValue());
      var allowed = r.getKey().targets();
      for (var t : targetsOf(ph, inputs, created, null))
        if (!allowed.isEmpty() && allowed.stream().noneMatch(g -> isA(t, g)))
          error("TYPE_MISMATCH", where, ph + " may be a " + t + ", not a " + allowed);
    }
    for (var e : standIns.entrySet())
      if (!used.contains(e.getKey()))
        error("TYPE_MISMATCH", where, e.getValue() + " is not in a reference position");
  }

  private static UUID standIn(Recipe.Placeholder p) {
    return UUID.nameUUIDFromBytes(p.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private static void collectReferences(
      PropertyDescriptor p, Value value, List<Map.Entry<ValueType.Reference, UUID>> out) {
    if (p.many() && value instanceof Value.Many m)
      for (var v : m.values()) collectReference(p.type(), v, out);
    else collectReference(p.type(), value, out);
  }

  private static void collectReference(
      ValueType type, Value value, List<Map.Entry<ValueType.Reference, UUID>> out) {
    if (type instanceof ValueType.Reference r && value instanceof Value.Ref ref)
      out.add(Map.entry(r, ref.target()));
    else if (type instanceof ValueType.Structure s && value instanceof Value.Struct st)
      for (var f : s.fields())
        if (st.fields().containsKey(f.key())) collectReferences(f, st.fields().get(f.key()), out);
  }

  // ---------------------------------------------------------------- constraints and rules

  private void checkConstraint(Constraint c) {
    var at = c.source() + "#";
    var targets = new ArrayList<>(c.targets());
    var allKnown = true;
    for (int i = 0; i < targets.size(); i++)
      allKnown &= known(targets.get(i), c.source(), at + "/targets/" + i);
    if (!allKnown) return;
    var common = new ArrayList<String>();
    for (var p : properties.get(targets.getFirst()))
      if (targets.stream()
          .allMatch(t -> properties.get(t).stream().anyMatch(q -> q.key().equals(p.key()))))
        common.add(p.key());
    checkTemplate(c.message(), common, at + "/message");
    for (int i = 0; i < c.fields().size(); i++) {
      try {
        var key = ValuePath.parse(c.fields().get(i)).key();
        if (!common.contains(key))
          error(
              "UNKNOWN_PROPERTY",
              at + "/fields/" + i,
              key + " is not a property of " + c.targets());
      } catch (IllegalArgumentException e) {
        error("INVALID_DEFINITION", at + "/fields/" + i, e.getMessage());
      }
    }
    if (c.capability() != null)
      declaredCapability(packageOf(c.source()), c.capability(), at + "/capability");
    else if (c.unique() != null) {
      checkModelRuleExpr(c.unique().by(), packageOf(c.source()), at + "/modelRule/uniqueBy");
      if (c.unique().within() != null)
        checkModelRuleExpr(c.unique().within(), packageOf(c.source()), at + "/modelRule/within");
    } else {
      checkExpr(c.rule(), Set.of("self"), packageOf(c.source()), at + "/rule");
      if (scansModel(c.rule()))
        problems.add(
            Diagnostic.warning(
                "RULE_SCANS_MODEL",
                at + "/rule",
                c.code()
                    + " visits every item of a stereotype for each target; a model-scoped"
                    + " uniqueness rule (scope model) checks the same in one pass"));
    }
  }

  /**
   * A {@code uniqueBy} or {@code within} expression: an ordinary expression over {@code self}
   * without the whole-model operators, so the pass stays linear in its targets.
   */
  private void checkModelRuleExpr(Expr e, ProfilePackage p, String where) {
    checkExpr(e, Set.of("self"), p, where);
    var found = new ArrayList<String>();
    walk(
        e,
        x -> {
          switch (x) {
            case Expr.Items i -> found.add("items");
            case Expr.Referrers r -> found.add("referrers");
            case Expr.Closure k -> found.add("closure");
            default -> {}
          }
        });
    if (!found.isEmpty())
      error(
          "INVALID_RULE",
          where,
          "a model rule key may not use " + String.join(", ", new TreeSet<>(found)));
  }

  /** True when {@code e} contains an {@code items} query. */
  private static boolean scansModel(Expr e) {
    var found = new boolean[1];
    walk(e, x -> found[0] |= x instanceof Expr.Items);
    return found[0];
  }

  /** Visits {@code e} and every sub-expression. */
  static void walk(Expr e, java.util.function.Consumer<Expr> visit) {
    visit.accept(e);
    for (var child : Exprs.children(e)) walk(child, visit);
  }

  private void checkExpr(Expr e, Set<String> scope, ProfilePackage p, String where) {
    switch (e) {
      case Expr.Const k -> {}
      case Expr.Var v -> {
        if (!scope.contains(v.name()))
          error("UNBOUND_VARIABLE", where + "/var", "no variable " + v.name());
      }
      case Expr.Prop x -> {
        if (!propertyKeys(p, false).contains(x.key()))
          error("UNKNOWN_PROPERTY", where + "/prop", "no property " + x.key());
        checkExpr(x.of(), scope, p, where + "/of");
      }
      case Expr.Follow x -> {
        if (!propertyKeys(p, true).contains(x.key()))
          error("UNKNOWN_PROPERTY", where + "/follow", "no reference property " + x.key());
        checkExpr(x.of(), scope, p, where + "/of");
      }
      case Expr.Referrers x -> {
        if (!propertyKeys(p, true).contains(x.key()))
          error("UNKNOWN_PROPERTY", where + "/referrers", "no reference property " + x.key());
        checkExpr(x.of(), scope, p, where + "/of");
      }
      case Expr.Owner x -> checkExpr(x.of(), scope, p, where + "/owner");
      case Expr.Ancestors x -> checkExpr(x.of(), scope, p, where + "/ancestors");
      case Expr.Children x -> {
        if (x.role() != null && !containmentRoles(p).contains(x.role()))
          error("UNKNOWN_ROLE", where + "/role", "no containment role " + x.role());
        checkExpr(x.of(), scope, p, where + "/children");
      }
      case Expr.Items x ->
          known(x.stereotype(), p.key() + "/" + ProfileManifest.FILE, where + "/items");
      case Expr.IsA x -> {
        known(x.stereotype(), p.key() + "/" + ProfileManifest.FILE, where + "/isA");
        checkExpr(x.of(), scope, p, where + "/of");
      }
      case Expr.Count x -> checkExpr(x.of(), scope, p, where + "/count");
      case Expr.Length x -> checkExpr(x.of(), scope, p, where + "/length");
      case Expr.Unique x -> checkExpr(x.of(), scope, p, where + "/unique");
      case Expr.Present x -> checkExpr(x.of(), scope, p, where + "/present");
      case Expr.Not x -> checkExpr(x.operand(), scope, p, where + "/not");
      case Expr.Contains x -> {
        checkExpr(x.collection(), scope, p, where + "/contains/0");
        checkExpr(x.element(), scope, p, where + "/contains/1");
      }
      case Expr.Compare x -> {
        var op = x.op().name().toLowerCase(Locale.ROOT);
        checkExpr(x.left(), scope, p, where + "/" + op + "/0");
        checkExpr(x.right(), scope, p, where + "/" + op + "/1");
      }
      case Expr.Implies x -> {
        checkExpr(x.condition(), scope, p, where + "/implies/0");
        checkExpr(x.consequence(), scope, p, where + "/implies/1");
      }
      case Expr.And x -> {
        for (int i = 0; i < x.operands().size(); i++)
          checkExpr(x.operands().get(i), scope, p, where + "/and/" + i);
      }
      case Expr.Or x -> {
        for (int i = 0; i < x.operands().size(); i++)
          checkExpr(x.operands().get(i), scope, p, where + "/or/" + i);
      }
      case Expr.Quantified q -> {
        var op = q.quantifier().name().toLowerCase(Locale.ROOT);
        checkExpr(q.in(), scope, p, where + "/" + op);
        var inner = new HashSet<>(scope);
        if (!inner.add(q.as())) error("INVALID_RULE", where + "/as", q.as() + " is already bound");
        checkExpr(
            q.test(),
            inner,
            p,
            where + "/" + (q.quantifier() == Expr.Quantifier.SELECT ? "where" : "satisfies"));
      }
      case Expr.Closure c -> {
        checkExpr(c.from(), scope, p, where + "/closure");
        var inner = new HashSet<>(scope);
        if (!inner.add(c.as())) error("INVALID_RULE", where + "/as", c.as() + " is already bound");
        checkExpr(c.step(), inner, p, where + "/step");
      }
      case Expr.Concat x -> {
        for (int i = 0; i < x.operands().size(); i++)
          checkExpr(x.operands().get(i), scope, p, where + "/concat/" + i);
      }
      case Expr.Join x -> checkExpr(x.of(), scope, p, where + "/join");
      case Expr.Reverse x -> checkExpr(x.of(), scope, p, where + "/reverse");
      case Expr.First x -> checkExpr(x.of(), scope, p, where + "/first");
      case Expr.If x -> {
        checkExpr(x.condition(), scope, p, where + "/if");
        checkExpr(x.then(), scope, p, where + "/then");
        checkExpr(x.otherwise(), scope, p, where + "/else");
      }
      case Expr.Arithmetic x -> {
        var op = x.op().name().toLowerCase(Locale.ROOT);
        checkExpr(x.left(), scope, p, where + "/" + op + "/0");
        checkExpr(x.right(), scope, p, where + "/" + op + "/1");
      }
    }
  }

  /**
   * Rejects a cycle among expression derivations (ADR 0019 §5): a derivation reading key {@code k}
   * (with {@code prop}, {@code follow} or {@code referrers}, of any item) depends on every
   * expression derivation of {@code k}. A cycle that only data could close, such as an owner's
   * label read by its child, is cut by the evaluator instead.
   */
  private void derivationCycles() {
    var declarers = new TreeMap<String, List<String>>();
    var reads = new HashMap<String, Set<String>>();
    for (var s : stereotypes.values())
      for (int i = 0; i < s.properties().size(); i++) {
        var p = s.properties().get(i);
        if (!(p.derivation() instanceof PropertyDescriptor.DerivedBy.ByExpression e)) continue;
        declarers
            .computeIfAbsent(p.key(), k -> new ArrayList<>())
            .add(s.source() + "#/properties/" + i + "/derivation");
        var keys = reads.computeIfAbsent(p.key(), k -> new TreeSet<>());
        walk(
            e.expr(),
            x -> {
              switch (x) {
                case Expr.Prop q -> keys.add(q.key());
                case Expr.Follow q -> keys.add(q.key());
                case Expr.Referrers q -> keys.add(q.key());
                default -> {}
              }
            });
      }
    var state = new HashMap<String, Integer>(); // 1 visiting, 2 done
    for (var key : declarers.keySet()) {
      var path = new ArrayDeque<String>();
      if (cycleFrom(key, reads, declarers.keySet(), state, path)) {
        var cycle = String.join(" -> ", path.reversed());
        for (var at : declarers.get(path.peek()))
          error("INVALID_DEFINITION", at, "derivations depend on each other: " + cycle);
        return;
      }
    }
  }

  private static boolean cycleFrom(
      String key,
      Map<String, Set<String>> reads,
      Set<String> derived,
      Map<String, Integer> state,
      Deque<String> path) {
    var s = state.getOrDefault(key, 0);
    if (s == 2) return false;
    path.push(key);
    if (s == 1) return true;
    state.put(key, 1);
    for (var next : reads.getOrDefault(key, Set.of()))
      if (derived.contains(next) && cycleFrom(next, reads, derived, state, path)) return true;
    state.put(key, 2);
    path.pop();
    return false;
  }

  private final Map<String, Set<String>> keyCache = new HashMap<>();

  /** Property and field keys declared in the namespaces visible from {@code p}. */
  private Set<String> propertyKeys(ProfilePackage p, boolean referencesOnly) {
    return keyCache.computeIfAbsent(
        p.id() + "/" + referencesOnly,
        k -> {
          var keys = new HashSet<String>();
          for (var s : stereotypes.values())
            if (visibleFrom(p, s.id().namespace()))
              for (var d : s.properties()) collectKeys(d, referencesOnly, keys);
          return keys;
        });
  }

  private Set<String> containmentRoles(ProfilePackage p) {
    return keyCache.computeIfAbsent(
        p.id() + "/contains",
        k -> {
          var roles = new HashSet<String>();
          for (var s : stereotypes.values())
            if (visibleFrom(p, s.id().namespace())) for (var c : s.contains()) roles.add(c.role());
          return roles;
        });
  }

  private static void collectKeys(PropertyDescriptor d, boolean referencesOnly, Set<String> keys) {
    if (!referencesOnly || d.type() instanceof ValueType.Reference) keys.add(d.key());
    if (d.type() instanceof ValueType.Structure s)
      for (var f : s.fields()) collectKeys(f, referencesOnly, keys);
  }

  // ---------------------------------------------------------------- capabilities

  private void checkCapabilities(ProfilePackage p) {
    var caps = p.manifest().capabilities();
    for (int i = 0; i < caps.size(); i++) {
      var c = caps.get(i);
      var where = p.key() + "/" + ProfileManifest.FILE + "#/capabilities/" + i;
      if (!capabilities.knows(c.id()))
        error("UNSUPPORTED_CAPABILITY", where, c.id() + " is not installed in this Architect");
      else if (!capabilities.supports(c))
        error(
            "CAPABILITY_VERSION",
            where,
            c.id()
                + " is installed in versions "
                + capabilities.installed().get(c.id())
                + ", not "
                + c.version());
    }
  }

  /**
   * One version of a capability per closure (FIX_ARCH.md P3): the environment resolves a service by
   * ID in the version the closure pins, so two packages requiring different versions of one
   * capability cannot be combined.
   */
  private void checkOneVersionPerCapability(List<ProfilePackage> packages) {
    var first = new HashMap<String, Map.Entry<Integer, ProfilePackage>>();
    for (var p : packages) {
      var caps = p.manifest().capabilities();
      for (int i = 0; i < caps.size(); i++) {
        var c = caps.get(i);
        var prior = first.putIfAbsent(c.id(), Map.entry(c.version(), p));
        if (prior != null && prior.getKey() != c.version())
          error(
              "CAPABILITY_VERSION",
              p.key() + "/" + ProfileManifest.FILE + "#/capabilities/" + i,
              c.id()
                  + " "
                  + c.version()
                  + " conflicts with version "
                  + prior.getKey()
                  + " required by "
                  + prior.getValue().key()
                  + "; a closure uses one version of a capability");
      }
    }
  }

  /** A diagram type's layout capability must have a layout service installed. */
  private void layoutService(ProfilePackage p, String id, String where) {
    for (var ref : p.manifest().capabilities())
      if (ref.id().equals(id)
          && capabilities.supports(ref)
          && capabilities.find(ref, LayoutService.class).isEmpty())
        error(
            "UNSUPPORTED_CAPABILITY",
            where,
            id + " " + ref.version() + " is installed without a layout service in this Architect");
  }

  private void declaredCapability(ProfilePackage p, String id, String where) {
    if (p.manifest().capabilities().stream().noneMatch(c -> c.id().equals(id)))
      error(
          "UNDECLARED_CAPABILITY",
          where,
          id + " is not among the capabilities " + p.id() + " declares");
  }

  private void error(String code, String where, String message) {
    problems.add(Diagnostic.error(code, where, message));
  }
}
