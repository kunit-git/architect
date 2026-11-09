import dev.architect.commands.generic.*;
import dev.architect.model.generic.*;
import dev.architect.profile.sysml1.Sysml1Profile;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.Capabilities;
import java.nio.file.Path;
import java.util.*;

/**
 * Fills a fresh SysML v1 model (from `architect.jar init DIR --profile org.architect.sysml1`)
 * with a requirements package, two blocks, two Satisfy relationships, a Requirements table
 * (with one custom note) and a Satisfy matrix, then saves it.
 *
 * java -cp architect-cli/target/architect.jar .claude/skills/run-architect/Seed.java DIR
 */
public class Seed {
  static final String S = "org.architect.sysml1", U = "org.architect.uml";

  public static void main(String[] a) throws Exception {
    var caps = Sysml1Profile.install(UmlProfile.install(Capabilities.none()));
    try (var s = Session.open(Path.of(a[0]), caps, Map.of(), UUID::randomUUID, 100)) {
      var root = s.state().snapshot().modelId();
      var env = s.state().snapshot().environment();
      var pkg = c(s, U, "Package", root, "Vehicle requirements");
      var speed = c(s, S, "Requirement", pkg, "Top speed");
      var range = c(s, S, "Requirement", pkg, "Range");
      var sub = c(s, U, "Package", pkg, "Safety");
      c(s, S, "Requirement", sub, "Braking distance");
      var engine = c(s, S, "Block", pkg, "Engine");
      var battery = c(s, S, "Block", pkg, "Battery");
      s.execute(CreateConnection.between(env, new StereotypeId(S, "Satisfy"), engine, speed));
      s.execute(CreateConnection.between(env, new StereotypeId(S, "Satisfy"), battery, range));
      var t = s.execute(new CreateDiagram(new DiagramTypeId(S, "RequirementsTable"), pkg, "Requirements"))
          .created().getFirst();
      s.execute(new SetCustomCell(t, speed, "notes", "Confirm with powertrain team"));
      s.execute(new CreateDiagram(new DiagramTypeId(S, "SatisfyMatrix"), pkg, "Satisfaction"));
      s.save();
      System.out.println("seeded " + a[0]);
    }
  }

  static UUID c(Session s, String ns, String st, UUID owner, String name) {
    return s.execute(new CreateItem(new StereotypeId(ns, st), owner, Map.of("name", new Value.Text(name))))
        .created().getFirst();
  }
}
