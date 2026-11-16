package dev.architect.interchange.sysml;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profiles.Library;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;
import java.util.regex.Pattern;

/**
 * What the SysML and KerML XMI writer and reader share (ADR 0018, phase 7): namespaces, the
 * reference properties Architect folds into a feature or type and the relationship metaclasses they
 * stand for, and the containment roles that membership metaclasses imply.
 */
final class SysmlXmi {
  private SysmlXmi() {}

  static final String XMI_NS = "http://www.omg.org/spec/XMI/20131001";
  static final String SYSML_NS = "https://www.omg.org/spec/SysML/20250201";
  static final String KERML_NS = "https://www.omg.org/spec/KerML/20250201";

  /** Earlier XMI namespaces, read on a best-effort basis. */
  static final Set<String> OTHER_XMI_NS =
      Set.of("http://www.omg.org/spec/XMI/20161101", "http://www.omg.org/XMI");

  /** The extender of Architect's own {@code xmi:Extension}. */
  static final String EXTENDER = "Architect";

  /** The namespace of the IDs of the elements a write synthesizes (memberships, relationships). */
  static final UUID SYNTHESIZED = UUID.fromString("0b5e7c8a-3f61-4c55-9a0e-61726368786d");

  static UUID synthesized(UUID owner, String what) {
    return StableIds.v5(SYNTHESIZED, owner + "/" + what);
  }

  /**
   * A reference property folded into a feature or type: the relationship metaclass it stands for,
   * the attribute naming the target, and the attribute naming the element itself (null when
   * derived).
   */
  record Folded(String key, String metaclass, String target, String self) {}

  static final List<Folded> FOLDED =
      List.of(
          new Folded("types", "FeatureTyping", "type", "typedFeature"),
          new Folded("subsets", "Subsetting", "subsettedFeature", "subsettingFeature"),
          new Folded("redefines", "Redefinition", "redefinedFeature", "redefiningFeature"),
          new Folded("references", "ReferenceSubsetting", "referencedFeature", null),
          new Folded("crosses", "CrossSubsetting", "crossedFeature", null),
          new Folded("chains", "FeatureChaining", "chainingFeature", null),
          new Folded("inverseOf", "FeatureInverting", "invertingFeature", "featureInverted"),
          new Folded("featuredBy", "TypeFeaturing", "featuringType", "featureOfType"),
          new Folded("conjugates", "Conjugation", "originalType", "conjugatedType"),
          new Folded("disjointFrom", "Disjoining", "disjoiningType", "typeDisjoined"),
          new Folded("unions", "Unioning", "unioningType", null),
          new Folded("intersects", "Intersecting", "intersectingType", null),
          new Folded("differences", "Differencing", "differencingType", null),
          new Folded("about", "Annotation", "annotatedElement", null));

  static Optional<Folded> folded(String key) {
    return FOLDED.stream().filter(f -> f.key().equals(key)).findFirst();
  }

  static Optional<Folded> foldedByMetaclass(String metaclass) {
    return FOLDED.stream().filter(f -> f.metaclass().equals(metaclass)).findFirst();
  }

  /** The attributes of a specialization's two ends, by metaclass: specific, then general. */
  static final Map<String, List<String>> SPECIALIZATION_ENDS =
      Map.of(
          "Specialization", List.of("specific", "general"),
          "Subclassification", List.of("subclassifier", "superclassifier"),
          "Subsetting", List.of("subsettingFeature", "subsettedFeature"),
          "Redefinition", List.of("redefiningFeature", "redefinedFeature"),
          "ReferenceSubsetting", List.of("referencingFeature", "referencedFeature"),
          "CrossSubsetting", List.of("crossingFeature", "crossedFeature"),
          "FeatureTyping", List.of("typedFeature", "type"));

  /** A role and the membership metaclass, with its {@code kind}, that implies it. */
  record RoleMembership(String role, String metaclass, String kind) {}

  static final List<RoleMembership> ROLES =
      List.of(
          new RoleMembership("subject", "SubjectMembership", null),
          new RoleMembership("actors", "ActorMembership", null),
          new RoleMembership("stakeholders", "StakeholderMembership", null),
          new RoleMembership("objective", "ObjectiveMembership", null),
          new RoleMembership("assumptions", "RequirementConstraintMembership", "assumption"),
          new RoleMembership(
              "requiredConstraints", "RequirementConstraintMembership", "requirement"),
          new RoleMembership("framedConcerns", "FramedConcernMembership", "requirement"),
          new RoleMembership("entryAction", "StateSubactionMembership", "entry"),
          new RoleMembership("doAction", "StateSubactionMembership", "do"),
          new RoleMembership("exitAction", "StateSubactionMembership", "exit"),
          new RoleMembership("trigger", "TransitionFeatureMembership", "trigger"),
          new RoleMembership("guard", "TransitionFeatureMembership", "guard"),
          new RoleMembership("effect", "TransitionFeatureMembership", "effect"),
          new RoleMembership("variants", "VariantMembership", null),
          new RoleMembership("enumeratedValues", "VariantMembership", null),
          new RoleMembership("payloadParameter", "ParameterMembership", null));

  static Optional<RoleMembership> roleMembership(String role) {
    return ROLES.stream().filter(r -> r.role().equals(role)).findFirst();
  }

  static StereotypeId kerml(String name) {
    return new StereotypeId(KermlProfile.NS, name);
  }

  /**
   * The metaclass items of {@code stereotype} are written as: the most specific of the stereotype
   * and its ancestors that is a concrete metaclass; null if none is.
   */
  static String metaclass(ProfileEnvironment env, StereotypeId stereotype) {
    for (var s : env.linearization(stereotype))
      if (Metamodel.INSTANCE.isConcrete(s.name())) return s.name();
    return null;
  }

  private static final Pattern GENERATED =
      Pattern.compile(
          "^(.*) (\\d+\\.\\d+\\.\\d+), generated from (KerML|SysML)-[0-9.]+/([^ /]+\\.kpar)\\b.*",
          Pattern.DOTALL);

  /** A standard library's published archive: its URL and version; empty for other libraries. */
  record Published(String resource, String version, String file) {}

  static Optional<Published> published(Library library) {
    var m = GENERATED.matcher(Objects.toString(library.description(), ""));
    if (!m.matches()) return Optional.empty();
    return Optional.of(
        new Published(
            "https://www.omg.org/spec/" + m.group(3) + "/20250201/" + m.group(4),
            m.group(2),
            m.group(4)));
  }
}
