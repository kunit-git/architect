package dev.architect.mcp;

import dev.architect.application.ApplicationRuntime;
import dev.architect.application.ProjectProfiles;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.ProfileDraft;
import dev.architect.profiles.ProfileEdit;
import dev.architect.profiles.ProfileEditException;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfilePackage;
import dev.architect.project.Project;
import dev.architect.project.ProjectException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The profile tools of a project (docs/mcp.md): {@code list_profiles} and {@code get_profile} read
 * the project's library and the bundled profiles, and {@code create_profile} adds a new profile
 * that extends one of them to the library (docs/profile-editing.md). Later versions come from
 * {@code edit_profile}; models move to a profile with {@code plan/apply_profile_upgrade}.
 */
final class ProfileLibraryTools {
  /** At most this many files are returned by one {@code get_profile} call. */
  static final int MAX_PATHS = 50;

  private final Project project;
  private final ApplicationRuntime runtime;

  ProfileLibraryTools(Project project, ApplicationRuntime runtime) {
    this.project = Objects.requireNonNull(project);
    this.runtime = Objects.requireNonNull(runtime);
  }

  static final String LIST_DESCRIPTION =
      "The profiles models of the project can select or extend: every version in the project's"
          + " library (bundled: false) and every bundled profile version (bundled: true), each with"
          + " its label, description, dependencies (id@version: a custom profile depending on a"
          + " bundled one extends it) and digest, and the library's read problems.";
  static final String LIST_SCHEMA =
      "{\"type\": \"object\", \"additionalProperties\": false, \"properties\": {}}";

  static final String GET_DESCRIPTION =
      "One profile version's package: its manifest, its definitions (kind, id, path), its assets"
          + " and, for the requested paths, the files as written (definitions and the manifest as"
          + " JSON, SVG assets as text). Use it to read a definition before replacing it with a"
          + " 'put' edit. The library is searched first, then the bundled profiles; get_catalog"
          + " gives the compiled view of a model's profile instead.";
  static final String GET_SCHEMA =
      "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [\"profile\"],"
          + " \"properties\": {\"profile\": {\"type\": \"string\", \"minLength\": 1,"
          + " \"maxLength\": 128, \"description\": \"Profile ID\"}, \"version\": {\"type\":"
          + " \"string\", \"maxLength\": 32, \"description\": \"Default: the newest\"},"
          + " \"paths\": {\"type\": \"array\", \"maxItems\": "
          + MAX_PATHS
          + ", \"items\": {\"type\": \"string\", \"minLength\": 1, \"maxLength\": 512},"
          + " \"description\": \"Package paths of the files to return, for example"
          + " stereotypes/service.json\"}}}";

  static final String CREATE_DESCRIPTION =
      "Creates a custom profile that extends 'base' (a bundled profile such as org.architect.uml,"
          + " or one of the library) and adds its version 1.0.0 to the project's library. The new"
          + " profile depends on the base's exact version, keeps its root stereotype and entry"
          + " diagrams, and holds what 'edits' adds (as in edit_profile: for example 'put' of a"
          + " stereotype that specializes a base stereotype). Returns 'ok', 'problems', the"
          + " definitions and 'added'; nothing is added with errors or 'dryRun'. Then select it"
          + " with create_model, or move a model of the base to it with plan_profile_upgrade /"
          + " apply_profile_upgrade and 'profile'.";
  static final String CREATE_SCHEMA =
      "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [\"profile\","
          + " \"label\", \"base\"], \"properties\": {\"profile\": {\"type\": \"string\","
          + " \"minLength\": 1, \"maxLength\": 128, \"description\": \"The new profile's ID, a"
          + " lowercase reverse-DNS name such as com.example.payments\"}, \"label\": {\"type\":"
          + " \"string\", \"minLength\": 1, \"maxLength\": 200}, \"description\": {\"type\":"
          + " \"string\", \"maxLength\": 4000}, \"license\": {\"type\": \"string\", \"minLength\":"
          + " 1, \"maxLength\": 200, \"description\": \"SPDX licence expression; default"
          + " NOASSERTION\"}, \"base\": {\"type\": \"string\", \"minLength\": 1, \"maxLength\":"
          + " 128, \"description\": \"The profile ID it extends\"}, \"baseVersion\": {\"type\":"
          + " \"string\", \"maxLength\": 32, \"description\": \"Default: the newest\"},"
          + " \"edits\": {\"type\": \"array\", \"maxItems\": 200, \"items\": {\"type\":"
          + " \"object\"}}, \"dryRun\": {\"type\": \"boolean\"}}}";

  // ------------------------------------------------------------------ list_profiles

  Map<String, Object> list(Map<String, Object> arguments) {
    new Args(arguments, "list_profiles", Set.of());
    var scan = project.profiles();
    var profiles = new ArrayList<Map<String, Object>>();
    for (var p : scan.repository().all()) profiles.add(summary(p));
    for (var p : runtime.capabilities().bundledRepository().all()) profiles.add(summary(p));
    var out = envelope();
    out.put("profiles", profiles);
    out.put("problems", scan.problems().stream().map(d -> Json.diagnostic(d, false)).toList());
    return out;
  }

  private static Map<String, Object> summary(ProfilePackage p) {
    var m = p.manifest();
    var o = new LinkedHashMap<String, Object>();
    o.put("id", p.id().value());
    o.put("version", p.version().toString());
    o.put("label", m.label());
    if (m.description() != null) o.put("description", m.description());
    o.put("bundled", p.bundled());
    o.put("dependencies", m.dependencies().stream().map(d -> d.id() + "@" + d.version()).toList());
    o.put("digest", p.digest());
    return o;
  }

  // ------------------------------------------------------------------ get_profile

  Map<String, Object> get(Map<String, Object> arguments) {
    var a = new Args(arguments, "get_profile", Set.of("profile", "version", "paths"));
    var id = profileId(a.string("profile", true, 128), "get_profile");
    var version = version(a.string("version", false, 32), "get_profile");
    var p =
        ProjectProfiles.find(project, id, version, runtime.capabilities())
            .orElseThrow(() -> notFound(id, version));
    var out = envelope();
    out.putAll(summary(p));
    out.put("manifest", Json.java(parse(p, ProfileManifest.FILE)));
    var manifest = (JsonObject) parse(p, ProfileManifest.FILE);
    var definitions = new ArrayList<Map<String, Object>>();
    for (var kind : ProfileEdit.Kind.values())
      for (var path : listed(manifest, kind.folder())) {
        var d = new LinkedHashMap<String, Object>();
        d.put("kind", kind.jsonName());
        if (p.bytes(path).isPresent()
            && parse(p, path) instanceof JsonObject o
            && o.members().get(kind.key()) instanceof JsonString s) d.put("id", s.value());
        d.put("path", path);
        definitions.add(d);
      }
    out.put("definitions", definitions);
    out.put("assets", listed(manifest, "assets"));
    var paths = a.list("paths", false, MAX_PATHS);
    if (paths != null) {
      var files = new LinkedHashMap<String, Object>();
      var missing = new ArrayList<String>();
      for (var raw : paths) {
        if (!(raw instanceof String path))
          throw ToolError.invalid("get_profile: 'paths' holds strings");
        var bytes = p.bytes(path);
        if (bytes.isEmpty()) missing.add(path);
        else if (path.endsWith(".json")) files.put(path, Json.java(parse(p, path)));
        else files.put(path, new String(bytes.get(), StandardCharsets.UTF_8));
      }
      out.put("files", files);
      out.put("missing", missing);
    }
    return out;
  }

  private static dev.architect.model.json.JsonValue parse(ProfilePackage p, String path) {
    try {
      return StrictJson.parse(p.bytes(path).orElseThrow());
    } catch (JsonSyntaxException e) {
      throw new ToolError("INVALID_PROFILE", p.key() + "/" + path + " does not parse");
    }
  }

  private static List<String> listed(JsonObject manifest, String list) {
    var out = new ArrayList<String>();
    if (manifest.members().get("files") instanceof JsonObject f
        && f.members().get(list) instanceof dev.architect.model.json.JsonValue.JsonArray a)
      for (var v : a.elements()) if (v instanceof JsonString s) out.add(s.value());
    return out;
  }

  // ------------------------------------------------------------------ create_profile

  /** Creates and (unless dry or invalid) publishes a new profile; {@code added} says which. */
  Map<String, Object> create(Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "create_profile",
            Set.of(
                "profile",
                "label",
                "description",
                "license",
                "base",
                "baseVersion",
                "edits",
                "dryRun"));
    var id = profileId(a.string("profile", true, 128), "create_profile");
    var label = a.string("label", true, 200);
    var description = a.string("description", false, 4000);
    var license = a.string("license", false, 200);
    var baseId = profileId(a.string("base", true, 128), "create_profile");
    var baseVersion = version(a.string("baseVersion", false, 32), "create_profile");
    var edits = a.list("edits", false, 200);
    var dryRun = Boolean.TRUE.equals(a.bool("dryRun"));
    var base =
        ProjectProfiles.find(project, baseId, baseVersion, runtime.capabilities())
            .orElseThrow(() -> notFound(baseId, baseVersion));
    ProfileDraft draft;
    try {
      draft = ProfileDraft.create(id, label, license == null ? "NOASSERTION" : license, base);
      if (description != null)
        draft = draft.apply(new ProfileEdit.SetDescription(description.strip()));
      if (edits != null) draft = draft.apply(ProfileEdit.parse(Json.nativeValue(edits)));
    } catch (ProfileEditException e) {
      throw new ToolError(e.code(), e.getMessage());
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid("create_profile: " + e.getMessage());
    }
    var checked = project.checkProfile(draft, runtime.capabilities());
    var out = envelope();
    out.put("profile", draft.id().value());
    out.put("version", draft.version().toString());
    out.put("base", base.key());
    out.put("ok", checked.ok());
    out.put("problems", checked.problems().stream().map(d -> Json.diagnostic(d, false)).toList());
    var definitions = new ArrayList<Map<String, Object>>();
    for (var kind : ProfileEdit.Kind.values())
      for (var defId : draft.ids(kind))
        definitions.add(Map.of("kind", kind.jsonName(), "id", defId));
    out.put("definitions", definitions);
    var added = false;
    if (checked.ok() && !dryRun) {
      try {
        project.publishProfile(draft, runtime.capabilities());
        added = true;
      } catch (ProjectException e) {
        throw new ToolError(e.code(), e.getMessage());
      } catch (IOException e) {
        throw new ToolError("WRITE_FAILED", String.valueOf(e.getMessage()));
      }
    }
    out.put("added", added);
    return out;
  }

  // ------------------------------------------------------------------ helpers

  private static Map<String, Object> envelope() {
    var out = new LinkedHashMap<String, Object>();
    out.put("schemaVersion", ProfileTools.SCHEMA_VERSION);
    return out;
  }

  private static ProfileId profileId(String text, String tool) {
    try {
      return new ProfileId(text);
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(tool + ": '" + text + "' is not a profile ID");
    }
  }

  private static Version version(String text, String tool) {
    if (text == null) return null;
    try {
      return Version.parse(text);
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid(tool + ": '" + text + "' is not a version");
    }
  }

  private static ToolError notFound(ProfileId id, Version version) {
    return new ToolError(
        "NOT_FOUND",
        "Neither the project's library nor Architect has profile "
            + id
            + (version == null ? "" : "@" + version)
            + "; see list_profiles");
  }
}
