package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Package imports and package merges through the command engine (ADR 0008 §7). */
class PackageCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(13), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  UUID create(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return editor
        .execute(new CreateElement(null, kind, owner, properties, null))
        .created()
        .getFirst();
  }

  @Test
  void importsAndMergesAreOwnedByTheirSourceAndTargetPackages() {
    var importId =
        create(ElementKind.PACKAGE_IMPORT, REQUIREMENTS, Map.of("importedPackageId", DOMAIN));
    assertEquals(
        new PackageImport(importId, REQUIREMENTS, DOMAIN, Visibility.PUBLIC, "", Extensions.NONE),
        snapshot().elements().get(importId));
    var access =
        create(
            ElementKind.PACKAGE_IMPORT,
            MODEL,
            Map.of("importedPackageId", INTERFACES, "visibility", Visibility.PRIVATE));
    assertEquals(
        Visibility.PRIVATE, ((PackageImport) snapshot().elements().get(access)).visibility());
    var mergeId =
        create(ElementKind.PACKAGE_MERGE, REQUIREMENTS, Map.of("mergedPackageId", DOMAIN));
    assertEquals(
        new PackageMerge(mergeId, REQUIREMENTS, DOMAIN, "", Extensions.NONE),
        snapshot().elements().get(mergeId));

    // Only packages are imported or merged, only packages and the model import or merge.
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null,
                ElementKind.PACKAGE_IMPORT,
                DOMAIN,
                Map.of("importedPackageId", ORDER),
                null)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null, ElementKind.PACKAGE_MERGE, DOMAIN, Map.of("mergedPackageId", MODEL), null)));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            new CreateElement(
                null,
                ElementKind.PACKAGE_IMPORT,
                SHOP,
                Map.of("importedPackageId", DOMAIN),
                null)));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(new CreateElement(null, ElementKind.PACKAGE_MERGE, DOMAIN, Map.of(), null)));
    // Imports and merges have no name.
    assertEquals(
        "UNKNOWN_PROPERTY",
        rejection(
            new CreateElement(
                null,
                ElementKind.PACKAGE_MERGE,
                DOMAIN,
                Map.of("mergedPackageId", INTERFACES, "name", "x"),
                null)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void anImportIsPublicOrPrivate() {
    for (var visibility : List.of(Visibility.PROTECTED, Visibility.PACKAGE))
      assertEquals(
          "INVALID_VALUE",
          rejection(new SetProperty(COMPONENTS_IMPORT_INTERFACES, "visibility", visibility)));
    assertEquals(
        "INVALID_VALUE",
        rejection(
            new CreateElement(
                null,
                ElementKind.PACKAGE_IMPORT,
                REQUIREMENTS,
                Map.of("importedPackageId", DOMAIN, "visibility", Visibility.PROTECTED),
                null)));
    editor.execute(new SetProperty(COMPONENTS_IMPORT_INTERFACES, "visibility", Visibility.PRIVATE));
    assertEquals(
        Set.of(COMPONENTS_IMPORT_INTERFACES),
        editor.pendingChanges().elements().keySet(),
        "only the import changes");
    editor.undo();
    assertEquals(
        ShopModel.snapshot().elements().get(COMPONENTS_IMPORT_INTERFACES),
        snapshot().elements().get(COMPONENTS_IMPORT_INTERFACES));
  }

  @Test
  void changingTheSourceMovesTheImportAndChangingTheTargetRetargetsIt() {
    editor.execute(new ChangeEnd(INTERFACES_IMPORT_DOMAIN, ChangeEnd.End.SOURCE, REQUIREMENTS));
    assertEquals(REQUIREMENTS, snapshot().elements().get(INTERFACES_IMPORT_DOMAIN).ownerId());
    assertTrue(
        snapshot().edges().values().stream()
            .noneMatch(e -> e.elementId().equals(INTERFACES_IMPORT_DOMAIN)),
        "the edge from Interfaces no longer shows the import");
    var merge = create(ElementKind.PACKAGE_MERGE, REQUIREMENTS, Map.of("mergedPackageId", DOMAIN));
    editor.execute(new ChangeEnd(merge, ChangeEnd.End.TARGET, INTERFACES));
    assertEquals(INTERFACES, ((PackageMerge) snapshot().elements().get(merge)).mergedPackageId());
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new ChangeEnd(merge, ChangeEnd.End.TARGET, ORDER)));
    assertEquals(
        "INVALID_OWNER_KIND", rejection(new ChangeEnd(merge, ChangeEnd.End.SOURCE, ORDER)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void deletingEitherPackageDeletesItsImportsAndMerges() {
    var merge = create(ElementKind.PACKAGE_MERGE, REQUIREMENTS, Map.of("mergedPackageId", DOMAIN));
    var impact = editor.previewDelete(List.of(DOMAIN));
    assertTrue(
        impact
            .elements()
            .containsAll(Set.of(INTERFACES_IMPORT_DOMAIN, COMPONENTS_ACCESS_DOMAIN, merge)));
    assertFalse(impact.elements().contains(COMPONENTS_IMPORT_INTERFACES));
    assertFalse(impact.elements().contains(INTERFACES), "the importer survives");
    editor.execute(Delete.of(DOMAIN));
    assertTrue(
        snapshot().edges().values().stream()
            .noneMatch(
                e ->
                    e.elementId().equals(INTERFACES_IMPORT_DOMAIN)
                        || e.elementId().equals(COMPONENTS_ACCESS_DOMAIN)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();

    // Deleting the importer deletes the imports it owns as children.
    editor.execute(Delete.of(COMPONENTS));
    assertFalse(snapshot().elements().containsKey(COMPONENTS_IMPORT_INTERFACES));
    assertTrue(snapshot().elements().containsKey(INTERFACES_IMPORT_DOMAIN));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingAPackageCopiesItsImportsAndKeepsTheirExternalTargets() {
    var copyId = UUID.randomUUID();
    editor.execute(new Duplicate(INTERFACES, MODEL, copyId));
    var copied =
        snapshot().elements().values().stream()
            .filter(e -> e instanceof PackageImport && e.ownerId().equals(copyId))
            .map(PackageImport.class::cast)
            .toList();
    assertEquals(1, copied.size());
    assertEquals(DOMAIN, copied.getFirst().importedPackageId(), "the target is outside the copy");
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void anImportSavesAsOneFileAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    UUID created;
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      created =
          session
              .execute(
                  new CreateElement(
                      null,
                      ElementKind.PACKAGE_IMPORT,
                      REQUIREMENTS,
                      Map.of("importedPackageId", COMPONENTS, "visibility", Visibility.PRIVATE),
                      null))
              .created()
              .getFirst();
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(1, changed.size(), changed.toString());
    }
    var reloaded = ModelReader.load(dir);
    assertEquals(List.of(), reloaded.diagnostics());
    assertEquals(
        new PackageImport(
            created, REQUIREMENTS, COMPONENTS, Visibility.PRIVATE, "", Extensions.NONE),
        reloaded.snapshot().elements().get(created));
  }
}
