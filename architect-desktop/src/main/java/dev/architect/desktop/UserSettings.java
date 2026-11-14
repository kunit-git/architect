package dev.architect.desktop;

import java.awt.Rectangle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Per-user desktop preferences: appearance, recent model locations, window bounds and split
 * positions. They are stored in a properties file in the user's configuration directory, never in
 * model files, so they stay out of Git. A missing or unreadable file yields defaults; a failed
 * write is reported to the caller and never affects a model.
 *
 * <p>Location: {@code architect.config.dir} system property if set; otherwise {@code
 * %APPDATA%\Architect} on Windows, {@code ~/Library/Application Support/Architect} on macOS and
 * {@code $XDG_CONFIG_HOME/architect} (default {@code ~/.config/architect}) elsewhere.
 */
public final class UserSettings {
  public static final int MAX_RECENT = 10;
  static final String FILE = "desktop.properties";

  private final Path file;
  private final Properties values = new Properties();

  private UserSettings(Path file) {
    this.file = file;
  }

  /** Loads the settings stored in {@code directory}, or defaults. */
  public static UserSettings load(Path directory) {
    var settings = new UserSettings(directory.resolve(FILE));
    try (var in = Files.newBufferedReader(settings.file, StandardCharsets.UTF_8)) {
      settings.values.load(in);
    } catch (IOException | IllegalArgumentException e) {
      // Absent or unreadable: start from defaults; the next save replaces the file.
      settings.values.clear();
    }
    return settings;
  }

  /** Settings that are never stored (tests and windows opened without a settings folder). */
  public static UserSettings inMemory() {
    return new UserSettings(null);
  }

  /** The platform configuration directory described in the class comment. */
  public static Path defaultDirectory() {
    var override = System.getProperty("architect.config.dir");
    if (override != null && !override.isBlank()) return Path.of(override);
    var home = Path.of(System.getProperty("user.home"));
    var os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (os.startsWith("windows")) {
      var appData = System.getenv("APPDATA");
      return (appData == null ? home.resolve("AppData").resolve("Roaming") : Path.of(appData))
          .resolve("Architect");
    }
    if (os.startsWith("mac"))
      return home.resolve("Library").resolve("Application Support").resolve("Architect");
    var xdg = System.getenv("XDG_CONFIG_HOME");
    return (xdg == null || xdg.isBlank() ? home.resolve(".config") : Path.of(xdg))
        .resolve("architect");
  }

  public Path file() {
    return file;
  }

  /** The selected Swing look and feel, or the portable default. */
  public synchronized String lookAndFeel() {
    return values.getProperty(
        "appearance.lookAndFeel", javax.swing.UIManager.getCrossPlatformLookAndFeelClassName());
  }

  public synchronized void setLookAndFeel(String className) {
    values.setProperty("appearance.lookAndFeel", Objects.requireNonNull(className));
  }

  /** Most recently used model directories first, without duplicates. */
  public synchronized List<Path> recentModels() {
    return recent("recent.");
  }

  /** Most recently used project directories first, without duplicates. */
  public synchronized List<Path> recentProjects() {
    return recent("recentProject.");
  }

  /** Moves {@code model} to the front of the recent models. */
  public synchronized void addRecent(Path model) {
    add("recent.", model);
  }

  /** Moves {@code project} to the front of the recent projects. */
  public synchronized void addRecentProject(Path project) {
    add("recentProject.", project);
  }

  /** Removes {@code path} from both recent lists. */
  public synchronized void removeRecent(Path path) {
    var absolute = path.toAbsolutePath().normalize();
    for (var prefix : List.of("recent.", "recentProject.")) {
      var list = new ArrayList<>(recent(prefix));
      list.remove(absolute);
      set(prefix, list);
    }
  }

  private List<Path> recent(String prefix) {
    var result = new ArrayList<Path>();
    for (int i = 0; i < MAX_RECENT; i++) {
      var value = values.getProperty(prefix + i);
      if (value == null) break;
      try {
        result.add(Path.of(value));
      } catch (InvalidPathException ignored) {
        // Written on another platform; skip.
      }
    }
    return List.copyOf(result);
  }

  private void add(String prefix, Path path) {
    var absolute = path.toAbsolutePath().normalize();
    var list = new ArrayList<>(recent(prefix));
    list.remove(absolute);
    list.addFirst(absolute);
    set(prefix, list);
  }

  private void set(String prefix, List<Path> list) {
    for (int i = 0; i < MAX_RECENT; i++) values.remove(prefix + i);
    for (int i = 0; i < Math.min(MAX_RECENT, list.size()); i++)
      values.setProperty(prefix + i, list.get(i).toString());
  }

  /** The saved window bounds, if valid. */
  public synchronized Optional<Rectangle> windowBounds() {
    try {
      var parts = values.getProperty("window.bounds", "").split(",");
      if (parts.length != 4) return Optional.empty();
      var r =
          new Rectangle(
              Integer.parseInt(parts[0]),
              Integer.parseInt(parts[1]),
              Integer.parseInt(parts[2]),
              Integer.parseInt(parts[3]));
      return r.width >= 200 && r.height >= 150 ? Optional.of(r) : Optional.empty();
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

  public synchronized void setWindowBounds(Rectangle r) {
    values.setProperty("window.bounds", r.x + "," + r.y + "," + r.width + "," + r.height);
  }

  public synchronized boolean windowMaximized() {
    return Boolean.parseBoolean(values.getProperty("window.maximized"));
  }

  public synchronized void setWindowMaximized(boolean maximized) {
    values.setProperty("window.maximized", Boolean.toString(maximized));
  }

  /** An integer preference such as a split-pane divider location. */
  public synchronized OptionalInt integer(String key) {
    try {
      var value = values.getProperty(key);
      return value == null ? OptionalInt.empty() : OptionalInt.of(Integer.parseInt(value));
    } catch (NumberFormatException e) {
      return OptionalInt.empty();
    }
  }

  public synchronized void setInteger(String key, int value) {
    values.setProperty(key, Integer.toString(value));
  }

  /** Writes the settings atomically (temporary file, then rename). */
  public synchronized void save() throws IOException {
    if (file == null) return;
    Files.createDirectories(file.getParent());
    var temp = Files.createTempFile(file.getParent(), FILE, ".tmp");
    try {
      // Sorted, without the timestamp comment Properties.store adds, so the file is stable.
      var text = new StringBuilder();
      for (var key : new TreeSet<>(values.stringPropertyNames())) {
        var single = new Properties();
        single.setProperty(key, values.getProperty(key));
        var line = new StringWriter();
        single.store(line, null);
        line.toString()
            .lines()
            .filter(l -> !l.startsWith("#"))
            .forEach(l -> text.append(l).append('\n'));
      }
      Files.writeString(temp, text, StandardCharsets.UTF_8);
      try {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}
