package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectAgentsTest {
  @TempDir Path temp;

  static final String HASH = "a".repeat(64);

  @Test
  void aProjectWithoutSettingsHasNoPortAndNoClients() throws IOException {
    assertEquals(ProjectAgents.NONE, ProjectAgents.load(temp));
  }

  @Test
  void settingsRoundTripInTheSelfIgnoringLocalFolder() throws IOException {
    var agents =
        ProjectAgents.NONE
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
    agents.save(temp);
    assertEquals(agents, ProjectAgents.load(temp));
    assertEquals("*\n", Files.readString(temp.resolve(".architect-local/.gitignore")));
    assertFalse(Files.exists(temp.resolve(".architect-local/agents.json.tmp")));

    var removed = agents.replacing("0a1b2c3d", null);
    assertTrue(removed.clients().isEmpty());
    assertEquals(41234, removed.port());
  }

  @Test
  void invalidSettingsAreRefused() throws IOException {
    assertThrows(IllegalArgumentException.class, () -> ProjectAgents.NONE.withPort(80));
    var client =
        new ProjectAgents.Client("1", "A", AccessMode.READ_ONLY, true, HASH, Instant.EPOCH);
    assertThrows(
        IllegalArgumentException.class, () -> new ProjectAgents(0, false, List.of(client, client)));
    Files.createDirectories(temp.resolve(".architect-local"));
    Files.writeString(ProjectAgents.file(temp), "{\"formatVersion\": 2}");
    assertThrows(IOException.class, () -> ProjectAgents.load(temp));
  }

  @Test
  void savingNeverWritesThroughALinkPlantedInTheProject() throws IOException {
    var victim =
        Files.writeString(Files.createDirectories(temp.resolve("home")).resolve("rc"), "x");
    var project = Files.createDirectories(temp.resolve("p"));
    var local = Files.createDirectories(project.resolve(".architect-local"));
    Files.createSymbolicLink(local.resolve("agents.json.tmp"), victim);
    ProjectAgents.NONE.withPort(41234).save(project);
    assertEquals("x", Files.readString(victim));
    assertEquals(41234, ProjectAgents.load(project).port());

    var linked = Files.createDirectories(temp.resolve("linked"));
    Files.createSymbolicLink(linked.resolve(".architect-local"), victim.getParent());
    assertThrows(IOException.class, () -> ProjectAgents.NONE.save(linked));
    assertFalse(Files.exists(victim.getParent().resolve("agents.json")));
    assertFalse(Files.exists(victim.getParent().resolve(".gitignore")));
  }
}
