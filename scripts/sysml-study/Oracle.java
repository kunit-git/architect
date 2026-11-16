import java.nio.file.*;
import java.util.*;
import org.omg.sysml.interactive.SysMLInteractive;
import org.omg.sysml.lang.sysml.Element;
import org.omg.sysml.lang.sysml.Feature;
import org.omg.sysml.lang.sysml.FeatureTyping;
import org.omg.sysml.lang.sysml.Type;

/**
 * The Pilot oracle (ADR 0018 §8, phase 8): processes each fixture with the SysML v2 Pilot
 * Implementation and prints, in a stable order and without element IDs (the Pilot's change from run
 * to run), what Architect's {@code PilotOracleTest} compares:
 *
 * <pre>
 * fixture &lt;file name&gt;
 * error &lt;line&gt;                         a line with an error (syntax or semantic)
 * type &lt;feature&gt; : &lt;type&gt;             a declared typing, by qualified names
 * general &lt;type&gt; :&gt; &lt;general&gt;          a declared specialization, subsetting or redefinition
 * </pre>
 *
 * Elements without a qualified name (unnamed, or in an unnamed namespace) are left out. Run with the
 * Pilot JAR on the class path and the library folder as an absolute path ending in a slash.
 */
public class Oracle {
  public static void main(String[] args) throws Exception {
    var sysml = SysMLInteractive.createInstance();
    var quiet = System.out;
    System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
    sysml.loadLibrary(args[0]);
    System.setOut(quiet);
    for (int i = 1; i < args.length; i++) {
      var path = Path.of(args[i]);
      var result = sysml.process(Files.readString(path));
      var lines = new TreeSet<String>();
      for (var issue : result.getIssues())
        if (issue.getSeverity() == org.eclipse.xtext.diagnostics.Severity.ERROR)
          lines.add("error " + issue.getLineNumber());
      var facts = new TreeSet<String>();
      var root = result.getRootElement();
      if (root != null)
        for (var it = root.eAllContents(); it.hasNext(); ) {
          if (!(it.next() instanceof Type t) || t.getQualifiedName() == null) continue;
          for (var s : t.getOwnedSpecialization()) {
            if (s.isImplied()) continue;
            var general = s.getGeneral();
            var name = general == null ? null : general.getQualifiedName();
            if (name == null) continue;
            if (s instanceof FeatureTyping && t instanceof Feature)
              facts.add("type " + t.getQualifiedName() + " : " + name);
            else facts.add("general " + t.getQualifiedName() + " :> " + name);
          }
        }
      System.out.println("fixture " + path.getFileName());
      var sorted = new ArrayList<>(lines);
      sorted.sort(Comparator.comparingInt(l -> Integer.parseInt(l.substring(6))));
      sorted.forEach(System.out::println);
      facts.forEach(System.out::println);
    }
    System.exit(0);
  }

  static String name(Element e) {
    return e == null ? null : e.getQualifiedName();
  }
}
