package dev.architect.interchange.sysml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.interchange.InterchangeException;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The textual notation formats (ADR 0018, phase 5): which models they are offered for, and that a
 * file reads into the target through the text notation.
 */
class TextFormatTest {
  static ProfileEnvironment kerml() {
    return Profiles.compile(
            KermlProfile.bundledPackage(),
            Repository.empty(),
            KermlProfile.install(Capabilities.none()))
        .environment();
  }

  static ProfileEnvironment sysml() {
    return Profiles.compile(
            Sysml2Profile.bundledPackage(),
            Sysml2Profile.install(Capabilities.none()).bundledRepository(),
            Sysml2Profile.install(Capabilities.none()))
        .environment();
  }

  @Test
  void sysmlFilesAreForSysmlModelsAndKermlFilesForBoth() {
    assertFalse(TextFormat.SYSML.supports(kerml()), "a .sysml file into a KerML-only model");
    assertTrue(TextFormat.KERML.supports(kerml()));
    var sysml = sysml();
    assertTrue(TextFormat.SYSML.supports(sysml));
    assertTrue(TextFormat.KERML.supports(sysml), "SysML is built on KerML");
  }

  @Test
  void aKermlFileReadsIntoTheRootAndExportsBack() throws Exception {
    var model = Snapshot.create(UUID.randomUUID(), "M", kerml());
    var bytes = "package P { class A; class B specializes A; }".getBytes(StandardCharsets.UTF_8);
    var plan = TextFormat.KERML.plan(model, model.modelId(), bytes, "test", UUID::randomUUID);
    assertEquals(4, plan.created(), plan.records().toString());
    assertEquals(List.of(), plan.findings());
    var editor = new dev.architect.commands.generic.Editor(model, UUID::randomUUID, 10, Map.of());
    editor.execute(plan.edit("Import"));
    var text = TextFormat.KERML.export(editor.state().snapshot()).text();
    assertTrue(text.contains("class B specializes A;"), text);
    assertThrows(
        InterchangeException.class,
        () ->
            TextFormat.KERML.plan(
                model,
                model.modelId(),
                "package P { class ; specializes }".getBytes(StandardCharsets.UTF_8),
                "bad",
                UUID::randomUUID));
  }
}
