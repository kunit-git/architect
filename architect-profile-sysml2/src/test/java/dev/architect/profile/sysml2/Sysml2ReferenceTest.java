package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.MigrateRecords;
import dev.architect.commands.generic.ProfileMigration;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.Version;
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
 * SV2-03: attribute and reference usages are referential through every authoring path
 * (validateAttributeUsageIsReference, validateReferenceUsageIsReference), other usages keep an
 * authored flag, and models of earlier versions upgrade without a mapping file.
 */
class Sysml2ReferenceTest {
  static final Capabilities INSTALLED = Sysml2Profile.install(Capabilities.none());

  static StereotypeId s(String name) {
    return new StereotypeId(Sysml2Profile.NS, name);
  }

  static Editor editor(ProfileEnvironment env) {
    var ids = Ids.seeded(3);
    return new Editor(Snapshot.create(ids.get(), "References", env), ids, 100, Map.of());
  }

  static UUID create(Editor editor, String kind, Map<String, Value> values) {
    return editor
        .execute(
            new CreateItem(
                null, s(kind), editor.state().snapshot().modelId(), null, new TreeMap<>(values)))
        .created()
        .getFirst();
  }

  static Optional<Value> flag(Editor editor, UUID id) {
    var snapshot = editor.state().snapshot();
    return snapshot.environment().value(snapshot, snapshot.item(id).orElseThrow(), "isReference");
  }

  static ProfileEnvironment released(String version) {
    var p =
        Sysml2Profile.releasedPackages().stream()
            .filter(x -> x.version().equals(Version.parse(version)))
            .findFirst()
            .orElseThrow(
                () ->
                    new AssertionError(
                        "no released "
                            + version
                            + " among "
                            + Sysml2Profile.releasedPackages().stream()
                                .map(x -> x.version().toString())
                                .toList()
                            + "; index "
                            + Sysml2Profile.class.getResource(Sysml2Profile.RELEASED + "index.txt")
                            + " from "
                            + Sysml2Profile.class.getProtectionDomain().getCodeSource()));
    var loaded = Profiles.compile(p, Repository.empty(), INSTALLED);
    assertTrue(loaded.problems().isEmpty(), loaded.problems().toString());
    return loaded.environment();
  }

  @Test
  void attributeAndReferenceUsagesAreAlwaysReferential() {
    var editor = editor(Sysml2Environments.sysml());
    for (var kind : List.of("AttributeUsage", "ReferenceUsage")) {
      var id = create(editor, kind, Map.of("name", new Text("x" + kind)));
      var item = editor.state().snapshot().item(id).orElseThrow();
      assertTrue(item.get("isReference").isEmpty(), kind + " stores no flag");
      assertEquals(Optional.of(new Bool(true)), flag(editor, id), kind);
      assertThrows(
          CommandException.class,
          () -> editor.execute(SetValue.of(id, "isReference", new Bool(false))),
          kind + ": setting the derived flag is refused");
    }
    assertEquals(
        List.of(),
        new SnapshotValidator()
            .all(editor.state().snapshot()).stream().map(Finding::code).toList());
  }

  @Test
  void otherUsagesKeepAnAuthoredFlag() {
    var editor = editor(Sysml2Environments.sysml());
    var part = create(editor, "PartUsage", Map.of("name", new Text("engine")));
    assertEquals(Optional.of(new Bool(false)), flag(editor, part));
    editor.execute(SetValue.of(part, "isReference", new Bool(true)));
    assertEquals(Optional.of(new Bool(true)), flag(editor, part));
  }

  @Test
  void aModelOfTheEarlierVersionUpgradesTo131WithoutAMapping() {
    var editor = editor(released("1.3.0"));
    var attribute =
        create(
            editor,
            "AttributeUsage",
            Map.of("name", new Text("mass"), "isReference", new Bool(false)));
    var part =
        create(
            editor, "PartUsage", Map.of("name", new Text("engine"), "isReference", new Bool(true)));
    var before = editor.state();

    var plan =
        ProfileMigration.plan(editor, released("1.3.1"), MigrateRecords.Mapping.NONE, INSTALLED);
    assertTrue(plan.ok(), plan.blocking().toString());
    assertNotNull(plan.migration(), "the installed migration is found");
    ProfileMigration.apply(editor, plan);

    var snapshot = editor.state().snapshot();
    assertEquals(Version.parse("1.3.1"), snapshot.manifest().version());
    assertTrue(snapshot.item(attribute).orElseThrow().get("isReference").isEmpty());
    assertEquals(Optional.of(new Bool(true)), flag(editor, attribute));
    assertEquals(Optional.of(new Bool(true)), flag(editor, part), "a part keeps its flag");
    assertEquals(List.of(), new SnapshotValidator().all(snapshot));

    editor.undo();
    assertEquals(before.snapshot().items(), editor.state().snapshot().items(), "one undo step");
  }

  @Test
  void withoutTheMigrationTheEarlierModelIsBlocked() {
    var editor = editor(released("1.3.0"));
    create(
        editor, "AttributeUsage", Map.of("name", new Text("mass"), "isReference", new Bool(false)));
    var plan =
        ProfileMigration.plan(
            editor, released("1.3.1"), MigrateRecords.Mapping.NONE, Capabilities.none());
    assertTrue(plan.byCode().containsKey("DERIVED_STORED"), plan.byCode().toString());
  }
}
