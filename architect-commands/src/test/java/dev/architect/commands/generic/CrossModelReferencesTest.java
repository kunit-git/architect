package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.*;
import dev.architect.testkit.Ids;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * References into another model of the project (docs/projects.md): a reference to a foreign item is
 * recorded in the model's reference table, validates against the other model, is an unresolved
 * warning (not a dangling error) without it, and the foreign item is never owned or edited.
 */
class CrossModelReferencesTest {
  /** Model A: the services sample, whose Payments team model B's service will reference. */
  static final Snapshot A = ServicesModel.build();

  static final UUID B = Ids.of("model-b");

  static StereotypeId s(String name) {
    return new StereotypeId(TestProfiles.SERVICES, name);
  }

  static ForeignModels project(Item... extra) {
    var byId = new HashMap<UUID, ForeignModels.Foreign>();
    for (var item : A.items())
      byId.put(item.id(), new ForeignModels.Foreign(A.modelId(), "A", item));
    for (var item : extra)
      byId.put(item.id(), new ForeignModels.Foreign(Ids.of("model-c"), "C", item));
    return id -> Optional.ofNullable(byId.get(id));
  }

  final Editor editor =
      new Editor(Snapshot.create(B, "B", TestProfiles.services()), Ids.seeded(3), 100, Map.of());
  final UUID team;
  final UUID service;

  CrossModelReferencesTest() {
    editor.setForeignModels(project());
    team =
        editor
            .execute(new CreateItem(s("Team"), B, Map.of("name", new Text("Search"))))
            .created()
            .getFirst();
    service =
        editor
            .execute(new CreateItem(s("Service"), team, Map.of("name", new Text("Indexer"))))
            .created()
            .getFirst();
  }

  List<String> codes(List<Finding> findings) {
    return findings.stream().map(f -> f.diagnostic().code()).toList();
  }

  @Test
  void aReferenceToAnotherModelIsRecordedAndValid() {
    editor.execute(SetValue.of(service, "onCall", new Ref(ServicesModel.PAYMENTS)));
    var snapshot = editor.state().snapshot();
    var table = ForeignRefs.of(snapshot);
    assertEquals(Set.of(ServicesModel.PAYMENTS), table.keySet());
    assertEquals(A.modelId(), table.get(ServicesModel.PAYMENTS).model());
    assertEquals("Payments", table.get(ServicesModel.PAYMENTS).name());
    assertEquals(s("Team"), table.get(ServicesModel.PAYMENTS).stereotype());
    assertEquals(List.of(), editor.state().structuralFindings());
    assertFalse(codes(editor.state().findings()).contains("UNRESOLVED_MODEL_REFERENCE"));

    // On its own, the model still validates: the foreign target is an unresolved warning.
    var alone = new SnapshotValidator().all(snapshot);
    assertEquals(
        List.of(), alone.stream().filter(f -> f.diagnostic().isError()).toList(), alone.toString());
    assertTrue(codes(alone).contains("UNRESOLVED_MODEL_REFERENCE"), alone.toString());

    editor.undo();
    assertEquals(Map.of(), ForeignRefs.of(editor.state().snapshot()), "undo removes the record");
  }

  @Test
  void foreignItemsAreNeverEditedOrOwned() {
    var edit =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(ServicesModel.PAYMENTS, "name", new Text("X"))));
    assertEquals("NOT_FOUND", edit.code());
    assertThrows(
        CommandException.class,
        () ->
            editor.execute(
                new CreateItem(
                    s("Service"), ServicesModel.PAYMENTS, Map.of("name", new Text("Y")))));
    assertTrue(ForeignRefs.of(editor.state().snapshot()).isEmpty());
  }

  @Test
  void anotherLanguageOrAMissingTargetIsRefused() {
    var other =
        new Item(
            Ids.of("thing"),
            null,
            null,
            null,
            StereotypeId.parse("org.other:Thing"),
            new TreeMap<>(),
            null);
    editor.setForeignModels(project(other));
    var foreignLanguage =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(service, "onCall", new Ref(other.id()))));
    assertEquals("CROSS_MODEL_PROFILE", foreignLanguage.code());
    var missing =
        assertThrows(
            CommandException.class,
            () -> editor.execute(SetValue.of(service, "onCall", new Ref(Ids.of("nowhere")))));
    assertEquals("DANGLING_REFERENCE", missing.code());
    assertTrue(ForeignRefs.of(editor.state().snapshot()).isEmpty(), "nothing was recorded");
  }

  @Test
  void aTargetDeletedInItsModelBecomesAWarning() {
    editor.execute(SetValue.of(service, "onCall", new Ref(ServicesModel.PAYMENTS)));
    // The other model no longer has the team.
    editor.setForeignModels(id -> Optional.empty());
    var findings = editor.state().findings();
    assertTrue(codes(findings).contains("UNRESOLVED_MODEL_REFERENCE"), findings.toString());
    assertEquals(List.of(), editor.state().structuralFindings());
    // Editing continues.
    editor.execute(SetValue.of(service, "name", new Text("Indexer 2")));
  }

  @Test
  void theReferenceTableFollowsRenamesAndDropsUnusedTargets() {
    editor.execute(SetValue.of(service, "onCall", new Ref(ServicesModel.PAYMENTS)));
    var label = new RefreshReferences().label();
    // Up to date: nothing happens.
    var revision = editor.state().revision();
    editor.execute(new RefreshReferences());
    assertEquals(revision, editor.state().revision());

    // Renamed in its own model: the cached name follows.
    var renamed =
        A.item(ServicesModel.PAYMENTS).orElseThrow().with("name", new Text("Billing & Payments"));
    var byId = new HashMap<UUID, ForeignModels.Foreign>();
    for (var item : A.items())
      byId.put(
          item.id(),
          new ForeignModels.Foreign(
              A.modelId(), "A", item.id().equals(renamed.id()) ? renamed : item));
    editor.setForeignModels(id -> Optional.ofNullable(byId.get(id)));
    var refreshed = editor.execute(new RefreshReferences());
    assertEquals(label, refreshed.transaction().label());
    assertEquals(
        "Billing & Payments",
        ForeignRefs.of(editor.state().snapshot()).get(ServicesModel.PAYMENTS).name());

    // Unavailable: the last known entry stays while it is used.
    editor.setForeignModels(id -> Optional.empty());
    editor.execute(new RefreshReferences());
    assertEquals(
        "Billing & Payments",
        ForeignRefs.of(editor.state().snapshot()).get(ServicesModel.PAYMENTS).name());

    // No longer referenced: removed.
    editor.execute(SetValue.of(service, "onCall", null));
    assertTrue(ForeignRefs.of(editor.state().snapshot()).containsKey(ServicesModel.PAYMENTS));
    editor.execute(new RefreshReferences());
    assertEquals(Map.of(), ForeignRefs.of(editor.state().snapshot()));
    editor.undo();
    assertTrue(ForeignRefs.of(editor.state().snapshot()).containsKey(ServicesModel.PAYMENTS));
  }

  @Test
  void aDiagramShowsAForeignElementReadOnly() {
    var map =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), B, "Search map"))
            .created()
            .getFirst();
    var node =
        editor
            .execute(
                new AddNode(
                    map, ServicesModel.PAYMENTS, dev.architect.model.Bounds.of(0, 0, 300, 200)))
            .created()
            .getFirst();
    var state = editor.state();
    assertTrue(ForeignRefs.of(state.snapshot()).containsKey(ServicesModel.PAYMENTS), "declared");
    assertFalse(state.snapshot().contains(ServicesModel.PAYMENTS), "not copied into the model");
    assertEquals(List.of(), state.structuralFindings());
    assertFalse(codes(state.findings()).contains("UNRESOLVED_MODEL_REFERENCE"));
    assertEquals(
        "Payments",
        state
            .shown()
            .item(ServicesModel.PAYMENTS)
            .flatMap(i -> i.get("name"))
            .map(v -> ((Text) v).value())
            .orElse(null),
        "drawn from the other model");
    assertEquals(ServicesModel.PAYMENTS, state.shown().nodes().get(node).itemId());

    // Outside the project the view is an unresolved warning, not an error.
    var alone = new SnapshotValidator().all(state.snapshot());
    assertEquals(
        List.of(), alone.stream().filter(f -> f.diagnostic().isError()).toList(), alone.toString());
    assertTrue(codes(alone).contains("UNRESOLVED_MODEL_REFERENCE"), alone.toString());

    // An item no model of the project has is still refused.
    var missing =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new AddNode(
                        map, Ids.of("nowhere"), dev.architect.model.Bounds.of(0, 0, 10, 10))));
    assertEquals("NOT_FOUND", missing.code());
  }
}
