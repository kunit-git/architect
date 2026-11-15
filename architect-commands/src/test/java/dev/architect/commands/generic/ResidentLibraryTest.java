package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.testkit.TestProfiles;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Resident libraries (ADR 0018): the environment supplies their items to every model, which finds,
 * shows and references them by ID but never stores, enumerates or edits them.
 */
class ResidentLibraryTest {
  static final UUID AUDIT = UUID.fromString("00000000-0000-4000-8000-00000000a0d1");
  static final String NS = TestProfiles.SERVICES;

  static final ProfileEnvironment ENV =
      TestProfiles.services(
          files -> {
            files.put(
                "libraries/standard-topics.json",
                """
                {"id": "StandardTopics", "label": "Standard topics", "resident": true,
                 "items": [{"id": "%s", "stereotype": "%s:Topic",
                            "properties": {"name": "audit", "retentionDays": 365}}]}
                """
                    .formatted(AUDIT, NS));
            var manifest = files.get(ProfileManifest.FILE);
            files.put(
                ProfileManifest.FILE,
                manifest.replace(
                    "\"files\": {",
                    "\"files\": {\n    \"libraries\": [\"libraries/standard-topics.json\"],"));
            return files;
          },
          Capabilities.none());

  final Editor editor =
      new Editor(
          Snapshot.create(Ids.of("landscape"), "Landscape", ENV), Ids.seeded(5), 100, Map.of());

  UUID create(String stereotype, UUID owner, String name) {
    return editor
        .execute(
            new CreateItem(new StereotypeId(NS, stereotype), owner, Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  @Test
  void aModelSeesResidentItemsWithoutHoldingThem() {
    assertTrue(ENV.library(NS + ":StandardTopics").orElseThrow().resident());
    var snapshot = editor.state().snapshot();
    assertEquals(
        "audit", ((Text) snapshot.item(AUDIT).orElseThrow().get("name").orElseThrow()).value());
    assertTrue(snapshot.isResident(AUDIT));
    assertFalse(snapshot.itemMap().containsKey(AUDIT));
    assertTrue(snapshot.items().stream().noneMatch(i -> i.id().equals(AUDIT)));
  }

  @Test
  void referencesToAResidentItemAreValidAndIndexed() {
    var team = create("Team", editor.state().snapshot().modelId(), "Payments");
    var billing = create("Service", team, "Billing");
    editor.execute(SetValue.of(billing, "consumes", new Many(List.of(new Ref(AUDIT)))));
    var snapshot = editor.state().snapshot();
    assertEquals(
        Set.of(billing),
        Index.of(snapshot).incoming(AUDIT).stream()
            .map(Index.Usage::source)
            .collect(java.util.stream.Collectors.toSet()));
    assertFalse(snapshot.itemMap().containsKey(AUDIT), "referencing it does not copy it");
  }

  @Test
  void residentItemsCannotBeEditedDeletedOrReused() {
    var e1 =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    SetValue.of(AUDIT, "retentionDays", new Int(java.math.BigInteger.ONE))));
    assertEquals("LIBRARY_READ_ONLY", e1.problems().getFirst().code());
    assertThrows(CommandException.class, () -> editor.execute(DeleteItems.of(AUDIT)));
    assertThrows(
        CommandException.class,
        () -> editor.execute(new CreateItem(new StereotypeId(NS, "Service"), AUDIT, Map.of())),
        "nothing is added inside a resident item");
    var e2 =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new AddLibrary(NS + ":StandardTopics", editor.state().snapshot().modelId())));
    assertEquals("LIBRARY_RESIDENT", e2.problems().getFirst().code());
    var copy = ENV.residentItem(AUDIT).orElseThrow();
    var shadow =
        new Conformance(ENV, editor.state().snapshot())
            .check(
                new Item(
                    copy.id(),
                    editor.state().snapshot().modelId(),
                    copy.stereotype(),
                    copy.values()));
    assertTrue(
        shadow.stream().anyMatch(f -> f.code().equals("LIBRARY_ITEM_CHANGED")), shadow.toString());
  }

  @Test
  void anUpgradeThatRemovesAReferencedResidentItemIsBlocked() {
    var team = create("Team", editor.state().snapshot().modelId(), "Payments");
    var billing = create("Service", team, "Billing");
    editor.execute(SetValue.of(billing, "consumes", new Many(List.of(new Ref(AUDIT)))));
    var without =
        TestProfiles.services(
            files -> {
              files.put(
                  ProfileManifest.FILE,
                  files
                      .get(ProfileManifest.FILE)
                      .replace("\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"1.1.0\""));
              return files;
            },
            Capabilities.none());
    var plan =
        ProfileMigration.plan(editor, without, MigrateRecords.Mapping.NONE, Capabilities.none());
    assertTrue(plan.byCode().containsKey("DANGLING_REFERENCE"), plan.byCode().toString());
  }
}
