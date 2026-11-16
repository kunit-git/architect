package dev.architect.interchange.sysml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.interchange.InterchangeException;
import dev.architect.profile.kerml.syntax.Kpar;
import dev.architect.profiles.model.Snapshot;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Project interchange archives (ADR 0018, phase 7): a model exports as one textual file per
 * top-level package with its metadata and the standard libraries it uses as references, and an
 * archive reads back into the same elements.
 */
class KparFormatTest {
  static final String VEHICLES =
      """
      package Vehicles {
          private import ScalarValues::*;
          part def Car {
              attribute mass : Real;
          }
      }
      package Fleet {
          part car : Vehicles::Car;
      }
      """;

  static Snapshot sysmlModel(String text) throws Exception {
    var model = Snapshot.create(UUID.randomUUID(), "Garage", TextFormatTest.sysml());
    var plan =
        TextFormat.SYSML.plan(
            model,
            model.modelId(),
            text.getBytes(StandardCharsets.UTF_8),
            "seed",
            UUID::randomUUID);
    var editor = new Editor(model, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Seed"));
    return editor.state().snapshot();
  }

  static byte[] zip(Map<String, String> entries) throws Exception {
    var out = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(out)) {
      for (var e : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(e.getKey()));
        zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
    }
    return out.toByteArray();
  }

  @Test
  void aModelExportsAFilePerPackageWithItsMetadataAndLibraryUsages() throws Exception {
    var model = sysmlModel(VEHICLES);
    var export = KparFormat.INSTANCE.export(model);
    assertTrue(export.binary());
    assertArrayEquals(
        export.bytes(), KparFormat.INSTANCE.export(model).bytes(), "the export is deterministic");

    var kpar = Kpar.read(export.bytes(), "export");
    assertEquals(List.of(), kpar.problems());
    assertEquals("Garage", kpar.name());
    assertEquals(Set.of("Vehicles.sysml", "Fleet.sysml"), kpar.sources().keySet());
    assertEquals(Map.of("Vehicles", "Vehicles.sysml", "Fleet", "Fleet.sysml"), kpar.index());
    assertTrue(
        kpar.sources().get("Vehicles.sysml").contains("attribute mass : Real;"),
        kpar.sources().get("Vehicles.sysml"));
    assertTrue(
        kpar.usage().stream()
            .anyMatch(
                u ->
                    u.resource()
                            .equals(
                                "https://www.omg.org/spec/KerML/20250201/Data-Type-Library.kpar")
                        && u.versionConstraint().equals("1.0.0")),
        kpar.usage().toString());
  }

  @Test
  void anArchiveReadsBackIntoTheSameElements() throws Exception {
    var model = sysmlModel(VEHICLES);
    var bytes = KparFormat.INSTANCE.export(model).bytes();

    // Into the model it came from: nothing changes.
    var again = KparFormat.INSTANCE.plan(model, model.modelId(), bytes, "a", UUID::randomUUID);
    assertFalse(again.changesModel(), again.records().toString());
    assertEquals(List.of(), again.report());

    // Into an empty model: the same text exports again.
    var empty = Snapshot.create(UUID.randomUUID(), "Garage", model.environment());
    var plan = KparFormat.INSTANCE.plan(empty, empty.modelId(), bytes, "a", UUID::randomUUID);
    assertEquals(List.of(), plan.findings());
    var editor = new Editor(empty, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Import"));
    var copy = Kpar.read(KparFormat.INSTANCE.export(editor.state().snapshot()).bytes(), "copy");
    assertEquals(Kpar.read(bytes, "original").sources(), copy.sources());
  }

  @Test
  void aReplaceDeletesWhatTheArchiveNoLongerHolds() throws Exception {
    var model = sysmlModel(VEHICLES);
    var only =
        zip(
            Map.of(
                ".project.json",
                "{\"name\":\"G\",\"version\":\"1.0.0\"}",
                ".meta.json",
                "{\"index\":{\"Fleet\":\"Fleet.sysml\"},\"created\":\"2025-01-01T00:00:00Z\"}",
                "Fleet.sysml",
                "package Fleet { part car; }"));
    var additive = KparFormat.INSTANCE.plan(model, model.modelId(), only, "b", UUID::randomUUID);
    assertEquals(Set.of(), additive.deletions());
    var replace =
        KparFormat.INSTANCE.plan(model, model.modelId(), only, "b", UUID::randomUUID, true);
    assertEquals(
        1,
        replace.deletions().size(),
        () ->
            "the Vehicles package goes: "
                + replace.deletions().stream().map(id -> model.item(id).orElseThrow()).toList());
  }

  @Test
  void problemsOfTheArchiveAreReportedOrRefused() throws Exception {
    var model = sysmlModel(VEHICLES);
    // A folder, an index naming a missing file and a project that is not a standard library.
    var odd =
        zip(
            Map.of(
                "P/.project.json",
                "{\"name\":\"P\",\"version\":\"1.0.0\",\"usage\":[{\"resource\":"
                    + "\"https://example.com/Other.kpar\"}]}",
                "P/.meta.json",
                "{\"index\":{\"P\":\"P.sysml\",\"Q\":\"Q.sysml\"},\"created\":\"2025-01-01T00:00:00Z\"}",
                "P/P.sysml",
                "package P { part def Q; }"));
    var plan = KparFormat.INSTANCE.plan(model, model.modelId(), odd, "c", UUID::randomUUID);
    assertEquals(2, plan.created());
    var codes = plan.report().stream().map(l -> l.code()).toList();
    assertTrue(codes.contains("KPAR_INDEX"), plan.report().toString());
    assertTrue(codes.contains("KPAR_USAGE"), plan.report().toString());

    var mixed =
        zip(
            Map.of(
                ".project.json", "{\"name\":\"M\",\"version\":\"1\"}",
                ".meta.json", "{\"index\":{},\"created\":\"x\"}",
                "a.sysml", "package A;",
                "b.kerml", "package B;"));
    assertThrows(
        InterchangeException.class,
        () -> KparFormat.INSTANCE.plan(model, model.modelId(), mixed, "d", UUID::randomUUID));

    var broken =
        zip(
            Map.of(
                ".project.json", "{\"name\":\"M\",\"version\":\"1\"}",
                ".meta.json", "{\"index\":{\"A\":\"a.sysml\"},\"created\":\"x\"}",
                "a.sysml", "package A {\n  part p : ;\n}"));
    var e =
        assertThrows(
            InterchangeException.class,
            () -> KparFormat.INSTANCE.plan(model, model.modelId(), broken, "e", UUID::randomUUID));
    assertTrue(e.getMessage().contains("a.sysml 2:"), e.getMessage());

    assertThrows(
        InterchangeException.class,
        () ->
            KparFormat.INSTANCE.plan(
                model, model.modelId(), new byte[] {1, 2, 3}, "f", UUID::randomUUID));

    var kerml = Snapshot.create(UUID.randomUUID(), "K", TextFormatTest.kerml());
    var sysmlArchive = KparFormat.INSTANCE.export(model).bytes();
    assertThrows(
        InterchangeException.class,
        () ->
            KparFormat.INSTANCE.plan(kerml, kerml.modelId(), sysmlArchive, "g", UUID::randomUUID));
  }

  @Test
  void aKermlModelExportsKermlFiles() throws Exception {
    var model = Snapshot.create(UUID.randomUUID(), "K", TextFormatTest.kerml());
    var plan =
        TextFormat.KERML.plan(
            model,
            model.modelId(),
            "package P { class A; } class Loose;".getBytes(StandardCharsets.UTF_8),
            "k",
            UUID::randomUUID);
    var editor = new Editor(model, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Seed"));
    var kpar = Kpar.read(KparFormat.INSTANCE.export(editor.state().snapshot()).bytes(), "k");
    assertEquals(Set.of("P.kerml", "K.kerml"), kpar.sources().keySet());
    assertEquals(Map.of("P", "P.kerml", "Loose", "K.kerml"), kpar.index());
  }
}
