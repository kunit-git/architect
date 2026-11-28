package dev.architect.mcp;

import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.SafeFiles;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Where the user's agent grants for projects are kept (ADR 0020): in the user's own settings
 * folder, never in the project, so a project folder from someone else brings none with it.
 *
 * <p>Each project has its own record, {@code agents/<hash of the project folder>.json}: the project
 * folder (as the file system resolves it), the project's ID and its {@link ProjectAgents}. A record
 * applies to a project only in that folder and with that ID. The ID alone would not do: it is
 * copied with the project, into every clone and copy. One file per project means two windows on
 * different projects never write the same file.
 */
public final class AgentStore {
  public static final String FOLDER = "agents";
  public static final int FORMAT_VERSION = 1;

  /** A project's record: its folder, its ID and the grants the user made for it. */
  public record Entry(Path root, UUID projectId, ProjectAgents agents) {
    public Entry {
      Objects.requireNonNull(root);
      Objects.requireNonNull(projectId);
      Objects.requireNonNull(agents);
    }
  }

  /** The settings folder; null for a store kept only in memory. */
  private final Path settings;

  private final Map<Path, Entry> memory = new LinkedHashMap<>();

  private AgentStore(Path settings) {
    this.settings = settings;
  }

  /** The records kept in {@code settingsDirectory}, the user's settings folder. */
  public static AgentStore at(Path settingsDirectory) {
    return new AgentStore(settingsDirectory.toAbsolutePath().normalize());
  }

  /** Records that are never written (windows opened without a settings folder, and tests). */
  public static AgentStore inMemory() {
    return new AgentStore(null);
  }

  /** The folder as the file system resolves it, which identifies the project's record. */
  public static Path canonical(Path root) {
    try {
      return root.toRealPath();
    } catch (IOException e) {
      return root.toAbsolutePath().normalize();
    }
  }

  /** The record of the project in {@code root}, if the user made one. */
  public Optional<Entry> find(Path root) throws IOException {
    var key = canonical(root);
    if (settings == null) return Optional.ofNullable(memory.get(key));
    var file = file(key);
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
    var entry = read(file);
    // A hash collision, or a file copied under another name: not this folder's record.
    return entry.root().equals(key) ? Optional.of(entry) : Optional.empty();
  }

  /** Every readable record, for finding the one of a project that moved. */
  public List<Entry> entries() throws IOException {
    if (settings == null) return List.copyOf(memory.values());
    var folder = settings.resolve(FOLDER);
    if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return List.of();
    var list = new ArrayList<Entry>();
    try (var files = Files.list(folder)) {
      for (var file : files.sorted().toList()) {
        if (!file.getFileName().toString().endsWith(".json")) continue;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
        try {
          list.add(read(file));
        } catch (IOException e) {
          // An unreadable record is reported when its own project opens.
        }
      }
    }
    return list;
  }

  /** Keeps {@code entry} for its project folder, replacing any earlier record there. */
  public void save(Entry entry) throws IOException {
    var key = canonical(entry.root());
    entry = new Entry(key, entry.projectId(), entry.agents());
    if (settings == null) {
      memory.put(key, entry);
      return;
    }
    Files.createDirectories(settings);
    var members = new LinkedHashMap<String, JsonValue>();
    members.put("formatVersion", new JsonValue.JsonNumber(Integer.toString(FORMAT_VERSION)));
    members.put("projectRoot", new JsonValue.JsonString(key.toString()));
    members.put("projectId", new JsonValue.JsonString(entry.projectId().toString()));
    members.putAll(entry.agents().encode());
    SafeFiles.replace(settings, file(key), StrictJson.write(new JsonValue.JsonObject(members)));
  }

  /** Forgets the record of the project folder {@code root}. */
  public void delete(Path root) throws IOException {
    var key = canonical(root);
    if (settings == null) memory.remove(key);
    else Files.deleteIfExists(file(key));
  }

  private Path file(Path key) {
    return settings.resolve(FOLDER).resolve(Json.sha256(key.toString()) + ".json");
  }

  private static Entry read(Path file) throws IOException {
    try {
      var root = ProjectAgents.object(StrictJson.parse(Files.readAllBytes(file)), "the file");
      var version = ProjectAgents.integer(root, "formatVersion");
      if (version != FORMAT_VERSION)
        throw new IllegalArgumentException("Unsupported formatVersion " + version);
      return new Entry(
          Path.of(ProjectAgents.string(root, "projectRoot")),
          UUID.fromString(ProjectAgents.string(root, "projectId")),
          ProjectAgents.decodeMembers(root));
    } catch (JsonSyntaxException | IllegalArgumentException | ClassCastException e) {
      throw new IOException("Invalid agent settings in " + file + ": " + e.getMessage(), e);
    }
  }
}
