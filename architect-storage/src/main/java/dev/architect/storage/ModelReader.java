package dev.architect.storage;

import dev.architect.model.*;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;

/**
 * Discovers and parses a model directory. Reading never writes, never takes the lock and never
 * follows symbolic links. Every problem becomes a diagnostic rather than an exception.
 */
public final class ModelReader {
  public static final String NON_CANONICAL = "NON_CANONICAL";
  private static final Pattern UUID_JSON =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");
  private static final Pattern UUID_TEXT =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private static final Pattern ASSET = Pattern.compile("([0-9a-f]{64})\\.[a-z0-9]{1,10}");
  private static final Set<String> KNOWN_ROOT_ENTRIES =
      Set.of(
          ModelLayout.MANIFEST,
          ModelLayout.ELEMENTS,
          ModelLayout.DIAGRAMS,
          ModelLayout.ASSETS,
          ModelLayout.LOCAL,
          ".gitattributes",
          ".gitignore",
          ".git");

  private final Path root;
  private final Queue<Diagnostic> diagnostics = new ConcurrentLinkedQueue<>();
  private final Map<String, String> baseline = Collections.synchronizedMap(new HashMap<>());

  private ModelReader(Path root) {
    this.root = root;
  }

  public static LoadResult load(Path root) {
    return new ModelReader(root).read();
  }

  private LoadResult read() {
    if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
      diagnostics.add(Diagnostic.error("NOT_A_MODEL", null, "Not a directory: " + root));
      return result(null);
    }
    var manifestBytes = readFile(ModelLayout.MANIFEST);
    if (manifestBytes == null) {
      if (!Files.exists(root.resolve(ModelLayout.MANIFEST), LinkOption.NOFOLLOW_LINKS))
        diagnostics.add(
            Diagnostic.error(
                "MISSING_MANIFEST", ModelLayout.MANIFEST, "No architect-model.json manifest"));
      return result(null);
    }
    ModelManifest manifest;
    try {
      var json = parse(ModelLayout.MANIFEST, manifestBytes);
      if (json == null) return result(null);
      manifest = RecordCodec.decodeManifest(json);
      if (manifest.formatVersion() > ModelManifest.CURRENT_VERSION) {
        diagnostics.add(
            Diagnostic.error(
                "UNSUPPORTED_FORMAT_VERSION",
                ModelLayout.MANIFEST,
                "Format version "
                    + manifest.formatVersion()
                    + " is newer than supported version "
                    + ModelManifest.CURRENT_VERSION
                    + "; the model is opened read-only and its records are not interpreted"));
        return result(null);
      }
      checkCanonical(ModelLayout.MANIFEST, manifestBytes, RecordCodec.encode(manifest));
    } catch (FormatException e) {
      diagnostics.add(Diagnostic.error(e.code(), ModelLayout.MANIFEST, e.getMessage()));
      return result(null);
    }
    checkJournal();
    checkRootEntries();
    var builder = ModelSnapshot.builder(manifest);
    readElements(builder);
    readDiagrams(builder);
    checkAssets();
    return result(builder.build());
  }

  private LoadResult result(ModelSnapshot snapshot) {
    return new LoadResult(snapshot, new ArrayList<>(diagnostics), baseline);
  }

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
    try (var entries = Files.list(root)) {
      entries
          .map(p -> p.getFileName().toString())
          .filter(name -> !KNOWN_ROOT_ENTRIES.contains(name))
          .sorted()
          .forEach(
              name ->
                  diagnostics.add(
                      Diagnostic.warning(
                          "UNEXPECTED_ENTRY", name, "Not part of the model format; ignored")));
    } catch (IOException e) {
      diagnostics.add(Diagnostic.error("IO_ERROR", null, "Cannot list model directory: " + e));
    }
  }

  private void readElements(ModelSnapshot.Builder builder) {
    var files = new ArrayList<String>();
    for (var shard : listDirectory(ModelLayout.ELEMENTS)) {
      var shardPath = ModelLayout.ELEMENTS + "/" + shard;
      if (!shard.matches("[0-9a-f]{2}") || !isDirectory(shardPath)) {
        unexpected(shardPath);
        continue;
      }
      for (var name : listDirectory(shardPath)) {
        var path = shardPath + "/" + name;
        if (UUID_JSON.matcher(name).matches() && name.startsWith(shard) && isRegularFile(path))
          files.add(path);
        else unexpected(path);
      }
    }
    var elements = new ConcurrentLinkedQueue<Element>();
    files.parallelStream()
        .forEach(
            path -> {
              var json = readJson(path);
              if (json == null) return;
              try {
                var element = RecordCodec.decodeElement(json.value());
                if (checkId(path, element.id())) {
                  checkCanonical(path, json.bytes(), RecordCodec.encode(element));
                  elements.add(element);
                }
              } catch (FormatException e) {
                diagnostics.add(Diagnostic.error(e.code(), path, e.getMessage()));
              }
            });
    elements.forEach(builder::put);
  }

  private void readDiagrams(ModelSnapshot.Builder builder) {
    var diagrams = new ArrayList<Diagram>();
    var nodes = new ConcurrentLinkedQueue<DiagramNode>();
    var edges = new ConcurrentLinkedQueue<DiagramEdge>();
    for (var dir : listDirectory(ModelLayout.DIAGRAMS)) {
      var dirPath = ModelLayout.DIAGRAMS + "/" + dir;
      if (!UUID_TEXT.matcher(dir).matches() || !isDirectory(dirPath)) {
        unexpected(dirPath);
        continue;
      }
      var diagramId = UUID.fromString(dir);
      var views = new ArrayList<String>();
      boolean hasMetadata = false;
      for (var name : listDirectory(dirPath)) {
        var path = dirPath + "/" + name;
        if (name.equals(ModelLayout.DIAGRAM_FILE) && isRegularFile(path)) {
          hasMetadata = true;
          var json = readJson(path);
          if (json == null) continue;
          try {
            var diagram = RecordCodec.decodeDiagram(json.value());
            if (checkId(dirPath, diagram.id())) {
              checkCanonical(path, json.bytes(), RecordCodec.encode(diagram));
              diagrams.add(diagram);
            }
          } catch (FormatException e) {
            diagnostics.add(Diagnostic.error(e.code(), path, e.getMessage()));
          }
        } else if ((name.equals("nodes") || name.equals("edges")) && isDirectory(path)) {
          for (var file : listDirectory(path)) {
            var filePath = path + "/" + file;
            if (UUID_JSON.matcher(file).matches() && isRegularFile(filePath)) views.add(filePath);
            else unexpected(filePath);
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
      views.parallelStream()
          .forEach(
              path -> {
                var json = readJson(path);
                if (json == null) return;
                try {
                  if (path.contains("/nodes/")) {
                    var node = RecordCodec.decodeNode(json.value(), diagramId);
                    if (checkId(path, node.id())) {
                      checkCanonical(path, json.bytes(), RecordCodec.encode(node));
                      nodes.add(node);
                    }
                  } else {
                    var edge = RecordCodec.decodeEdge(json.value(), diagramId);
                    if (checkId(path, edge.id())) {
                      checkCanonical(path, json.bytes(), RecordCodec.encode(edge));
                      edges.add(edge);
                    }
                  }
                } catch (FormatException e) {
                  diagnostics.add(Diagnostic.error(e.code(), path, e.getMessage()));
                }
              });
    }
    diagrams.forEach(builder::put);
    var nodePaths = new TreeMap<UUID, List<String>>();
    var edgePaths = new TreeMap<UUID, List<String>>();
    nodes.forEach(
        n ->
            nodePaths
                .computeIfAbsent(n.id(), id -> new ArrayList<>())
                .add(ModelLayout.node(n.diagramId(), n.id())));
    edges.forEach(
        e ->
            edgePaths
                .computeIfAbsent(e.id(), id -> new ArrayList<>())
                .add(ModelLayout.edge(e.diagramId(), e.id())));
    diagnoseDuplicateViews(nodePaths);
    diagnoseDuplicateViews(edgePaths);
    nodes.stream().filter(n -> nodePaths.get(n.id()).size() == 1).forEach(builder::put);
    edges.stream().filter(e -> edgePaths.get(e.id()).size() == 1).forEach(builder::put);
  }

  private void diagnoseDuplicateViews(Map<UUID, List<String>> viewPaths) {
    viewPaths.forEach(
        (id, paths) -> {
          if (paths.size() > 1) {
            Collections.sort(paths);
            for (var path : paths)
              diagnostics.add(
                  Diagnostic.error(
                      "DUPLICATE_ID",
                      path,
                      "View ID occurs in multiple records: " + String.join(", ", paths),
                      id));
          }
        });
  }

  private void checkAssets() {
    for (var name : listDirectory(ModelLayout.ASSETS)) {
      var path = ModelLayout.ASSETS + "/" + name;
      var m = ASSET.matcher(name);
      if (!m.matches() || !isRegularFile(path)) {
        unexpected(path);
        continue;
      }
      try {
        var bytes = Files.readAllBytes(ModelLayout.resolve(root, path));
        if (!Hashes.sha256(bytes).equals(m.group(1)))
          diagnostics.add(
              Diagnostic.error(
                  "ASSET_HASH_MISMATCH", path, "Content does not match the SHA-256 file name"));
      } catch (IOException e) {
        diagnostics.add(Diagnostic.error("IO_ERROR", path, "Cannot read asset: " + e));
      }
    }
  }

  /** The file name (or diagram directory) must carry the record's own ID. */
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
            NON_CANONICAL, path, "Not canonical: " + firstDifference(actual, canonical)));
  }

  static String firstDifference(byte[] actual, byte[] canonical) {
    var a = new String(actual, StandardCharsets.UTF_8).split("\n", -1);
    var c = new String(canonical, StandardCharsets.UTF_8).split("\n", -1);
    for (int i = 0; i < Math.min(a.length, c.length); i++)
      if (!a[i].equals(c[i]))
        return "line " + (i + 1) + " should be " + truncate(c[i]) + " but is " + truncate(a[i]);
    return a.length < c.length ? "missing final newline" : "unexpected trailing content";
  }

  private static String truncate(String line) {
    var escaped = line.replace("\r", "\\r").replace("\t", "\\t");
    return "'" + (escaped.length() > 80 ? escaped.substring(0, 77) + "..." : escaped) + "'";
  }

  private record Parsed(byte[] bytes, JsonValue value) {}

  private Parsed readJson(String path) {
    var bytes = readFile(path);
    if (bytes == null) return null;
    var value = parse(path, bytes);
    return value == null ? null : new Parsed(bytes, value);
  }

  private JsonValue parse(String path, byte[] bytes) {
    try {
      return StrictJson.parse(bytes);
    } catch (JsonSyntaxException e) {
      if (hasConflictMarkers(bytes))
        diagnostics.add(
            Diagnostic.error(
                "GIT_CONFLICT_MARKERS",
                path,
                "Unresolved Git conflict; resolve it with Git before opening the model"));
      else diagnostics.add(Diagnostic.error("INVALID_JSON", path, e.getMessage()));
      return null;
    }
  }

  static boolean hasConflictMarkers(byte[] bytes) {
    var text = new String(bytes, StandardCharsets.UTF_8);
    return Pattern.compile("(?m)^(<{7}|={7}|>{7})( |$)").matcher(text).find();
  }

  private byte[] readFile(String path) {
    var file = ModelLayout.resolve(root, path);
    try {
      var attributes =
          Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!attributes.isRegularFile()) {
        unexpected(path);
        return null;
      }
      if (attributes.size() > ModelLayout.MAX_RECORD_BYTES) {
        diagnostics.add(
            Diagnostic.error("RECORD_TOO_LARGE", path, "Record files are limited to 1 MiB"));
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
    var dir = ModelLayout.resolve(root, path);
    if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
    if (!isDirectory(path)) {
      unexpected(path);
      return List.of();
    }
    try (var entries = Files.list(dir)) {
      return entries.map(p -> p.getFileName().toString()).sorted().toList();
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
    var what = Files.isSymbolicLink(file) ? "Symbolic links are not allowed" : "Unexpected entry";
    diagnostics.add(
        Diagnostic.error(
            Files.isSymbolicLink(file) ? "SYMLINK_NOT_ALLOWED" : "UNEXPECTED_FILE",
            path,
            what + " inside a model record directory"));
  }
}
