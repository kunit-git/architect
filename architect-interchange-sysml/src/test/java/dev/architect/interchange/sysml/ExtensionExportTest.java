package dev.architect.interchange.sysml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.Retype;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.Text;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * SysML files of a model whose profile extends SysML 2 (FIX_ARCH.md PX3): a specialization is
 * written as its SysML kind, and every format reports the lost stereotype and values.
 */
class ExtensionExportTest {
  static final StereotypeId ENGINE = new StereotypeId("com.example.powertrain", "EngineUsage");

  static ProfileEnvironment extension() {
    var files = new TreeMap<String, byte[]>();
    files.put(
        ProfileManifest.FILE,
        ("""
        {"id": "com.example.powertrain", "label": "Powertrain", "packageVersion": "1.0.0",
         "schemaVersion": 1, "license": "CC0-1.0", "description": "An extension of SysML 2.",
         "dependencies": [{"id": "org.architect.sysml2", "version": "%s"}],
         "rootStereotype": "org.architect.kerml:RootNamespace",
         "files": {"stereotypes": ["stereotypes/engine.json"], "diagrams": [], "rules": [],
                   "notation": [], "assets": [], "examples": []}}
        """)
            .formatted(Sysml2Profile.VERSION)
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "stereotypes/engine.json",
        """
        {"id": "EngineUsage", "label": "Engine", "specializes": ["org.architect.sysml2:PartUsage"],
         "properties": [{"key": "rating", "label": "Rating", "type": "text"}]}
        """
            .getBytes(StandardCharsets.UTF_8));
    var capabilities = Sysml2Profile.install(Capabilities.none());
    var loaded =
        Profiles.compile(
            ProfilePackage.of(files, false, "test").profilePackage(),
            capabilities.bundledRepository(),
            capabilities);
    assertTrue(loaded.ok(), loaded.problems().toString());
    return loaded.environment();
  }

  @Test
  void everyFormatWritesTheSysmlKindAndReportsTheExtension() throws Exception {
    var model = Snapshot.create(UUID.randomUUID(), "M", extension());
    var bytes = "package Cars { part def Car { part engine; } }".getBytes(StandardCharsets.UTF_8);
    var plan = TextFormat.SYSML.plan(model, model.modelId(), bytes, "test", UUID::randomUUID);
    var editor = new Editor(model, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Import"));
    var engine =
        editor.state().snapshot().items().stream()
            .filter(i -> i.get("name").orElse(null) instanceof Text t && t.value().equals("engine"))
            .findFirst()
            .orElseThrow()
            .id();
    editor.execute(new Retype(engine, ENGINE));
    editor.execute(SetValue.of(engine, "rating", new Text("110 kW")));
    var extended = editor.state().snapshot();

    var text = TextFormat.SYSML.export(extended);
    assertTrue(text.text().contains("part engine;"), text.text());
    for (var export :
        List.of(text, XmiFormat.SYSML.export(extended), KparFormat.INSTANCE.export(extended))) {
      var losses =
          export.report().stream()
              .filter(l -> l.code().equals("EXTENSION_STEREOTYPE_NOT_EXPORTED"))
              .toList();
      assertEquals(1, losses.size(), export.report().toString());
      var loss = losses.getFirst();
      assertEquals("PartUsage", loss.metaclass());
      assertTrue(loss.message().contains("rating"), loss.message());
    }
  }
}
