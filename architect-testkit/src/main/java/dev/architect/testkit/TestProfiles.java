package dev.architect.testkit;

import dev.architect.model.Diagnostic;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * Compiled profile environments for tests of the generic model: the independent services sample of
 * {@code samples/profiles/services}, and {@code com.example.sequences}, a test profile shipped as
 * testkit resources that mirrors the UML relationship workflows the generic engine preserves
 * (source-owned generalizations and messages, owner-first association ends, messages ordered by
 * their enclosing fragment and copied and deleted with it).
 */
public final class TestProfiles {
  public static final String SEQUENCES = "com.example.sequences";
  public static final String SERVICES = "com.example.services";
  private static final String RESOURCES = "/dev/architect/testkit/profiles/sequences/";

  private TestProfiles() {}

  /** The services sample profile, which must compile without problems. */
  public static ProfileEnvironment services() {
    var loaded = Profiles.load(servicesDir(), List.of(), Capabilities.none());
    if (!loaded.problems().isEmpty()) throw new AssertionError(loaded.problems());
    return loaded.environment();
  }

  /** The files of the services sample profile by package path. */
  public static SortedMap<String, byte[]> servicesFiles() {
    var files = new TreeMap<String, byte[]>();
    var dir = servicesDir();
    try (var walk = Files.walk(dir)) {
      for (var p : walk.filter(Files::isRegularFile).toList())
        files.put(dir.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return files;
  }

  /**
   * A variant of the services profile: {@code edit} rewrites file texts (by path), compiled with
   * the given installed capabilities.
   */
  public static ProfileEnvironment services(
      UnaryOperator<Map<String, String>> edit, Capabilities capabilities) {
    var texts = new TreeMap<String, String>();
    servicesFiles().forEach((k, v) -> texts.put(k, new String(v, StandardCharsets.UTF_8)));
    var files = new TreeMap<String, byte[]>();
    edit.apply(texts).forEach((k, v) -> files.put(k, v.getBytes(StandardCharsets.UTF_8)));
    return compile(files, capabilities);
  }

  public static Path servicesDir() {
    return sampleDir("services");
  }

  /**
   * The schema 2 tasks sample, which names items by {@code title}, documents them in {@code notes}
   * and derives a caption, all without Java (FIX_ARCH.md P4).
   */
  public static Path tasksDir() {
    return sampleDir("tasks");
  }

  private static Path sampleDir(String name) {
    for (var dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      var candidate = dir.resolve("samples").resolve("profiles").resolve(name);
      if (Files.isRegularFile(candidate.resolve(ProfileManifest.FILE))) return candidate;
    }
    throw new IllegalStateException(
        "samples/profiles/" + name + " not found above the working directory");
  }

  /** The sequences test profile, version 1.0.0. */
  public static ProfileEnvironment sequences() {
    return compile(sequencesFiles());
  }

  /** The files of the sequences profile by package path, for building variants. */
  public static SortedMap<String, byte[]> sequencesFiles() {
    var files = new TreeMap<String, byte[]>();
    var manifest = resource(ProfileManifest.FILE);
    files.put(ProfileManifest.FILE, manifest);
    try {
      var json = (JsonValue.JsonObject) StrictJson.parse(manifest);
      var listed = (JsonValue.JsonObject) json.members().get("files");
      for (var group : listed.members().values())
        for (var path : ((JsonValue.JsonArray) group).elements()) {
          var name = ((JsonValue.JsonString) path).value();
          files.put(name, resource(name));
        }
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    return files;
  }

  /**
   * A variant of the sequences profile: {@code edit} rewrites file texts (by path), and the
   * manifest's package version becomes {@code version}.
   */
  public static ProfileEnvironment sequences(
      String version, UnaryOperator<Map<String, String>> edit) {
    var texts = new TreeMap<String, String>();
    sequencesFiles().forEach((k, v) -> texts.put(k, new String(v, StandardCharsets.UTF_8)));
    texts.put(
        ProfileManifest.FILE,
        texts
            .get(ProfileManifest.FILE)
            .replace("\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"" + version + "\""));
    var edited = edit.apply(texts);
    var files = new TreeMap<String, byte[]>();
    edited.forEach((k, v) -> files.put(k, v.getBytes(StandardCharsets.UTF_8)));
    return compile(files);
  }

  /** The package of {@code files}, read like a model's package copy. */
  public static ProfilePackage pack(Map<String, byte[]> files) {
    var loaded = ProfilePackage.of(files, false, "test");
    if (!loaded.ok()) throw new AssertionError(loaded.problems());
    return loaded.profilePackage();
  }

  private static ProfileEnvironment compile(Map<String, byte[]> files) {
    return compile(files, Capabilities.none());
  }

  private static ProfileEnvironment compile(Map<String, byte[]> files, Capabilities capabilities) {
    var loaded = Profiles.compile(pack(files), Repository.empty(), capabilities);
    var errors = loaded.problems().stream().filter(Diagnostic::isError).toList();
    if (!loaded.ok() || !errors.isEmpty()) throw new AssertionError(loaded.problems());
    return loaded.environment();
  }

  private static byte[] resource(String path) {
    try (var in = TestProfiles.class.getResourceAsStream(RESOURCES + path)) {
      if (in == null) throw new IllegalStateException("Missing test profile file " + path);
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
