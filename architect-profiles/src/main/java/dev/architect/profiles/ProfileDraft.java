package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.ProfileEdit.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * An editable copy of a profile package: the next version being prepared from a released one
 * (docs/profile-editing.md). A draft is immutable; {@link #apply} returns a new draft, so an editor
 * keeps earlier drafts for undo. Edits change the definition JSON; {@link #check} compiles the
 * draft and compares it with the version it started from, and {@link #build} gives the package to
 * publish (for example to a project's profile library, after which models move to it by an ordinary
 * profile upgrade). The released version itself never changes. {@link #create} starts a new profile
 * that extends another one instead; it has no released version to start from.
 */
public final class ProfileDraft {
  private final ProfilePackage base;
  private final JsonObject manifest;
  private final SortedMap<String, JsonObject> definitions;
  private final SortedMap<String, byte[]> other;

  private ProfileDraft(
      ProfilePackage base,
      JsonObject manifest,
      SortedMap<String, JsonObject> definitions,
      SortedMap<String, byte[]> other) {
    this.base = base;
    this.manifest = manifest;
    this.definitions = Collections.unmodifiableSortedMap(new TreeMap<>(definitions));
    this.other = Collections.unmodifiableSortedMap(new TreeMap<>(other));
  }

  /**
   * A new profile {@code id} at version 1.0.0 that extends {@code base}: it depends on {@code
   * base}'s exact version, selects its root stereotype and offers its entry diagrams, and defines
   * nothing yet. Edits then add the specializations (docs/profile-definition.md §14).
   *
   * @param license the SPDX licence expression of the new profile
   */
  public static ProfileDraft create(
      ProfileId id, String label, String license, ProfilePackage base) {
    if (id.equals(base.id()))
      throw new ProfileEditException(
          "INVALID_EDIT", "a new profile needs an ID of its own, not its base's " + id);
    if (id.isReserved())
      throw new ProfileEditException(
          "INVALID_EDIT", id + " is reserved for profiles that ship with Architect");
    if (label == null || label.isBlank())
      throw new ProfileEditException("INVALID_EDIT", "a new profile needs a label");
    if (license == null || license.isBlank())
      throw new ProfileEditException("INVALID_EDIT", "a new profile needs a licence");
    var b = base.manifest();
    var m = new LinkedHashMap<String, JsonValue>();
    m.put("id", str(id.value()));
    m.put("label", str(label.strip()));
    m.put("packageVersion", str("1.0.0"));
    m.put("schemaVersion", new JsonNumber(String.valueOf(ProfileManifest.SCHEMA_VERSION)));
    if (b.baseline() != null) m.put("baseline", str(b.baseline()));
    m.put("license", str(license.strip()));
    m.put(
        "dependencies",
        new JsonArray(
            List.of(
                new JsonObject(
                    new LinkedHashMap<>(
                        Map.of(
                            "id",
                            (JsonValue) str(base.id().value()),
                            "version",
                            str(base.version().toString())))))));
    m.put("rootStereotype", str(b.rootStereotype().toString()));
    m.put(
        "entryPoints",
        new JsonObject(
            Map.of(
                "diagrams",
                new JsonArray(
                    b.entryDiagrams().stream().<JsonValue>map(d -> str(d.toString())).toList()))));
    var files = new LinkedHashMap<String, JsonValue>();
    for (var list : List.of("stereotypes", "diagrams", "rules", "notation", "assets", "examples"))
      files.put(list, new JsonArray(List.of()));
    m.put("files", new JsonObject(files));
    return new ProfileDraft(null, new JsonObject(m), new TreeMap<>(), new TreeMap<>());
  }

  /** A draft of the next version of {@code base}, initially identical to it. */
  public static ProfileDraft of(ProfilePackage base) {
    if (base.bundled())
      throw new ProfileEditException(
          "BUNDLED_PROFILE",
          base.key()
              + " ships with Architect and cannot be edited; create a profile that depends on it");
    var manifest = (JsonObject) parse(base, ProfileManifest.FILE);
    var definitions = new TreeMap<String, JsonObject>();
    var other = new TreeMap<String, byte[]>();
    for (var path : base.paths()) {
      if (path.equals(ProfileManifest.FILE)) continue;
      if (kindOf(manifest, path) != null && parse(base, path) instanceof JsonObject o)
        definitions.put(path, o);
      else other.put(path, base.bytes(path).orElseThrow());
    }
    return new ProfileDraft(base, manifest, definitions, other);
  }

  private static JsonValue parse(ProfilePackage p, String path) {
    try {
      return StrictJson.parse(p.bytes(path).orElseThrow());
    } catch (dev.architect.model.json.JsonSyntaxException e) {
      throw new IllegalStateException(p.key() + "/" + path + " was read but does not parse", e);
    }
  }

  /** The released version this draft started from; null for a {@link #create new} profile. */
  public ProfilePackage base() {
    return base;
  }

  /** True for a profile made by {@link #create}, which has no released version yet. */
  public boolean isNew() {
    return base == null;
  }

  public ProfileId id() {
    return base != null
        ? base.id()
        : new ProfileId(((JsonString) manifest.members().get("id")).value());
  }

  /** The draft's {@code packageVersion}. */
  public Version version() {
    return manifest.members().get("packageVersion") instanceof JsonString s
        ? Version.parse(s.value())
        : base.version();
  }

  /** The draft's manifest JSON. */
  public JsonObject manifest() {
    return manifest;
  }

  /** The identifiers of the definitions of {@code kind}, in manifest order. */
  public List<String> ids(Kind kind) {
    var out = new ArrayList<String>();
    for (var path : listed(manifest, kind))
      if (definitions.get(path) != null
          && definitions.get(path).members().get(kind.key()) instanceof JsonString s)
        out.add(s.value());
    return out;
  }

  /** The definition of {@code kind} identified by {@code id}, as written. */
  public Optional<JsonObject> definition(Kind kind, String id) {
    return pathOf(kind, id).map(definitions::get);
  }

  /** Every file of the draft, in canonical form, by package path. */
  public SortedMap<String, byte[]> files() {
    var out = new TreeMap<String, byte[]>();
    out.put(ProfileManifest.FILE, StrictJson.write(manifest));
    definitions.forEach((path, json) -> out.put(path, StrictJson.write(json)));
    other.forEach((path, bytes) -> out.put(path, bytes.clone()));
    return out;
  }

  /** True if the draft's files differ from the released version's. */
  public boolean changed() {
    if (base == null) return true;
    var files = files();
    if (!files.keySet().equals(base.paths())) return true;
    for (var e : files.entrySet())
      if (!Arrays.equals(e.getValue(), base.bytes(e.getKey()).orElseThrow())) return true;
    return false;
  }

  /** Applies the edits in order; the first that cannot be applied throws. */
  public ProfileDraft apply(List<? extends ProfileEdit> edits) {
    var d = this;
    for (var e : edits) d = d.apply(e);
    return d;
  }

  /** This draft with {@code edit} applied. */
  public ProfileDraft apply(ProfileEdit edit) {
    return switch (edit) {
      case SetVersion v -> withManifest(set(manifest, "packageVersion", str(v.version() + "")));
      case SetDependency d -> withManifest(dependency(d.id(), d.version()));
      case SetLabel l -> withManifest(set(manifest, "label", str(l.label())));
      case SetDescription d -> withManifest(set(manifest, "description", str(d.description())));
      case Put p -> put(p.kind(), p.definition());
      case Remove r -> remove(r.kind(), r.id());
      case PutProperty p -> putProperty(p.stereotype(), p.property());
      case RemoveProperty r -> removeProperty(r.stereotype(), r.key());
      case PutAsset a -> putAsset(a.path(), a.bytes());
      case RemoveAsset r -> removeAsset(r.path());
    };
  }

  private JsonObject dependency(String id, Version version) {
    var list =
        manifest.members().get("dependencies") instanceof JsonArray a
            ? new ArrayList<>(a.elements())
            : new ArrayList<JsonValue>();
    boolean found = false;
    for (int i = 0; i < list.size(); i++)
      if (list.get(i) instanceof JsonObject d && str(id).equals(d.members().get("id"))) {
        list.set(i, set(d, "version", str(version.toString())));
        found = true;
      }
    if (!found) throw new ProfileEditException("NOT_FOUND", id() + " does not depend on " + id);
    return set(manifest, "dependencies", new JsonArray(list));
  }

  private ProfileDraft withManifest(JsonObject m) {
    return new ProfileDraft(base, m, definitions, other);
  }

  private ProfileDraft put(Kind kind, JsonObject definition) {
    if (!(definition.members().get(kind.key()) instanceof JsonString s) || s.value().isBlank())
      throw new ProfileEditException(
          "INVALID_EDIT", "a " + kind.jsonName() + " definition needs a '" + kind.key() + "'");
    var defs = new TreeMap<>(definitions);
    var existing = pathOf(kind, s.value());
    if (existing.isPresent()) {
      defs.put(existing.get(), definition);
      return new ProfileDraft(base, manifest, defs, other);
    }
    var path = freePath(kind.folder() + "/" + slug(s.value()), ".json");
    defs.put(path, definition);
    return new ProfileDraft(base, withListed(manifest, kind.folder(), path, true), defs, other);
  }

  private ProfileDraft remove(Kind kind, String id) {
    var path = pathOf(kind, id).orElseThrow(() -> missing(kind, id));
    var defs = new TreeMap<>(definitions);
    defs.remove(path);
    return new ProfileDraft(base, withListed(manifest, kind.folder(), path, false), defs, other);
  }

  private ProfileDraft putProperty(String stereotype, JsonObject property) {
    if (!(property.members().get("key") instanceof JsonString key) || key.value().isBlank())
      throw new ProfileEditException("INVALID_EDIT", "a property needs a 'key'");
    var s =
        definition(Kind.STEREOTYPE, stereotype)
            .orElseThrow(() -> missing(Kind.STEREOTYPE, stereotype));
    var props = properties(s);
    boolean replaced = false;
    for (int i = 0; i < props.size(); i++)
      if (props.get(i) instanceof JsonObject p && key.equals(p.members().get("key"))) {
        props.set(i, property);
        replaced = true;
      }
    if (!replaced) props.add(property);
    return put(Kind.STEREOTYPE, set(s, "properties", new JsonArray(props)));
  }

  private ProfileDraft removeProperty(String stereotype, String key) {
    var s =
        definition(Kind.STEREOTYPE, stereotype)
            .orElseThrow(() -> missing(Kind.STEREOTYPE, stereotype));
    var props = properties(s);
    if (!props.removeIf(p -> p instanceof JsonObject o && str(key).equals(o.members().get("key"))))
      throw new ProfileEditException(
          "NOT_FOUND", stereotype + " declares no property '" + key + "'");
    var next =
        props.isEmpty() ? unset(s, "properties") : set(s, "properties", new JsonArray(props));
    return put(Kind.STEREOTYPE, next);
  }

  private static List<JsonValue> properties(JsonObject stereotype) {
    return stereotype.members().get("properties") instanceof JsonArray a
        ? new ArrayList<>(a.elements())
        : new ArrayList<>();
  }

  private ProfileDraft putAsset(String path, byte[] bytes) {
    if (!path.startsWith("assets/"))
      throw new ProfileEditException("INVALID_EDIT", "assets go under assets/: " + path);
    if (definitions.containsKey(path) || path.equals(ProfileManifest.FILE))
      throw new ProfileEditException("INVALID_EDIT", path + " is a definition file");
    var files = new TreeMap<>(other);
    files.put(path, bytes);
    return new ProfileDraft(base, withListed(manifest, "assets", path, true), definitions, files);
  }

  private ProfileDraft removeAsset(String path) {
    if (!other.containsKey(path) || !listed(manifest, "assets").contains(path))
      throw new ProfileEditException("NOT_FOUND", "no asset " + path);
    var files = new TreeMap<>(other);
    files.remove(path);
    return new ProfileDraft(base, withListed(manifest, "assets", path, false), definitions, files);
  }

  private Optional<String> pathOf(Kind kind, String id) {
    for (var path : listed(manifest, kind)) {
      var d = definitions.get(path);
      if (d != null && d.members().get(kind.key()) instanceof JsonString s && same(s.value(), id))
        return Optional.of(path);
    }
    return Optional.empty();
  }

  /** IDs match as written or by local name ({@code ns:Service} and {@code Service}). */
  private static boolean same(String a, String b) {
    return a.equals(b) || local(a).equals(local(b));
  }

  private static String local(String id) {
    int colon = id.lastIndexOf(':');
    return colon < 0 ? id : id.substring(colon + 1);
  }

  private static ProfileEditException missing(Kind kind, String id) {
    return new ProfileEditException(
        "NOT_FOUND", "the profile has no " + kind.jsonName() + " " + id);
  }

  private String freePath(String stem, String extension) {
    var taken = files().keySet();
    var path = stem + extension;
    for (int n = 2; taken.contains(path) || other.containsKey(path); n++)
      path = stem + "-" + n + extension;
    return path;
  }

  /** {@code ExternalService.box} → {@code external-service-box}. */
  static String slug(String id) {
    var s = local(id).replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    s = s.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    return s.isEmpty() ? "definition" : s.length() > 56 ? s.substring(0, 56) : s;
  }

  private static Kind kindOf(JsonObject manifest, String path) {
    for (var k : Kind.values()) if (listed(manifest, k).contains(path)) return k;
    return null;
  }

  private static List<String> listed(JsonObject manifest, Kind kind) {
    return listed(manifest, kind.folder());
  }

  private static List<String> listed(JsonObject manifest, String list) {
    var out = new ArrayList<String>();
    if (manifest.members().get("files") instanceof JsonObject f
        && f.members().get(list) instanceof JsonArray a)
      for (var v : a.elements()) if (v instanceof JsonString s) out.add(s.value());
    return out;
  }

  private static JsonObject withListed(JsonObject manifest, String list, String path, boolean add) {
    var files = manifest.members().get("files") instanceof JsonObject f ? f : JsonObject.empty();
    var paths = new ArrayList<>(listed(manifest, list));
    if (add) {
      if (!paths.contains(path)) paths.add(path);
    } else paths.remove(path);
    var array = new JsonArray(paths.stream().<JsonValue>map(JsonString::new).toList());
    return set(manifest, "files", set(files, list, array));
  }

  private static JsonObject set(JsonObject o, String key, JsonValue value) {
    var m = new LinkedHashMap<>(o.members());
    m.put(key, value);
    return new JsonObject(m);
  }

  private static JsonObject unset(JsonObject o, String key) {
    var m = new LinkedHashMap<>(o.members());
    m.remove(key);
    return new JsonObject(m);
  }

  private static JsonString str(String s) {
    return new JsonString(s);
  }

  // ---- building and checking -----------------------------------------------------------------

  /** The draft as a package, or the problems that prevent reading it. */
  public ProfilePackage.Loaded build() {
    return ProfilePackage.of(files(), false, base != null ? base.key() : id() + "@" + version());
  }

  /**
   * The draft compiled against {@code repository} and the bundled profiles, and what changes from
   * the version it started from.
   */
  public record Checked(
      ProfileDraft draft, Profiles.Loaded compiled, ProfileDiff diff, List<Diagnostic> problems) {
    public Checked {
      problems = List.copyOf(problems);
    }

    /** No errors: the draft can be published. */
    public boolean ok() {
      return compiled.ok() && problems.stream().noneMatch(Diagnostic::isError);
    }

    /**
     * The impact of the change on existing models; {@code PRESENTATION} when there is no diff (the
     * draft or the released version does not compile).
     */
    public ProfileDiff.Impact impact() {
      return diff == null ? ProfileDiff.Impact.PRESENTATION : diff.impact();
    }
  }

  /**
   * Compiles the draft and the version it started from, and diffs them. Beyond compilation
   * problems, the draft must change something ({@code NO_CHANGE}) and must have a higher version
   * than the one it started from ({@code VERSION_NOT_RAISED}): a released version never changes.
   */
  public Checked check(Repository repository, Capabilities capabilities) {
    var problems = new ArrayList<Diagnostic>();
    var at = id() + "@" + version() + "/" + ProfileManifest.FILE + "#/packageVersion";
    if (base == null) {
      if (!repository.versions(id()).isEmpty()
          || !capabilities.bundledRepository().versions(id()).isEmpty())
        problems.add(
            Diagnostic.error(
                "PROFILE_EXISTS",
                id() + "@" + version() + "/" + ProfileManifest.FILE + "#/id",
                "a profile "
                    + id()
                    + " already exists; edit it into a new version, or choose another ID"));
    } else if (!changed())
      problems.add(
          Diagnostic.error("NO_CHANGE", base.key(), "the draft is identical to " + base.key()));
    else if (version().compareTo(base.version()) <= 0)
      problems.add(
          Diagnostic.error(
              "VERSION_NOT_RAISED",
              at,
              "a changed profile needs a version above "
                  + base.version()
                  + "; for example "
                  + next(ProfileDiff.Impact.ADDITIVE)));
    var built = build();
    problems.addAll(built.problems());
    if (built.profilePackage() == null)
      return new Checked(this, new Profiles.Loaded(null, null, List.of()), null, problems);
    var compiled = Profiles.compile(built.profilePackage(), repository, capabilities);
    problems.addAll(compiled.problems());
    ProfileDiff diff = null;
    if (compiled.ok() && base != null) {
      var before = Profiles.compile(base, repository, capabilities);
      if (before.ok()) diff = ProfileDiff.between(before.environment(), compiled.environment());
    }
    return new Checked(this, compiled, diff, problems);
  }

  /**
   * The version after {@link #base()} that a change of {@code impact} calls for: the next major
   * version for a breaking change, else the next minor version.
   */
  public Version next(ProfileDiff.Impact impact) {
    if (base == null) return version();
    var v = base.version();
    return impact == ProfileDiff.Impact.BREAKING
        ? new Version(v.major() + 1, 0, 0)
        : new Version(v.major(), v.minor() + 1, 0);
  }

  /** Writes the draft's files into the empty or new directory {@code dir}. */
  public void write(Path dir) throws IOException {
    Files.createDirectories(dir);
    try (var entries = Files.list(dir)) {
      if (entries.findAny().isPresent()) throw new IOException(dir + " is not empty");
    }
    for (var e : files().entrySet()) {
      var file = dir.resolve(e.getKey());
      Files.createDirectories(file.getParent());
      Files.write(file, e.getValue());
    }
  }

  @Override
  public String toString() {
    return "draft " + id() + "@" + version() + (base == null ? " (new)" : " from " + base.key());
  }
}
