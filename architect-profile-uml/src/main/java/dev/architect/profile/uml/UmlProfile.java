package dev.architect.profile.uml;

import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.SequenceLayout;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.profiles.BundledProfile;
import dev.architect.profiles.BundledReleases;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileManifest.CapabilityRef;
import dev.architect.profiles.ProfilePackage;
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
  public static final Version VERSION = Version.parse("1.2.0");
  public static final CapabilityRef TEXT = new CapabilityRef("org.architect.uml.text", 1);
  public static final CapabilityRef RULES = new CapabilityRef("org.architect.uml.rules", 1);
  public static final CapabilityRef SEQUENCE = new CapabilityRef("org.architect.uml.sequence", 1);
  public static final CapabilityRef ACTIVITY = new CapabilityRef("org.architect.uml.activity", 1);
  public static final CapabilityRef REGIONS = new CapabilityRef("org.architect.uml.regions", 1);
  public static final CapabilityRef COMMUNICATION =
      new CapabilityRef("org.architect.uml.communication", 1);
  public static final CapabilityRef TIMING = new CapabilityRef("org.architect.uml.timing", 1);

  /** The resource folder of the frozen released versions ({@link BundledReleases}). */
  public static final String RELEASED = "/dev/architect/profile/uml/released/";

  private UmlProfile() {}

  /** The bundled package and its released versions, read once from this module's resources. */
  public static final BundledProfile PACKAGE =
      new BundledProfile(
          UmlProfile.class, ID, VERSION, "UML", "/dev/architect/profile/uml/package/", RELEASED);

  /** The bundled package; the release JAR ships it as an archive. */
  public static ProfilePackage bundledPackage() {
    return PACKAGE.bundledPackage();
  }

  /** The released versions Architect keeps, so models pinned to any of them still open. */
  public static List<ProfilePackage> releasedPackages() {
    return PACKAGE.releasedPackages();
  }

  /** The files of the package folder by package path; development builds and tests only. */
  static SortedMap<String, byte[]> sourceFiles() {
    return PACKAGE.sourceFiles();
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
}
