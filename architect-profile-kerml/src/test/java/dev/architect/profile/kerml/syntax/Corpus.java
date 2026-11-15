package dev.architect.profile.kerml.syntax;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * The texts the syntax engine is tested on: the committed backend-study fixtures, and the pinned
 * OMG artifacts that {@code scripts/standards.py fetch} puts in {@code target/standards} (the ten
 * standard library archives and the normative vehicle example). Without the cache the tests that
 * need it are skipped, unless {@code -Darchitect.standards.required=true} (CI) makes them fail.
 */
public final class Corpus {
  static final Path CACHE = Path.of("..", "target", "standards");
  static final Path FIXTURES = Path.of("..", "scripts", "sysml-study", "fixtures");

  /** The ten library archives of the pinned baseline (docs/standards/artifacts.json). */
  static final List<String> LIBRARIES =
      List.of(
          "KerML-1.0/Semantic-Library.kpar",
          "KerML-1.0/Data-Type-Library.kpar",
          "KerML-1.0/Function-Library.kpar",
          "SysML-2.0/Systems-Library.kpar",
          "SysML-2.0/Analysis-Domain-Library.kpar",
          "SysML-2.0/Cause-and-Effect-Domain-Library.kpar",
          "SysML-2.0/Geometry-Domain-Library.kpar",
          "SysML-2.0/Metadata-Domain-Library.kpar",
          "SysML-2.0/Quantities-and-Units-Domain-Library.kpar",
          "SysML-2.0/Requirement-Derivation-Domain-Library.kpar");

  static final String EXAMPLE = "SysML-2.0/ptc-25-04-31.sysml";

  /** A text to parse, named for messages. */
  record Source(String origin, String text, Dialect dialect) {
    @Override
    public String toString() {
      return origin;
    }
  }

  private Corpus() {}

  static List<Source> fixtures() throws IOException {
    var out = new ArrayList<Source>();
    try (var files = Files.list(FIXTURES)) {
      for (var f : files.sorted().toList())
        if (f.toString().endsWith(".sysml") || f.toString().endsWith(".kerml"))
          out.add(
              new Source(
                  "fixtures/" + f.getFileName(), Files.readString(f), Dialect.of(f.toString())));
    }
    return out;
  }

  /** Skips (or, when required, fails) the calling test without the cached artifacts. */
  public static void requireCache() {
    boolean present =
        Files.isRegularFile(CACHE.resolve(EXAMPLE))
            && LIBRARIES.stream().allMatch(l -> Files.isRegularFile(CACHE.resolve(l)));
    if (!present && Boolean.getBoolean("architect.standards.required"))
      throw new AssertionError(
          "The pinned KerML/SysML artifacts are missing from "
              + CACHE.toAbsolutePath().normalize()
              + "; run: python scripts/standards.py fetch --standard KerML --metamodels-only"
              + " && python scripts/standards.py fetch --standard SysML --metamodels-only");
    assumeTrue(present, "run scripts/standards.py fetch for the KerML and SysML artifacts");
  }

  static Kpar library(String path) throws IOException {
    requireCache();
    return Kpar.read(Files.readAllBytes(CACHE.resolve(path)), path);
  }

  /** Every source file of the ten libraries, and the vehicle example. */
  static List<Source> standards() throws IOException {
    requireCache();
    var out = new ArrayList<Source>();
    for (var l : LIBRARIES) {
      var k = library(l);
      for (var e : k.sources().entrySet())
        out.add(new Source(k.name() + "/" + e.getKey(), e.getValue(), Dialect.of(e.getKey())));
    }
    out.add(new Source(EXAMPLE, Files.readString(CACHE.resolve(EXAMPLE)), Dialect.SYSML));
    return out;
  }
}
