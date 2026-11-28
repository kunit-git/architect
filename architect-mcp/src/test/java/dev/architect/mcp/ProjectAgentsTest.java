package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A project's agent settings are the user's (ADR 0020): kept in their settings folder for the
 * project's folder and ID, never in the project. A file an earlier version left in the project is
 * only read, to be offered for import.
 */
class ProjectAgentsTest {
  @TempDir Path temp;

  static final String HASH = "a".repeat(64);
  static final UUID ID = UUID.fromString("5b0f6c1e-0000-4000-8000-000000000001");

  static ProjectAgents sample() {
    return ProjectAgents.NONE
        .withPort(41234)
        .withEnabled(true)
        .withClient(
            new ProjectAgents.Client(
                "0a1b2c3d",
                "Claude",
                AccessMode.READ_WRITE,
                false,
                HASH,
                Instant.parse("2026-11-17T10:00:00Z")));
  }

  Path project(String name) throws IOException {
    return Files.createDirectories(temp.resolve(name));
  }

  @Test
  void settingsRoundTripInTheUsersSettingsAndNeverInTheProject() throws IOException {
    var settings = temp.resolve("config");
    var store = AgentStore.at(settings);
    var project = project("p");
    assertEquals(java.util.Optional.empty(), store.find(project));

    store.save(new AgentStore.Entry(project, ID, sample()));
    var found = AgentStore.at(settings).find(project).orElseThrow();
    assertEquals(sample(), found.agents());
    assertEquals(ID, found.projectId());
    assertEquals(project.toRealPath(), found.root());
    assertFalse(Files.exists(project.resolve(".architect-local")), "nothing in the project");
    try (var files = Files.list(settings.resolve(AgentStore.FOLDER))) {
      assertEquals(1, files.count(), "one file per project");
    }

    // Another folder, even with the same project ID (a copy or clone), has no settings.
    assertTrue(store.find(project("copy")).isEmpty());
    assertEquals(List.of(found), store.entries());

    var removed = sample().replacing("0a1b2c3d", null);
    assertTrue(removed.clients().isEmpty());
    assertEquals(41234, removed.port());
    store.delete(project);
    assertTrue(store.find(project).isEmpty());
  }

  @Test
  void aFolderReachedThroughALinkHasTheSameSettings() throws IOException {
    var store = AgentStore.at(temp.resolve("config"));
    var project = project("p");
    var alias = Files.createSymbolicLink(temp.resolve("alias"), project);
    store.save(new AgentStore.Entry(alias, ID, sample()));
    assertEquals(sample(), store.find(project).orElseThrow().agents());
  }

  @Test
  void aRecordCopiedUnderAnotherFoldersNameDoesNotApply() throws IOException {
    var settings = temp.resolve("config");
    var store = AgentStore.at(settings);
    var mine = project("mine");
    var other = project("other");
    store.save(new AgentStore.Entry(mine, ID, sample()));
    store.save(new AgentStore.Entry(other, ID, ProjectAgents.NONE));
    var folder = settings.resolve(AgentStore.FOLDER);
    try (var files = Files.list(folder)) {
      var list = files.sorted().toList();
      var mineFile = list.stream().filter(f -> read(f).contains("mine")).findFirst().orElseThrow();
      var otherFile = list.stream().filter(f -> f != mineFile).findFirst().orElseThrow();
      Files.copy(mineFile, otherFile, StandardCopyOption.REPLACE_EXISTING);
    }
    assertTrue(store.find(other).isEmpty());
  }

  static String read(Path file) {
    try {
      return Files.readString(file);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @Test
  void settingsAnEarlierVersionLeftInTheProjectAreOnlyRead() throws IOException {
    var project = project("p");
    assertTrue(ProjectAgents.legacy(project).isEmpty());
    var local = Files.createDirectories(project.resolve(".architect-local"));
    Files.writeString(
        local.resolve(ProjectAgents.FILE),
        """
        {"formatVersion": 1, "port": 41234, "enabled": true, "clients": [{"id": "0a1b2c3d",
         "name": "Claude", "mode": "read-write", "active": false, "credentialSha256": "%s",
         "added": "2026-11-17T10:00:00Z"}]}
        """
            .formatted(HASH));
    assertEquals(sample(), ProjectAgents.legacy(project).orElseThrow());
    ProjectAgents.deleteLegacy(project);
    assertTrue(ProjectAgents.legacy(project).isEmpty());

    // A linked local folder is neither read nor deleted through.
    var elsewhere = Files.createDirectories(temp.resolve("elsewhere"));
    Files.writeString(elsewhere.resolve(ProjectAgents.FILE), "{}");
    var linked = project("linked");
    Files.createSymbolicLink(linked.resolve(".architect-local"), elsewhere);
    assertThrows(IOException.class, () -> ProjectAgents.legacy(linked));
    assertThrows(IOException.class, () -> ProjectAgents.deleteLegacy(linked));
    assertTrue(Files.exists(elsewhere.resolve(ProjectAgents.FILE)));
  }

  @Test
  void invalidSettingsAreRefused() throws IOException {
    assertThrows(IllegalArgumentException.class, () -> ProjectAgents.NONE.withPort(80));
    var client =
        new ProjectAgents.Client("1", "A", AccessMode.READ_ONLY, true, HASH, Instant.EPOCH);
    assertThrows(
        IllegalArgumentException.class, () -> new ProjectAgents(0, false, List.of(client, client)));
    var project = project("p");
    Files.createDirectories(project.resolve(".architect-local"));
    Files.writeString(ProjectAgents.legacyFile(project), "{\"formatVersion\": 2}");
    assertThrows(IOException.class, () -> ProjectAgents.legacy(project));

    var settings = temp.resolve("config");
    var store = AgentStore.at(settings);
    store.save(new AgentStore.Entry(project, ID, sample()));
    try (var files = Files.list(settings.resolve(AgentStore.FOLDER))) {
      Files.writeString(files.findFirst().orElseThrow(), "{\"formatVersion\": 1}");
    }
    assertThrows(IOException.class, () -> store.find(project));
    assertEquals(List.of(), store.entries(), "an unreadable record is skipped in the listing");
  }
}
