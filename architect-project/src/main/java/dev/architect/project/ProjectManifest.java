package dev.architect.project;

import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The project file {@value #FILE} (docs/projects.md): the project's identity and name and the
 * models it maintains, each by model ID and folder relative to the project. Written as canonical
 * JSON with the models in path order, so it diffs and merges well in Git.
 */
public record ProjectManifest(int formatVersion, UUID id, String name, List<ModelEntry> models) {
  public static final String FILE = "architect-project.json";
  public static final int FORMAT_VERSION = 1;
  static final Pattern PATH = Pattern.compile("models/[a-z0-9][a-z0-9-]{0,63}");

  /** A model of the project: its model ID and its folder, {@code models/<slug>}. */
  public record ModelEntry(UUID id, String path) {
    public ModelEntry {
      Objects.requireNonNull(id);
      if (!PATH.matcher(path).matches())
        throw new IllegalArgumentException("Not a model folder path: " + path);
    }
  }

  public ProjectManifest {
    Objects.requireNonNull(id);
    if (name == null || name.isBlank())
      throw new IllegalArgumentException("A project needs a name");
    var sorted = new ArrayList<>(models);
    sorted.sort(Comparator.comparing(ModelEntry::path));
    var ids = new HashSet<UUID>();
    var paths = new HashSet<String>();
    for (var m : sorted) {
      if (!ids.add(m.id()))
        throw new IllegalArgumentException("Model " + m.id() + " is listed twice");
      if (!paths.add(m.path()))
        throw new IllegalArgumentException("Folder " + m.path() + " is listed twice");
    }
    models = List.copyOf(sorted);
  }

  public static ProjectManifest create(String name) {
    return new ProjectManifest(FORMAT_VERSION, UUID.randomUUID(), name, List.of());
  }

  public Optional<ModelEntry> model(UUID id) {
    return models.stream().filter(m -> m.id().equals(id)).findFirst();
  }

  public ProjectManifest with(ModelEntry entry) {
    var all = new ArrayList<>(models);
    all.add(entry);
    return new ProjectManifest(formatVersion, id, name, all);
  }

  public ProjectManifest without(UUID model) {
    return new ProjectManifest(
        formatVersion, id, name, models.stream().filter(m -> !m.id().equals(model)).toList());
  }

  public byte[] bytes() {
    var root = new LinkedHashMap<String, JsonValue>();
    root.put("formatVersion", new JsonNumber(Integer.toString(formatVersion)));
    root.put("id", new JsonString(id.toString()));
    root.put("name", new JsonString(name));
    root.put(
        "models",
        new JsonArray(
            models.stream()
                .map(
                    m -> {
                      var o = new LinkedHashMap<String, JsonValue>();
                      o.put("id", new JsonString(m.id().toString()));
                      o.put("path", new JsonString(m.path()));
                      return (JsonValue) new JsonObject(o);
                    })
                .toList()));
    return StrictJson.write(new JsonObject(root));
  }

  /**
   * Reads a project file.
   *
   * @throws ProjectException {@code INVALID_PROJECT} or {@code UNSUPPORTED_PROJECT_VERSION}
   */
  public static ProjectManifest read(byte[] bytes) {
    JsonValue json;
    try {
      json = StrictJson.parse(bytes);
    } catch (JsonSyntaxException e) {
      throw new ProjectException("INVALID_PROJECT", FILE + " is not JSON: " + e.getMessage());
    }
    try {
      if (!(json instanceof JsonObject o)) throw new IllegalArgumentException("not an object");
      var keys = o.members().keySet();
      if (!Set.of("formatVersion", "id", "name", "models").containsAll(keys))
        throw new IllegalArgumentException("unknown fields " + keys);
      var version = Integer.parseInt(((JsonNumber) o.members().get("formatVersion")).lexeme());
      if (version != FORMAT_VERSION)
        throw new ProjectException(
            "UNSUPPORTED_PROJECT_VERSION",
            FILE + " is format " + version + "; this Architect reads " + FORMAT_VERSION);
      var models = new ArrayList<ModelEntry>();
      for (var m : ((JsonArray) o.members().get("models")).elements()) {
        var e = ((JsonObject) m).members();
        models.add(
            new ModelEntry(
                UUID.fromString(((JsonString) e.get("id")).value()),
                ((JsonString) e.get("path")).value()));
      }
      return new ProjectManifest(
          version,
          UUID.fromString(((JsonString) o.members().get("id")).value()),
          ((JsonString) o.members().get("name")).value(),
          models);
    } catch (ProjectException e) {
      throw e;
    } catch (RuntimeException e) {
      throw new ProjectException("INVALID_PROJECT", FILE + " is invalid: " + e.getMessage());
    }
  }
}
