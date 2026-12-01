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
      new Editor(Snapshot.create(B, "B", TestProfiles.services()), Ids.seeded(3), 100);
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
  void foreignItemsAreNeverEditedOwnedMovedOrCopied() {
    var payments = ServicesModel.PAYMENTS;
    var item = A.item(payments).orElseThrow();
    var edits = new LinkedHashMap<String, Edit>();
    edits.put("set", SetValue.of(payments, "name", new Text("X")));
    edits.put("delete", new DeleteItems(Set.of(payments)));
    edits.put("move it here", new MoveItem(payments, B));
    edits.put("move into it", new MoveItem(service, payments));
    edits.put("retype", new Retype(payments, s("Team")));
    edits.put("reorder", new Reorder(payments, null));
    edits.put("duplicate it", new DuplicateItems(Set.of(payments), B));
    edits.put("duplicate into it", new DuplicateItems(Set.of(service), payments));
    edits.put(
        "create in it", new CreateItem(s("Service"), payments, Map.of("name", new Text("Y"))));
    // A record of this model with its ID would take its place here: a local, edited copy.
    edits.put(
        "create with its ID",
        new CreateItem(payments, s("Team"), B, null, Map.of("name", new Text("Copy"))));
    edits.put(
        "import with its ID",
        new ImportItems(
            "Import",
            List.of(new Item(payments, B, item.stereotype(), Map.of("name", new Text("Copy"))))));
    var before = editor.state().snapshot();
    edits.forEach(
        (what, edit) -> {
          var e = assertThrows(CommandException.class, () -> editor.execute(edit), what);
          assertEquals("FOREIGN_READ_ONLY", e.code(), what);
          assertTrue(e.getMessage().contains("belongs to the model 'A'"), e.getMessage());
          assertEquals(before, editor.state().snapshot(), what + " changed nothing");
        });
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
  void aReferenceBoxUsesOnlyTheSelectedForeignItemAndSurvivesAnUnavailableSource() {
    var target =
        new Item(
            Ids.of("foreign block"),
            null,
            StereotypeId.parse("org.other:Block"),
            Map.of("title", new Text("Controller")));
    var external = new ForeignModels.Foreign(Ids.of("foreign model"), "Design", target);
    editor.setForeignModels(
        new ForeignModels() {
          public Optional<Foreign> find(UUID id) {
            return id.equals(target.id()) ? Optional.of(external) : Optional.empty();
          }

          public String sourceName(Foreign f, dev.architect.profiles.ProfileEnvironment fallback) {
            return ((Text) f.item().values().get("title")).value();
          }

          public List<Foreign> all() {
            throw new AssertionError(
                "Placing a cross-profile reference should only resolve its target");
          }
        });
    var map =
        editor
            .execute(
                new CreateDiagram(new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), B, "Map"))
            .created()
            .getFirst();
    var result = editor.execute(new ShowWithContents(map, target.id(), null));
    var snapshot = editor.state().snapshot();
    assertEquals(
        NodeView.FOREIGN_REFERENCE,
        snapshot.nodes().get(result.created().getFirst()).presentation());
    assertEquals("Controller", snapshot.foreignRefs().get(target.id()).name());
    assertTrue(MappingQuestions.of(snapshot, snapshot.environment(), Map.of()).isEmpty());
    assertEquals(List.of(), editor.state().structuralFindings());
    editor.setForeignModels(ForeignModels.NONE);
    assertTrue(codes(editor.state().findings()).contains("UNRESOLVED_MODEL_REFERENCE"));
    assertEquals(List.of(), editor.state().structuralFindings());
    editor.execute(new RefreshReferences());
    assertEquals(snapshot, editor.state().snapshot());
    editor.undo();
    assertTrue(editor.state().snapshot().foreignRefs().isEmpty());
    assertTrue(editor.state().snapshot().nodes().isEmpty());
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
  void anotherModelsElementIsShownWithItsContentsAndRelationships() {
    var all = new ArrayList<ForeignModels.Foreign>();
    for (var item : A.items()) all.add(new ForeignModels.Foreign(A.modelId(), "A", item));
    editor.setForeignModels(
        new ForeignModels() {
          @Override
          public Optional<Foreign> find(UUID id) {
            return all.stream().filter(f -> f.item().id().equals(id)).findFirst();
          }

          @Override
          public List<Foreign> all() {
            return all;
          }
        });
    var map =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), B, "Search map"))
            .created()
            .getFirst();
    var result =
        editor.execute(
            new ShowWithContents(
                map, ServicesModel.PAYMENTS, dev.architect.model.Point.of(20, 20)));
    var state = editor.state();
    var s = state.snapshot();
    var nodes = new HashMap<UUID, dev.architect.model.generic.NodeView>();
    for (var n : s.nodes().values()) if (n.diagramId().equals(map)) nodes.put(n.itemId(), n);
    assertEquals(
        Set.of(ServicesModel.PAYMENTS, ServicesModel.BILLING, ServicesModel.LEDGER),
        nodes.keySet());
    var frame = nodes.get(ServicesModel.PAYMENTS);
    assertNull(frame.parentId());
    assertEquals(frame.id(), nodes.get(ServicesModel.BILLING).parentId(), "nested in the team");
    assertEquals(frame.id(), nodes.get(ServicesModel.LEDGER).parentId());
    var b = nodes.get(ServicesModel.BILLING).bounds();
    assertTrue(
        b.x().doubleValue() + b.width().doubleValue() <= frame.bounds().width().doubleValue(),
        "the frame grew to hold its contents");
    var edges =
        s.edges().values().stream()
            .filter(e -> e.diagramId().equals(map))
            .map(dev.architect.model.generic.EdgeView::itemId)
            .toList();
    assertTrue(edges.contains(ServicesModel.BILLING_TO_LEDGER), edges.toString());
    // The event bus joins the same two services: it is routed beside the dependency.
    var lines = s.edges().values().stream().filter(e -> e.diagramId().equals(map)).toList();
    assertEquals(2, lines.size(), lines.toString());
    assertEquals(1, lines.stream().filter(e -> !e.points().isEmpty()).count(), lines.toString());
    assertEquals(nodes.size() + edges.size(), result.created().size());
    assertTrue(
        ForeignRefs.of(s)
            .keySet()
            .containsAll(
                List.of(
                    ServicesModel.PAYMENTS,
                    ServicesModel.BILLING,
                    ServicesModel.LEDGER,
                    ServicesModel.BILLING_TO_LEDGER)),
        "every shown element is declared");
    assertFalse(s.contains(ServicesModel.BILLING), "nothing is copied");
    assertEquals(List.of(), state.structuralFindings());
    assertFalse(
        codes(state.findings()).contains("UNRESOLVED_MODEL_REFERENCE"),
        state.findings().toString());
    assertTrue(
        state.shown().item(ServicesModel.BILLING_TO_LEDGER).isPresent(), "the line is drawn");

    // Outside the project every view and line is an unresolved warning, never an error.
    var alone = new SnapshotValidator().all(s);
    assertEquals(
        List.of(), alone.stream().filter(f -> f.diagnostic().isError()).toList(), alone.toString());

    // Saving keeps every shown element, lines included, in the table.
    editor.execute(new RefreshReferences());
    assertTrue(
        ForeignRefs.of(editor.state().snapshot()).containsKey(ServicesModel.BILLING_TO_LEDGER));

    var again =
        assertThrows(
            CommandException.class,
            () -> editor.execute(new ShowWithContents(map, ServicesModel.PAYMENTS, null)));
    assertEquals("INVALID_PLACEMENT", again.code());
    editor.undo();
    assertTrue(editor.state().snapshot().nodes().isEmpty());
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

  /**
   * A recipe may take another model's shown element as an input: this model's service depends on
   * the other model's, and the dependency, owned by the client, is this model's.
   */
  @Test
  void aRecipeConnectsThisModelsElementToAForeignOne() {
    var map =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), B, "Search map"))
            .created()
            .getFirst();
    editor.execute(new AddNode(map, service, dev.architect.model.Bounds.of(0, 0, 120, 60)));
    editor.execute(
        new AddNode(map, ServicesModel.BILLING, dev.architect.model.Bounds.of(300, 0, 120, 60)));

    var result =
        editor.execute(
            new RunRecipe(
                map,
                "dependsOn",
                Map.of("client", service, "supplier", ServicesModel.BILLING),
                dev.architect.model.Point.of(0, 0)));

    var state = editor.state();
    var s = state.snapshot();
    var dependency =
        result.created().stream().map(s::item).flatMap(Optional::stream).findFirst().orElseThrow();
    assertEquals(s("DependsOn"), dependency.stereotype());
    assertEquals(service, dependency.ownerId(), "the client owns it");
    assertEquals(Optional.of(new Ref(ServicesModel.BILLING)), dependency.get("supplier"));
    assertFalse(s.contains(ServicesModel.BILLING), "the supplier is not copied");
    assertTrue(
        s.edges().values().stream()
            .anyMatch(e -> e.diagramId().equals(map) && e.itemId().equals(dependency.id())),
        "the line is drawn");
    assertEquals(List.of(), state.structuralFindings());
    assertFalse(
        codes(state.findings()).contains("UNRESOLVED_MODEL_REFERENCE"),
        state.findings().toString());

    // The foreign input is still checked against the recipe's targets: a team is not a service.
    editor.execute(
        new AddNode(map, ServicesModel.PAYMENTS, dev.architect.model.Bounds.of(0, 300, 300, 200)));
    var wrong =
        assertThrows(
            CommandException.class,
            () ->
                editor.execute(
                    new RunRecipe(
                        map,
                        "dependsOn",
                        Map.of("client", service, "supplier", ServicesModel.PAYMENTS),
                        dev.architect.model.Point.of(0, 0))));
    assertTrue(wrong.getMessage().contains("is not one of"), wrong.getMessage());
  }
}
