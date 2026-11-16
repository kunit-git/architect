package dev.architect.commands.generic;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profiles.*;
import dev.architect.profiles.ProfileDiff.Impact;
import dev.architect.profiles.model.Snapshot;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;

/**
 * What the desktop, the CLI and MCP share for upgrading a model's profile ({@link
 * ProfileMigration}): finding the version to upgrade to, reading a mapping, and describing a plan.
 * Mappings and reports are plain JSON-shaped Java values ({@code Map}, {@code List}, {@code
 * String}, {@code Number}, {@code Boolean}), so MCP passes them through and the CLI converts them
 * with {@link #json(Object)} and {@link #plain(JsonValue)}.
 */
public final class ProfileUpgrades {
  private ProfileUpgrades() {}

  /** The resolved upgrade target, or why there is none. */
  public record Target(Profiles.Loaded loaded, String problem) {
    public boolean found() {
      return loaded != null && loaded.ok();
    }
  }

  /**
   * The version of the model's root profile to upgrade to: {@code version}, or the newest one,
   * among the bundled packages and those in {@code repositories} (profile library folders). The
   * newest is reported as missing when it is the version the model already pins.
   */
  public static Target target(
      Snapshot snapshot, Capabilities capabilities, List<Path> repositories, String version) {
    return target(snapshot, capabilities, repositories, (ProfileId) null, version);
  }

  /**
   * The profile to change the model to: {@code profile} is null for a version of the model's own
   * root profile, else the ID of another profile, bundled or in {@code repositories}, which must
   * extend the model's root profile or be one it extends (FIX_ARCH.md PX1, {@link ChangeProfile}).
   * {@code version} picks a version; the newest is used without one.
   */
  public static Target target(
      Snapshot snapshot,
      Capabilities capabilities,
      List<Path> repositories,
      ProfileId profile,
      String version) {
    var manifest = snapshot.manifest();
    var scan = Repository.scan(repositories);
    var all = new ArrayList<ProfilePackage>(capabilities.bundled());
    all.addAll(scan.repository().all());
    var repository = Repository.of(all);
    var wanted = profile == null ? manifest.profile() : profile;
    var versions = repository.versions(wanted);
    if (!wanted.equals(manifest.profile())) {
      if (versions.isEmpty())
        return new Target(
            null,
            "No version of "
                + wanted
                + " is bundled or in the profile folders"
                + (repositories.isEmpty() ? "; pass the profile library with --repository" : ""));
      ProfilePackage chosen;
      if (version == null) chosen = versions.getLast();
      else {
        Version v;
        try {
          v = Version.parse(version);
        } catch (IllegalArgumentException e) {
          return new Target(null, "Not a version: " + version);
        }
        chosen = versions.stream().filter(p -> p.version().equals(v)).findFirst().orElse(null);
        if (chosen == null)
          return new Target(
              null,
              "No "
                  + wanted
                  + "@"
                  + version
                  + " is bundled or in the profile folders; available: "
                  + versions.stream().map(p -> p.version().toString()).toList());
      }
      var loaded = Profiles.compile(chosen, scan.repository(), capabilities);
      if (!loaded.ok())
        return new Target(
            loaded,
            chosen.key()
                + " does not compile: "
                + loaded.problems().stream()
                    .filter(Diagnostic::isError)
                    .map(Diagnostic::toString)
                    .toList());
      return related(snapshot, loaded);
    }
    ProfilePackage chosen;
    if (version != null) {
      Version requested;
      try {
        requested = Version.parse(version);
      } catch (IllegalArgumentException e) {
        return new Target(null, "Not a version: " + version);
      }
      chosen =
          versions.stream().filter(p -> p.version().equals(requested)).findFirst().orElse(null);
      if (chosen == null)
        return new Target(
            null,
            "No "
                + manifest.profile()
                + "@"
                + version
                + " is bundled or in the profile folders; available: "
                + versions.stream().map(p -> p.version().toString()).toList());
    } else {
      if (versions.isEmpty())
        return new Target(
            null,
            "No version of "
                + manifest.profile()
                + " is bundled or in the profile folders"
                + (repositories.isEmpty() ? "; pass the profile library with --repository" : ""));
      chosen = versions.getLast();
      if (chosen.digest().equals(manifest.digest()))
        return new Target(
            null,
            "The model already uses the newest "
                + manifest.profile()
                + " ("
                + chosen.version()
                + ")");
      if (chosen.version().compareTo(manifest.version()) < 0)
        return new Target(
            null,
            "The model's "
                + manifest.profile()
                + " "
                + manifest.version()
                + " is newer than any available version");
    }
    if (chosen.digest().equals(manifest.digest()))
      return new Target(null, "The model already uses " + chosen.key());
    var problems = new ArrayList<Diagnostic>(scan.problems());
    var loaded = Profiles.compile(chosen, scan.repository(), capabilities);
    problems.addAll(loaded.problems());
    if (!loaded.ok())
      return new Target(
          loaded,
          chosen.key()
              + " does not compile: "
              + problems.stream().filter(Diagnostic::isError).map(Diagnostic::toString).toList());
    return new Target(loaded, null);
  }

  /**
   * The profile in {@code folder} as the profile to change the model to, when it extends the
   * model's root profile or is one it extends; its dependencies resolve from the bundled packages
   * and {@code repositories}.
   */
  public static Target targetFolder(
      Snapshot snapshot, Capabilities capabilities, List<Path> repositories, Path folder) {
    var loaded = Profiles.load(folder, repositories, capabilities);
    if (!loaded.ok())
      return new Target(
          loaded,
          folder
              + " does not compile: "
              + loaded.problems().stream()
                  .filter(Diagnostic::isError)
                  .map(Diagnostic::toString)
                  .toList());
    return related(snapshot, loaded);
  }

  /** {@code loaded} as a target when it extends the model's root profile or is one it extends. */
  private static Target related(Snapshot snapshot, Profiles.Loaded loaded) {
    var from = snapshot.environment();
    var to = loaded.environment();
    if (to.root().id().equals(from.root().id()) && to.digest().equals(from.digest()))
      return new Target(null, "The model already uses " + to.root().id());
    boolean adopts = to.packages().stream().anyMatch(p -> p.id().equals(from.root().id()));
    boolean drops = from.packages().stream().anyMatch(p -> p.id().equals(to.root().id()));
    if ((!adopts && !drops) || !from.rootStereotype().equals(to.rootStereotype()))
      return new Target(
          null,
          to.root().id()
              + " neither extends the model's "
              + from.root().id()
              + " nor is extended by it, so the model cannot change to it");
    return new Target(loaded, null);
  }

  /**
   * True when a load failed only because the model pins a bundled version this Architect does not
   * retain, which {@code GenericReader.loadLegacy} can read for migration.
   */
  public static boolean needsLegacyLoad(List<Diagnostic> diagnostics) {
    return diagnostics.stream()
        .anyMatch(
            d -> d.code().equals("UNKNOWN_BUNDLED_PACKAGE") && d.message().contains("migrate"));
  }

  // ---- mappings -------------------------------------------------------------------------------

  /** Mapping keys, for schemas and messages. */
  public static final List<String> MAPPING_KEYS =
      List.of(
          "renameStereotypes",
          "renameProperties",
          "dropProperties",
          "mapLiterals",
          "defaults",
          "delete",
          "renamePresentations",
          "renameDiagramTypes",
          "renameEndRoles");

  /**
   * Reads a mapping:
   *
   * <pre>{@code
   * {"renameStereotypes": {"ns:Topic": "ns:Channel"},
   *  "renameProperties": {"ns:Service": {"tier": "layer"}},
   *  "dropProperties": {"ns:Service": ["legacyId"]},
   *  "mapLiterals": {"ns:Service": {"tier": {"edge": "front"}}},
   *  "defaults": {"ns:Service": {"criticality": "medium"}},
   *  "delete": ["ns:Queue"],
   *  "renamePresentations": {"ns:Topic.queue": "ns:Channel.queue"},
   *  "renameDiagramTypes": {"ns:Map": "ns:ServiceMap"},
   *  "renameEndRoles": {"ns:Calls": {"caller": "client"}}}
   * }</pre>
   *
   * Default values are canonical item JSON, decoded with the new profile's property types.
   *
   * @throws IllegalArgumentException naming the offending entry
   */
  public static MigrateRecords.Mapping mapping(Object json, ProfileEnvironment target) {
    var b = MigrateRecords.Mapping.builder();
    if (json == null) return b.build();
    var root = object(json, "mapping");
    for (var key : root.keySet())
      if (!MAPPING_KEYS.contains(key))
        throw new IllegalArgumentException(
            "mapping." + key + " is not one of " + String.join(", ", MAPPING_KEYS));
    try {
      strings(root.get("renameStereotypes"), "renameStereotypes").forEach(b::renameStereotype);
      nested(root.get("renameProperties"), "renameProperties")
          .forEach(
              (s, m) ->
                  strings(m, "renameProperties." + s).forEach((f, t) -> b.renameProperty(s, f, t)));
      object(root.getOrDefault("dropProperties", Map.of()), "dropProperties")
          .forEach(
              (s, keys) ->
                  list(keys, "dropProperties." + s)
                      .forEach(k -> b.dropProperty(s, text(k, "dropProperties." + s))));
      nested(root.get("mapLiterals"), "mapLiterals")
          .forEach(
              (s, props) ->
                  nested(props, "mapLiterals." + s)
                      .forEach(
                          (p, lits) ->
                              strings(lits, "mapLiterals." + s + "." + p)
                                  .forEach((f, t) -> b.mapLiteral(s, p, f, t))));
      nested(root.get("defaults"), "defaults")
          .forEach(
              (s, values) ->
                  object(values, "defaults." + s)
                      .forEach((key, v) -> b.defaultValue(s, key, value(target, s, key, v))));
      list(root.getOrDefault("delete", List.of()), "delete")
          .forEach(s -> b.delete(text(s, "delete")));
      strings(root.get("renamePresentations"), "renamePresentations")
          .forEach(b::renamePresentation);
      strings(root.get("renameDiagramTypes"), "renameDiagramTypes").forEach(b::renameDiagramType);
      nested(root.get("renameEndRoles"), "renameEndRoles")
          .forEach(
              (s, m) ->
                  strings(m, "renameEndRoles." + s).forEach((f, t) -> b.renameEndRole(s, f, t)));
    } catch (ValueFormatException e) {
      throw new IllegalArgumentException(e.getMessage(), e);
    }
    return b.build();
  }

  private static Value value(ProfileEnvironment env, String stereotype, String key, Object json) {
    var id = dev.architect.model.generic.StereotypeId.parse(stereotype);
    if (env.stereotype(id).isEmpty())
      throw new IllegalArgumentException(
          "defaults." + stereotype + ": the new profile has no such stereotype");
    var p =
        env.property(id, key)
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "defaults."
                            + stereotype
                            + "."
                            + key
                            + ": the new profile has no such property"));
    return ValueCodec.decode(p, json(json), "defaults." + stereotype + "." + key);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> object(Object o, String at) {
    if (o instanceof Map<?, ?> m) return (Map<String, Object>) m;
    throw new IllegalArgumentException(at + " must be an object");
  }

  private static List<?> list(Object o, String at) {
    if (o instanceof List<?> l) return l;
    throw new IllegalArgumentException(at + " must be a list");
  }

  private static String text(Object o, String at) {
    if (o instanceof String s) return s;
    throw new IllegalArgumentException(at + " must hold strings");
  }

  private static SortedMap<String, String> strings(Object o, String at) {
    var out = new TreeMap<String, String>();
    if (o == null) return out;
    object(o, at).forEach((k, v) -> out.put(k, text(v, at + "." + k)));
    return out;
  }

  private static SortedMap<String, Object> nested(Object o, String at) {
    return o == null ? new TreeMap<>() : new TreeMap<>(object(o, at));
  }

  // ---- reports --------------------------------------------------------------------------------

  /** A plan as plain JSON-shaped values. */
  public static Map<String, Object> report(ProfileMigration.Plan plan, Snapshot from) {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "from",
        pin(
            from.manifest().profile().value(),
            from.manifest().version().toString(),
            from.manifest().digest()));
    var root = plan.target().lock().rootPackage();
    out.put("to", pin(root.id().value(), root.version().toString(), root.digest()));
    out.put("impact", plan.diff().impact().name().toLowerCase(Locale.ROOT));
    out.put("ok", plan.ok());
    var counts = new LinkedHashMap<String, Object>();
    for (var i : Impact.values())
      counts.put(
          i.name().toLowerCase(Locale.ROOT),
          plan.diff().changes().stream().filter(c -> c.impact() == i).count());
    out.put("changeCounts", counts);
    out.put(
        "changes",
        plan.diff().changes().stream()
            .map(
                c -> {
                  var m = new LinkedHashMap<String, Object>();
                  m.put("impact", c.impact().name().toLowerCase(Locale.ROOT));
                  m.put("kind", c.kind().name().toLowerCase(Locale.ROOT));
                  m.put("subject", c.subject().name().toLowerCase(Locale.ROOT));
                  m.put("id", c.id());
                  if (!c.detail().isEmpty()) m.put("detail", c.detail());
                  return (Object) m;
                })
            .toList());
    out.put("changedFiles", plan.diff().files().size());
    out.put(
        "blocking",
        plan.blocking().stream()
            .map(
                d -> {
                  var m = new LinkedHashMap<String, Object>();
                  m.put("code", d.code());
                  m.put("message", d.message());
                  if (d.path() != null) m.put("path", d.path());
                  m.put("ids", d.ids().stream().map(UUID::toString).toList());
                  return (Object) m;
                })
            .toList());
    out.put("affected", plan.affected().stream().map(UUID::toString).toList());
    out.put("mapping", mappingJson(plan.mapping()));
    if (plan.migration() != null) out.put("migration", migrationName(plan.migration()));
    return out;
  }

  /** How a report names an installed record migration. */
  public static String migrationName(RecordMigration m) {
    return m.profile() + " " + m.from() + " -> " + m.to();
  }

  private static Map<String, Object> pin(String id, String version, String digest) {
    var m = new LinkedHashMap<String, Object>();
    m.put("id", id);
    m.put("version", version);
    m.put("digest", digest);
    return m;
  }

  /** The non-empty parts of a mapping, in the input shape (defaults as canonical JSON). */
  public static Map<String, Object> mappingJson(MigrateRecords.Mapping m) {
    var out = new LinkedHashMap<String, Object>();
    if (!m.stereotypes().isEmpty()) out.put("renameStereotypes", keyed(m.stereotypes()));
    if (!m.properties().isEmpty()) out.put("renameProperties", keyed(m.properties()));
    if (!m.drop().isEmpty()) {
      var d = new LinkedHashMap<String, Object>();
      m.drop().forEach((k, v) -> d.put(k.toString(), List.copyOf(v)));
      out.put("dropProperties", d);
    }
    if (!m.literals().isEmpty()) out.put("mapLiterals", keyed(m.literals()));
    if (!m.defaults().isEmpty()) {
      var d = new LinkedHashMap<String, Object>();
      m.defaults()
          .forEach(
              (k, v) -> {
                var values = new LinkedHashMap<String, Object>();
                v.forEach((key, value) -> values.put(key, plain(encode(value))));
                d.put(k.toString(), values);
              });
      out.put("defaults", d);
    }
    if (!m.delete().isEmpty())
      out.put("delete", m.delete().stream().map(Object::toString).toList());
    if (!m.presentations().isEmpty())
      out.put("renamePresentations", new LinkedHashMap<>(m.presentations()));
    if (!m.diagramTypes().isEmpty()) out.put("renameDiagramTypes", keyed(m.diagramTypes()));
    if (!m.endRoles().isEmpty()) out.put("renameEndRoles", keyed(m.endRoles()));
    return out;
  }

  private static Map<String, Object> keyed(Map<?, ?> m) {
    var out = new LinkedHashMap<String, Object>();
    m.forEach(
        (k, v) ->
            out.put(k.toString(), v instanceof Map<?, ?> inner ? keyed(inner) : v.toString()));
    return out;
  }

  /** Canonical JSON of a value without a descriptor: scalars, references, lists. */
  private static JsonValue encode(Value v) {
    return switch (v) {
      case Value.Text t -> new JsonString(t.value());
      case Value.Literal l -> new JsonString(l.name());
      case Value.Ref r -> new JsonString(r.target().toString());
      case Value.Bool b -> new JsonBoolean(b.value());
      case Value.Int i -> new JsonNumber(i.value().toString());
      case Value.Decimal d -> new JsonNumber(d.value().toPlainString());
      case Value.Many m -> new JsonArray(m.values().stream().map(ProfileUpgrades::encode).toList());
      case Value.Struct s -> {
        var fields = new LinkedHashMap<String, JsonValue>();
        if (s.memberId() != null)
          fields.put(ValueCodec.MEMBER_ID, new JsonString(s.memberId().toString()));
        s.fields().forEach((k, x) -> fields.put(k, encode(x)));
        yield new JsonObject(fields);
      }
    };
  }

  /** Human-readable lines of a plan; presentation changes are counted, not listed. */
  public static List<String> text(ProfileMigration.Plan plan, Snapshot from) {
    var lines = new ArrayList<String>();
    var root = plan.target().lock().rootPackage();
    var changesRoot = !root.id().equals(from.manifest().profile());
    lines.add(
        (changesRoot ? "Change profile " : "Upgrade ")
            + from.manifest().profile()
            + " "
            + from.manifest().version()
            + " → "
            + (changesRoot ? root.id() + " " : "")
            + root.version()
            + " ("
            + plan.diff().impact().name().toLowerCase(Locale.ROOT)
            + " changes)");
    var breaking =
        plan.diff().changes().stream().filter(c -> c.impact() == Impact.BREAKING).toList();
    var additive =
        plan.diff().changes().stream().filter(c -> c.impact() == Impact.ADDITIVE).toList();
    var presentation = plan.diff().changes().size() - breaking.size() - additive.size();
    lines.add(
        "Profile changes: "
            + breaking.size()
            + " that can affect models, "
            + additive.size()
            + " additive, "
            + presentation
            + " presentation; "
            + plan.diff().files().size()
            + " file(s) differ");
    for (var c : breaking) lines.add("  may affect models: " + describe(c));
    for (var c : additive) lines.add("  additive: " + describe(c));
    if (plan.migration() != null)
      lines.add(
          "Records are migrated by the installed migration " + migrationName(plan.migration()));
    if (plan.ok()) lines.add("This model can be upgraded: no record becomes invalid.");
    else {
      lines.add(
          "Blocked: "
              + plan.blocking().size()
              + " problem(s) affecting "
              + plan.affected().size()
              + " item(s) or view(s); add a mapping (--mapping) for them:");
      plan.byCode()
          .forEach(
              (code, list) -> {
                lines.add("  " + code + " (" + list.size() + ")");
                for (var d : list.subList(0, Math.min(5, list.size())))
                  lines.add("    " + d.message() + (d.ids().isEmpty() ? "" : " " + d.ids()));
                if (list.size() > 5) lines.add("    … and " + (list.size() - 5) + " more");
              });
    }
    return lines;
  }

  private static String describe(ProfileDiff.Change c) {
    return c.kind().name().toLowerCase(Locale.ROOT)
        + " "
        + c.subject().name().toLowerCase(Locale.ROOT).replace('_', ' ')
        + " "
        + c.id()
        + (c.detail().isEmpty() ? "" : " (" + c.detail() + ")");
  }

  // ---- plain values and JsonValue -------------------------------------------------------------

  /** A JSON-shaped Java value as a {@link JsonValue}. */
  public static JsonValue json(Object o) {
    return switch (o) {
      case null -> throw new IllegalArgumentException("null is not allowed in a mapping");
      case JsonValue j -> j;
      case String s -> new JsonString(s);
      case Boolean b -> new JsonBoolean(b);
      case BigDecimal d -> new JsonNumber(d.toPlainString());
      case Double d -> new JsonNumber(BigDecimal.valueOf(d).toPlainString());
      case Float f -> new JsonNumber(BigDecimal.valueOf(f).toPlainString());
      case Number n -> new JsonNumber(n.toString());
      case Map<?, ?> m -> {
        var members = new LinkedHashMap<String, JsonValue>();
        m.forEach((k, v) -> members.put(k.toString(), json(v)));
        yield new JsonObject(members);
      }
      case List<?> l -> new JsonArray(l.stream().map(ProfileUpgrades::json).toList());
      default -> throw new IllegalArgumentException("not a JSON value: " + o);
    };
  }

  /** A {@link JsonValue} as plain Java values; numbers become {@link BigDecimal}. */
  public static Object plain(JsonValue j) {
    return switch (j) {
      case JsonString s -> s.value();
      case JsonBoolean b -> b.value();
      case JsonNumber n -> new BigDecimal(n.lexeme());
      case JsonArray a -> a.elements().stream().map(ProfileUpgrades::plain).toList();
      case JsonObject o -> {
        var m = new LinkedHashMap<String, Object>();
        o.members().forEach((k, v) -> m.put(k, plain(v)));
        yield m;
      }
      default -> throw new IllegalArgumentException("null is not allowed");
    };
  }
}
