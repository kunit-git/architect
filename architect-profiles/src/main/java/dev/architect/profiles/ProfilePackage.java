package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Ids;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * An immutable profile package: its manifest and the bytes of every file the manifest enumerates.
 * Reading is data processing only (docs/profile-definition.md): paths are checked, sizes are
 * bounded, assets are static, and nothing in a package is executed or fetched.
 *
 * <p>The {@linkplain #digest() digest} is the SHA-256 of the canonical {@linkplain #index() index},
 * which lists each file's path and SHA-256 (ADR 0013 §2), so verification names the file that
 * differs. Files the manifest does not list are not part of the package; hidden files (a name
 * starting with {@code .}) are ignored.
 */
public final class ProfilePackage {
  public static final int MAX_FILES = 4096;
  public static final long MAX_FILE_BYTES = 1L << 20;
  public static final long MAX_PACKAGE_BYTES = 32L << 20;

  private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}");
  private static final int MAX_DEPTH = 8;
  private static final List<String> ASSET_TYPES = List.of(".svg", ".png");
  private static final Pattern SVG_FORBIDDEN =
      Pattern.compile(
          "(?is)<\\s*script|<\\s*foreignObject|<!DOCTYPE|<!ENTITY|\\son[a-z]+\\s*=|javascript:"
              + "|(?:xlink:)?href\\s*=\\s*[\"'](?!#)|url\\(\\s*[\"']?(?!#)|@import");

  /** A package read from files, or the problems that prevented it. */
  public record Loaded(ProfilePackage profilePackage, List<Diagnostic> problems) {
    public Loaded {
      problems = problems.stream().sorted(Diagnostic.ORDER).toList();
    }

    public boolean ok() {
      return profilePackage != null && problems.stream().noneMatch(Diagnostic::isError);
    }
  }

  private final ProfileManifest manifest;
  private final SortedMap<String, byte[]> files;
  private final boolean bundled;
  private final String digest;

  private ProfilePackage(
      ProfileManifest manifest, SortedMap<String, byte[]> files, boolean bundled) {
    this.manifest = manifest;
    var owned = new TreeMap<String, byte[]>();
    files.forEach((path, bytes) -> owned.put(path, bytes.clone()));
    this.files = Collections.unmodifiableSortedMap(owned);
    this.bundled = bundled;
    this.digest = sha256(StrictJson.write(index(this.files)));
  }

  /** Reads the package in directory {@code dir}; symbolic links are refused, not followed. */
  public static Loaded read(Path dir) {
    var problems = new ArrayList<Diagnostic>();
    var origin = dir.getFileName() == null ? dir.toString() : dir.getFileName().toString();
    var found = new TreeMap<String, byte[]>();
    if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
      problems.add(Diagnostic.error("MISSING_PACKAGE", origin, "not a package directory: " + dir));
      return new Loaded(null, problems);
    }
    var total = new long[1];
    try {
      Files.walkFileTree(
          dir,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
              return !d.equals(dir) && d.getFileName().toString().startsWith(".")
                  ? FileVisitResult.SKIP_SUBTREE
                  : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
              var relative = dir.relativize(f).toString().replace('\\', '/');
              if (f.getFileName().toString().startsWith(".")) return FileVisitResult.CONTINUE;
              if (a.isSymbolicLink() || !a.isRegularFile()) {
                problems.add(
                    Diagnostic.error("UNSAFE_PATH", origin + "/" + relative, "not a regular file"));
                return FileVisitResult.CONTINUE;
              }
              if (found.size() >= MAX_FILES) {
                problems.add(
                    Diagnostic.error(
                        "PACKAGE_TOO_LARGE", origin, "more than " + MAX_FILES + " files"));
                return FileVisitResult.TERMINATE;
              }
              if (a.size() > MAX_FILE_BYTES) {
                problems.add(
                    Diagnostic.error(
                        "FILE_TOO_LARGE",
                        origin + "/" + relative,
                        "larger than " + MAX_FILE_BYTES + " bytes"));
                return FileVisitResult.CONTINUE;
              }
              total[0] += a.size();
              if (total[0] > MAX_PACKAGE_BYTES) {
                problems.add(
                    Diagnostic.error(
                        "PACKAGE_TOO_LARGE",
                        origin,
                        "larger than " + MAX_PACKAGE_BYTES + " bytes"));
                return FileVisitResult.TERMINATE;
              }
              found.put(relative, Files.readAllBytes(f));
              return FileVisitResult.CONTINUE;
            }
          });
    } catch (IOException e) {
      problems.add(Diagnostic.error("UNREADABLE_PACKAGE", origin, e.getMessage()));
      return new Loaded(null, problems);
    }
    var loaded = of(found, false, origin);
    problems.addAll(loaded.problems());
    return new Loaded(
        problems.stream().anyMatch(Diagnostic::isError) ? null : loaded.profilePackage(), problems);
  }

  /**
   * A package from in-memory files keyed by package-relative path. {@code bundled} packages, which
   * ship with Architect, may use the reserved {@code org.architect} namespace. {@code origin} names
   * the package in problems until its manifest is read.
   */
  public static Loaded of(Map<String, byte[]> available, boolean bundled, String origin) {
    var problems = new ArrayList<Diagnostic>();
    var manifestBytes = available.get(ProfileManifest.FILE);
    if (manifestBytes == null) {
      problems.add(
          Diagnostic.error("MISSING_FILE", origin + "/" + ProfileManifest.FILE, "no manifest"));
      return new Loaded(null, problems);
    }
    var manifestJson = parse(manifestBytes, origin + "/" + ProfileManifest.FILE, problems);
    if (manifestJson == null) return new Loaded(null, problems);
    var manifest =
        DefinitionReader.manifest(manifestJson, origin + "/" + ProfileManifest.FILE, problems);
    if (manifest == null) return new Loaded(null, problems);
    var at = manifest.key();
    if (manifest.schemaVersion() < 1 || manifest.schemaVersion() > ProfileManifest.SCHEMA_VERSION)
      problems.add(
          Diagnostic.error(
              "UNSUPPORTED_SCHEMA_VERSION",
              at + "/" + ProfileManifest.FILE + "#/schemaVersion",
              "schema version "
                  + manifest.schemaVersion()
                  + "; this Architect reads 1 to "
                  + ProfileManifest.SCHEMA_VERSION));
    if (manifest.id().isReserved() && !bundled)
      problems.add(
          Diagnostic.error(
              "RESERVED_NAMESPACE",
              at + "/" + ProfileManifest.FILE + "#/id",
              Ids.RESERVED + " is reserved for profiles bundled with Architect"));
    var files = new TreeMap<String, byte[]>();
    files.put(ProfileManifest.FILE, manifestBytes);
    var folded = new HashMap<String, String>();
    folded.put(ProfileManifest.FILE, ProfileManifest.FILE);
    var listed = manifest.files().all();
    for (int i = 0; i < listed.size(); i++) {
      var path = listed.get(i);
      var where = at + "/" + ProfileManifest.FILE + "#/files";
      if (!safe(path)) {
        problems.add(Diagnostic.error("UNSAFE_PATH", where, "not a safe relative path: " + path));
        continue;
      }
      var previous = folded.putIfAbsent(path.toLowerCase(Locale.ROOT), path);
      if (previous != null) {
        problems.add(
            Diagnostic.error(
                previous.equals(path) ? "DUPLICATE_FILE" : "PATH_CASE_COLLISION",
                where,
                path + " is listed twice or collides with " + previous));
        continue;
      }
      var bytes = available.get(path);
      if (bytes == null) {
        problems.add(Diagnostic.error("MISSING_FILE", at + "/" + path, "listed but not present"));
        continue;
      }
      files.put(path, bytes);
    }
    for (var path : available.keySet())
      if (!files.containsKey(path) && !folded.containsKey(path.toLowerCase(Locale.ROOT)))
        problems.add(
            Diagnostic.warning("UNLISTED_FILE", at + "/" + path, "not in the manifest; ignored"));
    for (var path : manifest.files().assets())
      if (files.containsKey(path)) asset(path, files.get(path), at, problems);
    var definitions = new ArrayList<String>(List.of(ProfileManifest.FILE));
    definitions.addAll(manifest.files().stereotypes());
    definitions.addAll(manifest.files().diagrams());
    definitions.addAll(manifest.files().rules());
    definitions.addAll(manifest.files().notation());
    definitions.addAll(manifest.files().libraries());
    for (var path : definitions) {
      if (!path.endsWith(".json"))
        problems.add(
            Diagnostic.error("INVALID_FILE_TYPE", at + "/" + path, "definitions are .json files"));
      var bytes = files.get(path);
      if (bytes == null) continue;
      var json =
          path.equals(ProfileManifest.FILE)
              ? manifestJson
              : parse(bytes, at + "/" + path, problems);
      if (json != null && !Arrays.equals(StrictJson.write(json), bytes))
        problems.add(
            Diagnostic.warning(
                "NON_CANONICAL",
                at + "/" + path,
                "not in canonical form (two-space indentation, LF, final newline)"));
    }
    if (problems.stream().anyMatch(Diagnostic::isError)) return new Loaded(null, problems);
    return new Loaded(new ProfilePackage(manifest, files, bundled), problems);
  }

  private static boolean safe(String path) {
    if (path.isEmpty() || path.length() > 255 || path.startsWith("/") || path.endsWith("/"))
      return false;
    var segments = path.split("/", -1);
    if (segments.length > MAX_DEPTH) return false;
    for (var s : segments)
      if (!SEGMENT.matcher(s).matches() || s.equals(".") || s.equals("..")) return false;
    return !path.equals(ProfileManifest.FILE);
  }

  private static void asset(String path, byte[] bytes, String at, List<Diagnostic> problems) {
    var lower = path.toLowerCase(Locale.ROOT);
    if (ASSET_TYPES.stream().noneMatch(lower::endsWith)) {
      problems.add(
          Diagnostic.error("INVALID_ASSET", at + "/" + path, "assets are .svg or .png files"));
      return;
    }
    if (lower.endsWith(".png")) {
      var signature = new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
      if (bytes.length < 8 || !Arrays.equals(Arrays.copyOf(bytes, 8), signature))
        problems.add(Diagnostic.error("INVALID_ASSET", at + "/" + path, "not a PNG image"));
      return;
    }
    var text = new String(bytes, StandardCharsets.UTF_8);
    if (!text.contains("<svg"))
      problems.add(Diagnostic.error("INVALID_ASSET", at + "/" + path, "not an SVG image"));
    var m = SVG_FORBIDDEN.matcher(text);
    if (m.find())
      problems.add(
          Diagnostic.error(
              "UNSAFE_ASSET",
              at + "/" + path,
              "SVG symbols are static: no scripts, event handlers, entities or external references ("
                  + m.group().strip()
                  + ")"));
  }

  private static JsonValue parse(byte[] bytes, String where, List<Diagnostic> problems) {
    try {
      return StrictJson.parse(bytes);
    } catch (JsonSyntaxException e) {
      problems.add(Diagnostic.error("INVALID_JSON", where, e.getMessage()));
      return null;
    }
  }

  /** The canonical index: {@code {"files": [{"path", "sha256"}, ...]}} sorted by path. */
  private static JsonObject index(SortedMap<String, byte[]> files) {
    var entries = new ArrayList<JsonValue>();
    for (var e : files.entrySet()) {
      var entry = new LinkedHashMap<String, JsonValue>();
      entry.put("path", new JsonString(e.getKey()));
      entry.put("sha256", new JsonString(sha256(e.getValue())));
      entries.add(new JsonObject(entry));
    }
    return new JsonObject(Map.of("files", new JsonArray(entries)));
  }

  static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public ProfileManifest manifest() {
    return manifest;
  }

  public ProfileId id() {
    return manifest.id();
  }

  public Version version() {
    return manifest.packageVersion();
  }

  /** {@code id@version}, the prefix of every problem path in this package. */
  public String key() {
    return manifest.key();
  }

  public boolean bundled() {
    return bundled;
  }

  /** {@code sha256:<hex>} of the canonical index. */
  public String digest() {
    return "sha256:" + digest;
  }

  public JsonObject index() {
    return index(new TreeMap<>(files));
  }

  /** Package-relative paths, sorted. */
  public SortedSet<String> paths() {
    return Collections.unmodifiableSortedSet(new TreeSet<>(files.keySet()));
  }

  public Optional<byte[]> bytes(String path) {
    var b = files.get(path);
    return b == null ? Optional.empty() : Optional.of(b.clone());
  }

  @Override
  public String toString() {
    return key() + " " + digest();
  }
}
