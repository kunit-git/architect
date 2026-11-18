package dev.architect.mcp;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.ProjectProfiles;
import dev.architect.commands.generic.Session;
import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Names;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import dev.architect.storage.ModelLockedException;
import dev.architect.storage.ModelNotWritableException;
import java.io.IOException;
import java.util.*;

/**
 * The tools of a project (docs/mcp.md): {@code list_models}, {@code open_model}, {@code
 * create_model} and {@code close_model}; the profile library's {@code list_profiles}, {@code
 * get_profile} and {@code create_profile} ({@link ProfileLibraryTools}); and every model tool of
 * {@link ProfileTools} with an optional {@code model} argument naming the open model it acts on.
 * Each open model has its own {@link ProfileTools}, so receipts, preview tokens, cursors and
 * stale-session checks stay per model. Where models are opened and closed is the {@link Host}'s:
 * the stdio server's own sessions, or the desktop window's.
 */
public final class ProjectTools implements McpTools {
  /** Where the project's models are opened and closed. */
  public interface Host {
    Project project();

    /** The open models in opening order, each with the source its tools read. */
    SequencedMap<UUID, ProfileSource> open();

    /** Opens a listed model, or returns it when open. */
    ProfileSource open(UUID model) throws IOException;

    /** Creates a model in the project and opens it. */
    ProfileSource create(String name, ProfileEnvironment environment) throws IOException;

    /** Closes an open model, discarding nothing: callers check it has no unsaved changes. */
    void close(UUID model) throws IOException;
  }

  static final String INSTRUCTIONS =
      """
      Architect exposes a project: models, each with its own modeling language (the profile it \
      selects), that may reference each other's elements. list_models lists them, with which are \
      open; open_model opens one, create_model creates and opens one (read-write), close_model \
      closes one and refuses while it has unsaved changes (call save_model first). Every other \
      tool acts on one open model, named by its model argument (a model ID, folder name or model \
      name); it may be left out while exactly one model is open. Another model's elements are \
      seen as saved, read-only: save a model to make its new elements visible to the others. \
      list_profiles and get_profile read the profiles of the project's library and the bundled \
      ones; create_profile (read-write) adds a new profile extending one of them, which models \
      then select (create_model) or move to (apply_profile_upgrade).\s"""
          + ProfileTools.INSTRUCTIONS.replaceFirst(
              "^Architect exposes one model whose modeling language is the profile it selects\\. ",
              "Per model: ");

  static final String MODEL_ARG =
      "\"model\": {\"type\": \"string\", \"minLength\": 1, \"maxLength\": 200, \"description\":"
          + " \"The open model to act on: model ID, folder name or model name; optional while"
          + " one model is open\"}";

  private enum Lifecycle {
    LIST_MODELS(
        "list_models",
        AccessMode.READ_ONLY,
        "List models",
        "The project and its models: ID, name, folder, profile, and whether each is open and has"
            + " unsaved changes.",
        "{\"type\": \"object\", \"additionalProperties\": false, \"properties\": {}}"),
    OPEN_MODEL(
        "open_model",
        AccessMode.READ_ONLY,
        "Open model",
        "Opens a model of the project so the model tools can act on it; an open model is"
            + " returned as it is.",
        "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [\"model\"],"
            + " \"properties\": {"
            + MODEL_ARG.replace("The open model to act on", "The model to open")
            + "}}"),
    CREATE_MODEL(
        "create_model",
        AccessMode.READ_WRITE,
        "Create model",
        "Creates a model of the project selecting a profile (by ID: the newest version in the"
            + " project's library, else the newest bundled one), saves it and opens it.",
        "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [\"name\","
            + " \"profile\"], \"properties\": {\"name\": {\"type\": \"string\", \"minLength\":"
            + " 1, \"maxLength\": 200}, \"profile\": {\"type\": \"string\", \"minLength\": 1,"
            + " \"maxLength\": 200, \"description\": \"Profile ID, for example"
            + " org.architect.uml\"}}}"),
    CLOSE_MODEL(
        "close_model",
        AccessMode.READ_ONLY,
        "Close model",
        "Closes an open model. Refused with UNSAVED_CHANGES while it has unsaved changes:"
            + " save_model or undo them first. A model that is not open is left as it is.",
        "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [\"model\"],"
            + " \"properties\": {"
            + MODEL_ARG.replace("The open model to act on", "The model to close")
            + "}}"),
    LIST_PROFILES(
        "list_profiles",
        AccessMode.READ_ONLY,
        "List profiles",
        ProfileLibraryTools.LIST_DESCRIPTION,
        ProfileLibraryTools.LIST_SCHEMA),
    GET_PROFILE(
        "get_profile",
        AccessMode.READ_ONLY,
        "Get profile",
        ProfileLibraryTools.GET_DESCRIPTION,
        ProfileLibraryTools.GET_SCHEMA),
    CREATE_PROFILE(
        "create_profile",
        AccessMode.READ_WRITE,
        "Create profile",
        ProfileLibraryTools.CREATE_DESCRIPTION,
        ProfileLibraryTools.CREATE_SCHEMA);

    final String id;
    final AccessMode required;
    final String title;
    final String description;
    final String schema;

    Lifecycle(String id, AccessMode required, String title, String description, String schema) {
      this.id = id;
      this.required = required;
      this.title = title;
      this.description = description;
      this.schema = schema;
    }

    static Optional<Lifecycle> find(String id) {
      for (var t : values()) if (t.id.equals(id)) return Optional.of(t);
      return Optional.empty();
    }
  }

  private final Host host;
  private final AccessMode maximum;
  private final ActivityLog activity;
  private final ApplicationRuntime runtime;

  /** The tools of each open model, kept while its source is the same. */
  private final Map<UUID, ProfileTools> tools = new java.util.concurrent.ConcurrentHashMap<>();

  public ProjectTools(
      Host host, AccessMode maximum, ActivityLog activity, ApplicationRuntime runtime) {
    this.host = Objects.requireNonNull(host);
    this.maximum = Objects.requireNonNull(maximum);
    this.activity = Objects.requireNonNull(activity);
    this.runtime = Objects.requireNonNull(runtime);
  }

  @Override
  public AccessMode maximum() {
    return maximum;
  }

  @Override
  public String instructions() {
    return INSTRUCTIONS;
  }

  @Override
  public ActivityLog activity() {
    return activity;
  }

  @Override
  public List<Spec> specs(AccessMode mode) {
    var out = new ArrayList<Spec>();
    for (var t : Lifecycle.values())
      if (t.required == AccessMode.READ_ONLY
          || (mode == AccessMode.READ_WRITE && maximum == AccessMode.READ_WRITE))
        out.add(new Spec(t.id, t.required, t.title, t.description, t.schema, false));
    for (var s : ProfileTools.specs(maximum, mode))
      out.add(
          new Spec(
              s.id(),
              s.required(),
              s.title(),
              s.description(),
              withModel(s.schema()),
              s.destructive()));
    return out;
  }

  /** Adds the optional {@code model} argument to a model tool's input schema. */
  static String withModel(String schema) {
    var marker = "\"properties\": {";
    int at = schema.indexOf(marker);
    if (at < 0) throw new IllegalStateException("A tool schema without properties: " + schema);
    int insert = at + marker.length();
    boolean empty = schema.charAt(insert) == '}';
    return schema.substring(0, insert) + MODEL_ARG + (empty ? "" : ", ") + schema.substring(insert);
  }

  @Override
  public Map<String, Object> call(AgentClient client, String name, Map<String, Object> arguments) {
    var lifecycle = Lifecycle.find(name);
    if (lifecycle.isPresent()) return lifecycle(client, lifecycle.get(), arguments);
    var args = new LinkedHashMap<String, Object>(arguments == null ? Map.of() : arguments);
    var key = args.remove("model");
    if (key != null && !(key instanceof String))
      throw ToolError.invalid(name + ": 'model' must be a string");
    client.requireUsable();
    var target = target(name, (String) key);
    var result = new LinkedHashMap<>(toolsOf(target).call(client, name, args));
    result.put("modelId", target.toString());
    return result;
  }

  // ------------------------------------------------------------------ routing

  /** The open model a model tool acts on. */
  private UUID target(String tool, String key) {
    var open = host.open();
    if (key == null) {
      if (open.size() == 1) return open.firstEntry().getKey();
      if (open.isEmpty())
        throw new ToolError(
            "MODEL_NOT_OPEN", "No model is open; call list_models, then open_model");
      throw new ToolError(
          "MODEL_REQUIRED",
          tool + ": " + open.size() + " models are open; pass model",
          Map.of("openModels", open.keySet().stream().map(UUID::toString).toList()));
    }
    var entry = entry(key);
    if (!open.containsKey(entry.id()))
      throw new ToolError(
          "MODEL_NOT_OPEN",
          "Model " + key + " is not open; call open_model first",
          Map.of("model", entry.id().toString()));
    return entry.id();
  }

  /** A model of the project by ID, folder or name. */
  private ModelEntry entry(String key) {
    var project = host.project();
    return project
        .find(key, runtime.capabilities())
        .orElseThrow(
            () ->
                new ToolError(
                    "NOT_FOUND",
                    "The project has no model " + key + " (or several match); see list_models"));
  }

  private synchronized ProfileTools toolsOf(UUID model) {
    var source = host.open().get(model);
    var existing = tools.get(model);
    if (existing != null && existing.source() == source) return existing;
    var made = new ProfileTools(source, maximum, activity, runtime);
    tools.put(model, made);
    return made;
  }

  // ------------------------------------------------------------------ lifecycle

  private Map<String, Object> lifecycle(
      AgentClient client, Lifecycle tool, Map<String, Object> arguments) {
    try {
      authorize(client, tool);
      var result =
          switch (tool) {
            case LIST_MODELS -> list(arguments);
            case OPEN_MODEL -> open(arguments);
            case CREATE_MODEL -> create(arguments);
            case CLOSE_MODEL -> close(arguments);
            case LIST_PROFILES -> library().list(arguments);
            case GET_PROFILE -> library().get(arguments);
            case CREATE_PROFILE -> library().create(arguments);
          };
      var summary =
          Boolean.TRUE.equals(result.get("added"))
              ? "Added "
                  + result.get("profile")
                  + "@"
                  + result.get("version")
                  + " to the profile library"
              : "";
      activity.record(
          client,
          tool.id,
          null,
          null,
          summary.isEmpty() ? "ok" : "applied",
          summary,
          List.of(),
          -1);
      return result;
    } catch (ToolError e) {
      activity.record(
          client,
          tool.id,
          null,
          null,
          e.code().equals("ACCESS_DENIED") ? "denied" : "failed",
          e.code(),
          List.of(),
          -1);
      throw e;
    }
  }

  private ProfileLibraryTools library() {
    return new ProfileLibraryTools(host.project(), runtime);
  }

  private void authorize(AgentClient client, Lifecycle tool) {
    client.requireUsable();
    if (tool.required == AccessMode.READ_WRITE && maximum != AccessMode.READ_WRITE)
      throw new ToolError(
          "ACCESS_DENIED", "This server is read-only; '" + tool.id + "' is not available");
    if (!client.allows(tool.required))
      throw new ToolError(
          "ACCESS_DENIED",
          "'" + tool.id + "' requires read-write access; this client has " + client.mode().id());
  }

  private Map<String, Object> list(Map<String, Object> arguments) {
    new Args(arguments, "list_models", Set.of());
    var project = host.project();
    var open = host.open();
    var out = new LinkedHashMap<String, Object>();
    out.put("schemaVersion", ProfileTools.SCHEMA_VERSION);
    out.put("project", Map.of("id", project.manifest().id().toString(), "name", project.name()));
    var models = new ArrayList<Map<String, Object>>();
    for (var m : project.models()) models.add(describe(project, m, open.get(m.id())));
    out.put("models", models);
    return out;
  }

  private Map<String, Object> describe(Project project, ModelEntry m, ProfileSource source) {
    var o = new LinkedHashMap<String, Object>();
    o.put("id", m.id().toString());
    var snapshot =
        source != null
            ? source.view().snapshot()
            : GenericReader.load(project.folder(m), runtime.capabilities()).snapshot();
    o.put(
        "name",
        snapshot == null
            ? m.path().substring(m.path().indexOf('/') + 1)
            : Names.name(snapshot, snapshot.modelId()));
    o.put("path", m.path());
    if (snapshot != null) o.put("profile", snapshot.environment().root().key());
    o.put("open", source != null);
    o.put("dirty", source != null && source.session().map(Session::isDirty).orElse(false));
    return o;
  }

  private Map<String, Object> opened(UUID model, ProfileSource source) {
    var out = new LinkedHashMap<String, Object>();
    out.put("schemaVersion", ProfileTools.SCHEMA_VERSION);
    var view = source.view();
    out.put("sessionId", view.sessionId().toString());
    out.put("revision", view.revision());
    out.put("environment", view.environment());
    out.put("model", describe(host.project(), entryOf(model), source));
    return out;
  }

  private ModelEntry entryOf(UUID model) {
    return host.project()
        .model(model)
        .orElseThrow(() -> new ToolError("NOT_FOUND", "The project has no model " + model));
  }

  private Map<String, Object> open(Map<String, Object> arguments) {
    var a = new Args(arguments, "open_model", Set.of("model"));
    var entry = entry(a.string("model", true, 200));
    ProfileSource source;
    try {
      source = host.open(entry.id());
    } catch (ModelLockedException e) {
      throw new ToolError(
          "MODEL_IN_USE",
          "Another Architect window or process is editing this model: " + e.getMessage());
    } catch (ModelNotWritableException e) {
      throw new ToolError(
          "MODEL_UNREADABLE",
          "The model cannot be opened for editing: "
              + e.diagnostics().stream()
                  .filter(Diagnostic::isError)
                  .map(Diagnostic::message)
                  .limit(5)
                  .toList());
    } catch (IOException e) {
      throw new ToolError("MODEL_UNREADABLE", String.valueOf(e.getMessage()));
    } catch (ProjectException e) {
      throw new ToolError(e.code(), String.valueOf(e.getMessage()));
    }
    return opened(entry.id(), source);
  }

  private Map<String, Object> create(Map<String, Object> arguments) {
    var a = new Args(arguments, "create_model", Set.of("name", "profile"));
    var name = a.string("name", true, 200).strip();
    if (name.isEmpty()) throw ToolError.invalid("create_model: 'name' is blank");
    var profileText = a.string("profile", true, 200);
    ProfileId id;
    try {
      id = new ProfileId(profileText);
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid("create_model: '" + profileText + "' is not a profile ID");
    }
    var loaded =
        ProjectProfiles.byId(host.project(), id, runtime.capabilities())
            .orElseThrow(
                () ->
                    new ToolError(
                        "NOT_FOUND",
                        "Neither the project's library nor Architect has profile " + id));
    if (!loaded.ok())
      throw new ToolError(
          "INVALID_PROFILE",
          "The profile has errors: "
              + loaded.problems().stream()
                  .filter(Diagnostic::isError)
                  .map(Diagnostic::message)
                  .limit(5)
                  .toList());
    ProfileSource source;
    try {
      source = host.create(name, loaded.environment());
    } catch (IOException e) {
      throw new ToolError("SAVE_FAILED", String.valueOf(e.getMessage()));
    } catch (ProjectException e) {
      throw new ToolError(e.code(), String.valueOf(e.getMessage()));
    }
    var model = source.view().snapshot().modelId();
    return opened(model, source);
  }

  private Map<String, Object> close(Map<String, Object> arguments) {
    var a = new Args(arguments, "close_model", Set.of("model"));
    var entry = entry(a.string("model", true, 200));
    var source = host.open().get(entry.id());
    var out = new LinkedHashMap<String, Object>();
    out.put("schemaVersion", ProfileTools.SCHEMA_VERSION);
    out.put("modelId", entry.id().toString());
    if (source == null) {
      out.put("closed", false);
      return out;
    }
    if (source.session().map(Session::isDirty).orElse(false))
      throw new ToolError(
          "UNSAVED_CHANGES",
          "The model has unsaved changes; call save_model (or undo them) before closing it",
          Map.of("model", entry.id().toString()));
    try {
      host.close(entry.id());
    } catch (IOException e) {
      throw new ToolError("CLOSE_FAILED", String.valueOf(e.getMessage()));
    }
    tools.remove(entry.id());
    out.put("closed", true);
    return out;
  }
}
