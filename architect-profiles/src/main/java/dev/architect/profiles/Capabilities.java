package dev.architect.profiles;

import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.ProfileManifest.CapabilityRef;
import java.util.*;

/**
 * What this Architect installs for profiles: the capabilities, reviewed Java services that profiles
 * reference by stable ID and contract version (ADR 0014 §1), with the services behind them, and the
 * bundled profile packages that ship with it. Profiles cannot add capabilities; a profile that
 * requires one that is not installed, or not in that version, does not compile.
 *
 * <p>Services are registered by {@link ServiceKey}: capability ID, version and contract type
 * ({@link ConstraintCheck}, {@link Derivation}, {@link EditPolicy}, {@link TextNotation}, {@link
 * LayoutService}, or any other interface a language and its clients agree on). One capability may
 * register several contracts (KerML's semantics is a derivation and an edit policy). A capability
 * may be installed with no service of a kind; a constraint or derived property naming it then
 * reports that it is unavailable. Form presentations (by profile) and record migrations are
 * installed beside them; profiles do not reference those, the form and the upgrade find them.
 * Everything is added through one {@link Builder} (FIX_ARCH.md A2); a language contributes its part
 * through a {@link LanguageModule}.
 *
 * <p>Only bundled packages may use the reserved {@code org.architect} namespace. A model's copy of
 * a reserved package is accepted when its digest is that of a bundled package, so a model pins the
 * exact bundled content it was created with and nothing else can claim that namespace.
 */
public final class Capabilities {
  /** The key of a registered service. */
  public record ServiceKey(String capabilityId, int version, Class<?> contract) {
    public ServiceKey {
      Objects.requireNonNull(capabilityId);
      Objects.requireNonNull(contract);
    }

    public static ServiceKey of(CapabilityRef ref, Class<?> contract) {
      return new ServiceKey(ref.id(), ref.version(), contract);
    }
  }

  private final SortedMap<String, SortedSet<Integer>> installed;
  private final Map<ServiceKey, Object> services;
  private final List<ProfilePackage> bundled;
  private final Map<ProfileId, FormPresentation> formPresentations;
  private final List<RecordMigration> migrations;

  private Capabilities(Builder b) {
    var copy = new TreeMap<String, SortedSet<Integer>>();
    b.installed.forEach((k, v) -> copy.put(k, Collections.unmodifiableSortedSet(new TreeSet<>(v))));
    this.installed = Collections.unmodifiableSortedMap(copy);
    this.services = Collections.unmodifiableMap(new LinkedHashMap<>(b.services));
    this.bundled = List.copyOf(b.bundled);
    this.formPresentations = Map.copyOf(b.formPresentations);
    this.migrations = List.copyOf(b.migrations);
  }

  public static Builder builder() {
    return new Builder();
  }

  /** A builder starting from these capabilities. */
  public Builder toBuilder() {
    var b = new Builder();
    installed.forEach((k, v) -> b.installed.put(k, new TreeSet<>(v)));
    b.services.putAll(services);
    b.bundled.addAll(bundled);
    b.formPresentations.putAll(formPresentations);
    b.migrations.addAll(migrations);
    return b;
  }

  public static Capabilities none() {
    return builder().build();
  }

  /** Capabilities installed without services, for tests of the compiler. */
  public static Capabilities of(CapabilityRef... refs) {
    var b = builder();
    for (var r : refs) b.install(r);
    return b.build();
  }

  /**
   * Accumulates capabilities, services, bundled packages, form presentations and migrations, and
   * checks them once in {@link #build}: a service registered twice under one key, two migrations
   * claiming one upgrade and a non-bundled package are rejected.
   */
  public static final class Builder {
    private final SortedMap<String, SortedSet<Integer>> installed = new TreeMap<>();
    private final Map<ServiceKey, Object> services = new LinkedHashMap<>();
    private final List<ProfilePackage> bundled = new ArrayList<>();
    private final Map<ProfileId, FormPresentation> formPresentations = new HashMap<>();
    private final List<RecordMigration> migrations = new ArrayList<>();

    private Builder() {}

    /** Installs {@code ref} without a service (a layout-free or marker capability). */
    public Builder install(CapabilityRef ref) {
      installed.computeIfAbsent(ref.id(), k -> new TreeSet<>()).add(ref.version());
      return this;
    }

    /**
     * Installs {@code ref} and registers {@code service} as its implementation of {@code contract}.
     *
     * @throws IllegalArgumentException if {@code service} does not implement {@code contract}, or a
     *     service is already registered for this capability, version and contract
     */
    public <T> Builder register(CapabilityRef ref, Class<T> contract, T service) {
      var key = ServiceKey.of(ref, contract);
      if (!contract.isInstance(Objects.requireNonNull(service)))
        throw new IllegalArgumentException(
            service.getClass().getName() + " does not implement " + contract.getName());
      if (services.containsKey(key))
        throw new IllegalArgumentException(
            "Two services registered for "
                + ref.id()
                + "/"
                + ref.version()
                + " as "
                + contract.getSimpleName());
      install(ref);
      services.put(key, service);
      return this;
    }

    /**
     * Registers {@code service} in place of the one registered for this capability, version and
     * contract, if any: a language built on another replaces its base's service (SysML's text
     * notation stands in for KerML's). Use it only for that; {@link #register} catches mistakes.
     */
    public <T> Builder replace(CapabilityRef ref, Class<T> contract, T service) {
      services.remove(ServiceKey.of(ref, contract));
      return register(ref, contract, service);
    }

    public Builder bundled(ProfilePackage p) {
      if (!p.bundled()) throw new IllegalArgumentException(p.key() + " is not a bundled package");
      if (bundled.stream().noneMatch(q -> q.digest().equals(p.digest()))) bundled.add(p);
      return this;
    }

    /** Presentation guidance does not alter pinned profile bytes or model semantics. */
    public Builder formPresentation(ProfileId profile, FormPresentation presentation) {
      formPresentations.put(profile, Objects.requireNonNull(presentation));
      return this;
    }

    /** Installing the same migration again changes nothing. */
    public Builder migration(RecordMigration migration) {
      if (!migrations.contains(Objects.requireNonNull(migration))) migrations.add(migration);
      return this;
    }

    /** Lets {@code module} contribute its capabilities, services and packages. */
    public Builder add(LanguageModule module) {
      module.contribute(this);
      return this;
    }

    /** True if this builder already holds the bundled package with {@code digest}. */
    public boolean hasBundled(String digest) {
      return bundled.stream().anyMatch(p -> p.digest().equals(digest));
    }

    public Capabilities build() {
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
      return new Capabilities(this);
    }
  }

  // ---------------------------------------------------------------- reading

  /** Installed capability versions by capability ID. */
  public SortedMap<String, SortedSet<Integer>> installed() {
    return installed;
  }

  public List<ProfilePackage> bundled() {
    return bundled;
  }

  public Map<ProfileId, FormPresentation> formPresentations() {
    return formPresentations;
  }

  public List<RecordMigration> migrations() {
    return migrations;
  }

  /** Every registered service by key, in registration order. */
  public Map<ServiceKey, Object> services() {
    return services;
  }

  /** The service registered for {@code ref} as {@code contract}. */
  public <T> Optional<T> find(CapabilityRef ref, Class<T> contract) {
    return Optional.ofNullable(services.get(ServiceKey.of(ref, contract))).map(contract::cast);
  }

  /**
   * The services of {@code contract} by capability ID. When several versions of one capability
   * register it, the highest wins; an environment resolves the version its closure pins instead
   * ({@link ProfileEnvironment#service}).
   */
  public <T> Map<String, T> services(Class<T> contract) {
    var best = new HashMap<String, Integer>();
    var out = new HashMap<String, T>();
    for (var e : services.entrySet()) {
      var k = e.getKey();
      if (k.contract() != contract) continue;
      var prior = best.get(k.capabilityId());
      if (prior != null && prior > k.version()) continue;
      best.put(k.capabilityId(), k.version());
      out.put(k.capabilityId(), contract.cast(e.getValue()));
    }
    return Map.copyOf(out);
  }

  public Map<String, ConstraintCheck> checks() {
    return services(ConstraintCheck.class);
  }

  public Map<String, Derivation> derivations() {
    return services(Derivation.class);
  }

  public Map<String, EditPolicy> editPolicies() {
    return services(EditPolicy.class);
  }

  public Map<String, TextNotation> textNotations() {
    return services(TextNotation.class);
  }

  /** The bundled packages as a repository. */
  public Repository bundledRepository() {
    return Repository.of(bundled);
  }

  /** True if {@code digest} is that of a bundled package. */
  public boolean isBundled(String digest) {
    return bundled.stream().anyMatch(p -> p.digest().equals(digest));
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

  public boolean supports(CapabilityRef ref) {
    return installed.getOrDefault(ref.id(), Collections.emptySortedSet()).contains(ref.version());
  }

  // ---------------------------------------------------------------- conveniences

  /** These capabilities and {@code ref}. */
  public Capabilities with(CapabilityRef ref) {
    return toBuilder().install(ref).build();
  }

  public Capabilities with(CapabilityRef ref, ConstraintCheck check) {
    return toBuilder().register(ref, ConstraintCheck.class, check).build();
  }

  public Capabilities with(CapabilityRef ref, Derivation derivation) {
    return toBuilder().register(ref, Derivation.class, derivation).build();
  }

  public Capabilities with(CapabilityRef ref, EditPolicy policy) {
    return toBuilder().register(ref, EditPolicy.class, policy).build();
  }

  public Capabilities with(CapabilityRef ref, TextNotation notation) {
    return toBuilder().register(ref, TextNotation.class, notation).build();
  }

  /** These capabilities and {@code p}, a package bundled with Architect, available offline. */
  public Capabilities withBundled(ProfilePackage p) {
    return toBuilder().bundled(p).build();
  }

  public Capabilities withFormPresentation(ProfileId profile, FormPresentation presentation) {
    return toBuilder().formPresentation(profile, presentation).build();
  }

  public Capabilities withMigration(RecordMigration migration) {
    return toBuilder().migration(migration).build();
  }

  /** These capabilities with {@code module}'s contribution. */
  public Capabilities with(LanguageModule module) {
    return toBuilder().add(module).build();
  }

  /**
   * The union of these capabilities and {@code other}'s; a service both register under one key must
   * be the same instance.
   */
  public Capabilities and(Capabilities other) {
    var b = toBuilder();
    other.installed.forEach(
        (k, v) -> {
          for (var version : v) b.install(new CapabilityRef(k, version));
        });
    other.services.forEach(
        (k, v) -> {
          var mine = services.get(k);
          if (mine == v) return;
          @SuppressWarnings("unchecked")
          var contract = (Class<Object>) k.contract();
          b.register(new CapabilityRef(k.capabilityId(), k.version()), contract, v);
        });
    for (var p : other.bundled) b.bundled(p);
    other.formPresentations.forEach(b::formPresentation);
    for (var m : other.migrations) b.migration(m);
    return b.build();
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof Capabilities c
        && installed.equals(c.installed)
        && services.equals(c.services)
        && bundled.equals(c.bundled)
        && formPresentations.equals(c.formPresentations)
        && migrations.equals(c.migrations);
  }

  @Override
  public int hashCode() {
    return Objects.hash(installed, services, bundled, formPresentations, migrations);
  }

  @Override
  public String toString() {
    return "Capabilities" + installed + " with " + services.size() + " service(s)";
  }
}
