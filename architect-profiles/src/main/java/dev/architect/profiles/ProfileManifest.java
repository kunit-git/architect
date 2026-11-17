package dev.architect.profiles;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Version;
import java.util.*;

/**
 * The {@code profile.json} of a package (ADR 0012 §3): identity, versions, licence, dependencies on
 * exact package versions, the root stereotype of models selecting this profile, required
 * capabilities, entry points and the enumerated content files by role. {@code defaultFill} ({@code
 * #rrggbb}, null for the theme default) fills the profile's node presentations that set no fill of
 * their own.
 */
public record ProfileManifest(
    ProfileId id,
    String label,
    Version packageVersion,
    int schemaVersion,
    String baseline,
    String license,
    String description,
    List<Dependency> dependencies,
    StereotypeId rootStereotype,
    List<CapabilityRef> capabilities,
    List<DiagramTypeId> entryDiagrams,
    Files files,
    String defaultFill) {
  /**
   * The newest profile-definition schema version this implementation reads; it reads every version
   * from 1 up to this one (ADR 0019 §1).
   */
  public static final int SCHEMA_VERSION = 2;

  public static final String FILE = "profile.json";

  public ProfileManifest(
      ProfileId id,
      String label,
      Version packageVersion,
      int schemaVersion,
      String baseline,
      String license,
      String description,
      List<Dependency> dependencies,
      StereotypeId rootStereotype,
      List<CapabilityRef> capabilities,
      List<DiagramTypeId> entryDiagrams,
      Files files) {
    this(
        id,
        label,
        packageVersion,
        schemaVersion,
        baseline,
        license,
        description,
        dependencies,
        rootStereotype,
        capabilities,
        entryDiagrams,
        files,
        null);
  }

  public ProfileManifest {
    Objects.requireNonNull(id);
    Objects.requireNonNull(packageVersion);
    dependencies = List.copyOf(dependencies);
    capabilities = List.copyOf(capabilities);
    entryDiagrams = List.copyOf(entryDiagrams);
    Objects.requireNonNull(files);
  }

  public record Dependency(ProfileId id, Version version) {}

  /** A required capability: a stable ID and the contract version the profile was written for. */
  public record CapabilityRef(String id, int version) implements Comparable<CapabilityRef> {
    @Override
    public int compareTo(CapabilityRef other) {
      int c = id.compareTo(other.id);
      return c != 0 ? c : Integer.compare(version, other.version);
    }
  }

  /** Package-relative paths of the content files, by semantic role. */
  public record Files(
      List<String> stereotypes,
      List<String> diagrams,
      List<String> rules,
      List<String> notation,
      List<String> assets,
      List<String> examples,
      List<String> libraries) {
    public Files(
        List<String> stereotypes,
        List<String> diagrams,
        List<String> rules,
        List<String> notation,
        List<String> assets,
        List<String> examples) {
      this(stereotypes, diagrams, rules, notation, assets, examples, List.of());
    }

    public Files {
      stereotypes = List.copyOf(stereotypes);
      diagrams = List.copyOf(diagrams);
      rules = List.copyOf(rules);
      notation = List.copyOf(notation);
      assets = List.copyOf(assets);
      examples = List.copyOf(examples);
      libraries = List.copyOf(libraries);
    }

    public List<String> all() {
      var all = new ArrayList<String>();
      all.addAll(stereotypes);
      all.addAll(diagrams);
      all.addAll(rules);
      all.addAll(notation);
      all.addAll(assets);
      all.addAll(examples);
      all.addAll(libraries);
      return all;
    }
  }

  public String key() {
    return id + "@" + packageVersion;
  }
}
