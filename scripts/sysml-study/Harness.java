import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.omg.sysml.interactive.SysMLInteractive;
import org.omg.sysml.lang.sysml.Element;
import org.omg.sysml.lang.sysml.Type;

/**
 * SysML backend study (ADR 0016): loads the standard libraries into the SysML v2 Pilot
 * Implementation headlessly, processes each fixture and prints timings, element counts, issues and
 * digests of the element IDs. Run it twice in fresh JVMs and compare the digests to see whether IDs
 * are stable across runs. Not part of the build; see README.md.
 *
 * <p>Usage: {@code java -cp <pilot jar>:<classes> Harness <library dir> <fixture>...}
 */
public class Harness {
  public static void main(String[] args) throws Exception {
    var t0 = System.nanoTime();
    var sysml = SysMLInteractive.createInstance();
    sysml.loadLibrary(args[0]);
    System.out.printf("library load %d ms%n", (System.nanoTime() - t0) / 1_000_000);
    for (int i = 1; i < args.length; i++) {
      var text = Files.readString(Path.of(args[i]));
      var start = System.nanoTime();
      var result = sysml.process(text);
      var millis = (System.nanoTime() - start) / 1_000_000;
      var root = result.getRootElement();
      var ids = new ArrayList<String>();
      var libraryTypes = new TreeSet<String>();
      if (root != null) {
        ids.add(root.getElementId());
        for (var it = root.eAllContents(); it.hasNext(); ) {
          var o = it.next();
          if (o instanceof Element e) ids.add(e.getElementId());
          if (o instanceof Type t)
            for (var s : t.getOwnedSpecialization()) {
              var general = s.getGeneral();
              if (general != null && general.eResource() != root.eResource())
                libraryTypes.add(general.getQualifiedName() + "=" + general.getElementId());
            }
        }
      }
      System.out.printf(
          "%s: %d ms, %d elements, syntax=%d semantic=%d warnings=%d exception=%s%n",
          Path.of(args[i]).getFileName(),
          millis,
          ids.size(),
          result.getSyntaxErrors().size(),
          result.getSemanticErrors().size(),
          result.getWarnings().size(),
          result.getException());
      for (var issue : result.getIssues())
        System.out.println(
            "   " + issue.getSeverity() + " L" + issue.getLineNumber() + " " + issue.getMessage());
      System.out.println(
          "   model IDs "
              + digest(ids)
              + ", library supertypes "
              + digest(new ArrayList<>(libraryTypes))
              + " ("
              + libraryTypes.size()
              + ")");
    }
    var rt = Runtime.getRuntime();
    rt.gc();
    System.out.printf("heap after gc %d MB%n", (rt.totalMemory() - rt.freeMemory()) >> 20);
    System.exit(0);
  }

  private static String digest(List<String> values) throws Exception {
    var md = MessageDigest.getInstance("SHA-256");
    for (var v : values) md.update((v + "\n").getBytes());
    return HexFormat.of().formatHex(md.digest()).substring(0, 16);
  }
}
