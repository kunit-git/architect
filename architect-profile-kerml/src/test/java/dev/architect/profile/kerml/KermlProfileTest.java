package dev.architect.profile.kerml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.Editor;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.Finding;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.Repository;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The bundled KerML profile (ADR 0018): it compiles without problems, KerML-only models can be
 * created and validate, and its derived texts come from its semantics capability.
 */
class KermlProfileTest {
  static ProfileEnvironment env() {
    var loaded =
        Profiles.compile(
            KermlProfile.bundledPackage(),
            Repository.empty(),
            KermlProfile.install(Capabilities.none()));
    assertEquals(List.of(), loaded.problems());
    return loaded.environment();
  }

  static StereotypeId s(String name) {
    return new StereotypeId(KermlProfile.NS, name);
  }

  @Test
  void theBundledPackageCompilesWithItsViews() {
    var env = env();
    assertEquals(KermlProfile.VERSION, env.root().packageVersion());
    assertEquals(s("RootNamespace"), env.rootStereotype());
    var views = env.entryDiagrams().stream().map(Object::toString).toList();
    assertEquals(List.of(KermlProfile.NS + ":GeneralView", KermlProfile.NS + ":TextView"), views);
    assertTrue(env.diagramType(env.entryDiagrams().get(1)).orElseThrow().isText());
    for (var name :
        List.of("Classifier", "DataType", "Feature", "Connector", "Function", "Invariant"))
      assertTrue(env.stereotype(s(name)).isPresent(), name);
  }

  @Test
  void aKermlModelValidatesAndDerivesItsTexts() {
    var env = env();
    var ids = Ids.seeded(7);
    var editor = new Editor(Snapshot.create(ids.get(), "Kernel", env), ids, 100, Map.of());
    var root = editor.state().snapshot().modelId();
    var pkg = create(editor, "Package", root, Map.of("name", new Text("Vehicles")));
    var type =
        create(
            editor, "DataType", pkg, Map.of("name", new Text("Mass"), "shortName", new Text("m")));
    create(editor, "Documentation", type, Map.of("body", new Text("The mass of a thing.")));
    var feature =
        create(
            editor,
            "Feature",
            pkg,
            Map.of(
                "name", new Text("mass"), "types", new Value.Many(List.of(new Value.Ref(type)))));
    var snapshot = editor.state().snapshot();
    assertEquals(
        List.of(), new SnapshotValidator().all(snapshot).stream().map(Finding::code).toList());
    var item = snapshot.item(type).orElseThrow();
    assertEquals(Optional.of(new Text("<m> Mass")), env.value(snapshot, item, "displayName"));
    assertEquals(
        Optional.of(new Text("The mass of a thing.")), env.value(snapshot, item, "documentation"));
    assertTrue(snapshot.item(feature).isPresent());
  }

  static UUID create(Editor editor, String kind, UUID owner, Map<String, Value> values) {
    return editor
        .execute(new CreateItem(null, s(kind), owner, null, new TreeMap<>(values)))
        .created()
        .getFirst();
  }
}
