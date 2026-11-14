package dev.architect.desktop;

import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.interchange.Formats;
import dev.architect.interchange.uml.UmlXmi;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import java.nio.file.Path;
import java.util.*;

/** Desktop windows on UML-profile models for tests, with what the CLI installs. */
final class UmlWindows {
  private UmlWindows() {}

  static ProfileRuntime runtime() {
    Formats.install(List.of(UmlXmi.INSTANCE));
    return new ProfileRuntime(
        UmlSamples.capabilities(), Map.of(), UmlProfile.install(Layouts.standard()));
  }

  /** A window without a file watcher (tests trigger external changes explicitly). */
  static ProfileModelPanel panel(Dialogs dialogs, UserSettings settings) {
    var panel = new ProfileModelPanel(new ProfileModelWorkspace(runtime(), -1), dialogs, settings);
    // These tests edit model folders directly; project behaviour has its own tests.
    panel.projectsOnly = false;
    return panel;
  }

  static ProfileModelPanel panel(Dialogs dialogs) {
    return panel(dialogs, UserSettings.inMemory());
  }

  static Path shop(Path dir) {
    return UmlSamples.write(dir, UmlSamples.shop());
  }

  static Path orders(Path dir) {
    return UmlSamples.write(dir, UmlSamples.orders());
  }

  static String name(Snapshot s, UUID id) {
    return s.item(id).orElseThrow().get("name").orElse(null) instanceof Value.Text t
        ? t.value()
        : "";
  }

  /** The tree's selected item or diagram, or null. */
  static UUID selected(ProfileModelPanel panel) {
    var row = panel.tree().selectedRow();
    return row == null ? null : row.id();
  }
}
