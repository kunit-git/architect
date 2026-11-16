package dev.architect.profile.kerml.mapping;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.semantics.Implicit;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Kpar;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ValueCodec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Generates resident library files (ADR 0018, SV2-05) from the pinned standard library archives
 * that {@code scripts/standards.py fetch} puts in {@code target/standards}: every source of every
 * archive is parsed and read into items together, so libraries resolve each other's names, and each
 * archive becomes one {@code libraries/<name>.json} of items with stable IDs ({@link StableIds}:
 * the library and the element's key). The files are committed; {@code --check} fails when they
 * differ from a regeneration.
 *
 * <p>Usage: {@code LibraryGenerator <target/standards> <package folder> [--check]}.
 */
public final class LibraryGenerator {
  /** One archive to generate: its path under the cache, the library ID and the file name. */
  public record Archive(String path, String id, String file) {}

  /** The KerML libraries: the three archives of KerML 1.0. */
  public static final List<Archive> KERML =
      List.of(
          new Archive(
              "KerML-1.0/Semantic-Library.kpar", "SemanticLibrary", "semantic-library.json"),
          new Archive(
              "KerML-1.0/Data-Type-Library.kpar", "DataTypeLibrary", "data-type-library.json"),
          new Archive(
              "KerML-1.0/Function-Library.kpar", "FunctionLibrary", "function-library.json"));

  /** The generated files, by package path, and the problems found. */
  public record Generated(SortedMap<String, byte[]> files, List<String> problems) {}

  private LibraryGenerator() {}

  /**
   * Generates {@code archives} from {@code cache} against {@code env} (the package compiled without
   * its libraries), resolving also against {@code context} (libraries already generated).
   */
  public static Generated generate(
      ProfileEnvironment env,
      Implicit implicit,
      ItemLookup context,
      Path cache,
      List<Archive> archives)
      throws IOException {
    var kerml = Language.KERML;
    return generate(
        env,
        new Language(
            kerml.name(),
            kerml.dialect(),
            kerml.kinds(),
            kerml.roles(),
            kerml.flags(),
            kerml.literals(),
            kerml.heads(),
            implicit),
        context,
        cache,
        archives);
  }

  /** {@link #generate(ProfileEnvironment, Implicit, ItemLookup, Path, List)} in a language. */
  public static Generated generate(
      ProfileEnvironment env,
      Language language,
      ItemLookup context,
      Path cache,
      List<Archive> archives)
      throws IOException {
    var problems = new ArrayList<String>();
    var sources = new ArrayList<TextReader.Source>();
    var archiveOfTop = new HashMap<String, Archive>();
    var labels = new HashMap<Archive, Kpar>();
    for (var a : archives) {
      var kpar = Kpar.read(Files.readAllBytes(cache.resolve(a.path())), a.path());
      // Published index defects (ADR 0016) are reported by the reader and do not stop generation.
      problems.addAll(kpar.problems().stream().map(p -> "note: " + p).toList());
      labels.put(a, kpar);
      for (var e : kpar.sources().entrySet()) {
        var dialect = Dialect.of(e.getKey());
        var parsed = Parser.parse(e.getValue(), dialect);
        for (var d : parsed.diagnostics())
          problems.add(a.path() + "/" + e.getKey() + "@" + d.span().start() + ": " + d.message());
        for (var m : parsed.root().members())
          if (m.id() != null && m.id().name() != null) archiveOfTop.put(m.id().name(), a);
        sources.add(new TextReader.Source(a.path() + "/" + e.getKey(), parsed.root(), dialect));
      }
    }
    var read =
        TextReader.read(
            env,
            language,
            context,
            sources,
            "",
            key -> {
              var top = key.replaceFirst("^::", "").split("::|#|/")[0];
              var a = archiveOfTop.get(top);
              return StableIds.of(a == null ? "?" : a.id(), key);
            });
    for (var p : read.problems()) problems.add(p.toString());
    // Each item belongs to the archive of its top-level package.
    var byId = new HashMap<UUID, Item>();
    for (var i : read.items()) byId.put(i.id(), i);
    var topOf = new HashMap<UUID, UUID>();
    var perArchive = new LinkedHashMap<Archive, List<Item>>();
    for (var a : archives) perArchive.put(a, new ArrayList<>());
    for (var i : read.items()) {
      var top = i;
      while (top.ownerId() != null) top = byId.get(top.ownerId());
      topOf.put(i.id(), top.id());
      var name =
          top.values().get("name") instanceof dev.architect.model.generic.Value.Text t
              ? t.value()
              : null;
      var a = archiveOfTop.get(name);
      if (a == null) {
        problems.add("top-level element " + top.id() + " has no library");
        continue;
      }
      perArchive.get(a).add(i);
    }
    var files = new TreeMap<String, byte[]>();
    for (var e : perArchive.entrySet()) {
      var a = e.getKey();
      var kpar = labels.get(a);
      var whole = file(env, a.id(), kpar.name(), kpar, a, e.getValue());
      if (whole.length <= MAX_FILE_BYTES) {
        files.put("libraries/" + a.file(), whole);
        continue;
      }
      // Over the package's per-file limit: one library per top-level package, in its own file.
      var byTop = new TreeMap<String, List<Item>>();
      for (var item : e.getValue()) {
        var top = byId.get(topOf.get(item.id()));
        byTop.computeIfAbsent(text(top, "name"), k -> new ArrayList<>()).add(item);
      }
      var stem = a.file().replaceFirst("\\.json$", "");
      for (var t : byTop.entrySet()) {
        var part =
            file(
                env,
                a.id() + upperCamel(t.getKey()),
                kpar.name() + ": " + t.getKey(),
                kpar,
                a,
                t.getValue());
        if (part.length > MAX_FILE_BYTES)
          problems.add("library package " + t.getKey() + " is larger than " + MAX_FILE_BYTES);
        files.put("libraries/" + stem + "-" + kebab(t.getKey()) + ".json", part);
      }
    }
    return new Generated(files, problems);
  }

  /** A generated file's size limit: the package's per-file limit with a margin. */
  static final long MAX_FILE_BYTES =
      dev.architect.profiles.ProfilePackage.MAX_FILE_BYTES - 32 * 1024;

  private static byte[] file(
      ProfileEnvironment env, String id, String label, Kpar kpar, Archive a, List<Item> members) {
    var items = new ArrayList<JsonValue>();
    for (var item : members) {
      var json = ValueCodec.encode(env, item);
      if (item.ownerId() == null) {
        // A top-level item takes no order: the global namespace is not ordered.
        var m = new LinkedHashMap<>(json.members());
        m.remove("order");
        json = new JsonObject(m);
      }
      items.add(json);
    }
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", new JsonString(id));
    o.put("label", new JsonString(label));
    o.put(
        "description",
        new JsonString(
            kpar.name()
                + " "
                + kpar.version()
                + ", generated from "
                + a.path()
                + " by LibraryGenerator; do not edit."));
    o.put("resident", new JsonBoolean(true));
    o.put("items", new JsonArray(items));
    return StrictJson.write(new JsonObject(o));
  }

  private static String text(Item item, String key) {
    return item.values().get(key) instanceof dev.architect.model.generic.Value.Text t
        ? t.value()
        : "";
  }

  /** A package name as an UpperCamel library ID suffix ({@code ISQSpaceTime} stays). */
  static String upperCamel(String name) {
    var out = new StringBuilder();
    for (var w : name.split("[^A-Za-z0-9]+"))
      if (!w.isEmpty()) out.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
    return out.toString();
  }

  /** A package name as a file name part: {@code ISQSpaceTime} as {@code isq-space-time}. */
  static String kebab(String name) {
    return name.replaceAll("([a-z0-9])([A-Z])", "$1-$2")
        .replaceAll("([A-Z]+)([A-Z][a-z])", "$1-$2")
        .replaceAll("[^A-Za-z0-9]+", "-")
        .toLowerCase(Locale.ROOT);
  }

  public static void main(String[] args) throws IOException {
    if (args.length < 2) {
      System.err.println("usage: LibraryGenerator <target/standards> <package folder> [--check]");
      System.exit(2);
    }
    var cache = Path.of(args[0]);
    var folder = Path.of(args[1]);
    boolean check = args.length > 2 && args[2].equals("--check");
    var generated =
        generate(
            KermlProfile.environmentWithoutLibraries(),
            Implicit.kerml(),
            ItemLookup.of(List.of()),
            cache,
            KERML);
    System.exit(write(generated, folder, check));
  }

  /**
   * Writes generated library files into the package folder, or with {@code check} compares them
   * with it; the exit status: 0 when written or equal, 1 otherwise.
   */
  public static int write(Generated generated, Path folder, boolean check) throws IOException {
    var errors = generated.problems().stream().filter(p -> !p.startsWith("note: ")).toList();
    generated.problems().forEach(System.err::println);
    if (!errors.isEmpty()) return 1;
    int differ = 0;
    for (var e : generated.files().entrySet()) {
      var path = folder.resolve(e.getKey());
      if (check) {
        if (!Files.exists(path) || !Arrays.equals(Files.readAllBytes(path), e.getValue())) {
          System.err.println(path + " differs from a regeneration");
          differ++;
        }
      } else {
        Files.createDirectories(path.getParent());
        Files.write(path, e.getValue());
        System.out.println("wrote " + path + " (" + e.getValue().length + " bytes)");
      }
    }
    return differ > 0 ? 1 : 0;
  }
}
