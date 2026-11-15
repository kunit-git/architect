package dev.architect.project;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.testkit.TestProfiles;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Changes to a project never overwrite each other (docs/projects.md). */
class ProjectLockTest {
  @TempDir Path temp;

  @Test
  void aChangeMadeThroughAnOlderViewKeepsChangesMadeMeanwhile() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    // Two views read before either change, like a desktop and a CLI.
    var desktop = Project.open(project.root());
    var cli = Project.open(project.root());
    cli.createModel("Orders", TestProfiles.services());
    desktop.createModel("Search", TestProfiles.services());
    var models = Project.open(project.root()).models();
    assertEquals(2, models.size(), models.toString());
    assertEquals(
        Set.of("models/orders", "models/search"),
        new HashSet<>(models.stream().map(ProjectManifest.ModelEntry::path).toList()));
    // Removing through the old view keeps the other one.
    desktop.removeModel(models.getFirst().id(), null);
    assertEquals(1, Project.open(project.root()).models().size());
  }

  @Test
  void concurrentChangesAreAllKept() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var pool = Executors.newFixedThreadPool(4);
    try {
      var futures = new ArrayList<Future<?>>();
      for (int i = 0; i < 8; i++) {
        var name = "Model " + i;
        futures.add(
            pool.submit(
                () -> {
                  project.createModel(name, TestProfiles.services());
                  return null;
                }));
      }
      for (var f : futures) f.get(60, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
    var opened = Project.open(project.root());
    assertEquals(8, opened.models().size());
    assertEquals(List.of(), opened.diagnostics(), "no folder left unlisted");
  }

  @Test
  void anotherProcessHoldingTheLockIsWaitedForThenReported() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var folder = project.root().resolve(ProjectLock.FOLDER);
    try (var lock = ProjectLock.acquire(project.root())) {
      assertEquals("*\n", Files.readString(folder.resolve(".gitignore")), "ignored by Git");
      // Re-entrant within this process.
      try (var again = ProjectLock.acquire(project.root())) {}
    }
    var saved = ProjectLock.waitMillis;
    ProjectLock.waitMillis = 200;
    // A lock on the file not taken through ProjectLock stands for another process.
    try (var channel =
            FileChannel.open(folder.resolve(ProjectLock.FILE), StandardOpenOption.WRITE);
        var other = channel.lock()) {
      var e =
          assertThrows(
              ProjectException.class,
              () -> project.createModel("Blocked", TestProfiles.services()));
      assertEquals("PROJECT_IN_USE", e.code());
    } finally {
      ProjectLock.waitMillis = saved;
    }
    assertTrue(Project.open(project.root()).models().isEmpty(), "nothing was changed");
    project.createModel("Free", TestProfiles.services());
    assertEquals(1, Project.open(project.root()).models().size());
  }
}
