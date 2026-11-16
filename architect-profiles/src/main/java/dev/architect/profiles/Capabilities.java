package dev.architect.profiles;

import dev.architect.model.generic.ProfileId;
import java.util.*;

/**
 * What this Architect installs for profiles: the capabilities, reviewed Java services that profiles
 * reference by stable ID and contract version (ADR 0014 §1), with the implementations behind them
 * (constraint checks and derived-value services by capability ID), and the bundled profile packages
 * that ship with it. Profiles cannot add capabilities; a profile that requires one that is not
 * installed, or not in that version, does not compile. A capability may be installed without an
 * implementation of one kind (a layout capability has neither); a constraint or derived property
 * naming it then reports that it is unavailable. Record migrations ({@link RecordMigration}) are
 * installed beside them; they are not referenced by profiles but found by the profile upgrade.
 *
 * <p>Only bundled packages may use the reserved {@code org.architect} namespace. A model's copy of
 * a reserved package is accepted when its digest is that of a bundled package, so a model pins the
 * exact bundled content it was created with and nothing else can claim that namespace.
 */
public record Capabilities(
    SortedMap<String, SortedSet<Integer>> installed,
    Map<String, ConstraintCheck> checks,
    Map<String, Derivation> derivations,
    List<ProfilePackage> bundled,
    Map<ProfileId, FormPresentation> formPresentations,
    List<RecordMigration> migrations,
    Map<String, EditPolicy> editPolicies,
    Map<String, TextNotation> textNotations) {
  public Capabilities {
    var copy = new TreeMap<String, SortedSet<Integer>>();
    installed.forEach((k, v) -> copy.put(k, Collections.unmodifiableSortedSet(new TreeSet<>(v))));
    installed = Collections.unmodifiableSortedMap(copy);
    checks = Map.copyOf(checks);
    derivations = Map.copyOf(derivations);
    bundled = List.copyOf(bundled);
    formPresentations = Map.copyOf(formPresentations);
    migrations = List.copyOf(migrations);
    editPolicies = Map.copyOf(editPolicies);
    textNotations = Map.copyOf(textNotations);
    for (int i = 0; i < migrations.size(); i++)
      for (int j = i + 1; j < migrations.size(); j++)
        if (RecordMigration.ambiguous(migrations.get(i), migrations.get(j)))
          throw new IllegalArgumentException(
              "Two record migrations of "
                  + migrations.get(i).profile()
                  + " claim the same upgrade: "
                  + migrations.get(i).from()
                  + " -> "
                  + migrations.get(i).to()
                  + " and "
                  + migrations.get(j).from()
                  + " -> "
                  + migrations.get(j).to());
    for (var p : bundled)
      if (!p.bundled()) throw new IllegalArgumentException(p.key() + " is not a bundled package");
  }

  public Capabilities(
      SortedMap<String, SortedSet<Integer>> installed,
      Map<String, ConstraintCheck> checks,
      Map<String, Derivation> derivations,
      List<ProfilePackage> bundled) {
    this(installed, checks, derivations, bundled, Map.of(), List.of(), Map.of(), Map.of());
  }

  /** Presentation guidance does not alter pinned profile bytes or model semantics. */
  public Capabilities withFormPresentation(ProfileId profile, FormPresentation presentation) {
    var all = new HashMap<>(formPresentations);
    all.put(profile, Objects.requireNonNull(presentation));
    return new Capabilities(
        installed, checks, derivations, bundled, all, migrations, editPolicies, textNotations);
  }

  public Capabilities(
      SortedMap<String, SortedSet<Integer>> installed,
      Map<String, ConstraintCheck> checks,
      Map<String, Derivation> derivations) {
    this(installed, checks, derivations, List.of());
  }

  public Capabilities(SortedMap<String, SortedSet<Integer>> installed) {
    this(installed, Map.of(), Map.of());
  }

  /** These capabilities with {@code p}, a package bundled with Architect, available offline. */
  public Capabilities withBundled(ProfilePackage p) {
    var all = new ArrayList<>(bundled);
    all.add(p);
    return new Capabilities(
        installed,
        checks,
        derivations,
        all,
        formPresentations,
        migrations,
        editPolicies,
        textNotations);
  }

  /** The bundled packages as a repository. */
  public Repository bundledRepository() {
    return Repository.of(bundled);
  }

  /** True if {@code digest} is that of a bundled package. */
  public boolean isBundled(String digest) {
    return bundled.stream().anyMatch(p -> p.digest().equals(digest));
  }

  public static Capabilities none() {
    return new Capabilities(new TreeMap<>());
  }

  public static Capabilities of(ProfileManifest.CapabilityRef... refs) {
    var map = new TreeMap<String, SortedSet<Integer>>();
    for (var r : refs) map.computeIfAbsent(r.id(), k -> new TreeSet<>()).add(r.version());
    return new Capabilities(map);
  }

  /** These capabilities and {@code ref}. */
  public Capabilities with(ProfileManifest.CapabilityRef ref) {
    var map = new TreeMap<>(installed);
    var versions = new TreeSet<>(map.getOrDefault(ref.id(), new TreeSet<>()));
    versions.add(ref.version());
    map.put(ref.id(), versions);
    return new Capabilities(
        map,
        checks,
        derivations,
        bundled,
        formPresentations,
        migrations,
        editPolicies,
        textNotations);
  }

  /** These capabilities and {@code ref}, implemented by {@code check}. */
  public Capabilities with(ProfileManifest.CapabilityRef ref, ConstraintCheck check) {
    var next = with(ref);
    var map = new HashMap<>(checks);
    map.put(ref.id(), Objects.requireNonNull(check));
    return new Capabilities(
        next.installed,
        map,
        derivations,
        bundled,
        formPresentations,
        migrations,
        editPolicies,
        textNotations);
  }

  /** These capabilities and {@code ref}, implemented by {@code derivation}. */
  public Capabilities with(ProfileManifest.CapabilityRef ref, Derivation derivation) {
    var next = with(ref);
    var map = new HashMap<>(derivations);
    map.put(ref.id(), Objects.requireNonNull(derivation));
    return new Capabilities(
        next.installed,
        checks,
        map,
        bundled,
        formPresentations,
        migrations,
        editPolicies,
        textNotations);
  }

  /** These capabilities and {@code ref}, implemented (also) by the edit policy {@code policy}. */
  public Capabilities with(ProfileManifest.CapabilityRef ref, EditPolicy policy) {
    var next = with(ref);
    var map = new HashMap<>(editPolicies);
    map.put(ref.id(), Objects.requireNonNull(policy));
    return new Capabilities(
        next.installed,
        checks,
        derivations,
        bundled,
        formPresentations,
        migrations,
        map,
        textNotations);
  }

  /**
   * These capabilities and {@code ref}, implemented (also) by the text notation {@code notation}.
   */
  public Capabilities with(ProfileManifest.CapabilityRef ref, TextNotation notation) {
    var next = with(ref);
    var map = new HashMap<>(textNotations);
    map.put(ref.id(), Objects.requireNonNull(notation));
    return new Capabilities(
        next.installed,
        checks,
        derivations,
        bundled,
        formPresentations,
        migrations,
        editPolicies,
        map);
  }

  /** The union of these capabilities and {@code other}'s; {@code other}'s implementations win. */
  public Capabilities and(Capabilities other) {
    var map = new TreeMap<String, SortedSet<Integer>>();
    for (var source : List.of(installed, other.installed))
      source.forEach((k, v) -> map.computeIfAbsent(k, x -> new TreeSet<>()).addAll(v));
    var allChecks = new HashMap<>(checks);
    allChecks.putAll(other.checks);
    var allDerivations = new HashMap<>(derivations);
    allDerivations.putAll(other.derivations);
    var packages = new ArrayList<>(bundled);
    for (var p : other.bundled)
      if (packages.stream().noneMatch(q -> q.digest().equals(p.digest()))) packages.add(p);
    var presentations = new HashMap<>(formPresentations);
    presentations.putAll(other.formPresentations);
    var allMigrations = new ArrayList<>(migrations);
    for (var m : other.migrations) if (!allMigrations.contains(m)) allMigrations.add(m);
    var allPolicies = new HashMap<>(editPolicies);
    allPolicies.putAll(other.editPolicies);
    var allNotations = new HashMap<>(textNotations);
    allNotations.putAll(other.textNotations);
    return new Capabilities(
        map,
        allChecks,
        allDerivations,
        packages,
        presentations,
        allMigrations,
        allPolicies,
        allNotations);
  }

  /**
   * These capabilities and {@code migration}, which moves records between versions of a bundled
   * root profile during an upgrade (ADR 0018). Installing the same migration again changes nothing.
   */
  public Capabilities withMigration(RecordMigration migration) {
    if (migrations.contains(Objects.requireNonNull(migration))) return this;
    var all = new ArrayList<>(migrations);
    all.add(migration);
    return new Capabilities(
        installed,
        checks,
        derivations,
        bundled,
        formPresentations,
        all,
        editPolicies,
        textNotations);
  }

  /** The installed migration that moves a model of {@code root} from {@code from} to {@code to}. */
  public Optional<RecordMigration> migration(
      ProfileId root,
      dev.architect.model.generic.Version from,
      dev.architect.model.generic.Version to) {
    return migrations.stream().filter(m -> m.covers(root, from, to)).findFirst();
  }

  public boolean knows(String id) {
    return installed.containsKey(id);
  }

  public boolean supports(ProfileManifest.CapabilityRef ref) {
    return installed.getOrDefault(ref.id(), Collections.emptySortedSet()).contains(ref.version());
  }
}
