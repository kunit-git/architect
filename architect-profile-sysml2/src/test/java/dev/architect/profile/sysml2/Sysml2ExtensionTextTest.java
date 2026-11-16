package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ImportItems;
import dev.architect.commands.generic.Retype;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.Text;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The text view of a model of a profile that extends SysML 2 (FIX_ARCH.md PX3): a specialization of
 * a SysML kind prints with its base kind's phrase, and editing the text keeps its stereotype, ID
 * and the values only it declares.
 */
class Sysml2ExtensionTextTest {
  static final String NS = "com.example.powertrain";
  static final StereotypeId ENGINE = new StereotypeId(NS, "EngineUsage");

  static ProfileEnvironment extension() {
    var files = new TreeMap<String, byte[]>();
    files.put(
        ProfileManifest.FILE,
        ("""
        {"id": "%s", "label": "Powertrain", "packageVersion": "1.0.0", "schemaVersion": 1,
         "license": "CC0-1.0", "description": "An extension of SysML 2.",
         "dependencies": [{"id": "org.architect.sysml2", "version": "%s"}],
         "rootStereotype": "org.architect.kerml:RootNamespace",
         "files": {"stereotypes": ["stereotypes/engine.json"], "diagrams": [], "rules": [],
                   "notation": [], "assets": [], "examples": []}}
        """)
            .formatted(NS, Sysml2Profile.VERSION)
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "stereotypes/engine.json",
        """
        {"id": "EngineUsage", "label": "Engine", "specializes": ["org.architect.sysml2:PartUsage"],
         "properties": [{"key": "rating", "label": "Rating", "type": "text"}]}
        """
            .getBytes(StandardCharsets.UTF_8));
    var pack = ProfilePackage.of(files, false, "test");
    assertTrue(pack.ok(), pack.problems().toString());
    var loaded =
        Profiles.compile(
            pack.profilePackage(), Repository.empty(), Sysml2Profile.install(Capabilities.none()));
    assertTrue(loaded.ok(), loaded.problems().toString());
    return loaded.environment();
  }

  final java.util.function.Supplier<UUID> ids = Ids.seeded(31);
  final ProfileEnvironment env = extension();
  final Editor editor = new Editor(Snapshot.create(ids.get(), "Cars", env), ids, 100, Map.of());

  void load(String text) {
    var parsed = Parser.parse(text, Dialect.SYSML);
    assertEquals(List.of(), parsed.diagnostics());
    var read =
        TextReader.read(
            env,
            Sysml2Language.SYSML,
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("text", parsed.root(), Dialect.SYSML)),
            "",
            key -> StableIds.of("Ext", key));
    assertEquals(List.of(), read.problems());
    var root = editor.state().snapshot().modelId();
    var items = new ArrayList<Item>();
    for (var i : read.items())
      items.add(
          i.ownerId() != null
              ? i
              : new Item(
                  i.id(), root, null, i.order(), i.stereotype(), i.values(), i.extensions()));
    editor.execute(new ImportItems("text", items));
  }

  Item named(String name) {
    return editor.state().snapshot().items().stream()
        .filter(i -> i.values().get("name") instanceof Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow();
  }

  TextNotation notation() {
    return env.capabilities().textNotations().get(KermlProfile.TEXT.id());
  }

  @Test
  void aSpecializedPartPrintsAsAPartAndKeepsItsTypeThroughATextEdit() {
    load(
        """
        package Cars {
          part def Engine;
          part def Car { part engine : Engine; }
        }
        """);
    var engine = named("engine").id();
    editor.execute(new Retype(engine, ENGINE));
    editor.execute(SetValue.of(engine, "rating", new Text("110 kW")));
    var cars = named("Cars").id();
    var s = editor.state().snapshot();
    var rendering = notation().print(env, s, cars);
    assertTrue(rendering.text().contains("part engine : Engine;"), rendering.text());
    assertNotNull(rendering.spans().get(engine), "the specialized part has its range");

    var unchanged = notation().parse(env, s, cars, rendering.text(), null, ids);
    assertTrue(unchanged.ok(), unchanged.diagnostics().toString());
    assertEquals(List.of(), unchanged.records(), "an unchanged print reads back as no change");

    var change =
        notation()
            .parse(
                env,
                s,
                cars,
                rendering.text().replace("part engine", "part motor"),
                rendering,
                ids);
    assertTrue(change.ok(), change.diagnostics().toString());
    assertEquals(Set.of(), change.deletions());
    editor.execute(new ImportItems("Edit text", change.records(), change.deletions()));
    var motor = editor.state().snapshot().item(engine).orElseThrow();
    assertEquals(new Text("motor"), motor.get("name").orElseThrow());
    assertEquals(ENGINE, motor.stereotype(), "the specialization is kept");
    assertEquals(new Text("110 kW"), motor.get("rating").orElseThrow());
  }
}
