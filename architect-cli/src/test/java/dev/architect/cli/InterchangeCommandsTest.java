package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.interchange.uml.UmlXmi;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** {@code export-xmi} and {@code import-xmi} on UML-profile models (P7-63). */
class InterchangeCommandsTest {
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

  Path shop() {
    return UmlSamples.write(temp.resolve("shop ✓"), UmlSamples.shop());
  }

  int init(Path dir) {
    return run("init", dir.toString(), "--name", "Target", "--profile", "org.architect.uml");
  }

  @Test
  void exportWritesTheSameBytesAsTheLibraryWithoutChangingTheModel() throws Exception {
    var dir = shop();
    var before = DirectoryContents.read(dir);
    var xmi = temp.resolve("out dir").resolve("shop.xmi");
    assertEquals(0, run("export-xmi", dir.toString(), "--output", xmi.toString()), output());
    assertFalse(output().contains("not exported:"), "diagrams are exported too: " + output());
    assertArrayEquals(UmlXmi.INSTANCE.export(UmlSamples.shop()).bytes(), Files.readAllBytes(xmi));
    assertEquals(before.keySet(), DirectoryContents.read(dir).keySet());
    assertEquals(2, run("export-xmi", dir.toString()));
  }

  @Test
  void aDryRunReportsAndChangesNothingThenTheImportSavesAndARepeatChangesNothing()
      throws Exception {
    var xmi = temp.resolve("shop.xmi");
    Files.write(xmi, UmlXmi.INSTANCE.export(UmlSamples.shop()).bytes());
    var target = temp.resolve("target");
    assertEquals(0, init(target), output());
    var before = DirectoryContents.read(target);

    assertEquals(0, run("import-xmi", target.toString(), xmi.toString(), "--dry-run"), output());
    assertTrue(output().contains("Dry run: would create "), output());
    assertTrue(output().contains("nothing was changed"), output());
    assertEquals(before.keySet(), DirectoryContents.read(target).keySet());

    assertEquals(0, run("import-xmi", target.toString(), xmi.toString()), output());
    int created = UmlSamples.shop().items().size() - 1;
    assertTrue(output().contains("Created " + created + ", updated 0"), output());
    assertEquals(0, run("validate", target.toString()), output());
    var after = DirectoryContents.read(target);
    // The diagrams come along (UMLDI): as many diagram files as the shop has.
    var diagramFiles =
        DirectoryContents.read(shop()).keySet().stream()
            .filter(path -> path.startsWith("diagrams/"))
            .count();
    assertEquals(before.size() + created + diagramFiles, after.size());

    assertEquals(0, run("import-xmi", "--json", target.toString(), xmi.toString()), output());
    var json = (dev.architect.model.json.JsonValue.JsonObject) StrictJson.parse(output());
    assertEquals(
        "0",
        ((dev.architect.model.json.JsonValue.JsonNumber) json.members().get("created")).lexeme());
    assertEquals(
        java.util.Set.of(),
        DirectoryContents.changedPaths(after, DirectoryContents.read(target)),
        "a repeat import writes nothing");
  }

  @Test
  void independentFilesWithTheSameLocalIdImportSeparately() throws Exception {
    var dir = temp.resolve("target");
    assertEquals(0, init(dir), output());
    var one = temp.resolve("one.xmi");
    var two = temp.resolve("two.xmi");
    var xml =
        """
        <uml:Model xmlns:uml="http://www.omg.org/spec/UML/20161101" xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmi:id="m">
          <packagedElement xmi:type="uml:Class" xmi:id="c" name="Customer"/>
        </uml:Model>
        """;
    Files.writeString(one, xml);
    Files.writeString(two, xml.replace("Customer", "Invoice"));
    for (var file : java.util.List.of(one, two)) {
      assertEquals(0, run("import-xmi", dir.toString(), file.toString()), output());
      assertTrue(output().contains("Created 1, updated 0"), output());
    }
    assertEquals(0, run("import-xmi", dir.toString(), one.toString()), output());
    assertTrue(output().contains("Created 0, updated 0, unchanged 1"), output());
    assertEquals(3, GenericReader.load(dir, UmlSamples.capabilities()).snapshot().items().size());
  }

  @Test
  void importIntoAPackageByNameAndUnreadableFilesFail() throws Exception {
    var dir = shop();
    var xmi = temp.resolve("bad.xmi");
    Files.writeString(xmi, "<!DOCTYPE x><x/>");
    assertEquals(1, run("import-xmi", dir.toString(), xmi.toString()));
    assertTrue(output().contains("Cannot import"), output());
    assertEquals(1, run("import-xmi", dir.toString(), xmi.toString(), "--into", "No such package"));
    assertTrue(output().contains("No package or model has the ID or name"), output());
    assertEquals(2, run("import-xmi", dir.toString()));
    assertEquals(2, run("import-xmi", dir.toString(), xmi.toString(), "--dry-run", "--dry-run"));

    var good = temp.resolve("good.xmi");
    Files.writeString(
        good,
        """
        <uml:Model xmlns:uml="http://www.omg.org/spec/UML/20161101" xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmi:id="m" name="M">
          <packagedElement xmi:type="uml:Class" xmi:id="c" name="Imported"/>
        </uml:Model>
        """);
    assertEquals(
        0,
        run("import-xmi", dir.toString(), good.toString(), "--into", "Components", "--dry-run"),
        output());
    assertTrue(output().contains("would create 1,"), output());
  }
}
