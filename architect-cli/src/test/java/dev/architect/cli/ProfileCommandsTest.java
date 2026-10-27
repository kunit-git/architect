package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.json.StrictJson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Headless profile validation and inspection (profile milestone 1, PM1-09). */
class ProfileCommandsTest {
  static final Path SERVICES =
      Path.of("..", "samples", "profiles", "services").toAbsolutePath().normalize();

  @TempDir Path temp;

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
  private final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
  private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

  private int run(String... args) {
    outBytes.reset();
    errBytes.reset();
    return Architect.run(args, out, err);
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void theSampleProfileValidatesAndItsCatalogIsInspectable() throws Exception {
    assertEquals(0, run("profile", "validate", SERVICES.toString()));
    assertTrue(
        out()
            .startsWith(
                "Profile com.example.services@1.0.0 is valid: 8 stereotype(s), 1 diagram type(s), 5 constraint(s), 0 warning(s); environment sha256:"),
        out());

    assertEquals(0, run("profile", "inspect", SERVICES.toString()));
    assertTrue(out().contains("com.example.services:DependsOn (connection)"), out());
    assertTrue(out().contains("Connections: Depends on, Event bus"), out());

    assertEquals(0, run("profile", "inspect", "--json", SERVICES.toString()));
    var json = (dev.architect.model.json.JsonValue.JsonObject) StrictJson.parse(out());
    assertEquals(
        new dev.architect.model.json.JsonValue.JsonString("com.example.services"),
        json.members().get("profile"));
    var again = out();
    assertEquals(0, run("profile", "inspect", SERVICES.toString(), "--json"));
    assertEquals(again, out(), "deterministic");
  }

  @Test
  void problemsAreListedWithTheirFileAndPointer() throws Exception {
    var copy = temp.resolve("services");
    try (var files = Files.walk(SERVICES)) {
      for (var f : files.toList()) {
        var target = copy.resolve(SERVICES.relativize(f).toString());
        if (Files.isDirectory(f)) Files.createDirectories(target);
        else Files.copy(f, target);
      }
    }
    var service = copy.resolve("stereotypes/service.json");
    Files.writeString(service, Files.readString(service).replace("\"Topic\"", "\"Queue\""));
    assertEquals(1, run("profile", "validate", copy.toString()));
    assertTrue(
        out()
            .contains(
                "error UNKNOWN_STEREOTYPE com.example.services@1.0.0/stereotypes/service.json#/properties/2/type/reference/0: no stereotype com.example.services:Queue"),
        out());
    assertTrue(out().contains("is invalid: 1 error(s), 0 warning(s)"), out());
    assertEquals(1, run("profile", "inspect", copy.toString()));
    assertTrue(errBytes.toString(StandardCharsets.UTF_8).contains("Cannot inspect"));
  }

  @Test
  void dependenciesResolveOnlyFromTheGivenRepositories() throws Exception {
    var derived = Files.createDirectories(temp.resolve("derived/stereotypes"));
    Files.writeString(
        derived.getParent().resolve("profile.json"),
        """
        {
          "id": "com.example.derived",
          "label": "Derived services",
          "packageVersion": "1.0.0",
          "schemaVersion": 1,
          "license": "CC0-1.0",
          "dependencies": [
            {
              "id": "com.example.services",
              "version": "1.0.0"
            }
          ],
          "rootStereotype": "com.example.services:Landscape",
          "files": {
            "stereotypes": [
              "stereotypes/database.json"
            ]
          }
        }
        """);
    Files.writeString(
        derived.resolve("database.json"),
        """
        {
          "id": "Database",
          "label": "Database",
          "specializes": [
            "com.example.services:Service"
          ]
        }
        """);
    assertEquals(1, run("profile", "validate", derived.getParent().toString()));
    assertTrue(out().contains("MISSING_DEPENDENCY"), out());
    assertEquals(
        0,
        run(
            "profile",
            "validate",
            derived.getParent().toString(),
            "--repository",
            SERVICES.getParent().toString()));
    assertEquals(
        0,
        run(
            "profile",
            "inspect",
            derived.getParent().toString(),
            "--repository",
            SERVICES.toString()));
    assertTrue(out().contains("depends on com.example.services@1.0.0 sha256:"), out());
    assertTrue(
        out().contains("com.example.derived:Database specializes com.example.services:Service"),
        out());
  }

  @Test
  void usageErrorsExitWithTwo() {
    for (var args :
        new String[][] {
          {"profile"},
          {"profile", "pack", "x"},
          {"profile", "validate"},
          {"profile", "validate", "a", "b"},
          {"profile", "validate", "a", "--json"},
          {"profile", "inspect", "a", "--repository"},
          {"profile", "inspect", "a", "--json", "--json"},
          {"profile", "inspect", "a", "--colour"}
        }) assertEquals(2, run(args), String.join(" ", args));
  }
}
