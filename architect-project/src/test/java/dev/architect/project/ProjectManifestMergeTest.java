package dev.architect.project;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.project.ProjectManifest.ModelEntry;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Three-way merges of the project file by model, as after two branches each changed it. */
class ProjectManifestMergeTest {
  final ProjectManifest base =
      ProjectManifest.create("Shop").with(new ModelEntry(id(1), "models/orders"));

  static UUID id(int n) {
    return UUID.fromString("00000000-0000-4000-8000-%012d".formatted(n));
  }

  static ProjectManifest merge(ProjectManifest b, ProjectManifest o, ProjectManifest t) {
    return ProjectManifest.merge(b == null ? null : b.bytes(), o.bytes(), t.bytes());
  }

  static ProjectManifest renamed(ProjectManifest m, String name) {
    return new ProjectManifest(m.formatVersion(), m.id(), name, m.models());
  }

  @Test
  void modelsAddedOnBothSidesAreKept() {
    var ours = base.with(new ModelEntry(id(2), "models/billing"));
    var theirs = base.with(new ModelEntry(id(3), "models/shipping"));
    var merged = merge(base, ours, theirs);
    assertEquals(
        List.of("models/billing", "models/orders", "models/shipping"),
        merged.models().stream().map(ModelEntry::path).toList());
    assertEquals(base.id(), merged.id());
  }

  @Test
  void removalsMovesAndRenamesFromOneSideApply() {
    var start = base.with(new ModelEntry(id(2), "models/billing"));
    var ours = renamed(start.without(id(2)), "Webshop");
    var theirs =
        start
            .without(id(1))
            .with(new ModelEntry(id(1), "models/ordering"))
            .with(new ModelEntry(id(3), "models/shipping"));
    var merged = merge(start, ours, theirs);
    assertEquals("Webshop", merged.name());
    assertEquals(
        List.of(new ModelEntry(id(1), "models/ordering"), new ModelEntry(id(3), "models/shipping")),
        merged.models());
  }

  @Test
  void competingChangesAreConflicts() {
    var e =
        assertThrows(
            ProjectException.class, () -> merge(base, renamed(base, "A"), renamed(base, "B")));
    assertEquals("PROJECT_MERGE_CONFLICT", e.code());
    assertTrue(e.getMessage().contains("renamed the project"), e.getMessage());

    var moved = base.without(id(1)).with(new ModelEntry(id(1), "models/ordering"));
    e = assertThrows(ProjectException.class, () -> merge(base, moved, base.without(id(1))));
    assertTrue(e.getMessage().contains("theirs removed it"), e.getMessage());

    var ours = base.with(new ModelEntry(id(2), "models/billing"));
    var theirs = base.with(new ModelEntry(id(3), "models/billing"));
    e = assertThrows(ProjectException.class, () -> merge(base, ours, theirs));
    assertTrue(e.getMessage().contains("models/billing"), e.getMessage());
  }

  @Test
  void bothSidesAddingTheFileMergeWithoutABase() {
    var ours = base.with(new ModelEntry(id(2), "models/billing"));
    assertEquals(2, merge(null, ours, base).models().size());
    var other = ProjectManifest.create("Shop");
    var e = assertThrows(ProjectException.class, () -> merge(null, base, other));
    assertTrue(e.getMessage().contains("different projects"), e.getMessage());
  }
}
