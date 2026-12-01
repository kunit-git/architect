package dev.architect.application;

import dev.architect.commands.generic.Session;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.Snapshot;
import dev.architect.project.Project;
import dev.architect.project.ProjectManifest.ModelEntry;
import dev.architect.project.SavedModelSource;
import dev.architect.storage.GenericReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The single source of "model M as saved" for one set of {@link OpenModels} (a desktop window or an
 * MCP project host), shared by every open model's view of the others:
 *
 * <ul>
 *   <li>an open model is its session's {@linkplain Session#savedSnapshot saved snapshot}, from
 *       memory, so a save, reload or recovery is seen at once and nothing is read;
 *   <li>a model that is not open is read from its folder once and kept with a fingerprint of its
 *       files (path, size and modification time, from one directory walk). {@link #refresh} reads
 *       it again when the files changed outside (a checkout, another tool).
 * </ul>
 *
 * <p>Thread-safe: validation threads and the MCP server read it while the window edits.
 */
public final class SavedModels implements SavedModelSource {
  private final Supplier<Project> project;
  private final Function<UUID, Optional<Session>> sessions;
  private final Capabilities capabilities;

  /** A model that is not open, as read from its folder; empty when it cannot be read. */
  private record Disk(byte[] fingerprint, Optional<Snapshot> snapshot) {}

  private final Map<UUID, Disk> disk = new ConcurrentHashMap<>();

  /** Told which models {@link #refresh} found changed on disk; set by {@link OpenModels}. */
  private volatile java.util.function.Consumer<Set<UUID>> changed = ids -> {};

  SavedModels(
      Supplier<Project> project,
      Function<UUID, Optional<Session>> sessions,
      Capabilities capabilities) {
    this.project = Objects.requireNonNull(project);
    this.sessions = Objects.requireNonNull(sessions);
    this.capabilities = Objects.requireNonNull(capabilities);
  }

  @Override
  public Project project() {
    return project.get();
  }

  @Override
  public Optional<Snapshot> saved(ModelEntry model) {
    var open = sessions.apply(model.id());
    if (open.isPresent()) return Optional.of(open.get().savedSnapshot());
    var known = disk.get(model.id());
    if (known != null) return known.snapshot();
    synchronized (this) {
      known = disk.get(model.id());
      if (known != null) return known.snapshot();
      var folder = project().folder(model);
      // The fingerprint is taken first: a change during the read makes the next refresh read again.
      var read = new Disk(fingerprint(folder), load(folder));
      disk.put(model.id(), read);
      return read.snapshot();
    }
  }

  @Override
  public Optional<Snapshot> inMemory(ModelEntry model) {
    var open = sessions.apply(model.id());
    if (open.isPresent()) return Optional.of(open.get().savedSnapshot());
    var known = disk.get(model.id());
    return known == null ? Optional.empty() : known.snapshot();
  }

  /**
   * Drops what was read of models that are open now, no longer listed, or whose files changed since
   * they were read, and tells the {@link OpenModels} which models changed on disk, so the open
   * models that depend on them are validated again. Costs one directory walk per model read from
   * disk; nothing when every model is open.
   */
  @Override
  public void refresh() {
    var current = project();
    var stale = new TreeSet<UUID>();
    for (var e : List.copyOf(disk.entrySet())) {
      var id = e.getKey();
      var entry = current.model(id);
      if (entry.isEmpty() || sessions.apply(id).isPresent()) {
        disk.remove(id);
        continue;
      }
      if (!Arrays.equals(e.getValue().fingerprint(), fingerprint(current.folder(entry.get())))
          && disk.remove(id, e.getValue())) stale.add(id);
    }
    if (!stale.isEmpty()) changed.accept(Collections.unmodifiableSet(stale));
  }

  /**
   * The open models in their sessions' current state, unsaved edits included; a model that is not
   * open as saved, from this source.
   */
  @Override
  public SavedModelSource current() {
    var saved = this;
    return new SavedModelSource() {
      @Override
      public Project project() {
        return saved.project();
      }

      @Override
      public Optional<Snapshot> saved(ModelEntry model) {
        var open = sessions.apply(model.id());
        return open.isPresent() ? Optional.of(open.get().state().snapshot()) : saved.saved(model);
      }

      @Override
      public Optional<Snapshot> inMemory(ModelEntry model) {
        var open = sessions.apply(model.id());
        return open.isPresent()
            ? Optional.of(open.get().state().snapshot())
            : saved.inMemory(model);
      }

      @Override
      public void refresh() {
        saved.refresh();
      }

      @Override
      public SavedModelSource current() {
        return this;
      }
    };
  }

  void onChanged(java.util.function.Consumer<Set<UUID>> listener) {
    changed = Objects.requireNonNull(listener);
  }

  /** Forgets what was read of {@code model}'s folder: it is open now, or was written. */
  void forget(UUID model) {
    disk.remove(model);
  }

  /** How many models are held as read from their folders, for tests. */
  int readFromDisk() {
    return disk.size();
  }

  private Optional<Snapshot> load(Path folder) {
    return Optional.ofNullable(GenericReader.load(folder, capabilities).snapshot());
  }

  /**
   * A digest of every file's relative path, size and modification time under {@code folder}, in
   * path order; the attributes come with the directory listing, so no file is opened.
   */
  static byte[] fingerprint(Path folder) {
    var entries = new TreeMap<String, String>();
    try {
      Files.walkFileTree(
          folder,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
              entries.put(
                  folder.relativize(file).toString(),
                  attrs.size() + " " + attrs.lastModifiedTime().toMillis());
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
              entries.put(folder.relativize(file).toString(), "unreadable");
              return FileVisitResult.CONTINUE;
            }
          });
    } catch (IOException e) {
      entries.put("", "unreadable");
    }
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      entries.forEach(
          (path, attributes) -> {
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(attributes.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
          });
      return digest.digest();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
