package dev.architect.interchange.sysml;

import dev.architect.interchange.Export;
import dev.architect.interchange.ImportPlan;
import dev.architect.interchange.InterchangeException;
import dev.architect.interchange.Loss;
import dev.architect.interchange.ModelFormat;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.JsonArray;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.KermlTextNotation;
import dev.architect.profile.kerml.syntax.Kpar;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * KerML project interchange ({@code .kpar}, KerML 1.0 §10.3; ADR 0018, phase 7): a zip of textual
 * notation files with {@code .project.json} and {@code .meta.json}.
 *
 * <p>Export writes each named top-level package of the root to its own file ({@code <name>.sysml},
 * or {@code .kerml} for a KerML-only model) and the root's other members to one file named after
 * the model. The index maps every named top-level element to its file. The standard libraries the
 * model refers to are written as {@code usage} references to their published archives, never as
 * content. The archive is deterministic: entries in a fixed order with a fixed time, and a fixed
 * {@code created} stamp, since a model carries no export date.
 *
 * <p>Import reads every file of the archive as members of the target through the text notation, as
 * the text formats do, so a re-import matches the elements already there and they keep their IDs.
 * Files are read in the order the target already holds their top-level elements, then by name. An
 * archive mixes no notations, and a {@code .sysml} archive is not read into a KerML-only model.
 * Index problems and projects used that are not standard libraries are reported.
 */
public final class KparFormat implements ModelFormat {
  public static final KparFormat INSTANCE = new KparFormat();

  /** The {@code created} stamp of every export: the earliest time a zip entry can carry. */
  static final String CREATED = "1980-01-01T00:00:00Z";

  /** The version written for a model, which has none of its own. */
  static final String VERSION = "0.0.0";

  private KparFormat() {}

  @Override
  public String id() {
    return "kpar";
  }

  @Override
  public String label() {
    return "KerML project interchange (.kpar)";
  }

  @Override
  public String extension() {
    return "kpar";
  }

  @Override
  public boolean supports(ProfileEnvironment environment) {
    return TextFormat.KERML.supports(environment);
  }

  @Override
  public boolean acceptsImport(Snapshot model, UUID target) {
    return TextFormat.KERML.acceptsImport(model, target);
  }

  private static TextFormat textFormat(ProfileEnvironment environment) {
    return TextFormat.SYSML.supports(environment) ? TextFormat.SYSML : TextFormat.KERML;
  }

  @Override
  public Export export(Snapshot model) {
    var env = model.environment();
    var format = textFormat(env);
    var ext = "." + format.extension();
    var pkg = new StereotypeId(KermlProfile.NS, "Package");
    var rootName = name(model.item(model.modelId()).orElse(null));
    var project = rootName == null || rootName.isBlank() ? "model" : rootName;

    // Files in the order of the root's members: a named package each, the rest together.
    var files = new LinkedHashMap<String, List<UUID>>();
    var index = new TreeMap<String, String>();
    var used = new HashSet<String>();
    String rest = null;
    for (var member : KermlTextNotation.members(model, model.modelId())) {
      var name = name(member);
      String file;
      if (name != null
          && env.stereotype(member.stereotype()).isPresent()
          && env.isA(member.stereotype(), pkg)) file = unique(fileName(name) + ext, used);
      else {
        if (rest == null) rest = unique(fileName(project) + ext, used);
        file = rest;
      }
      files.computeIfAbsent(file, k -> new ArrayList<>()).add(member.id());
      if (name != null && !"private".equals(visibility(member))) index.putIfAbsent(name, file);
    }

    var out = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(out)) {
      put(zip, ".project.json", StrictJson.write(projectJson(project, usages(model))));
      put(zip, ".meta.json", StrictJson.write(metaJson(index, format)));
      for (var e : files.entrySet()) {
        var text = format.notation().printMembers(env, model, e.getValue());
        put(zip, e.getKey(), text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new Export(out.toByteArray(), true, ExtensionLosses.of(model));
  }

  private static JsonValue projectJson(String name, List<Kpar.Usage> usage) {
    var m = new LinkedHashMap<String, JsonValue>();
    m.put("name", new JsonString(name));
    m.put("version", new JsonString(VERSION));
    if (!usage.isEmpty()) {
      var list = new ArrayList<JsonValue>();
      for (var u : usage) {
        var o = new LinkedHashMap<String, JsonValue>();
        o.put("resource", new JsonString(u.resource()));
        o.put("versionConstraint", new JsonString(u.versionConstraint()));
        list.add(new JsonObject(o));
      }
      m.put("usage", new JsonArray(list));
    }
    return new JsonObject(m);
  }

  private static JsonValue metaJson(SortedMap<String, String> index, TextFormat format) {
    var m = new LinkedHashMap<String, JsonValue>();
    var idx = new LinkedHashMap<String, JsonValue>();
    index.forEach((k, v) -> idx.put(k, new JsonString(v)));
    m.put("index", new JsonObject(idx));
    m.put("created", new JsonString(CREATED));
    m.put(
        "metamodel",
        new JsonString(
            format == TextFormat.SYSML
                ? "https://www.omg.org/spec/SysML/20250201"
                : "https://www.omg.org/spec/KerML/20250201"));
    return new JsonObject(m);
  }

  private static void put(ZipOutputStream zip, String path, byte[] bytes) throws IOException {
    var entry = new ZipEntry(path);
    // Local time without a zone, so the bytes do not depend on where the export runs.
    entry.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
    zip.putNextEntry(entry);
    zip.write(bytes);
    zip.closeEntry();
  }

  /**
   * The published archives of the standard libraries the model refers to, by resource URL, in URL
   * order.
   */
  static List<Kpar.Usage> usages(Snapshot model) {
    var env = model.environment();
    var found = new TreeMap<String, String>();
    var seen = new HashSet<String>();
    for (var item : model.items())
      for (var v : item.values().values())
        refs(
            v,
            target -> {
              if (!env.isResident(target)) return;
              env.libraryOf(target)
                  .filter(l -> seen.add(l.id()))
                  .flatMap(SysmlXmi::published)
                  .ifPresent(p -> found.put(p.resource(), p.version()));
            });
    var out = new ArrayList<Kpar.Usage>();
    found.forEach((r, v) -> out.add(new Kpar.Usage(r, v)));
    return out;
  }

  private static void refs(Value v, java.util.function.Consumer<UUID> sink) {
    switch (v) {
      case Value.Ref r -> sink.accept(r.target());
      case Value.Many m -> m.values().forEach(x -> refs(x, sink));
      case Value.Struct s -> s.fields().values().forEach(x -> refs(x, sink));
      default -> {}
    }
  }

  @Override
  public ImportPlan plan(
      Snapshot model, UUID targetId, byte[] bytes, String source, Supplier<UUID> ids)
      throws InterchangeException {
    return plan(model, targetId, bytes, source, ids, false);
  }

  @Override
  public ImportPlan plan(
      Snapshot model,
      UUID targetId,
      byte[] bytes,
      String source,
      Supplier<UUID> ids,
      boolean replace)
      throws InterchangeException {
    if (!acceptsImport(model, targetId))
      throw new IllegalArgumentException("A kpar import goes into the root or a namespace");
    var kpar = Kpar.read(bytes, "the archive");
    if (kpar.name().isEmpty() && kpar.sources().isEmpty() && !kpar.problems().isEmpty())
      throw new InterchangeException(kpar.problems().getFirst());
    var report = new ArrayList<Loss>();
    for (var p : kpar.problems()) report.add(new Loss("KPAR_INDEX", null, null, p));

    var extensions = new TreeSet<String>();
    for (var file : kpar.sources().keySet())
      extensions.add(file.substring(file.lastIndexOf('.') + 1));
    if (extensions.size() > 1)
      throw new InterchangeException(
          "The archive mixes .sysml and .kerml files; Architect reads one notation per archive");
    var format =
        extensions.contains("sysml")
            ? TextFormat.SYSML
            : extensions.contains("kerml") ? TextFormat.KERML : textFormat(model.environment());
    if (!format.supports(model.environment()))
      throw new InterchangeException("A SysML archive cannot be read into a KerML model");

    // Projects used that are not the standard libraries the model already sees.
    var known = new HashSet<String>();
    for (var l : model.environment().libraries().values())
      SysmlXmi.published(l).ifPresent(p -> known.add(p.file()));
    for (var u : kpar.usage()) {
      var file = u.resource().substring(u.resource().lastIndexOf('/') + 1);
      if (!known.contains(file) && !known.contains(alias(file)))
        report.add(
            new Loss(
                "KPAR_USAGE",
                null,
                null,
                "The project uses "
                    + u.resource()
                    + ", which is not imported; references into it stay unresolved"));
    }

    // Files whose elements the target already holds keep their place; the rest follow by name.
    var position = new HashMap<String, Integer>();
    var members = KermlTextNotation.members(model, targetId);
    for (int i = 0; i < members.size(); i++) {
      var n = name(members.get(i));
      if (n != null) position.putIfAbsent(n, i);
    }
    var rank = new HashMap<String, Integer>();
    kpar.index()
        .forEach(
            (name, file) -> {
              var p = position.get(name);
              if (p != null) rank.merge(file, p, Math::min);
            });
    var files = new ArrayList<>(kpar.sources().keySet());
    files.sort(
        Comparator.comparing((String f) -> rank.getOrDefault(f, Integer.MAX_VALUE))
            .thenComparing(Comparator.naturalOrder()));

    var text = new StringBuilder();
    var starts = new ArrayList<Integer>();
    for (var f : files) {
      starts.add(text.length());
      text.append(kpar.sources().get(f));
      if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n') text.append('\n');
    }
    var all = text.toString();
    return TextFormat.planText(
        format.notation(),
        model,
        targetId,
        all,
        offset -> {
          int k = 0;
          while (k + 1 < starts.size() && starts.get(k + 1) <= offset) k++;
          if (files.isEmpty()) return TextFormat.position(all, offset);
          int start = starts.get(k);
          return files.get(k) + " " + TextFormat.position(all.substring(start), offset - start);
        },
        ids,
        replace,
        report);
  }

  /** The published name of the quantities archive differs between its file and the usages. */
  private static String alias(String file) {
    return file.equals("Quantities-and-Units-Library.kpar")
        ? "Quantities-and-Units-Domain-Library.kpar"
        : file;
  }

  private static String name(Item i) {
    return i != null && i.values().get("name") instanceof Value.Text t ? t.value() : null;
  }

  private static String visibility(Item i) {
    return switch (i.values().get("visibility")) {
      case Value.Literal l -> l.name();
      case Value.Text t -> t.value();
      case null, default -> null;
    };
  }

  /** A portable file name: characters other than letters, digits, {@code -_ .} become {@code _}. */
  static String fileName(String name) {
    var out = new StringBuilder();
    name.codePoints()
        .forEach(
            c ->
                out.appendCodePoint(
                    Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == ' ' || c == '.'
                        ? c
                        : '_'));
    var s = out.toString().strip();
    while (s.startsWith(".")) s = s.substring(1);
    return s.isEmpty() ? "_" : s;
  }

  private static String unique(String file, Set<String> used) {
    if (used.add(file.toLowerCase(Locale.ROOT))) return file;
    int dot = file.lastIndexOf('.');
    for (int n = 2; ; n++) {
      var candidate = file.substring(0, dot) + "-" + n + file.substring(dot);
      if (used.add(candidate.toLowerCase(Locale.ROOT))) return candidate;
    }
  }
}
