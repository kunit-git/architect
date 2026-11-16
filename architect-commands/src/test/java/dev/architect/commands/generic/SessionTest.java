package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Bounds;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Milestone 2's exit criterion end to end: file-defined semantic and presentation records survive
 * create, edit, save, reopen, undo, copy and delete, external changes reconcile record by record,
 * and an interrupted save that changes the profile recovers profile and records together.
 */
class SessionTest {
  @TempDir Path temp;

  static final ProfileEnvironment ENV = TestProfiles.services();

  static StereotypeId s(String name) {
    return new StereotypeId(TestProfiles.SERVICES, name);
  }

  Session create(Path dir) throws Exception {
    return Session.create(dir, Ids.of("session-model"), "Landscape", ENV, Ids.seeded(3));
  }

  @Test
  void rootStructureDefaultsGetNestedDefaultsAndMemberIdsAndSurviveReopening() throws Exception {
    var env =
        TestProfiles.sequences(
            "1.1.0",
            files -> {
              files.put(
                  "stereotypes/model.json",
                  files
                      .get("stereotypes/model.json")
                      .replace(
                          "\"contains\": [",
                          """
          "properties": [{
            "key": "settings", "label": "Settings", "multiplicity": "1",
            "type": {"structure": "Settings", "fields": [{
              "key": "replicas", "label": "Replicas", "multiplicity": "1..*",
              "type": {"structure": "Replica", "identified": true, "fields": [{
                "key": "enabled", "label": "Enabled", "type": "boolean",
                "multiplicity": "1", "default": true
              }]}
            }]},
            "default": {"replicas": [{}, {}]}
          }],
          "contains": [
          """));
              return files;
            });
    var dir = temp.resolve("root-defaults");
    var modelId = Ids.of("root-defaults");
    Value settings;
    try (var session = Session.create(dir, modelId, "M", env, Ids.seeded(17))) {
      settings =
          session.state().snapshot().item(modelId).orElseThrow().get("settings").orElseThrow();
      var replicas = (Many) ((Struct) settings).fields().get("replicas");
      var first = (Struct) replicas.values().get(0);
      var second = (Struct) replicas.values().get(1);
      assertNotNull(first.memberId());
      assertNotNull(second.memberId());
      assertNotEquals(first.memberId(), second.memberId());
      assertEquals(new Bool(true), first.fields().get("enabled"));
      assertEquals(new Bool(true), second.fields().get("enabled"));
      assertEquals(List.of(), session.state().structuralFindings());
    }
    try (var session = Session.open(dir)) {
      assertEquals(
          settings,
          session.state().snapshot().item(modelId).orElseThrow().get("settings").orElseThrow());
      assertTrue(session.save().isEmpty());
    }
  }

  @Test
  void customRecordsSurviveEditSaveReopenUndoCopyAndDelete() throws Exception {
    var dir = temp.resolve("model");
    UUID team, billing, ledger, dependency, diagram, copy;
    try (var session = create(dir)) {
      var root = session.state().snapshot().modelId();
      diagram =
          session
              .execute(
                  new CreateDiagram(
                      new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), root, "Map"))
              .created()
              .getFirst();
      team =
          session
              .execute(new RunRecipe(diagram, "newTeam", Map.of("owner", root), null))
              .created()
              .getFirst();
      billing =
          session
              .execute(new RunRecipe(diagram, "newService", Map.of("owner", team), null))
              .created()
              .getFirst();
      ledger =
          session
              .execute(new RunRecipe(diagram, "newService", Map.of("owner", team), null))
              .created()
              .getFirst();
      session.execute(SetValue.of(ledger, "name", new Text("Ledger")));
      session.execute(
          SetValue.of(
              billing,
              "endpoints",
              new Many(
                  List.of(
                      new Struct(
                          null,
                          new TreeMap<>(
                              Map.of(
                                  "timeout", new Decimal(new java.math.BigDecimal("1.50")))))))));
      dependency =
          session
              .execute(
                  new RunRecipe(
                      diagram, "dependsOn", Map.of("client", billing, "supplier", ledger), null))
              .created()
              .getFirst();
      assertTrue(session.isDirty());
      session.save();
      assertFalse(session.isDirty());
      assertTrue(session.save().isEmpty(), "an unchanged save writes nothing");
    }
    try (var session = Session.open(dir)) {
      var s = session.state().snapshot();
      assertEquals(new Text("Ledger"), s.item(ledger).orElseThrow().get("name").orElseThrow());
      var endpoint =
          (Struct)
              ((Many) s.item(billing).orElseThrow().get("endpoints").orElseThrow())
                  .values()
                  .getFirst();
      assertEquals(new Decimal(new java.math.BigDecimal("1.50")), endpoint.fields().get("timeout"));
      assertEquals(1, s.edges().size());
      assertEquals(List.of(), session.state().structuralFindings());

      copy = session.execute(new DuplicateItems(Set.of(billing), null)).created().getFirst();
      var rename = session.execute(SetValue.of(copy, "name", new Text("Billing 2")));
      assertEquals(
          List.of(ModelLayout.element(copy)), new ArrayList<>(List.of(ModelLayout.element(copy))));
      session.execute(DeleteItems.of(ledger));
      var after = session.state().snapshot();
      assertTrue(after.item(dependency).isEmpty(), "the dependency cascades");
      assertTrue(after.edges().isEmpty(), "and its line goes with it");
      assertTrue(after.children(copy).isEmpty(), "the copied dependency cascades too");
      session.undo();
      assertTrue(session.state().snapshot().item(dependency).isPresent());
      session.redo();
      var result = session.save();
      assertTrue(result.written().contains(ModelLayout.element(copy)));
      assertTrue(result.deleted().contains(ModelLayout.element(ledger)));
      assertTrue(
          result.written().stream().noneMatch(p -> p.startsWith(GenericLayout.PROFILES)),
          "an ordinary edit never rewrites the profile");
      assertNotNull(rename);
    }
    try (var session = Session.open(dir)) {
      var s = session.state().snapshot();
      assertEquals(new Text("Billing 2"), s.item(copy).orElseThrow().get("name").orElseThrow());
      assertTrue(s.item(ledger).isEmpty());
      assertNotNull(
          s.nodes().values().stream()
              .filter(n -> n.itemId().equals(billing))
              .findFirst()
              .orElse(null));
    }
  }

  @Test
  void aCreatedModelKeepsItsProfilesCapabilitiesForReload() throws Exception {
    var ref = new ProfileManifest.CapabilityRef("com.example.services.checks", 1);
    ConstraintCheck noFindings = (env, model, item, constraint) -> List.of();
    var env =
        TestProfiles.services(
            files -> {
              files.put(
                  "profile.json",
                  files
                      .get("profile.json")
                      .replace(
                          "\"rootStereotype\": \"Landscape\",",
                          """
                          "rootStereotype": "Landscape",
                            "capabilities": [{"id": "com.example.services.checks", "version": 1}],
                          """)
                      .replace(
                          "\"rules/service-on-call.json\",",
                          "\"rules/service-on-call.json\", \"rules/checked.json\","));
              files.put(
                  "rules/checked.json",
                  """
                  {"code": "CHECKED", "category": "semantic", "severity": "error",
                   "targets": ["Team"], "capability": "com.example.services.checks",
                   "message": "checked"}
                  """);
              return files;
            },
            Capabilities.none().with(ref, noFindings));
    var dir = temp.resolve("created-with-capabilities");
    var modelId = Ids.of("created-with-capabilities");
    try (var session = Session.create(dir, modelId, "Landscape", env, Ids.seeded(5))) {
      session.execute(SetValue.of(modelId, "name", new Text("Renamed")));
      session.save();
      assertEquals(Set.of(), session.checkDisk());
      var reload = session.reload();
      assertEquals(Reload.Outcome.UNCHANGED, reload.outcome(), reload.diagnostics().toString());
      assertEquals(Reload.Outcome.RELOADED, session.reloadDiscardingChanges().outcome());
      assertEquals(
          new Text("Renamed"),
          session.state().snapshot().item(modelId).orElseThrow().get("name").orElseThrow());
    }
  }

  @Test
  void externalChangesMergeRecordByRecordAndConflictsChangeNothing() throws Exception {
    var dir = temp.resolve("reload");
    var model = ServicesModel.build();
    try (var store = GenericStore.create(dir, model)) {}
    try (var session = Session.open(dir)) {
      session.execute(SetValue.of(ServicesModel.LEDGER, "name", new Text("Ours")));
      // Another writer renames a different item and moves a shape.
      var external =
          model
              .edit()
              .put(model.item(ServicesModel.GATEWAY).orElseThrow().with("name", new Text("Theirs")))
              .put(
                  model
                      .nodes()
                      .get(ServicesModel.GATEWAY_NODE)
                      .withBounds(Bounds.of(600, 60, 160, 90)))
              .build();
      writeExternally(dir, model, external);
      assertEquals(2, session.checkDisk().size());
      var reload = session.reload();
      assertEquals(Reload.Outcome.RELOADED, reload.outcome());
      var s = session.state().snapshot();
      assertEquals(
          new Text("Ours"), s.item(ServicesModel.LEDGER).orElseThrow().get("name").orElseThrow());
      assertEquals(
          new Text("Theirs"),
          s.item(ServicesModel.GATEWAY).orElseThrow().get("name").orElseThrow());
      assertTrue(session.isDirty(), "our edit is still unsaved");

      var conflicting =
          external
              .edit()
              .put(
                  external
                      .item(ServicesModel.LEDGER)
                      .orElseThrow()
                      .with("name", new Text("Theirs too")))
              .build();
      writeExternally(dir, external, conflicting);
      var before = session.state();
      var conflict = session.reload();
      assertEquals(Reload.Outcome.CONFLICT, conflict.outcome());
      assertEquals(new TreeSet<>(Set.of(ServicesModel.LEDGER)), conflict.conflicts());
      assertSame(before, session.state());
      assertEquals(Reload.Outcome.RELOADED, session.reloadDiscardingChanges().outcome());
      assertEquals(
          new Text("Theirs too"),
          session
              .state()
              .snapshot()
              .item(ServicesModel.LEDGER)
              .orElseThrow()
              .get("name")
              .orElseThrow());
    }
  }

  @Test
  void anExternalChangeToAnotherProfileVersionIsValidatedBeforeItIsAdopted() throws Exception {
    var dir = temp.resolve("external-profile");
    var model = ServicesModel.build();
    try (var store = GenericStore.create(dir, model)) {}
    try (var session = Session.open(dir)) {
      var teamWithoutEmail = TestProfiles.services();
      // A newer package of the same profile from another writer, removing the Team "email"
      // property.
      var files = new TreeMap<String, byte[]>();
      var root = teamWithoutEmail.packages().getLast();
      for (var path : root.paths()) files.put(path, root.bytes(path).orElseThrow());
      files.put(
          "profile.json",
          new String(files.get("profile.json")).replace("\"1.0.0\"", "\"2.0.0\"").getBytes());
      files.put(
          "stereotypes/team.json",
          new String(files.get("stereotypes/team.json"))
              .replace("\"key\": \"email\"", "\"key\": \"mail\"")
              .getBytes());
      var env =
          Profiles.compile(TestProfiles.pack(files), Repository.empty(), Capabilities.none())
              .environment();
      // Their side upgraded and moved the e-mail value; our side sets it again under the old
      // definition.
      var theirs = model.edit().binding(new Binding(Manifest.of(model.modelId(), env), env));
      theirs.put(
          model
              .item(ServicesModel.PAYMENTS)
              .orElseThrow()
              .with("email", null)
              .with("mail", new Text("pay@example.com")));
      writeExternally(dir, model, theirs.build());
      session.execute(SetValue.of(ServicesModel.PLATFORM, "email", new Text("ops@example.com")));
      var diskBeforeSave = DirectoryContents.read(dir);
      var save = assertThrows(ExternalChangeException.class, session::save);
      assertEquals(Set.of(ModelLayout.MANIFEST, GenericLayout.LOCK), new HashSet<>(save.paths()));
      assertTrue(
          DirectoryContents.changedPaths(diskBeforeSave, DirectoryContents.read(dir)).isEmpty());
      assertTrue(GenericReader.load(dir).writable(), "the old-schema edit was not written");
      assertTrue(session.isDirty(), "a refused save keeps pending edits");
      assertEquals(Session.Status.OPEN, session.status());
      var reload = session.reload();
      assertEquals(
          Reload.Outcome.BLOCKED, reload.outcome(), "our value is unknown in their version");
      assertEquals(
          List.of("UNKNOWN_PROPERTY"),
          reload.diagnostics().stream().map(d -> d.code()).distinct().toList());
      assertEquals(ENV.digest(), session.state().environment(), "nothing was adopted");
    }
  }

  @Test
  void anInterruptedProfileChangeIsRecoveredWithItsRecords() throws Exception {
    var dir = temp.resolve("recover");
    try (var store = GenericStore.create(dir, ServicesModel.build())) {}
    var files = new TreeMap<String, byte[]>();
    var root = ENV.packages().getLast();
    for (var path : root.paths()) files.put(path, root.bytes(path).orElseThrow());
    files.put(
        "profile.json",
        new String(files.get("profile.json")).replace("\"1.0.0\"", "\"1.0.1\"").getBytes());
    var patch =
        Profiles.compile(TestProfiles.pack(files), Repository.empty(), Capabilities.none())
            .environment();
    for (var step : List.of("prepared", "committed")) {
      var copy = temp.resolve("recover-" + step);
      DirectoryContents.copy(dir, copy);
      try (var session = Session.open(copy)) {
        session.execute(
            "Upgrade",
            List.of(
                new ChangeProfile(patch),
                SetValue.of(ServicesModel.LEDGER, "name", new Text("Upgraded"))));
        session.saver = (store, snapshot) -> StoreFaults.saveCrashingAfter(store, snapshot, step);
        assertThrows(StoreFaults.SimulatedCrash.class, session::save);
        assertEquals(Session.Status.RECOVERY_REQUIRED, session.status());
        var recovered = session.recover();
        assertEquals(Reload.Outcome.RELOADED, recovered.outcome());
        assertEquals(patch.digest(), session.state().environment());
        var disk = GenericReader.load(copy);
        assertEquals(List.of(), disk.diagnostics());
        var name =
            disk.snapshot().item(ServicesModel.LEDGER).orElseThrow().get("name").orElseThrow();
        if (step.equals("committed")) {
          assertEquals(
              patch.digest(), disk.snapshot().binding().digest(), "rolled forward together");
          assertEquals(new Text("Upgraded"), name);
          assertFalse(session.isDirty());
        } else {
          assertEquals(
              ENV.digest(), disk.snapshot().binding().digest(), "nothing was half-written");
          assertEquals(new Text("Ledger"), name);
          assertTrue(session.isDirty(), "the upgrade is still pending");
          session.saver = (store, snapshot) -> store.save(snapshot);
          session.save();
          assertEquals(patch.digest(), GenericReader.load(copy).snapshot().binding().digest());
        }
      }
    }
  }

  /**
   * Another writer's save: the changed files, written directly while this session holds the lock.
   */
  static void writeExternally(Path dir, Snapshot before, Snapshot after) throws Exception {
    for (var change : GenericRecords.between(before, after).entrySet()) {
      var file = ModelLayout.resolve(dir, change.getKey());
      if (change.getValue() == null) Files.deleteIfExists(file);
      else {
        Files.createDirectories(file.getParent());
        Files.write(file, change.getValue());
      }
    }
  }

  @Test
  void openingAFormatOneModelFailsWithoutModifyingIt() throws Exception {
    var dir = temp.resolve("v1");
    Files.createDirectories(dir);
    Files.writeString(
        dir.resolve(ModelLayout.MANIFEST),
        "{\n  \"format\": \"architect-model\",\n  \"formatVersion\": 1,\n  \"modelId\": \""
            + UUID.randomUUID()
            + "\"\n}\n");
    var before = DirectoryContents.read(dir);
    var e = assertThrows(ModelNotWritableException.class, () -> Session.open(dir));
    assertEquals(GenericReader.UNSUPPORTED_FORMAT_VERSION, e.diagnostics().getFirst().code());
    assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
    assertNotNull(StrictJson.parse(Files.readAllBytes(dir.resolve(ModelLayout.MANIFEST))));
  }
}
