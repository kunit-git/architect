package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.interchange.Formats;
import dev.architect.interchange.Loss;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.*;
import dev.architect.testkit.ExtensionKit;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The extension conformance kit (FIX_ARCH.md PX0) run against every bundled language: a minimal
 * custom profile specializing one classifier and one connection of the language compiles, and a
 * model of it is created, edited, validated, saved and reopened; the language's rules and derived
 * values reach the specialization; items change type along the hierarchy; an existing model of the
 * language adopts and drops the extension; every installed file format of the language exports the
 * model and reports what it leaves out; and a text view keeps the specialization.
 */
class ExtensionConformanceTest {
  static final Capabilities CAPABILITIES = Installation.RUNTIME.capabilities();

  @TempDir Path temp;

  static StereotypeId id(String qualified) {
    int colon = qualified.indexOf(':');
    return new StereotypeId(qualified.substring(0, colon), qualified.substring(colon + 1));
  }

  static ProfileEnvironment base(String profile) {
    var versions = CAPABILITIES.bundledRepository().versions(new ProfileId(profile));
    var newest = versions.getLast();
    for (var p : versions) if (p.version().compareTo(newest.version()) > 0) newest = p;
    var loaded = Profiles.compile(newest, CAPABILITIES.bundledRepository(), CAPABILITIES);
    assertTrue(loaded.ok(), loaded.problems().toString());
    return loaded.environment();
  }

  Session create(String name, ProfileEnvironment env) throws Exception {
    return Session.create(temp.resolve(name), name, env);
  }

  Session open(String name) throws Exception {
    return Session.open(
        temp.resolve(name), CAPABILITIES, Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
  }

  static UUID create(Session session, StereotypeId stereotype, Map<String, Value> values) {
    var root = session.state().snapshot().modelId();
    return session.editor().execute(new CreateItem(stereotype, root, values)).created().getFirst();
  }

  static List<String> codes(Session session, UUID item) {
    return new dev.architect.validation.SnapshotValidator()
        .all(session.state().snapshot()).stream()
            .filter(f -> f.diagnostic().ids().contains(item))
            .map(f -> f.diagnostic().code())
            .toList();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "org.architect.uml, org.architect.uml:Component, org.architect.uml:Dependency",
    "org.architect.sysml1, org.architect.sysml1:Block, org.architect.uml:Dependency",
    "org.architect.kerml, org.architect.kerml:Class, org.architect.kerml:Dependency",
    "org.architect.sysml2, org.architect.sysml2:PartDefinition, org.architect.kerml:Dependency"
  })
  void anExtensionOfTheLanguageWorksEndToEnd(String profile, String classifierId, String linkId)
      throws Exception {
    var base = base(profile);
    var classifier = id(classifierId);
    var env = ExtensionKit.compile(base, classifier, id(linkId), CAPABILITIES);

    // The language's rules and derived values reach the specialization.
    assertTrue(env.isA(ExtensionKit.THING, classifier));
    assertTrue(env.isA(ExtensionKit.LINK, id(linkId)));
    assertTrue(
        env.constraints(ExtensionKit.THING).containsAll(env.constraints(classifier)),
        "every constraint of the classifier applies");
    for (var p : env.properties(classifier))
      assertTrue(env.property(ExtensionKit.THING, p.key()).isPresent(), p.key());

    // A model of the extension: create, edit, validate, save, reopen.
    UUID alpha;
    try (var session = create("model", env)) {
      alpha =
          create(
              session,
              ExtensionKit.THING,
              Map.of("name", new Text("Alpha"), "extra", new Text("x")));
      assertEquals(List.of(), session.state().structuralFindings());
      assertFalse(codes(session, alpha).contains(ExtensionKit.RULE));
      session.editor().execute(SetValue.of(alpha, "extra", null));
      assertTrue(codes(session, alpha).contains(ExtensionKit.RULE), "the extension's own rule");

      // Along the hierarchy and back.
      session.editor().execute(new Retype(alpha, classifier));
      assertEquals(List.of(), session.state().structuralFindings());
      session.editor().execute(new Retype(alpha, ExtensionKit.THING));
      session.editor().execute(SetValue.of(alpha, "extra", new Text("y")));
      session.save();
    }
    try (var session = open("model")) {
      var item = session.state().snapshot().item(alpha).orElseThrow();
      assertEquals(ExtensionKit.THING, item.stereotype());
      assertEquals(new Text("y"), item.get("extra").orElseThrow());

      // Every installed format of the language exports it and reports the extension.
      var formats = Formats.forModel(env);
      assertFalse(formats.isEmpty(), "the language's formats apply to the extension");
      for (var format : formats) {
        var export = format.export(session.state().snapshot());
        assertTrue(
            export.report().stream()
                .map(Loss::code)
                .anyMatch(c -> c.equals("EXTENSION_STEREOTYPE_NOT_EXPORTED")),
            format.id() + ": " + export.report());
      }

      // A text view, where the language has one, keeps the specialization.
      var notations = new LinkedHashSet<TextNotation>();
      for (var type : env.diagramTypes()) env.textNotation(type).ifPresent(notations::add);
      for (var notation : notations) {
        var s = session.state().snapshot();
        var rendering = notation.print(env, s, s.modelId());
        assertTrue(rendering.text().contains("Alpha"), rendering.text());
        var change =
            notation.parse(env, s, s.modelId(), rendering.text(), rendering, UUID::randomUUID);
        assertTrue(change.ok(), change.diagnostics() + "\n" + rendering.text());
        // An item created with stored default flags reads back without them (a text-view trait,
        // not one of extensions); what matters here is that the specialization survives.
        assertEquals(Set.of(), change.deletions());
        for (var r : change.records())
          if (r.id().equals(alpha)) {
            assertEquals(ExtensionKit.THING, r.stereotype(), "the text keeps the specialization");
            assertEquals(new Text("y"), r.get("extra").orElseThrow());
          }
      }
    }

    // An existing model of the language adopts the extension and drops it again.
    try (var session = create("existing", base)) {
      var beta = create(session, classifier, Map.of("name", new Text("Beta")));
      var adopt =
          ProfileMigration.plan(session.editor(), env, MigrateRecords.Mapping.NONE, CAPABILITIES);
      assertTrue(adopt.ok(), adopt.blocking().toString());
      ProfileMigration.apply(session.editor(), adopt);
      session.editor().execute(new Retype(beta, ExtensionKit.THING));
      var blocked =
          ProfileMigration.plan(session.editor(), base, MigrateRecords.Mapping.NONE, CAPABILITIES);
      assertEquals("PROFILE_IN_USE", blocked.blocking().getFirst().code());
      session.editor().execute(new Retype(beta, classifier));
      var drop =
          ProfileMigration.plan(session.editor(), base, MigrateRecords.Mapping.NONE, CAPABILITIES);
      assertTrue(drop.ok(), drop.blocking().toString());
      ProfileMigration.apply(session.editor(), drop);
      assertEquals(base.digest(), session.state().environment());
    }
  }

  /**
   * With SysML installed too, a KerML model's text view still reads KerML: SysML's notation is
   * registered under KerML's text capability, and must not read {@code class A;} as SysML.
   */
  @org.junit.jupiter.api.Test
  void aKermlModelsTextViewReadsKermlInTheFullInstallation() throws Exception {
    var env = base("org.architect.kerml");
    try (var session = create("kerml", env)) {
      create(session, id("org.architect.kerml:Class"), Map.of("name", new Text("A")));
      var s = session.state().snapshot();
      var type = env.diagramTypes().stream().filter(DiagramType::isText).findFirst().orElseThrow();
      var notation = env.textNotation(type).orElseThrow();
      var rendering = notation.print(env, s, s.modelId());
      assertEquals("class A;\n", rendering.text());
      var change =
          notation.parse(
              env, s, s.modelId(), "class A;\nclass B :> A;\n", rendering, UUID::randomUUID);
      assertTrue(change.ok(), change.diagnostics().toString());
    }
  }
}
