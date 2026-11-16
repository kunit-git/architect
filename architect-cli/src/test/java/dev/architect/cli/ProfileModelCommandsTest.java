package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.storage.GenericReader;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.ServicesModel;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Headless commands on profile models (docs/architecture.md): model creation selecting a profile,
 * the draft-profile preview, SVG export from the profile's notation and canonicalization, all
 * without the desktop.
 */
class ProfileModelCommandsTest {
  static final Path SERVICES =
      Path.of("..", "samples", "profiles", "services").toAbsolutePath().normalize();
  static final Path SAMPLE =
      Path.of("..", "samples", "services-landscape").toAbsolutePath().normalize();

  @TempDir Path temp;
  final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);

  int run(String... args) {
    bytes.reset();
    return Architect.run(args, out, out);
  }

  String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void initSelectsAProfileAndPinsItInsideTheModel() throws Exception {
    var dir = temp.resolve("landscape");
    assertEquals(
        0, run("init", dir.toString(), "--profile", SERVICES.toString(), "--name", "Landscape"));
    assertTrue(output().contains("selecting com.example.services@1.0.0"), output());
    var load = GenericReader.load(dir);
    assertTrue(load.writable(), load.diagnostics().toString());
    assertEquals("com.example.services", load.snapshot().manifest().profile().value());
    assertEquals(0, run("validate", dir.toString()), output());
    assertEquals(0, run("check", dir.toString()), output());

    assertEquals(2, run("init", dir.toString(), "--repository", SERVICES.toString()));
    assertEquals(1, run("init", temp.resolve("x").toString(), "--profile", temp.toString()));
    assertTrue(output().contains("Cannot create model"), output());
  }

  @Test
  void initCreatesAModelWithTheBundledSysml2Profile() throws Exception {
    var dir = temp.resolve("vehicle");
    assertEquals(
        0, run("init", dir.toString(), "--profile", "org.architect.sysml2", "--name", "Vehicle"));
    assertTrue(
        output()
            .contains(
                "selecting org.architect.sysml2@"
                    + dev.architect.profile.sysml2.Sysml2Profile.VERSION
                    + ""),
        output());
    var load = GenericReader.load(dir, Installation.RUNTIME.capabilities());
    assertTrue(load.writable(), load.diagnostics().toString());
    assertEquals("org.architect.sysml2", load.snapshot().manifest().profile().value());
    assertEquals(0, run("validate", dir.toString()), output());
    assertEquals(0, run("check", dir.toString()), output());
  }

  @Test
  void textPrintsAScopeAndATextViewExportsItsText() throws Exception {
    var dir = temp.resolve("cars");
    assertEquals(
        0, run("init", dir.toString(), "--profile", "org.architect.sysml2", "--name", "Cars"));
    // Content written through the text notation, as the text view applies it.
    try (var store =
        dev.architect.storage.GenericStore.open(dir, Installation.RUNTIME.capabilities())) {
      var ids = dev.architect.testkit.Ids.seeded(3);
      var editor =
          new dev.architect.commands.generic.Editor(store.snapshot(), ids, 100, java.util.Map.of());
      var snapshot = editor.state().snapshot();
      var notation =
          dev.architect.commands.generic.TextEdits.notation(snapshot.environment()).orElseThrow();
      var change =
          dev.architect.commands.generic.TextEdits.read(
              notation,
              snapshot,
              snapshot.modelId(),
              "package Cars { part def Engine; part def Car { part engine : Engine; } }",
              null,
              ids);
      editor.execute(dev.architect.commands.generic.TextEdits.edit(change));
      var cars = editor.state().snapshot().children(snapshot.modelId()).getFirst().id();
      editor.execute(
          new dev.architect.commands.generic.CreateDiagram(
              dev.architect.model.generic.DiagramTypeId.parse("org.architect.kerml:TextView"),
              cars,
              "Cars text"));
      store.save(editor.state().snapshot());
    }
    assertEquals(0, run("text", dir.toString(), "Cars"), output());
    assertTrue(output().contains("part def Car {"), output());
    assertTrue(output().contains("part engine : Engine;"), output());
    assertEquals(0, run("text", dir.toString(), "/"), output());
    assertTrue(output().startsWith("package Cars {"), output());
    assertEquals(1, run("text", dir.toString(), "Bus"));

    var file = temp.resolve("cars.sysml");
    assertEquals(
        0,
        run("export", dir.toString(), "--diagram", "Cars text", "--output", file.toString()),
        output());
    assertTrue(Files.readString(file).contains("part def Engine;"));
  }

  @Test
  void sysmlTextFilesImportExportAndReplace() throws Exception {
    var dir = temp.resolve("trains");
    assertEquals(
        0, run("init", dir.toString(), "--profile", "org.architect.sysml2", "--name", "Trains"));
    var file = temp.resolve("trains.sysml");
    Files.writeString(
        file,
        "package Trains {\n  part def Engine;\n  part def Wagon;\n  part def Train {\n"
            + "    part engine : Engine;\n  }\n}\n");
    assertEquals(
        0, run("import", dir.toString(), file.toString(), "--format", "sysml-text"), output());
    assertTrue(output().contains("Created 5"), output());
    var exported = temp.resolve("out.sysml");
    assertEquals(
        0,
        run("export", dir.toString(), "--format", "sysml-text", "--output", exported.toString()),
        output());
    var text = Files.readString(exported);
    assertTrue(text.contains("part engine : Engine;"), text);

    // Re-importing an edited file updates the same elements; without --replace, what the file
    // no longer holds stays.
    var engine =
        GenericReader.load(dir, Installation.RUNTIME.capabilities()).snapshot().items().stream()
            .filter(
                i ->
                    i.values().get("name") != null
                        && i.values().get("name").toString().contains("\"Engine\""))
            .findFirst();
    var edited = text.replace("Engine", "Locomotive").replace("part def Wagon;", "");
    Files.writeString(file, edited);
    assertEquals(
        0,
        run("import", dir.toString(), file.toString(), "--format", "sysml-text", "--dry-run"),
        output());
    assertTrue(output().contains("nothing was changed"), output());
    assertEquals(0, run("import", dir.toString(), file.toString(), "--format", "sysml-text"));
    assertTrue(output().contains("Created 0"), output());
    assertEquals(0, run("text", dir.toString(), "/"));
    assertTrue(output().contains("part def Locomotive;"), output());
    assertTrue(output().contains("part def Wagon;"), "additive: " + output());
    assertEquals(
        0,
        run("import", dir.toString(), file.toString(), "--format", "sysml-text", "--replace"),
        output());
    assertTrue(output().contains("deleted 1"), output());
    assertEquals(0, run("text", dir.toString(), "/"));
    assertFalse(output().contains("Wagon"), output());
    // The renamed definition kept its ID.
    var after = GenericReader.load(dir, Installation.RUNTIME.capabilities()).snapshot();
    engine.ifPresent(e -> assertTrue(after.item(e.id()).isPresent()));
    assertEquals(0, run("validate", dir.toString()), output());

    // A project archive and XMI carry the same model into another one.
    assertEquals(0, run("text", dir.toString(), "/"));
    var original = output();
    for (var format : List.of("kpar", "sysml-xmi")) {
      var archive = temp.resolve("trains." + format);
      assertEquals(
          0,
          run("export", dir.toString(), "--format", format, "--output", archive.toString()),
          output());
      var copy = temp.resolve("copy-" + format);
      assertEquals(
          0, run("init", copy.toString(), "--profile", "org.architect.sysml2", "--name", "Copy"));
      assertEquals(
          0, run("import", copy.toString(), archive.toString(), "--format", format), output());
      assertEquals(0, run("validate", copy.toString()), output());
      assertEquals(0, run("text", copy.toString(), "/"));
      assertEquals(original, output(), format);
    }
    var xmi = temp.resolve("alias.xmi");
    assertEquals(0, run("export-xmi", dir.toString(), "--output", xmi.toString()), output());
    assertTrue(Files.readString(xmi).contains("sysml:PartDefinition"));

    assertEquals(1, run("import", dir.toString(), file.toString(), "--format", "nope"));
    assertTrue(output().contains("Formats:"), output());
    assertEquals(2, run("export", dir.toString(), "--output", exported.toString()));
  }

  @Test
  void initCreatesAModelWithTheBundledSysml1Profile() throws Exception {
    var dir = temp.resolve("vehicle");
    assertEquals(
        0, run("init", dir.toString(), "--profile", "org.architect.sysml1", "--name", "Vehicle"));
    assertTrue(output().contains("selecting org.architect.sysml1@1.2.0"), output());
    var load = GenericReader.load(dir, Installation.RUNTIME.capabilities());
    assertTrue(load.writable(), load.diagnostics().toString());
    assertEquals("org.architect.sysml1", load.snapshot().manifest().profile().value());
    assertEquals(0, run("validate", dir.toString()), output());
    assertEquals(0, run("check", dir.toString()), output());
  }

  /** SysML 1 extends UML, so its models export UML XMI, with losses (PX3 of FIX_ARCH.md). */
  @Test
  void aSysml1ModelExportsUmlXmi() throws Exception {
    var dir = temp.resolve("vehicle");
    assertEquals(
        0, run("init", dir.toString(), "--profile", "org.architect.sysml1", "--name", "Vehicle"));
    var xmi = temp.resolve("vehicle.xmi");
    assertEquals(0, run("export-xmi", dir.toString(), "--output", xmi.toString()), output());
    assertTrue(Files.readString(xmi).contains("name=\"Vehicle\""));
  }

  @Test
  void exportDrawsAProfileDiagramWithTheSameBytesAsTheSharedScene() throws Exception {
    var svg = temp.resolve("map.svg");
    var before = DirectoryContents.read(SAMPLE);
    assertEquals(
        0,
        run("export", SAMPLE.toString(), "--diagram", "Service map", "--output", svg.toString()));
    var expected = ProfileSvg.write(ProfileScene.of(ServicesModel.build(), ServicesModel.MAP));
    assertEquals(expected, Files.readString(svg), "the same bytes as the desktop and MCP export");
    assertEquals(
        1, run("export", SAMPLE.toString(), "--diagram", "Nope", "--output", svg.toString()));
    assertTrue(output().contains(ServicesModel.MAP.toString()), output());
    assertEquals(Set.of(), DirectoryContents.changedPaths(before, DirectoryContents.read(SAMPLE)));
  }

  @Test
  void previewBuildsTheSampleModelAndItsDiagrams() throws Exception {
    var model = temp.resolve("preview");
    var svgs = temp.resolve("svg");
    assertEquals(
        0,
        run(
            "profile",
            "preview",
            SERVICES.toString(),
            "--output",
            model.toString(),
            "--svg",
            svgs.toString()),
        output());
    assertTrue(output().contains("ServiceMap dependsOn: ran"), output());
    assertTrue(output().contains("6 of 6 tool(s) ran"), output());
    assertTrue(GenericReader.load(model).writable());
    var svg = Files.readString(svgs.resolve("Service-map.svg"));
    assertTrue(svg.contains("<title>Service map</title>"), svg);
    assertEquals(2, run("profile", "preview", SERVICES.toString(), "--json"));
  }

  @Test
  void canonicalizeRewritesNonCanonicalProfileModelFiles() throws Exception {
    var dir = temp.resolve("copy");
    DirectoryContents.copy(SAMPLE, dir);
    var manifest = dir.resolve("architect-model.json");
    Files.writeString(manifest, Files.readString(manifest).replace("\n", "\r\n"));
    assertEquals(1, run("check", dir.toString()));
    assertEquals(0, run("canonicalize", dir.toString()), output());
    assertTrue(output().contains("rewrote architect-model.json"), output());
    assertEquals(0, run("check", dir.toString()), output());
  }
}
