package dev.architect.profile.sysml2;

import dev.architect.model.generic.ItemLookup;
import dev.architect.profile.kerml.mapping.LibraryGenerator;
import dev.architect.profile.kerml.mapping.LibraryGenerator.Archive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates the SysML 2.0 standard libraries (ADR 0018, SV2-05) as resident library files of the
 * bundled SysML package, from the pinned archives in {@code target/standards}, against the KerML
 * libraries the KerML package already holds.
 *
 * <p>Usage: {@code Sysml2Libraries <target/standards> <package folder> [--check]}.
 */
public final class Sysml2Libraries {
  /** The seven SysML 2.0 library archives. */
  public static final List<Archive> ARCHIVES =
      List.of(
          new Archive("SysML-2.0/Systems-Library.kpar", "SystemsLibrary", "systems-library.json"),
          new Archive(
              "SysML-2.0/Analysis-Domain-Library.kpar", "AnalysisLibrary", "analysis-library.json"),
          new Archive(
              "SysML-2.0/Cause-and-Effect-Domain-Library.kpar",
              "CauseAndEffectLibrary",
              "cause-and-effect-library.json"),
          new Archive(
              "SysML-2.0/Geometry-Domain-Library.kpar", "GeometryLibrary", "geometry-library.json"),
          new Archive(
              "SysML-2.0/Metadata-Domain-Library.kpar", "MetadataLibrary", "metadata-library.json"),
          new Archive(
              "SysML-2.0/Quantities-and-Units-Domain-Library.kpar",
              "QuantitiesAndUnitsLibrary",
              "quantities-and-units-library.json"),
          new Archive(
              "SysML-2.0/Requirement-Derivation-Domain-Library.kpar",
              "RequirementDerivationLibrary",
              "requirement-derivation-library.json"));

  private Sysml2Libraries() {}

  /** The library files a regeneration gives. */
  public static LibraryGenerator.Generated generate(Path cache) throws IOException {
    return LibraryGenerator.generate(
        Sysml2Profile.environmentWithoutLibraries(),
        Sysml2Language.SYSML,
        ItemLookup.of(List.of()),
        cache,
        ARCHIVES);
  }

  public static void main(String[] args) throws IOException {
    if (args.length < 2) {
      System.err.println("usage: Sysml2Libraries <target/standards> <package folder> [--check]");
      System.exit(2);
    }
    boolean check = args.length > 2 && args[2].equals("--check");
    var folder = Path.of(args[1]);
    var generated = generate(Path.of(args[0]));
    int status = LibraryGenerator.write(generated, folder, check);
    // The manifest lists exactly the generated files (a large archive gives several).
    var manifest = folder.resolve("profile.json");
    var text = Files.readString(manifest);
    var listed = listing(generated.files().keySet());
    var updated = LIBRARIES.matcher(text).replaceFirst(Matcher.quoteReplacement(listed));
    if (!LIBRARIES.matcher(text).find()) {
      System.err.println(manifest + " lists no libraries");
      status = 1;
    } else if (check && !updated.equals(text)) {
      System.err.println(manifest + " does not list the generated libraries");
      status = 1;
    } else if (!check) Files.writeString(manifest, updated);
    System.exit(status);
  }

  private static final Pattern LIBRARIES =
      Pattern.compile("\"libraries\": \\[[^\\]]*\\]", Pattern.DOTALL);

  /** The manifest's {@code libraries} entry listing {@code files}. */
  static String listing(java.util.Collection<String> files) {
    var b = new StringBuilder("\"libraries\": [");
    var sep = "\n";
    for (var f : files) {
      b.append(sep).append("      \"").append(f).append('"');
      sep = ",\n";
    }
    return b.append("\n    ]").toString();
  }
}
