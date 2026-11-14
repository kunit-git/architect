package dev.architect.profile.uml;

import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.SequenceLayout;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue.JsonArray;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.PackageArchive;
import dev.architect.profiles.ProfileManifest;
import dev.architect.profiles.ProfileManifest.CapabilityRef;
import dev.architect.profiles.ProfilePackage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/**
 * The UML language bundled with Architect (docs/standards/README.md, milestone 4): the {@code
 * org.architect.uml} profile package shipped as resources of this module, and the capabilities
 * behind it, which the composition root installs. The package is data like any other profile; what
 * the rule language and notation cannot express is in capabilities with versioned contracts (ADR
 * 0014): {@link #TEXT} (labels and derived values, {@link UmlText}), {@link #RULES} (constraint
 * checks, {@link UmlChecks}) and the layouts of the sequence ({@link #SEQUENCE}, {@link
 * UmlSequence}), activity ({@link #ACTIVITY}, swimlanes, {@link ActivityLayout}), state machine
 * ({@link #REGIONS}, {@link RegionLayout}), communication ({@link #COMMUNICATION}, {@link
 * CommunicationLayout}) and timing ({@link #TIMING}, {@link TimingLayout}) diagrams.
 */
public final class UmlProfile {
  public static final ProfileId ID = new ProfileId("org.architect.uml");
  public static final Version VERSION = Version.parse("1.1.0");
  public static final CapabilityRef TEXT = new CapabilityRef("org.architect.uml.text", 1);
  public static final CapabilityRef RULES = new CapabilityRef("org.architect.uml.rules", 1);
  public static final CapabilityRef SEQUENCE = new CapabilityRef("org.architect.uml.sequence", 1);
  public static final CapabilityRef ACTIVITY = new CapabilityRef("org.architect.uml.activity", 1);
  public static final CapabilityRef REGIONS = new CapabilityRef("org.architect.uml.regions", 1);
  public static final CapabilityRef COMMUNICATION =
      new CapabilityRef("org.architect.uml.communication", 1);
  public static final CapabilityRef TIMING = new CapabilityRef("org.architect.uml.timing", 1);

  private static final String RESOURCES = "/dev/architect/profile/uml/package/";
  private static final String ARCHIVE =
      "/dev/architect/profile/uml/package" + PackageArchive.EXTENSION;

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/uml/released/";

  private static volatile ProfilePackage bundled;
  private static volatile List<ProfilePackage> released;

  private UmlProfile() {}

  /**
   * The bundled package, read once from this module's resources: the archive the build packs from
   * the package folder (the release JAR ships only the archive), or the folder itself where a
   * development build has not packed it.
   */
  public static ProfilePackage bundledPackage() {
    var p = bundled;
    if (p == null) {
      var origin = ID + "@" + VERSION;
      var archive = optionalResource(ARCHIVE);
      var loaded =
          archive != null
              ? PackageArchive.read(archive, true, origin)
              : ProfilePackage.of(sourceFiles(), true, origin);
      if (loaded.profilePackage() == null || !loaded.problems().isEmpty())
        throw new IllegalStateException("The bundled UML profile is broken: " + loaded.problems());
      bundled = p = loaded.profilePackage();
    }
    return p;
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public static List<ProfilePackage> releasedPackages() {
    var r = released;
    if (r == null) released = r = BundledReleases.load(UmlProfile.class, RELEASED);
    return r;
  }

  /** The files of the package folder by package path; development builds and tests only. */
  static SortedMap<String, byte[]> sourceFiles() {
    var files = new TreeMap<String, byte[]>();
    var manifest = resource(ProfileManifest.FILE);
    files.put(ProfileManifest.FILE, manifest);
    JsonObject json;
    try {
      json = (JsonObject) StrictJson.parse(manifest);
    } catch (dev.architect.model.json.JsonSyntaxException e) {
      throw new IllegalStateException("The bundled UML manifest is not JSON", e);
    }
    var listed = (JsonObject) json.members().get("files");
    for (var group : listed.members().values())
      for (var path : ((JsonArray) group).elements()) {
        var name = ((JsonString) path).value();
        files.put(name, resource(name));
      }
    return files;
  }

  /** {@code base} with the UML capabilities, their implementations and the bundled package. */
  public static Capabilities install(Capabilities base) {
    var installed =
        base.with(TEXT, new UmlText())
            .with(RULES, new UmlChecks())
            .with(SEQUENCE)
            .with(ACTIVITY)
            .with(REGIONS)
            .with(COMMUNICATION)
            .with(TIMING)
            .withBundled(bundledPackage())
            .withFormPresentation(ID, new UmlFormPresentation());
    return BundledReleases.withReleased(installed, bundledPackage(), releasedPackages());
  }

  /** {@code base} with the UML diagram layouts. */
  public static Layouts install(Layouts base) {
    return base.with(SEQUENCE.id(), new SequenceLayout(UmlSequence::new))
        .with(ACTIVITY.id(), new ActivityLayout())
        .with(REGIONS.id(), new RegionLayout())
        .with(COMMUNICATION.id(), new CommunicationLayout())
        .with(TIMING.id(), new TimingLayout());
  }

  private static byte[] resource(String path) {
    var bytes = optionalResource(RESOURCES + path);
    if (bytes == null) throw new IllegalStateException("Missing UML profile file " + path);
    return bytes;
  }

  private static byte[] optionalResource(String name) {
    try (var in = UmlProfile.class.getResourceAsStream(name)) {
      return in == null ? null : in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
