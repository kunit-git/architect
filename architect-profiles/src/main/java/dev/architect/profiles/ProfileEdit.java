package dev.architect.profiles;

import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One change to a profile's definition files, applied to a {@link ProfileDraft}
 * (docs/profile-editing.md). Edits work on the definition JSON as written, so a profile edited this
 * way stays an ordinary package; whether the result is a valid profile, and how it affects models,
 * is decided by compiling the draft ({@link ProfileDraft#check}), not by the edit.
 */
public sealed interface ProfileEdit {
  /** A kind of definition file, with its manifest list and the key that identifies it. */
  enum Kind {
    STEREOTYPE("stereotypes", "id"),
    DIAGRAM("diagrams", "id"),
    RULE("rules", "code"),
    NOTATION("notation", "id"),
    LIBRARY("libraries", "id");

    private final String folder;
    private final String key;

    Kind(String folder, String key) {
      this.folder = folder;
      this.key = key;
    }

    /** The manifest {@code files} list and the folder new files go to. */
    public String folder() {
      return folder;
    }

    /** The member that identifies a definition: {@code id}, or {@code code} for rules. */
    public String key() {
      return key;
    }

    public String jsonName() {
      return name().toLowerCase(Locale.ROOT);
    }

    static Kind of(String name) {
      for (var k : values()) if (k.jsonName().equals(name)) return k;
      throw new ProfileEditException(
          "INVALID_EDIT",
          "unknown definition kind '"
              + name
              + "'; expected one of "
              + Arrays.stream(values()).map(Kind::jsonName).toList());
    }
  }

  /** Sets {@code packageVersion}; a published draft must raise it. */
  record SetVersion(Version version) implements ProfileEdit {}

  /**
   * Sets the version of the dependency on profile {@code id}: moves an extension to another release
   * of the profile it extends (FIX_ARCH.md PX4).
   */
  record SetDependency(String id, Version version) implements ProfileEdit {}

  record SetLabel(String label) implements ProfileEdit {}

  record SetDescription(String description) implements ProfileEdit {}

  /** Adds a definition, or replaces the one with the same identifying key. */
  record Put(Kind kind, JsonObject definition) implements ProfileEdit {}

  /** Removes the definition and its file. */
  record Remove(Kind kind, String id) implements ProfileEdit {}

  /** Adds a property to a stereotype, or replaces the one with the same {@code key}. */
  record PutProperty(String stereotype, JsonObject property) implements ProfileEdit {}

  record RemoveProperty(String stereotype, String key) implements ProfileEdit {}

  /** Adds or replaces an asset (SVG or PNG) at a package path. */
  record PutAsset(String path, byte[] bytes) implements ProfileEdit {
    public PutAsset {
      bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
      return bytes.clone();
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof PutAsset a && a.path.equals(path) && Arrays.equals(a.bytes, bytes);
    }

    @Override
    public int hashCode() {
      return path.hashCode() * 31 + Arrays.hashCode(bytes);
    }

    @Override
    public String toString() {
      return "PutAsset[" + path + ", " + bytes.length + " bytes]";
    }
  }

  record RemoveAsset(String path) implements ProfileEdit {}

  /**
   * Reads a list of edits: {@code {"edits": [{"op": ...}, ...]}} or the bare array
   * (docs/profile-editing.md).
   */
  static List<ProfileEdit> parse(JsonValue json) {
    var array =
        json instanceof JsonObject o && o.members().get("edits") instanceof JsonArray a
            ? a
            : json instanceof JsonArray a ? a : null;
    if (array == null)
      throw new ProfileEditException(
          "INVALID_EDIT", "expected {\"edits\": [...]} or an array of edits");
    var out = new ArrayList<ProfileEdit>();
    for (int i = 0; i < array.elements().size(); i++) {
      if (!(array.elements().get(i) instanceof JsonObject e))
        throw new ProfileEditException("INVALID_EDIT", "edit " + i + " is not an object");
      try {
        out.add(one(e));
      } catch (ProfileEditException x) {
        throw new ProfileEditException(x.code(), "edit " + i + ": " + x.getMessage());
      }
    }
    return out;
  }

  private static ProfileEdit one(JsonObject e) {
    var op = text(e, "op");
    return switch (op) {
      case "setVersion" -> {
        try {
          yield new SetVersion(Version.parse(text(e, "version")));
        } catch (IllegalArgumentException x) {
          throw new ProfileEditException("INVALID_EDIT", x.getMessage());
        }
      }
      case "setDependency" -> {
        try {
          yield new SetDependency(text(e, "id"), Version.parse(text(e, "version")));
        } catch (IllegalArgumentException x) {
          throw new ProfileEditException("INVALID_EDIT", x.getMessage());
        }
      }
      case "setLabel" -> new SetLabel(text(e, "label"));
      case "setDescription" -> new SetDescription(text(e, "description"));
      case "put" -> new Put(Kind.of(text(e, "kind")), object(e, "definition"));
      case "remove" -> new Remove(Kind.of(text(e, "kind")), text(e, "id"));
      case "putProperty" -> new PutProperty(text(e, "stereotype"), object(e, "property"));
      case "removeProperty" -> new RemoveProperty(text(e, "stereotype"), text(e, "key"));
      case "putAsset" ->
          new PutAsset(text(e, "path"), text(e, "svg").getBytes(StandardCharsets.UTF_8));
      case "removeAsset" -> new RemoveAsset(text(e, "path"));
      default ->
          throw new ProfileEditException(
              "INVALID_EDIT",
              "unknown op '"
                  + op
                  + "'; expected setVersion, setDependency, setLabel, setDescription, put, remove,"
                  + " putProperty, removeProperty, putAsset or removeAsset");
    };
  }

  private static String text(JsonObject e, String key) {
    if (e.members().get(key) instanceof JsonString s) return s.value();
    throw new ProfileEditException("INVALID_EDIT", "'" + key + "' must be a string");
  }

  private static JsonObject object(JsonObject e, String key) {
    if (e.members().get(key) instanceof JsonObject o) return o;
    throw new ProfileEditException("INVALID_EDIT", "'" + key + "' must be an object");
  }
}
