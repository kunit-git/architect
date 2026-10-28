package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.util.*;

/**
 * The exact resolution of a model's profile (ADR 0013 §2, {@code profiles/lock.json}): the root
 * package and every package of its dependency closure with version, digest and direct dependencies,
 * and every capability with its version. One version per profile namespace. The {@linkplain
 * #digest() digest} of the canonical lock identifies the compiled environment; every transaction,
 * preview and change set is checked against it (ADR 0015 §4).
 */
public record ProfileLock(
    ProfileId root, List<Locked> packages, List<ProfileManifest.CapabilityRef> capabilities) {
  public static final int LOCK_VERSION = 1;

  public ProfileLock {
    Objects.requireNonNull(root);
    packages = packages.stream().sorted(Comparator.comparing(Locked::id)).toList();
    capabilities = capabilities.stream().distinct().sorted().toList();
  }

  public record Locked(
      ProfileId id, Version version, String digest, List<ProfileManifest.Dependency> dependencies) {
    public Locked {
      dependencies =
          dependencies.stream()
              .sorted(Comparator.comparing(ProfileManifest.Dependency::id))
              .toList();
    }
  }

  public Locked rootPackage() {
    return packages.stream().filter(p -> p.id().equals(root)).findFirst().orElseThrow();
  }

  public JsonObject toJson() {
    var out = new LinkedHashMap<String, JsonValue>();
    out.put("lockVersion", new JsonNumber(Integer.toString(LOCK_VERSION)));
    var rootPackage = rootPackage();
    out.put("root", ref(root, rootPackage.version()));
    var list = new ArrayList<JsonValue>();
    for (var p : packages) {
      var entry = new LinkedHashMap<String, JsonValue>();
      entry.put("id", new JsonString(p.id().value()));
      entry.put("version", new JsonString(p.version().toString()));
      entry.put("digest", new JsonString(p.digest()));
      entry.put(
          "dependencies",
          new JsonArray(
              p.dependencies().stream().map(d -> (JsonValue) ref(d.id(), d.version())).toList()));
      list.add(new JsonObject(entry));
    }
    out.put("packages", new JsonArray(list));
    var caps = new ArrayList<JsonValue>();
    for (var c : capabilities) {
      var entry = new LinkedHashMap<String, JsonValue>();
      entry.put("id", new JsonString(c.id()));
      entry.put("version", new JsonNumber(Integer.toString(c.version())));
      caps.add(new JsonObject(entry));
    }
    out.put("capabilities", new JsonArray(caps));
    return new JsonObject(out);
  }

  private static JsonObject ref(ProfileId id, Version version) {
    var entry = new LinkedHashMap<String, JsonValue>();
    entry.put("id", new JsonString(id.value()));
    entry.put("version", new JsonString(version.toString()));
    return new JsonObject(entry);
  }

  /** The canonical bytes of {@code profiles/lock.json}. */
  public byte[] bytes() {
    return StrictJson.write(toJson());
  }

  /** {@code sha256:<hex>} of the canonical lock: the environment digest. */
  public String digest() {
    return "sha256:" + ProfilePackage.sha256(bytes());
  }

  /** A lock read from JSON, or the problems found; {@code where} names the file. */
  public record Read(ProfileLock lock, List<Diagnostic> problems) {}

  public static Read fromJson(JsonValue json, String where) {
    var problems = new ArrayList<Diagnostic>();
    try {
      var o = object(json);
      if (!(o.members().get("lockVersion") instanceof JsonNumber n) || !n.lexeme().equals("1"))
        throw new IllegalArgumentException("lockVersion is " + LOCK_VERSION);
      var root = object(o.members().get("root"));
      var rootId = new ProfileId(text(root.members().get("id")));
      var rootVersion = Version.parse(text(root.members().get("version")));
      var packages = new ArrayList<Locked>();
      var seen = new HashSet<ProfileId>();
      for (var p : array(o.members().get("packages"))) {
        var po = object(p);
        var deps = new ArrayList<ProfileManifest.Dependency>();
        for (var d : array(po.members().get("dependencies"))) {
          var dov = object(d);
          deps.add(
              new ProfileManifest.Dependency(
                  new ProfileId(text(dov.members().get("id"))),
                  Version.parse(text(dov.members().get("version")))));
        }
        var id = new ProfileId(text(po.members().get("id")));
        if (!seen.add(id)) throw new IllegalArgumentException("two versions of " + id);
        var digest = text(po.members().get("digest"));
        if (!digest.matches("sha256:[0-9a-f]{64}"))
          throw new IllegalArgumentException("invalid digest " + digest);
        packages.add(
            new Locked(id, Version.parse(text(po.members().get("version"))), digest, deps));
      }
      if (packages.stream()
          .noneMatch(p -> p.id().equals(rootId) && p.version().equals(rootVersion)))
        throw new IllegalArgumentException("the root package is not locked");
      var caps = new ArrayList<ProfileManifest.CapabilityRef>();
      for (var c : array(o.members().get("capabilities"))) {
        var co = object(c);
        if (!(co.members().get("version") instanceof JsonNumber v)
            || !v.lexeme().matches("\\d{1,9}"))
          throw new IllegalArgumentException("a capability version is an integer");
        caps.add(
            new ProfileManifest.CapabilityRef(
                text(co.members().get("id")), Integer.parseInt(v.lexeme())));
      }
      var lock = new ProfileLock(rootId, packages, caps);
      if (!Arrays.equals(lock.bytes(), StrictJson.write(json)))
        problems.add(
            Diagnostic.warning("NON_CANONICAL", where, "the lock is not in canonical order"));
      return new Read(lock, problems);
    } catch (IllegalArgumentException | ClassCastException e) {
      problems.add(Diagnostic.error("INVALID_LOCK", where, e.getMessage()));
      return new Read(null, problems);
    }
  }

  private static JsonObject object(JsonValue v) {
    if (v instanceof JsonObject o) return o;
    throw new IllegalArgumentException("expected an object");
  }

  private static List<JsonValue> array(JsonValue v) {
    if (v instanceof JsonArray a) return a.elements();
    throw new IllegalArgumentException("expected an array");
  }

  private static String text(JsonValue v) {
    if (v instanceof JsonString s) return s.value();
    throw new IllegalArgumentException("expected a string");
  }
}
