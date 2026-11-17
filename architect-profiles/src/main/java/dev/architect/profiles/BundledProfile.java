package dev.architect.profiles;

import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue.JsonArray;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/**
 * A profile package bundled with Architect as resources of a language module (FIX_ARCH.md A3): the
 * archive the build packs from the package folder (the release JAR ships only the archive), or the
 * folder itself where a development build has not packed it, plus the frozen released versions in
 * its {@code released/} folder ({@link BundledReleases}). Both are read once and cached.
 */
public final class BundledProfile {
  private final Class<?> anchor;
  private final ProfileId id;
  private final Version version;
  private final String label;
  private final String folder;
  private final String released;
  private final String generated;

  private volatile ProfilePackage bundled;
  private volatile List<ProfilePackage> releases;

  /**
   * @param anchor a class of the language module, whose class loader reads the resources
   * @param folder the package folder's resource path, ending in {@code /package/}; the archive is
   *     the same path without the trailing slash plus {@link PackageArchive#EXTENSION}
   * @param released the resource folder of the released versions
   * @param label how the language is named in errors, such as "UML"
   */
  public BundledProfile(
      Class<?> anchor,
      ProfileId id,
      Version version,
      String label,
      String folder,
      String released) {
    this(anchor, id, version, label, folder, released, null);
  }

  /**
   * {@link #BundledProfile(Class, ProfileId, Version, String, String, String)} for a package some
   * of whose listed files the build generates: those under {@code generated} (such as {@code
   * libraries/}) may be missing from the folder while they are regenerated.
   */
  public BundledProfile(
      Class<?> anchor,
      ProfileId id,
      Version version,
      String label,
      String folder,
      String released,
      String generated) {
    this.generated = generated;
    this.anchor = Objects.requireNonNull(anchor);
    this.id = Objects.requireNonNull(id);
    this.version = Objects.requireNonNull(version);
    this.label = Objects.requireNonNull(label);
    if (!folder.endsWith("/")) throw new IllegalArgumentException("Not a folder: " + folder);
    this.folder = folder;
    this.released = Objects.requireNonNull(released);
  }

  public ProfileId id() {
    return id;
  }

  public Version version() {
    return version;
  }

  /** The bundled package; an exception when it has problems, which is a build defect. */
  public ProfilePackage bundledPackage() {
    var p = bundled;
    if (p == null) {
      var origin = id + "@" + version;
      var archive =
          optionalResource(folder.substring(0, folder.length() - 1) + PackageArchive.EXTENSION);
      var loaded =
          archive != null
              ? PackageArchive.read(archive, true, origin)
              : ProfilePackage.of(sourceFiles(), true, origin);
      if (loaded.profilePackage() == null || !loaded.problems().isEmpty())
        throw new IllegalStateException(
            "The bundled " + label + " profile is broken: " + loaded.problems());
      bundled = p = loaded.profilePackage();
    }
    return p;
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public List<ProfilePackage> releasedPackages() {
    var r = releases;
    if (r == null) releases = r = BundledReleases.load(anchor, released);
    return r;
  }

  /** The files of the package folder by package path; development builds and tests only. */
  public SortedMap<String, byte[]> sourceFiles() {
    var files = new TreeMap<String, byte[]>();
    var manifest = resource(ProfileManifest.FILE);
    files.put(ProfileManifest.FILE, manifest);
    JsonObject json;
    try {
      json = (JsonObject) StrictJson.parse(manifest);
    } catch (JsonSyntaxException e) {
      throw new IllegalStateException("The bundled " + label + " manifest is not JSON", e);
    }
    var listed = (JsonObject) json.members().get("files");
    for (var group : listed.members().values())
      for (var path : ((JsonArray) group).elements()) {
        var name = ((JsonString) path).value();
        if (generated != null && name.startsWith(generated)) {
          var bytes = optionalResource(folder + name);
          if (bytes != null) files.put(name, bytes);
        } else files.put(name, resource(name));
      }
    return files;
  }

  /** {@code base} with the bundled package and its released versions. */
  public Capabilities withPackages(Capabilities base) {
    return BundledReleases.withReleased(
        base.withBundled(bundledPackage()), bundledPackage(), releasedPackages());
  }

  private byte[] resource(String path) {
    var bytes = optionalResource(folder + path);
    if (bytes == null)
      throw new IllegalStateException("Missing " + label + " profile file " + path);
    return bytes;
  }

  private byte[] optionalResource(String name) {
    try (var in = anchor.getResourceAsStream(name)) {
      return in == null ? null : in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
