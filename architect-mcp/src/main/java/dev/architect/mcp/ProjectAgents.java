package dev.architect.mcp;

import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.storage.ModelLayout;
import dev.architect.storage.SafeFiles;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * A project's agent access configuration: the loopback port, fixed once chosen so configured agents
 * always find the endpoint; whether access is on, so it starts again when the project is opened;
 * and the authorized clients with their mode, whether they are active and the SHA-256 hash of their
 * credential. A credential itself is never stored: the agent keeps it in its own configuration.
 *
 * <p>It is kept outside the project, per user, in an {@link AgentStore} (ADR 0020): a project
 * folder may come from someone else, and must not bring grants the user never approved. Earlier
 * versions kept it in the project's {@code .architect-local/agents.json}; {@link #legacy} reads
 * such a file only so that the user can choose to import it.
 *
 * @param port the endpoint's loopback port, or 0 while none has been chosen
 * @param enabled whether agent access is on, and so starts when the project is opened
 * @param clients the authorized clients in the order they were added
 */
public record ProjectAgents(int port, boolean enabled, List<Client> clients) {
  public static final int FORMAT_VERSION = 1;
  public static final String FILE = "agents.json";

  /** No port chosen, access off and no clients: a project's configuration until it is changed. */
  public static final ProjectAgents NONE = new ProjectAgents(0, false, List.of());

  /** The lowest port that may be chosen; lower ones are privileged on most systems. */
  public static final int MIN_PORT = 1024;

  public static final int MAX_PORT = 65535;

  /** An authorized client: what {@link AgentClient} holds, with its credential hash. */
  public record Client(
      String id,
      String name,
      AccessMode mode,
      boolean active,
      String credentialSha256,
      Instant added) {
    public Client {
      Objects.requireNonNull(id);
      Objects.requireNonNull(name);
      Objects.requireNonNull(mode);
      Objects.requireNonNull(added);
      if (!id.matches("[0-9a-f]{1,16}"))
        throw new IllegalArgumentException("Invalid client ID '" + id + "'");
      if (name.isBlank() || name.length() > 80)
        throw new IllegalArgumentException("Client names need 1 to 80 characters");
      if (!credentialSha256.matches("[0-9a-f]{64}"))
        throw new IllegalArgumentException("Invalid credential hash of client '" + name + "'");
    }

    /** A fresh, active-or-not client object for an endpoint or for display. */
    public AgentClient toAgentClient() {
      return new AgentClient(id, name, mode, active);
    }
  }

  public ProjectAgents {
    if (port != 0 && (port < MIN_PORT || port > MAX_PORT))
      throw new IllegalArgumentException(
          "The port must be between " + MIN_PORT + " and " + MAX_PORT + ", not " + port);
    clients = List.copyOf(clients);
    var ids = new HashSet<String>();
    var hashes = new HashSet<String>();
    for (var c : clients) {
      if (!ids.add(c.id())) throw new IllegalArgumentException("Duplicate client " + c.id());
      if (!hashes.add(c.credentialSha256()))
        throw new IllegalArgumentException("Duplicate credential of client " + c.id());
    }
  }

  /** Where earlier versions kept a project's configuration, inside the project folder. */
  public static Path legacyFile(Path projectRoot) {
    return projectRoot.resolve(ModelLayout.LOCAL).resolve(FILE);
  }

  /**
   * The configuration an earlier version left in the project folder, if any. It is never applied by
   * itself: it may have come with the folder from someone else.
   */
  public static Optional<ProjectAgents> legacy(Path projectRoot) throws IOException {
    var file = legacyFile(projectRoot);
    SafeFiles.check(projectRoot, file);
    if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
      throw new IOException(file + " is not a regular file");
    try {
      return Optional.of(decode(StrictJson.parse(Files.readAllBytes(file))));
    } catch (JsonSyntaxException | IllegalArgumentException | ClassCastException e) {
      throw new IOException("Invalid agent settings in " + file + ": " + e.getMessage(), e);
    }
  }

  /** Deletes the configuration an earlier version left in the project folder. */
  public static void deleteLegacy(Path projectRoot) throws IOException {
    var file = legacyFile(projectRoot);
    SafeFiles.check(projectRoot, file);
    Files.deleteIfExists(file);
  }

  public ProjectAgents withPort(int port) {
    return new ProjectAgents(port, enabled, clients);
  }

  public ProjectAgents withEnabled(boolean enabled) {
    return new ProjectAgents(port, enabled, clients);
  }

  public ProjectAgents withClient(Client client) {
    var list = new ArrayList<>(clients);
    list.add(client);
    return new ProjectAgents(port, enabled, list);
  }

  public Optional<Client> client(String id) {
    return clients.stream().filter(c -> c.id().equals(id)).findFirst();
  }

  /** This configuration with client {@code id} replaced (or, for null, removed). */
  public ProjectAgents replacing(String id, Client replacement) {
    var list = new ArrayList<Client>();
    for (var c : clients)
      if (!c.id().equals(id)) list.add(c);
      else if (replacement != null) list.add(replacement);
    return new ProjectAgents(port, enabled, list);
  }

  /** The configuration's members, without its format version. */
  Map<String, JsonValue> encode() {
    var list = new ArrayList<JsonValue>();
    for (var c : clients) {
      var m = new LinkedHashMap<String, JsonValue>();
      m.put("id", new JsonValue.JsonString(c.id()));
      m.put("name", new JsonValue.JsonString(c.name()));
      m.put("mode", new JsonValue.JsonString(c.mode().id()));
      m.put("active", new JsonValue.JsonBoolean(c.active()));
      m.put("credentialSha256", new JsonValue.JsonString(c.credentialSha256()));
      m.put("added", new JsonValue.JsonString(c.added().toString()));
      list.add(new JsonValue.JsonObject(m));
    }
    var root = new LinkedHashMap<String, JsonValue>();
    root.put("port", new JsonValue.JsonNumber(Integer.toString(port)));
    root.put("enabled", new JsonValue.JsonBoolean(enabled));
    root.put("clients", new JsonValue.JsonArray(list));
    return root;
  }

  /** The configuration of a legacy file: its format version, then the members. */
  private static ProjectAgents decode(JsonValue value) {
    var root = object(value, "the file");
    var version = integer(root, "formatVersion");
    if (version != FORMAT_VERSION)
      throw new IllegalArgumentException("Unsupported formatVersion " + version);
    return decodeMembers(root);
  }

  /** The configuration held by {@code root}'s members (see {@link #encode}). */
  static ProjectAgents decodeMembers(JsonValue.JsonObject root) {
    var clients = new ArrayList<Client>();
    var array = root.members().get("clients");
    if (!(array instanceof JsonValue.JsonArray a))
      throw new IllegalArgumentException("'clients' must be an array");
    for (var element : a.elements()) {
      var c = object(element, "a client");
      Instant added;
      try {
        added = Instant.parse(string(c, "added"));
      } catch (DateTimeParseException e) {
        throw new IllegalArgumentException("A client's 'added' is not an instant");
      }
      clients.add(
          new Client(
              string(c, "id"),
              string(c, "name"),
              AccessMode.parse(string(c, "mode")),
              bool(c, "active"),
              string(c, "credentialSha256"),
              added));
    }
    return new ProjectAgents(integer(root, "port"), bool(root, "enabled"), clients);
  }

  static JsonValue.JsonObject object(JsonValue value, String what) {
    if (value instanceof JsonValue.JsonObject o) return o;
    throw new IllegalArgumentException(what + " must be an object");
  }

  static String string(JsonValue.JsonObject o, String key) {
    if (o.members().get(key) instanceof JsonValue.JsonString s) return s.value();
    throw new IllegalArgumentException("'" + key + "' must be a string");
  }

  private static boolean bool(JsonValue.JsonObject o, String key) {
    if (o.members().get(key) instanceof JsonValue.JsonBoolean b) return b.value();
    throw new IllegalArgumentException("'" + key + "' must be true or false");
  }

  static int integer(JsonValue.JsonObject o, String key) {
    if (o.members().get(key) instanceof JsonValue.JsonNumber n) {
      try {
        return Integer.parseInt(n.lexeme());
      } catch (NumberFormatException e) {
        // reported below
      }
    }
    throw new IllegalArgumentException("'" + key + "' must be an integer");
  }
}
