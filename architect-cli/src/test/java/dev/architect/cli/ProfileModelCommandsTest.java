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
