package dev.architect.project;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Names;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import dev.architect.storage.ModelLayout;
import dev.architect.storage.SafeFiles;
import java.io.IOException;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;

/**
 * A project folder (docs/projects.md): {@value ProjectManifest#FILE}, the models it maintains under
 * {@code models/}, and its profile library under {@code profiles/}, one folder per profile version
 * ({@code profiles/<id>-<version>}). Models still embed the exact profile version they use; the
 * library is where new versions come from. A project is typically one Git repository.
 *
 * <p>Instances are immutable views of the project file as read; operations that change the project
 * return the new view. Each change holds the {@link ProjectLock} and applies to the project file as
 * it is then on disk, so a change made meanwhile by another process (or another view) is kept.
 * Model folders are locked by their own sessions while they are edited.
 */
public final class Project {
  public static final String MODELS = "models";
  public static final String PROFILES = "profiles";

  private final Path root;
  private final ProjectManifest manifest;
  private final List<Diagnostic> diagnostics;

  private Project(Path root, ProjectManifest manifest, List<Diagnostic> diagnostics) {
    this.root = root;
    this.manifest = manifest;
    this.diagnostics = List.copyOf(diagnostics);
  }

  /** The project whose {@code models/} folder holds {@code modelFolder}, if any. */
  public static Optional<Path> rootOf(Path modelFolder) {
    var abs = modelFolder.toAbsolutePath().normalize();
    var models = abs.getParent();
    if (models == null
        || models.getFileName() == null
        || !models.getFileName().toString().equals(MODELS)) return Optional.empty();
    var root = models.getParent();
    return root != null && isProject(root) ? Optional.of(root) : Optional.empty();
  }

  /**
   * The profile library of the project holding {@code modelFolder}, as a repository list for the
   * upgrade APIs; empty for a model outside a project.
   */
  public static List<Path> libraryFor(Path modelFolder) {
    return rootOf(modelFolder)
        .map(r -> r.resolve(PROFILES))
        .filter(Files::isDirectory)
        .map(List::of)
        .orElse(List.of());
  }

  /** True if {@code dir} holds a project file. */
  public static boolean isProject(Path dir) {
    return Files.isRegularFile(dir.resolve(ProjectManifest.FILE), LinkOption.NOFOLLOW_LINKS);
  }

  /** Creates an empty project in an absent or empty folder. */
  public static Project create(Path dir, String name) throws IOException {
    dir = dir.toAbsolutePath().normalize();
    if (Files.exists(dir)) {
      try (var children = Files.list(dir)) {
        if (children.anyMatch(p -> !p.getFileName().toString().equals(".git")))
          throw new ProjectException("NOT_EMPTY", dir + " is not empty");
      }
    }
    Files.createDirectories(dir);
    SafeFiles.directories(dir, dir.resolve(MODELS));
    SafeFiles.directories(dir, dir.resolve(PROFILES));
    var manifest = ProjectManifest.create(name);
    write(dir, manifest);
    return open(dir);
  }

  /**
   * Reads a project and checks it against its folders: a listed model that is missing ({@code
   * MISSING_MODEL}, error) or holds another model ({@code MODEL_ID_MISMATCH}, error), and a model
   * folder that is not listed ({@code UNLISTED_MODEL}, warning, for example after an interrupted
   * import).
   *
   * @throws ProjectException when there is no readable project file
   */
  public static Project open(Path dir) throws IOException {
    dir = dir.toAbsolutePath().normalize();
    var file = dir.resolve(ProjectManifest.FILE);
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
      throw new ProjectException("NOT_A_PROJECT", dir + " is not an Architect project folder");
    var manifest = ProjectManifest.read(Files.readAllBytes(file));
    var problems = new ArrayList<Diagnostic>();
    var listed = new HashSet<String>();
    for (var m : manifest.models()) {
      listed.add(m.path());
      var folder = dir.resolve(m.path());
      var id = modelId(folder);
      if (id.isEmpty())
        problems.add(
            Diagnostic.error(
                "MISSING_MODEL", m.path(), "No model folder for listed model " + m.id()));
      else if (!id.get().equals(m.id()))
        problems.add(
            Diagnostic.error(
                "MODEL_ID_MISMATCH",
                m.path(),
                "The folder holds model " + id.get() + ", the project lists " + m.id()));
    }
    var models = dir.resolve(MODELS);
    if (Files.isDirectory(models))
      try (var children = Files.list(models)) {
        for (var child : children.sorted().toList()) {
          var path = MODELS + "/" + child.getFileName();
          if (Files.isDirectory(child) && !listed.contains(path) && modelId(child).isPresent())
            problems.add(
                Diagnostic.warning(
                    "UNLISTED_MODEL", path, "A model folder the project does not list"));
        }
      }
    return new Project(dir, manifest, problems);
  }

  public Path root() {
    return root;
  }

  public ProjectManifest manifest() {
    return manifest;
  }

  public String name() {
    return manifest.name();
  }

  public List<Diagnostic> diagnostics() {
    return diagnostics;
  }

  public List<ModelEntry> models() {
    return manifest.models();
  }

  public Path folder(ModelEntry entry) {
    return root.resolve(entry.path());
  }

  /** The model listed with this ID. */
  public Optional<ModelEntry> model(UUID id) {
    return manifest.model(id);
  }

  /** The model a folder inside the project belongs to, if it is listed. */
  public Optional<ModelEntry> modelAt(Path folder) {
    var abs = folder.toAbsolutePath().normalize();
    return manifest.models().stream().filter(m -> folder(m).equals(abs)).findFirst();
  }

  /**
   * A model by model ID, folder path ({@code models/shop}), folder name ({@code shop}) or model
   * name; empty when none or several match.
   */
  public Optional<ModelEntry> find(String key) {
    var matches = new LinkedHashSet<ModelEntry>();
    for (var m : manifest.models())
      if (m.id().toString().equals(key)
          || m.path().equals(key)
          || m.path().equals(MODELS + "/" + key)) matches.add(m);
    if (matches.isEmpty()) for (var m : manifest.models()) if (key.equals(name(m))) matches.add(m);
    return matches.size() == 1 ? Optional.of(matches.iterator().next()) : Optional.empty();
  }

  /**
   * The model's name: the root item's stored name, read from its {@linkplain GenericReader#summary
   * summary} (the manifest and the root record, no profile compiled); its folder name when that
   * cannot be read or is blank. The stored name is the root's name for bundled profiles and their
   * extensions, which declare no other name or label property on a root.
   */
  public String name(ModelEntry entry) {
    return GenericReader.summary(folder(entry))
        .map(GenericReader.Summary::name)
        .filter(n -> !n.isBlank())
        .orElseGet(() -> folderName(entry));
  }

  /** The model's folder name, {@code shop} for {@code models/shop}. */
  public static String folderName(ModelEntry entry) {
    return entry.path().substring(MODELS.length() + 1);
  }

  // ---- profile library ------------------------------------------------------------------------

  public Path profilesFolder() {
    return root.resolve(PROFILES);
  }

  /** The profile library: every package folder under {@code profiles/}, with read problems. */
  public Repository.Scan profiles() {
    var dir = profilesFolder();
    if (!Files.isDirectory(dir)) return Repository.scan(List.of());
    return Repository.scan(List.of(dir));
  }

  /** The library folder as a list for APIs that take profile repositories. */
  public List<Path> repositories() {
    return Files.isDirectory(profilesFolder()) ? List.of(profilesFolder()) : List.of();
  }

  /**
   * Adds a profile package to the library as {@code profiles/<id>-<version>}; a version already
   * there with the same content is kept, with different content refused ({@code
   * PROFILE_VERSION_CONFLICT}: a released version never changes, so raise its version). A bundled
   * package is never copied.
   *
   * @return true if it was added
   */
  public boolean addProfile(ProfilePackage p) throws IOException {
    if (p.bundled()) return false;
    try (var lock = ProjectLock.acquire(root)) {
      return addProfileLocked(p);
    }
  }

  private boolean addProfileLocked(ProfilePackage p) throws IOException {
    var existing = profiles().repository().find(p.id(), p.version());
    if (existing.isPresent()) {
      if (existing.get().digest().equals(p.digest())) return false;
      throw new ProjectException(
          "PROFILE_VERSION_CONFLICT",
          "The project already has "
              + p.key()
              + " with different content ("
              + existing.get().digest()
              + "); a profile version never changes, so give this one a new packageVersion");
    }
    var target = profilesFolder().resolve(p.id().value() + "-" + p.version());
    if (Files.exists(target))
      throw new ProjectException(
          "PROFILE_FOLDER_EXISTS", target + " exists but does not hold " + p.key());
    var staging =
        Files.createTempDirectory(SafeFiles.directories(root, profilesFolder()), ".adding-");
    try {
      for (var path : p.paths()) {
        var file = staging.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, p.bytes(path).orElseThrow());
      }
      Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException | RuntimeException e) {
      deleteTree(staging);
      throw e;
    }
    return true;
  }

  /** Reads, validates and adds the profile package in {@code dir} to the library. */
  public ProfilePackage addProfile(Path dir, Capabilities capabilities) throws IOException {
    var loaded = Profiles.load(dir, repositories(), capabilities);
    if (!loaded.ok())
      throw new ProjectException(
          "INVALID_PROFILE",
          "The profile has errors: "
              + loaded.problems().stream()
                  .filter(Diagnostic::isError)
                  .map(Diagnostic::toString)
                  .toList());
    addProfile(loaded.profilePackage());
    return loaded.profilePackage();
  }

  /**
   * A draft of the next version of the library's {@code id} at {@code version} (null: the newest),
   * for {@link #publishProfile}. A {@code NOT_IN_LIBRARY} error if the library has no such version.
   */
  public ProfileDraft draftProfile(ProfileId id, Version version) {
    var versions = profiles().repository().versions(id);
    var base =
        version == null
            ? versions.stream().reduce((a, b) -> b)
            : versions.stream().filter(p -> p.version().equals(version)).findFirst();
    if (base.isEmpty())
      throw new ProjectException(
          "NOT_IN_LIBRARY",
          "The profile library has no "
              + id
              + (version == null ? "" : "@" + version)
              + "; add it with 'project add-profile'");
    try {
      return ProfileDraft.of(base.get());
    } catch (ProfileEditException e) {
      throw new ProjectException(e.code(), e.getMessage());
    }
  }

  /** Checks {@code draft} against the library and the bundled profiles. */
  public ProfileDraft.Checked checkProfile(ProfileDraft draft, Capabilities capabilities) {
    return draft.check(profiles().repository(), capabilities);
  }

  /**
   * Checks {@code draft} and adds it to the library as a new version; models then move to it by an
   * ordinary profile upgrade. An {@code INVALID_PROFILE} error lists the problems of a draft that
   * does not check.
   */
  public ProfileDraft.Checked publishProfile(ProfileDraft draft, Capabilities capabilities)
      throws IOException {
    try (var lock = ProjectLock.acquire(root)) {
      var checked = checkProfile(draft, capabilities);
      if (!checked.ok())
        throw new ProjectException(
            "INVALID_PROFILE",
            "The edited profile has errors: "
                + checked.problems().stream()
                    .filter(Diagnostic::isError)
                    .map(Diagnostic::toString)
                    .toList());
      addProfile(checked.compiled().profilePackage());
      return checked;
    }
  }

  // ---- models ---------------------------------------------------------------------------------

  /** The outcome of an import: the new entry and the profile versions added to the library. */
  public record Imported(Project project, ModelEntry model, List<String> addedProfiles) {}

  /**
   * Copies a model folder into the project as {@code models/<slug of its name>}, registers it, and
   * adds the custom profile versions it embeds to the library. Refused when the project already has
   * the model ({@code DUPLICATE_MODEL}), the model cannot be read ({@code MODEL_UNREADABLE}), or a
   * profile version clashes with the library ({@code PROFILE_VERSION_CONFLICT}). The source folder
   * is not changed.
   */
  public Imported importModel(Path source, Capabilities capabilities) throws IOException {
    try (var lock = ProjectLock.acquire(root)) {
      return open(root).importLocked(source, capabilities);
    }
  }

  private Imported importLocked(Path source, Capabilities capabilities) throws IOException {
    source = source.toAbsolutePath().normalize();
    if (source.startsWith(root.resolve(MODELS)))
      throw new ProjectException("ALREADY_IN_PROJECT", source + " is already inside the project");
    var load = GenericReader.load(source, capabilities);
    if (load.snapshot() == null)
      throw new ProjectException(
          "MODEL_UNREADABLE",
          "Cannot import "
              + source
              + ": "
              + load.diagnostics().stream()
                  .filter(Diagnostic::isError)
                  .limit(3)
                  .map(Diagnostic::toString)
                  .toList()
              + " (a model of an unreleased development profile: run 'profile upgrade' first)");
    var snapshot = load.snapshot();
    if (manifest.model(snapshot.modelId()).isPresent())
      throw new ProjectException(
          "DUPLICATE_MODEL",
          "The project already has model "
              + snapshot.modelId()
              + " ("
              + manifest.model(snapshot.modelId()).get().path()
              + ")");
    var library = profiles().repository();
    for (var p : snapshot.environment().packages()) {
      if (p.bundled()) continue;
      var existing = library.find(p.id(), p.version());
      if (existing.isPresent() && !existing.get().digest().equals(p.digest()))
        throw new ProjectException(
            "PROFILE_VERSION_CONFLICT",
            "The model uses "
                + p.key()
                + " but the project has a different "
                + p.key()
                + "; give one of them a new packageVersion");
    }
    var path = freePath(Names.name(snapshot, snapshot.modelId()));
    var target = root.resolve(path);
    SafeFiles.directories(root, target.getParent());
    SafeFiles.check(root, target);
    copyModel(source, target);
    var added = new ArrayList<String>();
    try {
      for (var p : snapshot.environment().packages()) if (addProfile(p)) added.add(p.key());
    } catch (IOException | RuntimeException e) {
      deleteTree(target);
      throw e;
    }
    var entry = new ModelEntry(snapshot.modelId(), path);
    var next = manifest.with(entry);
    write(root, next);
    return new Imported(open(root), entry, added);
  }

  /**
   * Creates a new model of {@code environment} in the project and registers it; a custom profile
   * not yet in the library is added to it.
   */
  public Imported createModel(String name, ProfileEnvironment environment) throws IOException {
    try (var lock = ProjectLock.acquire(root)) {
      return open(root).createLocked(name, environment);
    }
  }

  private Imported createLocked(String name, ProfileEnvironment environment) throws IOException {
    var library = profiles().repository();
    for (var p : environment.packages()) {
      if (p.bundled()) continue;
      var existing = library.find(p.id(), p.version());
      if (existing.isPresent() && !existing.get().digest().equals(p.digest()))
        throw new ProjectException(
            "PROFILE_VERSION_CONFLICT",
            "The project has a different " + p.key() + "; give the profile a new packageVersion");
    }
    var path = freePath(name);
    var target = root.resolve(path);
    SafeFiles.directories(root, target.getParent());
    SafeFiles.check(root, target);
    var snapshot = Snapshot.create(UUID.randomUUID(), name, environment);
    try (var store = GenericStore.create(target, snapshot)) {}
    var added = new ArrayList<String>();
    for (var p : environment.packages()) if (addProfile(p)) added.add(p.key());
    var entry = new ModelEntry(snapshot.modelId(), path);
    write(root, manifest.with(entry));
    return new Imported(open(root), entry, added);
  }

  /** Lists an unlisted model folder (found by {@link #open} as {@code UNLISTED_MODEL}). */
  public Project register(String path) throws IOException {
    try (var lock = ProjectLock.acquire(root)) {
      return open(root).registerLocked(path);
    }
  }

  private Project registerLocked(String path) throws IOException {
    var id =
        modelId(root.resolve(path))
            .orElseThrow(() -> new ProjectException("MISSING_MODEL", "No model in " + path));
    if (manifest.model(id).isPresent())
      throw new ProjectException("DUPLICATE_MODEL", "The project already lists model " + id);
    write(root, manifest.with(new ModelEntry(id, path)));
    return open(root);
  }

  /**
   * Removes a model from the project: its entry and its folder, which is deleted, or moved to
   * {@code moveTo} (a new folder outside the project, without its local state). A model open for
   * editing is refused ({@code MODEL_IN_USE}). References to it from other models are not checked
   * here ({@link ProjectReferences#dependents}); they become {@code UNRESOLVED_MODEL_REFERENCE}
   * warnings. Profile versions stay in the library.
   */
  public Project removeModel(UUID id, Path moveTo) throws IOException {
    try (var lock = ProjectLock.acquire(root)) {
      return open(root).removeLocked(id, moveTo);
    }
  }

  private Project removeLocked(UUID id, Path moveTo) throws IOException {
    var entry =
        manifest
            .model(id)
            .orElseThrow(() -> new ProjectException("NOT_FOUND", "The project has no model " + id));
    var folder = folder(entry);
    // Moved and then deleted: never through a link to a folder outside the project.
    SafeFiles.check(root, folder);
    if (moveTo != null) {
      moveTo = moveTo.toAbsolutePath().normalize();
      if (moveTo.startsWith(root))
        throw new ProjectException(
            "INVALID_TARGET", "Move the model outside the project, not to " + moveTo);
      if (Files.exists(moveTo))
        throw new ProjectException("INVALID_TARGET", moveTo + " already exists");
    }
    Path staging = null;
    if (Files.isDirectory(folder)) {
      try (var lock = dev.architect.storage.ModelLock.acquire(folder)) {
        // Free: nobody edits the model now. Release before renaming (Windows keeps open files).
      } catch (dev.architect.storage.ModelLockedException e) {
        throw new ProjectException("MODEL_IN_USE", e.getMessage());
      }
      staging = folder.resolveSibling(".removing-" + folder.getFileName());
      Files.move(folder, staging, StandardCopyOption.ATOMIC_MOVE);
    }
    try {
      write(root, manifest.without(id));
    } catch (IOException | RuntimeException e) {
      if (staging != null) Files.move(staging, folder, StandardCopyOption.ATOMIC_MOVE);
      throw e;
    }
    if (staging != null) {
      if (moveTo != null) {
        Files.createDirectories(moveTo.getParent());
        copyModel(staging, moveTo);
      }
      deleteTree(staging);
    }
    return open(root);
  }

  // ---- helpers --------------------------------------------------------------------------------

  /** {@code models/<slug>}, with a numeric suffix when the folder is taken. */
  String freePath(String name) {
    var slug =
        Normalizer.normalize(name, Normalizer.Form.NFKD)
            .replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
    if (slug.isEmpty()) slug = "model";
    if (slug.length() > 56) slug = slug.substring(0, 56).replaceAll("-+$", "");
    var taken = new HashSet<String>();
    for (var m : manifest.models()) taken.add(m.path());
    var candidate = MODELS + "/" + slug;
    for (int i = 2; taken.contains(candidate) || Files.exists(root.resolve(candidate)); i++)
      candidate = MODELS + "/" + slug + "-" + i;
    return candidate;
  }

  /** The model ID in a folder's manifest, without loading the model. */
  static Optional<UUID> modelId(Path folder) {
    var file = folder.resolve(ModelLayout.MANIFEST);
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
    try {
      var json = dev.architect.model.json.StrictJson.parse(Files.readAllBytes(file));
      if (json instanceof dev.architect.model.json.JsonValue.JsonObject o
          && o.members().get("modelId") instanceof dev.architect.model.json.JsonValue.JsonString s)
        return Optional.of(UUID.fromString(s.value()));
    } catch (IOException | RuntimeException | dev.architect.model.json.JsonSyntaxException e) {
      // Not a readable model manifest.
    }
    return Optional.empty();
  }

  /** Copies a model's files, without its local state ({@code .architect-local}) or Git data. */
  private static void copyModel(Path source, Path target) throws IOException {
    var staging = Files.createTempDirectory(target.getParent(), ".importing-");
    try {
      try (var walk = Files.walk(source)) {
        for (var p : walk.sorted().toList()) {
          var rel = source.relativize(p);
          if (rel.toString().isEmpty()) continue;
          var first = rel.getName(0).toString();
          if (first.equals(ModelLayout.LOCAL) || first.equals(".git")) continue;
          if (Files.isSymbolicLink(p))
            throw new ProjectException("UNSAFE_PATH", "Symbolic link in the model: " + rel);
          var to = staging.resolve(rel.toString());
          if (Files.isDirectory(p)) Files.createDirectories(to);
          else Files.copy(p, to);
        }
      }
      Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException | RuntimeException e) {
      deleteTree(staging);
      throw e;
    }
  }

  /** Replaces the project file atomically, never through a link planted in the folder. */
  private static void write(Path dir, ProjectManifest manifest) throws IOException {
    SafeFiles.replace(dir, dir.resolve(ProjectManifest.FILE), manifest.bytes());
  }

  private static void deleteTree(Path dir) throws IOException {
    if (!Files.exists(dir)) return;
    try (var walk = Files.walk(dir)) {
      for (var p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
    }
  }

  @Override
  public String toString() {
    return manifest.name() + " (" + root + ")";
  }
}
