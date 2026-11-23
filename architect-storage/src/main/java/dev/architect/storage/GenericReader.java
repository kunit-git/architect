package dev.architect.storage;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.NodeView;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Reads a format-2 model directory in the stages of ADR 0013 §5: the manifest, the lock, the
 * package copies (verified against the lock's digests, never substituted from elsewhere), the
 * compiled environment, the records decoded against it. A failure before record decoding stops with
 * a diagnostic naming the file and no snapshot, so nothing is reinterpreted under another profile,
 * a model of another format version is not interpreted at all, and raw files are never changed.
 * Reading never writes, never takes the lock and never follows symbolic links.
 */
public final class GenericReader {
  public static final String UNSUPPORTED_FORMAT_VERSION = "UNSUPPORTED_FORMAT_VERSION";
  private static final Pattern UUID_JSON =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");
  private static final Pattern UUID_TEXT =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private static final Pattern HEX = Pattern.compile("[0-9a-f]{64}");
  private static final Set<String> KNOWN_ROOT_ENTRIES =
      Set.of(
          ModelLayout.MANIFEST,
          GenericLayout.PROFILES,
          ModelLayout.ELEMENTS,
          ModelLayout.DIAGRAMS,
          ModelLayout.ASSETS,
          ModelLayout.LOCAL,
          ".gitattributes",
          ".gitignore",
          ".git");

  private final Path root;
  private final Capabilities capabilities;
  private final boolean legacy;
  private final List<Diagnostic> diagnostics = new ArrayList<>();
  private final Map<String, String> baseline = new HashMap<>();

  private GenericReader(Path root, Capabilities capabilities, boolean legacy) {
    this.root = root;
    this.capabilities = capabilities;
    this.legacy = legacy;
  }

  /** Loads with no installed capabilities. */
  public static GenericLoad load(Path root) {
    return load(root, Capabilities.none());
  }

  public static GenericLoad load(Path root, Capabilities capabilities) {
    return new GenericReader(root, capabilities, false).read();
  }

  /**
   * Loads a model that pins a version of a bundled profile this Architect does not retain (an
   * unreleased development build's package), only so it can be migrated to a bundled version: the
   * model's own copy of a reserved-namespace package is trusted when Architect bundles some version
   * of the same profile ID ({@code LEGACY_BUNDLED_PACKAGE} warning). Everything else is checked as
   * by {@link #load(Path, Capabilities)}. The result is for {@code ProfileMigration} only; it is
   * never opened for editing under the legacy profile.
   */
  public static GenericLoad loadLegacy(Path root, Capabilities capabilities) {
    return new GenericReader(root, capabilities, true).read();
  }

  /**
   * What a list of models shows for one: its manifest, which pins the profile, and the root item's
   * stored {@code name} ("" when it has none).
   */
  public record Summary(Manifest manifest, String name) {}

  /**
   * The model's {@link Summary}, read from the manifest and the root item's record only: no profile
   * is compiled and no other record is read, so it is cheap enough for listing a project's models.
   * The name is the root's {@code name} property, the key bundled profiles and their extensions
   * give the root's name. Empty when the manifest cannot be read; a model with a summary may still
   * fail to {@linkplain #load(Path, Capabilities) load}.
   */
  public static Optional<Summary> summary(Path root) {
    var reader = new GenericReader(root, Capabilities.none(), false);
    if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
    var manifest = reader.manifest();
    if (manifest == null) return Optional.empty();
    var name = "";
    if (reader.rootRecord(manifest) instanceof JsonValue.JsonObject record
        && record.members().get("properties") instanceof JsonValue.JsonObject properties
        && properties.members().get(PropertyRole.NAME.defaultKey())
            instanceof JsonValue.JsonString s) name = s.value();
    return Optional.of(new Summary(manifest, name));
  }

  /**
   * The root item's stored extension {@code key}, read as {@link #summary} reads the name: from the
   * manifest and the root record only, without checking it against the profile. Empty when the
   * model or its root record cannot be read or has no such extension.
   */
  public static Optional<JsonValue> rootExtension(Path root, String key) {
    var reader = new GenericReader(root, Capabilities.none(), false);
    if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
    var manifest = reader.manifest();
    if (manifest == null) return Optional.empty();
    if (reader.rootRecord(manifest) instanceof JsonValue.JsonObject record
        && record.members().get("extensions") instanceof JsonValue.JsonObject extensions)
      return Optional.ofNullable(extensions.members().get(key));
    return Optional.empty();
  }

  /** The root item's record as parsed JSON, or null when it cannot be read. */
  private JsonValue rootRecord(Manifest manifest) {
    var path = ModelLayout.element(manifest.modelId());
    var bytes = readFile(path, ModelLayout.MAX_RECORD_BYTES);
    return bytes == null ? null : parse(path, bytes);
  }

  /**
   * The format version a directory's manifest declares, without interpreting anything else; empty
   * when there is no readable manifest.
   */
  public static OptionalInt formatVersion(Path root) {
    try {
      var file = root.resolve(ModelLayout.MANIFEST);
      if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return OptionalInt.empty();
      return OptionalInt.of(GenericCodec.formatVersion(StrictJson.parse(Files.readAllBytes(file))));
    } catch (IOException | JsonSyntaxException | FormatException e) {
      return OptionalInt.empty();
    }
  }

  private GenericLoad read() {
    if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
      diagnostics.add(Diagnostic.error("NOT_A_MODEL", null, "Not a directory: " + root));
      return result(null);
    }
    long start = System.nanoTime();
    var reason = Trace.Loads.record();
    var manifest = manifest();
    if (manifest == null) return result(null);
    checkJournal();
    checkRootEntries();
    var env = environment(manifest);
    if (env == null) return result(null);
    double profileMs = Trace.ms(start);
    long recordsStart = System.nanoTime();
    var builder = Snapshot.builder(new Binding(manifest, env));
    readItems(env, builder);
    double itemsMs = Trace.ms(recordsStart);
    long diagramsStart = System.nanoTime();
    readDiagrams(builder);
    double diagramsMs = Trace.ms(diagramsStart);
    var snapshot = builder.build();
    Trace.Stats.record("model load (full) › " + reason, Trace.ms(start), 1);
    Trace.log(
        "load %s for %s: %.0f ms (manifest+profile %.0f, items %.0f, diagrams %.0f); %d files"
            + " read",
        root.getFileName(),
        reason,
        Trace.ms(start),
        profileMs,
        itemsMs,
        diagramsMs,
        baseline.size());
    return result(snapshot);
  }

  private GenericLoad result(Snapshot snapshot) {
    return new GenericLoad(snapshot, diagnostics, baseline);
  }

  // ---- stage 1: manifest ------------------------------------------------------------------

  private Manifest manifest() {
    var bytes = readFile(ModelLayout.MANIFEST, ModelLayout.MAX_RECORD_BYTES);
    if (bytes == null) {
      if (!Files.exists(root.resolve(ModelLayout.MANIFEST), LinkOption.NOFOLLOW_LINKS))
        diagnostics.add(
            Diagnostic.error(
                "MISSING_MANIFEST", ModelLayout.MANIFEST, "No architect-model.json manifest"));
      return null;
    }
    var json = parse(ModelLayout.MANIFEST, bytes);
    if (json == null) return null;
    try {
      int version = GenericCodec.formatVersion(json);
      if (version != Manifest.CURRENT_VERSION) {
        diagnostics.add(
            Diagnostic.error(
                UNSUPPORTED_FORMAT_VERSION,
                ModelLayout.MANIFEST,
                "Format version "
                    + version
                    + " is not supported; this Architect reads profile models of format version "
                    + Manifest.CURRENT_VERSION
                    + ". The model is not interpreted and nothing in it is changed"));
        return null;
      }
      var manifest = GenericCodec.decodeManifest(json);
      checkCanonical(ModelLayout.MANIFEST, bytes, GenericCodec.encode(manifest));
      return manifest;
    } catch (FormatException e) {
      diagnostics.add(Diagnostic.error(e.code(), ModelLayout.MANIFEST, e.getMessage()));
      return null;
    }
  }

  // ---- stages 2 and 3: lock, packages, compiled environment -------------------------------

  private ProfileEnvironment environment(Manifest manifest) {
    var lockBytes = readFile(GenericLayout.LOCK, ModelLayout.MAX_RECORD_BYTES);
    if (lockBytes == null) {
      if (!Files.exists(ModelLayout.resolve(root, GenericLayout.LOCK), LinkOption.NOFOLLOW_LINKS))
        diagnostics.add(
            Diagnostic.error("MISSING_LOCK", GenericLayout.LOCK, "The model has no profile lock"));
      return null;
    }
    var lockJson = parse(GenericLayout.LOCK, lockBytes);
    if (lockJson == null) return null;
    var lockRead = ProfileLock.fromJson(lockJson, GenericLayout.LOCK);
    diagnostics.addAll(lockRead.problems());
    var lock = lockRead.lock();
    if (lock == null) return null;
    var root = lock.rootPackage();
    if (!root.id().equals(manifest.profile())
        || !root.version().equals(manifest.version())
        || !root.digest().equals(manifest.digest())) {
      diagnostics.add(
          Diagnostic.error(
              "LOCK_MISMATCH",
              GenericLayout.LOCK,
              "The lock's root "
                  + root.id()
                  + "@"
                  + root.version()
                  + " "
                  + root.digest()
                  + " is not the manifest's profile "
                  + manifest.profile()
                  + "@"
                  + manifest.version()
                  + " "
                  + manifest.digest()));
      return null;
    }
    var packages = packages(lock);
    if (packages == null) return null;
    var resolution = Resolver.verify(lock, Repository.of(packages));
    diagnostics.addAll(at(GenericLayout.LOCK, resolution.problems()));
    if (!resolution.ok()) return null;
    var compiled = Compiler.compile(resolution, capabilities);
    diagnostics.addAll(at(GenericLayout.PACKAGES, compiled.problems()));
    if (!compiled.ok() || compiled.environment() == null) {
      diagnostics.add(
          Diagnostic.error(
              "PROFILE_INVALID",
              GenericLayout.PACKAGES,
              "The model's profile "
                  + manifest.profile()
                  + "@"
                  + manifest.version()
                  + " does not compile"));
      return null;
    }
    return compiled.environment();
  }

  /**
   * Every package copy, each verified against its archive or directory name; null after an error. A
   * bundled package is an archive; one still stored as a directory is read as well.
   */
  private List<ProfilePackage> packages(ProfileLock lock) {
    var locked = new HashSet<String>();
    for (var p : lock.packages()) locked.add(p.digest().substring("sha256:".length()));
    var packages = new ArrayList<ProfilePackage>();
    var seen = new HashSet<String>();
    boolean failed = false;
    for (var name : listDirectory(GenericLayout.PACKAGES)) {
      var path = GenericLayout.PACKAGES + "/" + name;
      var archive = name.endsWith(PackageArchive.EXTENSION);
      var hex =
          archive ? name.substring(0, name.length() - PackageArchive.EXTENSION.length()) : name;
      if (!HEX.matcher(hex).matches() || (archive ? !isRegularFile(path) : !isDirectory(path))) {
        unexpected(path);
        failed = true;
        continue;
      }
      if (!locked.contains(hex)) {
        diagnostics.add(
            Diagnostic.warning(
                "UNLOCKED_PACKAGE", path, "Not in the profile lock; ignored and never written"));
        continue;
      }
      if (!seen.add(hex)) {
        diagnostics.add(
            Diagnostic.error(
                "DUPLICATE_PACKAGE",
                path,
                "The package is stored both as an archive and a folder"));
        failed = true;
        continue;
      }
      // A copy of a reserved (org.architect) package is accepted only as the exact content of a
      // package this Architect bundles; anything else claiming the namespace is refused.
      var bundled = capabilities.isBundled("sha256:" + hex);
      ProfilePackage.Loaded loaded;
      byte[] bytes = null;
      if (archive) {
        bytes = readFile(path, PackageArchive.MAX_ARCHIVE_BYTES);
        if (bytes == null) {
          failed = true;
          continue;
        }
        loaded = PackageArchive.read(bytes, bundled, path);
      } else {
        var files = new TreeMap<String, byte[]>();
        if (!packageFiles(path, "", 0, files)) {
          failed = true;
          continue;
        }
        loaded = ProfilePackage.of(files, bundled, path);
      }
      if (loaded.problems().stream().anyMatch(d -> d.code().equals("RESERVED_NAMESPACE"))) {
        // Read it as bundled to learn its ID: a version of a profile Architect bundles can be
        // migrated; it is trusted only by a legacy load, which exists for that migration.
        var asBundled =
            archive
                ? PackageArchive.read(bytes, true, path)
                : ProfilePackage.of(packageFilesOrEmpty(path), true, path);
        var known =
            asBundled.ok()
                && !capabilities
                    .bundledRepository()
                    .versions(asBundled.profilePackage().id())
                    .isEmpty();
        if (legacy && known) {
          loaded = asBundled;
          diagnostics.add(
              Diagnostic.warning(
                  "LEGACY_BUNDLED_PACKAGE",
                  path,
                  "The model pins "
                      + asBundled.profilePackage().key()
                      + ", a version this Architect does not bundle; it is read only to migrate"
                      + " the model to a bundled version"));
        } else {
          diagnostics.addAll(at(path, loaded.problems()));
          diagnostics.add(
              Diagnostic.error(
                  "UNKNOWN_BUNDLED_PACKAGE",
                  path,
                  known
                      ? "The model pins "
                          + asBundled.profilePackage().key()
                          + ", a version this Architect does not bundle (an unreleased"
                          + " development build's); migrate the model to a bundled version"
                      : "The model pins a package in the reserved namespace that this Architect"
                          + " does not bundle; it is neither substituted nor interpreted"));
        }
      } else diagnostics.addAll(at(path, loaded.problems()));
      if (!loaded.ok()) {
        failed = true;
        continue;
      }
      var p = loaded.profilePackage();
      if (!p.digest().equals("sha256:" + hex)) {
        diagnostics.add(
            Diagnostic.error(
                "PACKAGE_DIGEST_MISMATCH",
                path,
                "The package content has digest "
                    + p.digest()
                    + "; a package copy is immutable and must match its name"));
        failed = true;
        continue;
      }
      if (archive && !p.bundled()) {
        diagnostics.add(
            Diagnostic.error(
                "UNEXPECTED_PACKAGE_ARCHIVE",
                path,
                "Only bundled packages are stored as archives; this package belongs in a folder"));
        failed = true;
        continue;
      }
      if (archive && !Arrays.equals(bytes, PackageArchive.write(p)))
        diagnostics.add(
            Diagnostic.warning(
                ModelFiles.NON_CANONICAL, path, "The package archive is not in canonical form"));
      packages.add(p);
    }
    return failed ? null : packages;
  }

  private SortedMap<String, byte[]> packageFilesOrEmpty(String dir) {
    var files = new TreeMap<String, byte[]>();
    var before = diagnostics.size();
    packageFiles(dir, "", 0, files);
    // Problems were reported by the first read of the same files.
    while (diagnostics.size() > before) diagnostics.removeLast();
    return files;
  }

  private boolean packageFiles(String dir, String prefix, int depth, Map<String, byte[]> out) {
    if (depth > 8) {
      diagnostics.add(Diagnostic.error("UNSAFE_PATH", dir, "Package directories nest too deeply"));
      return false;
    }
    boolean ok = true;
    for (var name : listDirectory(dir)) {
      var path = dir + "/" + name;
      var relative = prefix.isEmpty() ? name : prefix + "/" + name;
      if (isDirectory(path)) ok &= packageFiles(path, relative, depth + 1, out);
      else if (isRegularFile(path)) {
        var bytes = readFile(path, ProfilePackage.MAX_FILE_BYTES);
        if (bytes == null) ok = false;
        else out.put(relative, bytes);
      } else {
        unexpected(path);
        ok = false;
      }
    }
    return ok;
  }

  /** Profile problems are reported under the model file or directory they came from. */
  private static List<Diagnostic> at(String where, List<Diagnostic> problems) {
    return problems.stream()
        .map(
            d ->
                new Diagnostic(
                    d.severity(),
                    d.code(),
                    d.message(),
                    d.path() == null ? where : where + ": " + d.path(),
                    d.ids()))
        .toList();
  }

  // ---- stage 4: records -------------------------------------------------------------------

  private void readItems(ProfileEnvironment env, Snapshot.Builder builder) {
    for (var shard : listDirectory(ModelLayout.ELEMENTS)) {
      var shardPath = ModelLayout.ELEMENTS + "/" + shard;
      if (!shard.matches("[0-9a-f]{2}") || !isDirectory(shardPath)) {
        unexpected(shardPath);
        continue;
      }
      for (var name : listDirectory(shardPath)) {
        var path = shardPath + "/" + name;
        if (!UUID_JSON.matcher(name).matches() || !name.startsWith(shard) || !isRegularFile(path)) {
          unexpected(path);
          continue;
        }
        var bytes = readFile(path, ModelLayout.MAX_RECORD_BYTES);
        var json = bytes == null ? null : parse(path, bytes);
        if (json == null) continue;
        try {
          var item = GenericCodec.decodeItem(env, json);
          if (checkId(path, item.id())) {
            checkCanonical(path, bytes, GenericCodec.encode(env, item));
            builder.put(item);
          }
        } catch (FormatException e) {
          diagnostics.add(Diagnostic.error(e.code(), path, e.getMessage()));
        }
      }
    }
  }

  private void readDiagrams(Snapshot.Builder builder) {
    var seen = new TreeMap<UUID, List<String>>();
    var views = new ArrayList<Object>();
    for (var dir : listDirectory(ModelLayout.DIAGRAMS)) {
      var dirPath = ModelLayout.DIAGRAMS + "/" + dir;
      if (!UUID_TEXT.matcher(dir).matches() || !isDirectory(dirPath)) {
        unexpected(dirPath);
        continue;
      }
      var diagramId = UUID.fromString(dir);
      boolean hasMetadata = false;
      for (var name : listDirectory(dirPath)) {
        var path = dirPath + "/" + name;
        if (name.equals(ModelLayout.DIAGRAM_FILE) && isRegularFile(path)) {
          hasMetadata = true;
          var bytes = readFile(path, ModelLayout.MAX_RECORD_BYTES);
          var json = bytes == null ? null : parse(path, bytes);
          if (json == null) continue;
          try {
            var diagram = GenericCodec.decodeDiagram(json);
            if (checkId(dirPath, diagram.id())) {
              checkCanonical(path, bytes, GenericCodec.encode(diagram));
              builder.put(diagram);
            }
          } catch (FormatException e) {
            diagnostics.add(Diagnostic.error(e.code(), path, e.getMessage()));
          }
        } else if ((name.equals("nodes") || name.equals("edges")) && isDirectory(path)) {
          for (var file : listDirectory(path)) {
            var filePath = path + "/" + file;
            if (!UUID_JSON.matcher(file).matches() || !isRegularFile(filePath)) {
              unexpected(filePath);
              continue;
            }
            var bytes = readFile(filePath, ModelLayout.MAX_RECORD_BYTES);
            var json = bytes == null ? null : parse(filePath, bytes);
            if (json == null) continue;
            try {
              if (name.equals("nodes")) {
                var node = GenericCodec.decodeNode(json, diagramId);
                if (checkId(filePath, node.id())) {
                  checkCanonical(filePath, bytes, GenericCodec.encode(node));
                  seen.computeIfAbsent(node.id(), k -> new ArrayList<>()).add(filePath);
                  views.add(node);
                }
              } else {
                var edge = GenericCodec.decodeEdge(json, diagramId);
                if (checkId(filePath, edge.id())) {
                  checkCanonical(filePath, bytes, GenericCodec.encode(edge));
                  seen.computeIfAbsent(edge.id(), k -> new ArrayList<>()).add(filePath);
                  views.add(edge);
                }
              }
            } catch (FormatException e) {
              diagnostics.add(Diagnostic.error(e.code(), filePath, e.getMessage()));
            }
          }
        } else unexpected(path);
      }
      if (!hasMetadata)
        diagnostics.add(
            Diagnostic.error(
                "MISSING_DIAGRAM_METADATA",
                dirPath,
                "Diagram directory has no diagram.json",
                diagramId));
    }
    seen.forEach(
        (id, paths) -> {
          if (paths.size() > 1)
            for (var path : paths)
              diagnostics.add(
                  Diagnostic.error(
                      "DUPLICATE_ID",
                      path,
                      "View ID occurs in multiple records: " + String.join(", ", paths),
                      id));
        });
    for (var view : views)
      switch (view) {
        case NodeView n -> {
          if (seen.get(n.id()).size() == 1) builder.put(n);
        }
        case EdgeView e -> {
          if (seen.get(e.id()).size() == 1) builder.put(e);
        }
        default -> throw new IllegalStateException();
      }
  }

  // ---- shared helpers ---------------------------------------------------------------------

  private void checkJournal() {
    var journal = root.resolve(ModelLayout.LOCAL).resolve(Journal.DIRECTORY);
    if (!Files.isDirectory(journal)) return;
    try (var entries = Files.list(journal)) {
      if (entries.findAny().isPresent())
        diagnostics.add(
            Diagnostic.error(
                "RECOVERY_PENDING",
                ModelLayout.LOCAL + "/" + Journal.DIRECTORY,
                "An interrupted save must be recovered before editing (architect recover)"));
    } catch (IOException e) {
      diagnostics.add(Diagnostic.error("IO_ERROR", null, "Cannot inspect save journal: " + e));
    }
  }

  private void checkRootEntries() {
    for (var name : listDirectory(""))
      if (!KNOWN_ROOT_ENTRIES.contains(name))
        diagnostics.add(
            Diagnostic.warning("UNEXPECTED_ENTRY", name, "Not part of the model format; ignored"));
    for (var name : listDirectory(GenericLayout.PROFILES))
      if (!name.equals("lock.json") && !name.equals("packages"))
        unexpected(GenericLayout.PROFILES + "/" + name);
  }

  private boolean checkId(String path, UUID id) {
    var expected =
        path.endsWith(".json")
            ? path.substring(path.lastIndexOf('/') + 1, path.length() - 5)
            : path.substring(path.lastIndexOf('/') + 1);
    if (expected.equals(id.toString())) return true;
    diagnostics.add(
        Diagnostic.error(
            "ID_PATH_MISMATCH", path, "Record id " + id + " does not match its path", id));
    return false;
  }

  private void checkCanonical(String path, byte[] actual, JsonValue record) {
    var canonical = StrictJson.write(record);
    if (Arrays.equals(actual, canonical)) return;
    diagnostics.add(
        Diagnostic.warning(
            ModelFiles.NON_CANONICAL,
            path,
            "Not canonical: " + ModelFiles.firstDifference(actual, canonical)));
  }

  private JsonValue parse(String path, byte[] bytes) {
    try {
      return StrictJson.parse(bytes);
    } catch (JsonSyntaxException e) {
      if (ModelFiles.hasConflictMarkers(bytes))
        diagnostics.add(
            Diagnostic.error(
                "GIT_CONFLICT_MARKERS",
                path,
                "Unresolved Git conflict; resolve it with Git before opening the model"));
      else diagnostics.add(Diagnostic.error("INVALID_JSON", path, e.getMessage()));
      return null;
    }
  }

  private byte[] readFile(String path, long limit) {
    var file = path.isEmpty() ? root : ModelLayout.resolve(root, path);
    try {
      var attributes =
          Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!attributes.isRegularFile()) {
        unexpected(path);
        return null;
      }
      if (attributes.size() > limit) {
        diagnostics.add(
            Diagnostic.error(
                "RECORD_TOO_LARGE", path, "The file is larger than " + limit + " bytes"));
        return null;
      }
      var bytes = Files.readAllBytes(file);
      baseline.put(path, Hashes.sha256(bytes));
      return bytes;
    } catch (NoSuchFileException e) {
      return null;
    } catch (IOException e) {
      diagnostics.add(Diagnostic.error("IO_ERROR", path, "Cannot read file: " + e));
      return null;
    }
  }

  private List<String> listDirectory(String path) {
    var dir = path.isEmpty() ? root : ModelLayout.resolve(root, path);
    if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
    if (!path.isEmpty() && !isDirectory(path)) {
      unexpected(path);
      return List.of();
    }
    try (var entries = Files.list(dir)) {
      return entries
          .map(p -> p.getFileName().toString())
          .filter(name -> !ModelFiles.isOsMetadata(name))
          .sorted()
          .toList();
    } catch (IOException e) {
      diagnostics.add(Diagnostic.error("IO_ERROR", path, "Cannot list directory: " + e));
      return List.of();
    }
  }

  private boolean isDirectory(String path) {
    return Files.isDirectory(ModelLayout.resolve(root, path), LinkOption.NOFOLLOW_LINKS);
  }

  private boolean isRegularFile(String path) {
    return Files.isRegularFile(ModelLayout.resolve(root, path), LinkOption.NOFOLLOW_LINKS);
  }

  private void unexpected(String path) {
    var file = ModelLayout.resolve(root, path);
    var link = Files.isSymbolicLink(file);
    diagnostics.add(
        Diagnostic.error(
            link ? "SYMLINK_NOT_ALLOWED" : "UNEXPECTED_FILE",
            path,
            (link ? "Symbolic links are not allowed" : "Unexpected entry")
                + " inside a model record directory"));
  }
}
