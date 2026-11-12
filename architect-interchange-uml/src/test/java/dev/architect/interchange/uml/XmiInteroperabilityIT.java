package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.architect.commands.generic.AddLibrary;
import dev.architect.commands.generic.Editor;
import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.json.JsonValue.JsonArray;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.model.json.JsonValue.JsonString;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** A separate JVM with Eclipse/EMF only: no Architect reader or model classes. */
class XmiInteroperabilityIT {
  private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
  private static final Path EVIDENCE = Path.of("target", "xmi-interoperability");
  private static String consumerClasspath;

  static UUID id(String name) {
    return Ids.of("interop:" + name);
  }

  static Snapshot semanticModel() {
    var b = UmlModels.create(id("model"), "Interoperability");
    b.add(id("package"), id("model"), "Package", "name", "Sales");
    b.add(id("string"), id("package"), "PrimitiveType", "name", "String");
    b.add(id("entity"), id("package"), "Class", "name", "Entity", "isAbstract", true);
    b.add(
        id("customer"),
        id("package"),
        "Class",
        "name",
        "Customer",
        "documentation",
        "Customer & café <account>",
        Extensions.of(Map.of("example:opaque", new JsonString("ignored"))));
    b.add(id("order"), id("package"), "Class", "name", "Order");
    b.add(id("general"), id("customer"), "Generalization", "general", id("entity"));
    b.add(
        id("name"),
        id("customer"),
        "Property",
        "name",
        "displayName",
        "type",
        id("string"),
        "multiplicity",
        "0..1",
        "visibility",
        "private");
    b.add(id("submit"), id("customer"), "Operation", "name", "submit");
    b.add(
        id("input"),
        id("submit"),
        "Parameter",
        new OrderKey("a"),
        "name",
        "order",
        "type",
        id("order"));
    b.add(
        id("label"),
        id("submit"),
        "Parameter",
        new OrderKey("b"),
        "name",
        "label",
        "type",
        id("string"));
    b.add(
        id("orders"),
        id("customer"),
        "Association",
        "name",
        "Orders",
        "ends",
        List.of(
            UmlModels.member(
                id("end0"), "name", "customer", "type", id("customer"), "multiplicity", "1"),
            UmlModels.member(
                id("end1"), "name", "orders", "type", id("order"), "multiplicity", "0..*")));
    return b.build();
  }

  @Test
  void independentConsumerPreservesCustomProfile() throws Exception {
    consumer();
    var b = UmlModels.edit(semanticModel());
    b.add(
        id("profile"), id("model"), "Profile", "name", "Audit", "uri", "https://example.org/Audit");
    b.stereotype(id("stereotype"), id("profile"), "Tracked", "Class");
    b.add(id("tag"), id("stereotype"), "Property", "name", "code", "type", id("string"));
    b.add(id("apply"), id("model"), "ProfileApplication", "appliedProfile", id("profile"));
    b.add(
        id("application"),
        id("customer"),
        "StereotypeApplication",
        "stereotype",
        id("stereotype"),
        "values",
        UmlModels.taggedValues(id("application"), Map.of(id("tag"), "sales")));
    var export = UmlXmi.INSTANCE.export(b.build());
    assertEquals(List.of(), export.report());
    XmiSchemaTest.assertComplete("profile", export.text());
    assertConsumer("profile", export.text(), "profile", true);
    assertConsumer(
        "changed-tag", export.text().replace("code=\"sales\"", "code=\"wrong\""), "profile", false);
    assertTrue(Files.readString(EVIDENCE.resolve("changed-tag.log")).contains("custom tag value"));
  }

  @Test
  void independentConsumerResolvesLibrariesAndStandardProfile() throws Exception {
    consumer();
    var editor =
        new Editor(
            UmlModels.create(id("model"), "Library").build(),
            Ids.seeded(20),
            10,
            UmlSamples.capabilities().checks());
    editor.execute(new AddLibrary(UmlLibraries.PRIMITIVES, id("model")));
    editor.execute(new AddLibrary(UmlLibraries.STANDARD, id("model")));
    var base = editor.state().snapshot();
    var string =
        base.environment()
            .library(UmlLibraries.PRIMITIVES)
            .orElseThrow()
            .named("String")
            .orElseThrow();
    var entity =
        base.environment()
            .library(UmlLibraries.STANDARD)
            .orElseThrow()
            .named("Entity")
            .orElseThrow();
    var b = UmlModels.edit(base);
    b.add(id("customer"), id("model"), "Component", "name", "Customer");
    b.add(id("email"), id("customer"), "Property", "name", "email", "type", string.id());
    b.add(id("application"), id("customer"), "StereotypeApplication", "stereotype", entity.id());
    var export = UmlXmi.INSTANCE.export(b.build());
    assertEquals(List.of(), export.report());
    XmiSchemaTest.assertComplete("library", export.text());
    assertConsumer("library", export.text(), "library", true);
  }

  @Test
  void independentConsumerPreservesSemanticsAndIgnoresExtensions() throws Exception {
    consumer();
    var export = UmlXmi.INSTANCE.export(semanticModel());
    assertEquals(List.of(), export.report());
    XmiSchemaTest.assertComplete("interoperability", export.text());
    assertConsumer("semantic", export.text(), true);
    var withoutExtensions =
        export.text().replaceAll("(?s)\\s*<xmi:Extension\\b.*?</xmi:Extension>", "");
    assertNotEquals(export.text(), withoutExtensions);
    assertConsumer("without-extensions", withoutExtensions, true);
    // A structurally valid file with changed meaning must fail the semantic comparison.
    assertConsumer(
        "changed-name", export.text().replace("name=\"Customer\"", "name=\"Wrong\""), false);
    // A dangling reference must fail loading/resolution, independently of Architect's validator.
    assertConsumer(
        "dangling",
        export
            .text()
            .replace(
                "general=\"" + ExternalIds.nativeId(id("entity")) + "\"", "general=\"missing\""),
        false);
    assertTrue(Files.readString(EVIDENCE.resolve("dangling.log")).contains("missing"));
    assertTrue(
        Files.readString(EVIDENCE.resolve("changed-name.log"))
            .contains("exactly one Class named Customer"));
    var invalidUml = export.text().replace("direction=\"in\"", "direction=\"return\"");
    XmiSchemaTest.assertComplete("invalid UML, valid serialization", invalidUml);
    assertConsumer("invalid-uml", invalidUml, false);
    assertTrue(
        Files.readString(EVIDENCE.resolve("invalid-uml.log")).contains("UML validation failed"));
    assertConsumer(
        "unknown-feature",
        export.text().replace("name=\"Customer\"", "name=\"Customer\" typo=\"lost\""),
        false);
    assertTrue(
        Files.readString(EVIDENCE.resolve("unknown-feature.log"))
            .contains("unrecognized attributes"));
  }

  private static void consumer() throws Exception {
    var cache = ROOT.resolve("target/xmi-consumer");
    boolean available = Files.isDirectory(cache);
    if (Boolean.getBoolean("architect.xmi.required"))
      assertTrue(available, "run python scripts/xmi/fetch.py");
    assumeTrue(available, "run python scripts/xmi/fetch.py");
    var manifest =
        (JsonObject)
            StrictJson.parse(Files.readAllBytes(ROOT.resolve("scripts/xmi/artifacts.json")));
    var jars = new ArrayList<String>();
    for (var entry : ((JsonArray) manifest.members().get("artifacts")).elements()) {
      var fields = ((JsonObject) entry).members();
      var file = cache.resolve(((JsonString) fields.get("file")).value());
      assertTrue(
          Files.isRegularFile(file), "Missing " + file + "; run python scripts/xmi/fetch.py");
      assertEquals(
          ((JsonString) fields.get("sha256")).value(),
          HexFormat.of()
              .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))),
          "Changed independent consumer: " + file);
      jars.add(file.toString());
    }
    consumerClasspath = String.join(java.io.File.pathSeparator, jars);
    Files.createDirectories(EVIDENCE);
    Files.copy(
        ROOT.resolve("scripts/xmi/artifacts.json"),
        EVIDENCE.resolve("consumer.json"),
        StandardCopyOption.REPLACE_EXISTING);
  }

  private static void assertConsumer(String name, String xml, boolean success) throws Exception {
    assertConsumer(name, xml, "semantic", success);
  }

  private static void assertConsumer(String name, String xml, String mode, boolean success)
      throws Exception {
    var file = EVIDENCE.resolve(name + ".xmi");
    Files.writeString(file, xml);
    var log = EVIDENCE.resolve(name + ".log");
    var process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--class-path",
                consumerClasspath,
                ROOT.resolve("scripts/xmi/EclipseXmiVerifier.java").toString(),
                file.toAbsolutePath().toString(),
                mode)
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      assertTrue(process.waitFor(60, TimeUnit.SECONDS), "consumer timed out: " + log);
      var output = Files.readString(log);
      if (success) {
        assertEquals(0, process.exitValue(), output);
        assertTrue(output.contains("PASS:"), output);
      } else {
        assertNotEquals(0, process.exitValue(), output);
      }
    } finally {
      if (process.isAlive()) process.destroyForcibly();
    }
  }
}
