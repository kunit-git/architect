package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Rectangle;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UserSettingsTest {
  @TempDir Path temp;

  @Test
  void missingOrCorruptFilesYieldDefaults() throws Exception {
    var settings = UserSettings.load(temp.resolve("absent"));
    assertEquals(java.util.List.of(), settings.recentModels());
    assertTrue(settings.windowBounds().isEmpty());
    Files.writeString(temp.resolve(UserSettings.FILE), "window.bounds=a,b\nrecent.0=\\u12");
    var corrupt = UserSettings.load(temp);
    assertTrue(corrupt.windowBounds().isEmpty());
  }

  @Test
  void recentModelsAreMostRecentFirstUniqueAndBounded() throws Exception {
    var settings = UserSettings.load(temp);
    for (int i = 0; i < 12; i++) settings.addRecent(temp.resolve("m" + i));
    settings.addRecent(temp.resolve("m5"));
    var recent = settings.recentModels();
    assertEquals(UserSettings.MAX_RECENT, recent.size());
    assertEquals(temp.resolve("m5").toAbsolutePath(), recent.getFirst());
    assertEquals(temp.resolve("m11").toAbsolutePath(), recent.get(1));
    assertEquals(1, recent.stream().filter(p -> p.endsWith("m5")).count());
    settings.removeRecent(temp.resolve("m5"));
    assertFalse(settings.recentModels().contains(temp.resolve("m5").toAbsolutePath()));
  }

  @Test
  void settingsRoundTripThroughTheirOwnFileOnly() throws Exception {
    var dir = temp.resolve("config ✓");
    var settings = UserSettings.load(dir);
    settings.addRecent(temp.resolve("modèle"));
    settings.setWindowBounds(new Rectangle(10, 20, 800, 600));
    settings.setWindowMaximized(true);
    settings.setInteger("divider.main", 321);
    settings.save();
    settings.save();
    try (var files = Files.list(dir)) {
      assertEquals(java.util.List.of(dir.resolve(UserSettings.FILE)), files.toList());
    }
    var text = Files.readString(dir.resolve(UserSettings.FILE));
    assertFalse(text.contains("#"), "no timestamp comment, so unchanged settings are stable");
    var loaded = UserSettings.load(dir);
    assertEquals(java.util.List.of(temp.resolve("modèle").toAbsolutePath()), loaded.recentModels());
    assertEquals(new Rectangle(10, 20, 800, 600), loaded.windowBounds().orElseThrow());
    assertTrue(loaded.windowMaximized());
    assertEquals(321, loaded.integer("divider.main").getAsInt());
    assertTrue(loaded.integer("missing").isEmpty());
  }

  @Test
  void theDefaultDirectoryIsOutsideModelsAndOverridable() {
    var previous = System.getProperty("architect.config.dir");
    try {
      System.setProperty("architect.config.dir", temp.toString());
      assertEquals(temp, UserSettings.defaultDirectory());
      System.clearProperty("architect.config.dir");
      var dir = UserSettings.defaultDirectory();
      assertTrue(
          dir.startsWith(Path.of(System.getProperty("user.home")))
              || System.getenv("APPDATA") != null
              || System.getenv("XDG_CONFIG_HOME") != null);
      assertTrue(dir.getFileName().toString().equalsIgnoreCase("architect"));
    } finally {
      if (previous == null) System.clearProperty("architect.config.dir");
      else System.setProperty("architect.config.dir", previous);
    }
  }
}
