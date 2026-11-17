package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Generic modules know no modeling language (docs/architecture.md, milestone 4b): their main code
 * and their compile or runtime dependencies never reach a language module ({@code
 * architect-profile-<language>}, {@code architect-interchange-<language>}), and they declare no UML
 * records again. Only this module, the application that installs the bundled languages, and the
 * language modules themselves may. Tests of generic modules may use a language as a fixture.
 */
class ModuleBoundariesTest {
  static final List<String> GENERIC =
      List.of(
          "architect-model",
          "architect-profiles",
          "architect-commands",
          "architect-storage",
          "architect-validation",
          "architect-diagrams",
          "architect-git",
          "architect-project",
          "architect-interchange",
          "architect-testkit",
          "architect-application",
          "architect-mcp",
          "architect-desktop");

  static final Pattern LANGUAGE_MODULE =
      Pattern.compile("<artifactId>(architect-(?:profile|interchange)-[a-z0-9-]+)</artifactId>");

  /**
   * Packages of language modules: {@code dev.architect.profile.uml}, not generic {@code profiles}.
   */
  static final Pattern LANGUAGE_PACKAGE =
      Pattern.compile("\\bdev\\.architect\\.(?:profile|interchange)\\.[a-z][a-z0-9]*\\b");

  /** The format-1 UML model, which is gone for good. */
  static final Pattern UML_RECORDS =
      Pattern.compile(
          "\\b(?:Uml[A-Z]\\w*|ElementKind|DiagramKind|ElementProperties|ElementEdits|ModelSnapshot"
              + "|ModelValidator)\\b|\"org\\.architect\\.(?:uml|kerml|sysml[0-9]*)[:.\"]");

  /**
   * Reading or writing an item's {@code name} or {@code documentation} by key (FIX_ARCH.md P4b):
   * {@code item.get("name")}, {@code values().get("name")}, {@code with("name", …)}, {@code
   * property(s, "documentation")}, {@code SetValue.of(id, "name", …)} or {@code values.put("name",
   * new Value…)}. JSON fields called {@code name} ({@code members().get("name")}, {@code
   * o.put("name", …)}) are not item properties and do not match.
   */
  static final Pattern ITEM_NAME_KEY =
      Pattern.compile(
          "(?<!members\\(\\))\\.(?:get|with)\\(\"(?:name|documentation)\""
              + "|property\\([^()]*,\\s*\"(?:name|documentation)\"\\)"
              + "|SetValue\\.of\\([^()]*\"(?:name|documentation)\""
              + "|\\.put\\(\"(?:name|documentation)\",\\s*new Value");

  /** Where the role-to-key mapping lives (ADR 0019 §4). */
  static final Set<String> NAME_KEY_OWNERS =
      Set.of("Names.java", "ProfileEnvironment.java", "PropertyRole.java");

  static Path root() {
    return Path.of("..").toAbsolutePath().normalize();
  }

  @Test
  void genericModulesDependOnNoLanguageModule() throws IOException {
    var violations = new ArrayList<String>();
    for (var module : GENERIC) {
      var pom = Files.readString(root().resolve(module).resolve("pom.xml"));
      for (var dependency : dependencies(pom)) {
        if (dependency.contains("<scope>test</scope>")) continue;
        var m = LANGUAGE_MODULE.matcher(dependency);
        if (m.find()) violations.add(module + " depends on " + m.group(1));
      }
    }
    assertEquals(List.of(), violations);
  }

  @Test
  void genericMainCodeImportsNoLanguageAndDeclaresNoUmlRecords() throws IOException {
    var violations = new ArrayList<String>();
    for (var module : GENERIC) {
      var sources = root().resolve(module).resolve("src/main/java");
      if (!Files.isDirectory(sources)) continue;
      try (var files = Files.walk(sources)) {
        for (var file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
          var lines = Files.readAllLines(file);
          for (int i = 0; i < lines.size(); i++) {
            var code = code(lines.get(i));
            if (LANGUAGE_PACKAGE.matcher(code).find() || UML_RECORDS.matcher(code).find())
              violations.add(root().relativize(file) + ":" + (i + 1) + ": " + code.strip());
          }
        }
      }
    }
    assertEquals(List.of(), violations);
  }

  /**
   * Generic code asks for a stereotype's name and documentation properties by role, never by key,
   * so a custom profile may name them {@code title} and {@code notes} (FIX_ARCH.md P4b).
   */
  @Test
  void genericMainCodeReadsNamesAndDocumentationByRole() throws IOException {
    var violations = new ArrayList<String>();
    for (var module : GENERIC) {
      var sources = root().resolve(module).resolve("src/main/java");
      if (!Files.isDirectory(sources)) continue;
      try (var files = Files.walk(sources)) {
        for (var file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
          if (NAME_KEY_OWNERS.contains(file.getFileName().toString())) continue;
          var lines = Files.readAllLines(file);
          for (int i = 0; i < lines.size(); i++) {
            var code = code(lines.get(i));
            if (ITEM_NAME_KEY.matcher(code).find())
              violations.add(root().relativize(file) + ":" + (i + 1) + ": " + code.strip());
          }
        }
      }
    }
    assertEquals(List.of(), violations);
  }

  /**
   * KerML is the base of SysML 2 and must not name it (FIX_ARCH.md A6): the Maven dependency points
   * from SysML to KerML, so a SysML namespace inside KerML would be an edge in the other direction
   * that the POM check cannot see. The shared parser keeps SysML's dialect, but SysML's stereotypes
   * and capabilities reach it through the {@code Language} SysML supplies.
   */
  @Test
  void theKermlModuleDoesNotNameSysml() throws IOException {
    var violations = new ArrayList<String>();
    var sources = root().resolve("architect-profile-kerml/src/main/java");
    try (var files = Files.walk(sources)) {
      for (var file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
        var lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++)
          if (lines.get(i).contains("\"org.architect.sysml2"))
            violations.add(root().relativize(file) + ":" + (i + 1) + ": " + lines.get(i).strip());
      }
    }
    assertEquals(List.of(), violations);
  }

  @Test
  void theChecksRecognizeViolations() {
    assertTrue(LANGUAGE_PACKAGE.matcher("import dev.architect.profile.uml.UmlProfile;").find());
    assertTrue(LANGUAGE_PACKAGE.matcher("dev.architect.interchange.uml.UmlXmi.INSTANCE").find());
    assertFalse(LANGUAGE_PACKAGE.matcher("import dev.architect.profiles.Notation;").find());
    assertFalse(LANGUAGE_PACKAGE.matcher("import dev.architect.interchange.FormatCatalog;").find());
    assertTrue(UML_RECORDS.matcher("var c = new UmlClass(id);").find());
    assertTrue(UML_RECORDS.matcher("StereotypeId.parse(\"org.architect.uml:Class\")").find());
    assertTrue(UML_RECORDS.matcher("StereotypeId.parse(\"org.architect.kerml:Feature\")").find());
    assertTrue(UML_RECORDS.matcher("new CapabilityRef(\"org.architect.kerml.text\", 1)").find());
    assertTrue(UML_RECORDS.matcher("ProfileId(\"org.architect.sysml2\")").find());
    assertFalse(UML_RECORDS.matcher("\"org.architect.\" + namespace").find());
    assertFalse(UML_RECORDS.matcher("var umlish = 1;").find());
    assertEquals("int x = 1; ", code("int x = 1; // UmlClass"));
    assertEquals("", code(" * {@code org.architect.uml:Class}"));
    assertTrue(ITEM_NAME_KEY.matcher("item.get(\"name\").orElse(null)").find());
    assertTrue(ITEM_NAME_KEY.matcher("i.values().get(\"documentation\")").find());
    assertTrue(ITEM_NAME_KEY.matcher("copy.with(\"name\", new Value.Text(n))").find());
    assertTrue(ITEM_NAME_KEY.matcher("env.property(s, \"documentation\").isEmpty()").find());
    assertTrue(ITEM_NAME_KEY.matcher("SetValue.of(id, \"name\", value)").find());
    assertTrue(ITEM_NAME_KEY.matcher("values.put(\"name\", new Value.Text(n))").find());
    assertFalse(ITEM_NAME_KEY.matcher("o.members().get(\"name\") instanceof JsonString").find());
    assertFalse(ITEM_NAME_KEY.matcher("o.put(\"name\", str(d.name()))").find());
    assertTrue(LANGUAGE_MODULE.matcher("<artifactId>architect-profile-uml</artifactId>").find());
    assertFalse(LANGUAGE_MODULE.matcher("<artifactId>architect-profiles</artifactId>").find());
    assertFalse(LANGUAGE_MODULE.matcher("<artifactId>architect-interchange</artifactId>").find());
  }

  /** The {@code <dependency>} elements of a POM, as text. */
  static List<String> dependencies(String pom) {
    var out = new ArrayList<String>();
    var m = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL).matcher(pom);
    while (m.find()) out.add(m.group(1));
    return out;
  }

  /** A source line without comments: Javadoc and block-comment lines and trailing line comments. */
  static String code(String line) {
    var trimmed = line.strip();
    if (trimmed.startsWith("*") || trimmed.startsWith("/*") || trimmed.startsWith("//")) return "";
    int comment = line.indexOf("//");
    return comment < 0 ? line : line.substring(0, comment);
  }
}
