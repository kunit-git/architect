package dev.architect.profile.kerml.syntax;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Reading project interchange archives (SV2-05): metadata and sources are read in place, platform
 * junk is ignored, and every mismatch between the index and the files is reported, including the
 * two in the published SysML 2.0 libraries (ADR 0016).
 */
class KparTest {
  static byte[] zip(Map<String, String> entries) throws IOException {
    var bytes = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(bytes)) {
      for (var e : entries.entrySet()) {
        zip.putNextEntry(new ZipEntry(e.getKey()));
        zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
    }
    return bytes.toByteArray();
  }

  static final String PROJECT =
      """
      {"name": "Demo", "version": "1.2.0",
       "usage": [{"resource": "https://example.org/Base.kpar", "versionConstraint": "1.0.0"}]}
      """;

  @Test
  void anArchiveInAFolderIsReadWithItsMetadataAndJunkIsIgnored() throws IOException {
    var entries = new LinkedHashMap<String, String>();
    entries.put("Demo/.project.json", PROJECT);
    entries.put("Demo/.meta.json", "{\"index\": {\"A\": \"A.kerml\", \"B\": \"B.sysml\"}}");
    entries.put("Demo/A.kerml", "package A;");
    entries.put("Demo/B.sysml", "package B;");
    entries.put("Demo/.DS_Store", "junk");
    entries.put("__MACOSX/Demo/._.DS_Store", "junk");
    var k = Kpar.read(zip(entries), "demo.kpar");
    assertEquals(List.of(), k.problems());
    assertEquals("Demo", k.name());
    assertEquals("1.2.0", k.version());
    assertEquals(List.of(new Kpar.Usage("https://example.org/Base.kpar", "1.0.0")), k.usage());
    assertEquals(Set.of("A.kerml", "B.sysml"), k.sources().keySet());
    assertEquals("package A;", k.sources().get("A.kerml"));
  }

  @Test
  void indexMismatchesAreReportedNotFatal() throws IOException {
    var entries = new LinkedHashMap<String, String>();
    entries.put(".project.json", PROJECT);
    entries.put(".meta.json", "{\"index\": {\"Cases\": \"Case.sysml\"}}");
    entries.put("Cases.sysml", "package Cases;");
    var k = Kpar.read(zip(entries), "demo.kpar");
    assertEquals(
        List.of(
            "demo.kpar: the index names Case.sysml for Cases, which the archive does not contain",
            "demo.kpar: Cases.sysml is not in the index"),
        k.problems());
    assertEquals(Set.of("Cases.sysml"), k.sources().keySet(), "the file is still read");
  }

  @Test
  void brokenArchivesAndMetadataAreProblems() throws IOException {
    assertFalse(Kpar.read("not a zip".getBytes(StandardCharsets.UTF_8), "x").problems().isEmpty());
    var k = Kpar.read(zip(Map.of(".project.json", "{", "A.kerml", "package A;")), "x");
    assertTrue(
        k.problems().stream().anyMatch(p -> p.contains("not JSON")), k.problems().toString());
    assertTrue(k.problems().stream().anyMatch(p -> p.contains("no .meta.json")));
  }

  @Test
  void thePublishedLibrariesAreReadAndTheirTwoIndexDefectsReported() throws IOException {
    var problems = new ArrayList<String>();
    var names = new TreeMap<String, String>();
    int files = 0;
    for (var path : Corpus.LIBRARIES) {
      var k = Corpus.library(path);
      problems.addAll(k.problems());
      names.put(k.name(), k.version());
      files += k.sources().size();
    }
    assertEquals(94, files);
    assertEquals(
        List.of(
            "SysML-2.0/Systems-Library.kpar: the index names AnalysisCase.sysml for AnalysisCases,"
                + " which the archive does not contain",
            "SysML-2.0/Systems-Library.kpar: AnalysisCases.sysml is not in the index",
            "SysML-2.0/Requirement-Derivation-Domain-Library.kpar: the index names"
                + " RequirementsDerivation.sysml for RequirementsDerivation, which the archive does"
                + " not contain",
            "SysML-2.0/Requirement-Derivation-Domain-Library.kpar: RequirementDerivation.sysml is"
                + " not in the index"),
        problems);
    assertEquals("1.0.0", names.get("Kernel Semantic Library"));
    assertEquals("2.0.0", names.get("SysML Systems Library"));
    assertEquals(10, names.size());
  }
}
