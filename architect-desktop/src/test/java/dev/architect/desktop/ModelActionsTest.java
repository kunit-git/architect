package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.SampleModels;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Desktop workflows through {@link ModelActions} with scripted dialog answers. */
class ModelActionsTest {
  @TempDir Path temp;
  Workspace workspace;
  UserSettings settings;
  ScriptedDialogs dialogs;
  List<String> status;
  ModelActions actions;
  List<UUID> selected;

  @BeforeEach
  void setUp() {
    workspace = new Workspace(-1);
    settings = UserSettings.load(temp.resolve("config"));
    dialogs = new ScriptedDialogs();
    status = new ArrayList<>();
    actions = new ModelActions(workspace, settings, dialogs, status::add);
    selected = new ArrayList<>();
    actions.setSelector(selected::add);
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(workspace::close);
  }

  static Function<List<Dialogs.Choice>, UUID> named(String label) {
    return choices ->
        choices.stream()
            .filter(c -> c.label().equals(label))
            .findFirst()
            .orElseThrow(() -> new AssertionError(label + " not offered: " + choices))
            .id();
  }

  ModelState state() {
    return workspace.state();
  }

  Element element(UUID id) {
    return state().snapshot().elements().get(id);
  }

  UUID lastSelected() {
    return selected.getLast();
  }

  @Test
  void aModelIsCreatedOrganizedEditedValidatedSavedAndReopened() throws Exception {
    var dir = temp.resolve("Shop ✓");
    Edt.run(
        () -> {
          dialogs.then(dir, "Shop");
          assertTrue(actions.newModel());
          var model = state().snapshot().modelId();
          assertEquals(List.of(dir.toAbsolutePath()), settings.recentModels());
          assertTrue(Files.exists(dir.resolve("architect-model.json")));

          dialogs.then("Ordering");
          assertTrue(actions.createElement(model, ElementKind.PACKAGE));
          var ordering = lastSelected();
          dialogs.then("Order");
          assertTrue(actions.createElement(model, ElementKind.CLASS));
          var order = lastSelected();
          dialogs.then("LineItem");
          assertTrue(actions.createElement(ordering, ElementKind.CLASS));
          var lineItem = lastSelected();
          dialogs.then("Types");
          actions.createElement(model, ElementKind.PACKAGE);
          var types = lastSelected();
          dialogs.then("String");
          actions.createElement(types, ElementKind.PRIMITIVE_TYPE);
          var string = lastSelected();
          dialogs.then("number");
          actions.createElement(order, ElementKind.ATTRIBUTE);
          var number = lastSelected();
          dialogs.then("total");
          actions.createElement(order, ElementKind.ATTRIBUTE);
          var total = lastSelected();

          assertTrue(actions.move(List.of(TreeRef.element(order)), ordering));
          assertEquals(ordering, element(order).ownerId());
          assertTrue(actions.rename(order, "PurchaseOrder"));
          assertEquals("PurchaseOrder", Labels.name(state(), order));

          // Reorder ordered members from the keyboard.
          assertTrue(actions.reorder(TreeRef.element(total), true));
          assertEquals(
              List.of(total, number), state().children(order).stream().map(Element::id).toList());
          assertFalse(actions.reorder(TreeRef.element(total), true), "already first");

          dialogs.then(named("LineItem"));
          assertTrue(actions.createRelationship(order, ElementKind.ASSOCIATION));
          var association = (Association) element(lastSelected());
          assertEquals(order, association.ownerId(), "owned by its source, end 0");
          assertEquals(lineItem, association.ends().get(1).typeId());
          dialogs.then("Overview");
          assertTrue(actions.createDiagram(ordering, DiagramKind.CLASS_DIAGRAM));
          assertTrue(state().snapshot().diagrams().containsKey(lastSelected()));

          assertTrue(
              actions
                  .tryExecute("Set type", List.of(new SetProperty(number, "typeId", string)))
                  .isEmpty());
          assertEquals(List.of(), actions.validate());
          assertEquals("Validation: no problems", status.getLast());
          assertTrue(actions.save());
          assertFalse(workspace.session().isDirty());

          // Reopen: identities, containment and names survive.
          dialogs.then();
          assertTrue(actions.closeModel());
          assertFalse(workspace.isOpen());
          assertTrue(actions.openPath(dir));
          assertEquals("PurchaseOrder", Labels.name(state(), order));
          assertEquals(ordering, element(order).ownerId());
          assertEquals(string, ((UmlAttribute) element(number)).typeId());
          // The association to LineItem is owned by Order too (its source), after its attributes.
          assertEquals(
              List.of(total, number),
              state().children(order).stream()
                  .filter(UmlAttribute.class::isInstance)
                  .map(Element::id)
                  .toList());
          assertEquals(model, state().snapshot().modelId());
        });
    assertTrue(dialogs.errors.isEmpty(), dialogs.errors.toString());
  }

  @Test
  void invalidMovesAndRejectedEditsAreExplainedAndChangeNothing() throws Exception {
    Fixtures.orders(temp.resolve("m"));
    Edt.run(
        () -> {
          assertTrue(actions.openPath(temp.resolve("m")));
          var before = state();
          assertFalse(actions.move(List.of(TreeRef.element(SALES)), ORDERING));
          assertEquals(
              "Cannot move: Package 'Sales' cannot be moved into itself or one of its descendants",
              dialogs.errors.getLast());
          assertFalse(actions.move(List.of(TreeRef.element(ORDER)), ORDER_NUMBER));
          assertTrue(dialogs.errors.getLast().contains("cannot be owned by a Attribute"));
          assertFalse(actions.rename(ORDER, " "));
          assertTrue(
              dialogs.errors.getLast().contains("[INVALID_VALUE]"), dialogs.errors.getLast());
          assertSame(before, state(), "rejected edits leave the same state");
          // A move the command engine rejects for a reference rule is explained too.
          dialogs.then(named("Order"));
          assertTrue(actions.createRelationship(PRIORITY_ORDER, ElementKind.GENERALIZATION));
          var generalization = lastSelected();
          assertFalse(actions.move(List.of(TreeRef.element(generalization)), PRICED));
          assertTrue(dialogs.errors.getLast().startsWith("Cannot move"), dialogs.errors.getLast());
        });
  }

  @Test
  void associationPickerAllowsTheOnlyClassToReferenceItself() throws Exception {
    Edt.run(
        () -> {
          workspace.create(temp.resolve("m"), "Model");
          var root = state().snapshot().modelId();
          var person =
              workspace
                  .execute(CreateElement.named(ElementKind.CLASS, root, "Person"))
                  .created()
                  .getFirst();
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertEquals(
                        List.of(person), choices.stream().map(Dialogs.Choice::id).toList());
                    return person;
                  });
          assertTrue(actions.createRelationship(person, ElementKind.ASSOCIATION));
          var association = (Association) element(lastSelected());
          assertEquals(
              List.of(person, person),
              association.ends().stream().map(AssociationEnd::typeId).toList());
          assertEquals(List.of(), state().diagnostics());
          actions.undo();
          assertNull(element(association.id()));
          actions.redo();
          assertEquals(association, element(association.id()));

          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    assertTrue(choices.isEmpty(), "self-generalization is still excluded");
                    return null;
                  });
          assertFalse(actions.createRelationship(person, ElementKind.GENERALIZATION));
        });
  }

  @Test
  void deletionShowsItsImpactAndIsOneUndoableTransaction() throws Exception {
    Fixtures.orders(temp.resolve("m"));
    Edt.run(
        () -> {
          actions.openPath(temp.resolve("m"));
          var before = state().snapshot();
          dialogs.then(false);
          assertFalse(actions.delete(List.of(TreeRef.element(ORDERING))));
          assertTrue(dialogs.last().contains("Delete 'Ordering'?"), dialogs.last());
          assertTrue(dialogs.last().contains("diagram(s)"));
          assertSame(before, state().snapshot());
          dialogs.then(true);
          assertTrue(actions.delete(List.of(TreeRef.element(ORDERING))));
          assertFalse(state().snapshot().elements().containsKey(ORDER));
          assertFalse(state().snapshot().diagrams().containsKey(OVERVIEW));
          // Deleting a diagram keeps the elements it shows.
          dialogs.then(true);
          actions.delete(List.of(TreeRef.diagramRef(SERVICES)));
          assertTrue(state().snapshot().elements().containsKey(ORDER_SERVICE));
          actions.undo();
          actions.undo();
          assertEquals(before.elements(), state().snapshot().elements());
          assertEquals(before.diagrams(), state().snapshot().diagrams());
          actions.redo();
          assertFalse(state().snapshot().elements().containsKey(ORDER));
          assertTrue(status.getLast().startsWith("Redid"));
        });
  }

  @Test
  void duplicateAndMoveToUseTheSharedCommandEngine() throws Exception {
    Fixtures.orders(temp.resolve("m"));
    Edt.run(
        () -> {
          actions.openPath(temp.resolve("m"));
          assertTrue(actions.duplicate(TreeRef.element(ORDER)));
          var copy = lastSelected();
          assertEquals("Order copy", Labels.name(state(), copy));
          // Move to… offers only valid owners.
          dialogs.then(
              (Function<List<Dialogs.Choice>, UUID>)
                  choices -> {
                    var ids = choices.stream().map(Dialogs.Choice::id).toList();
                    assertTrue(ids.contains(TYPES));
                    assertFalse(ids.contains(ORDER_NUMBER), "attributes cannot own classes");
                    assertFalse(ids.contains(ORDERING), "already the owner");
                    return TYPES;
                  });
          assertTrue(actions.moveTo(List.of(TreeRef.element(copy))));
          assertEquals(TYPES, element(copy).ownerId());
          assertEquals(2, workspace.session().history().size());
          assertTrue(workspace.session().nextUndo().orElseThrow().label().startsWith("Move"));
        });
  }

  @Test
  void closingAskedAboutUnsavedChanges() throws Exception {
    var dir = Fixtures.orders(temp.resolve("m"));
    Edt.run(
        () -> {
          actions.openPath(dir);
          actions.rename(ORDER, "Changed");
          dialogs.then(Dialogs.Unsaved.CANCEL);
          assertFalse(actions.closeModel());
          assertTrue(workspace.isOpen());
          dialogs.then(Dialogs.Unsaved.DISCARD);
          assertTrue(actions.closeModel());
          actions.openPath(dir);
          assertEquals("Order", Labels.name(state(), ORDER), "discarded");
          actions.rename(ORDER, "Saved");
          dialogs.then(Dialogs.Unsaved.SAVE);
          assertTrue(actions.closeModel());
          actions.openPath(dir);
          assertEquals("Saved", Labels.name(state(), ORDER));
          // Opening another model closes this one first (asking only if dirty).
          var other = Fixtures.orders(temp.resolve("other"));
          assertTrue(actions.openPath(other));
          // macOS resolves /var to /private/var; compare real paths.
          assertEquals(other.toRealPath(), workspace.session().root().toRealPath());
        });
  }

  @Test
  void openingExplainsLocksMissingFoldersAndStorageErrors() throws Exception {
    var dir = Fixtures.orders(temp.resolve("m"));
    try (var holder = ModelSession.open(dir)) {
      Edt.run(() -> assertFalse(actions.openPath(dir)));
      assertTrue(dialogs.errors.getLast().startsWith("Model is in use"));
    }
    settings.addRecent(temp.resolve("gone"));
    Edt.run(() -> assertFalse(actions.openPath(temp.resolve("gone"))));
    assertTrue(dialogs.errors.getLast().contains("does not exist"), dialogs.errors.getLast());
    assertTrue(settings.recentModels().isEmpty(), "missing folders leave the recent list");
    Files.writeString(dir.resolve("architect-model.json"), "{ broken");
    Edt.run(() -> assertFalse(actions.openPath(dir)));
    assertTrue(
        dialogs.errors.getLast().startsWith("Model cannot be edited"), dialogs.errors.getLast());
  }

  @Test
  void anInterruptedSaveIsRecoveredBeforeOpening() throws Exception {
    var dir = Fixtures.orders(temp.resolve("m"));
    // Leave a committed journal behind, as a crash during a save would.
    try (var store = ModelStore.open(dir)) {
      var edited =
          SampleModels.orders()
              .edit()
              .put(
                  new UmlPackage(
                      UUID.randomUUID(),
                      MODEL,
                      "Recovered",
                      Visibility.PUBLIC,
                      "",
                      Extensions.NONE))
              .build();
      assertThrows(
          StoreFaults.SimulatedCrash.class,
          () -> StoreFaults.saveCrashingAfter(store, edited, "committed"));
    }
    dialogs.then(false);
    Edt.run(() -> assertFalse(actions.openPath(dir)));
    assertTrue(dialogs.last().startsWith("confirm: Interrupted save"));
    dialogs.then(true);
    Edt.run(() -> assertTrue(actions.openPath(dir)));
    assertEquals(1, state().index().named("Recovered").size(), "the committed save was completed");
  }

  @Test
  void savingNeverOverwritesExternalChangesAndOffersReload() throws Exception {
    var dir = Fixtures.orders(temp.resolve("m"));
    Edt.run(() -> actions.openPath(dir));
    Edt.run(() -> actions.rename(CUSTOMER, "Client"));
    // Another tool (for example Git) changes a different record on disk.
    var external =
        SampleModels.orders()
            .edit()
            .put(
                new UmlClass(
                    LINE_ITEM, ORDERING, "Line", Visibility.PUBLIC, false, "", Extensions.NONE))
            .build();
    writeExternally(dir, SampleModels.orders(), external);
    // The save touches only the renamed record, so it succeeds without overwriting the other.
    Edt.run(() -> assertTrue(actions.save()));
    assertTrue(dialogs.asked.isEmpty());
    Edt.run(() -> assertTrue(actions.reload()));
    assertEquals("Line", Labels.name(state(), LINE_ITEM), "merged");
    assertEquals("Client", Labels.name(state(), CUSTOMER), "edit kept");
    assertFalse(workspace.session().isDirty());

    // The same record changed on both sides: nothing is chosen silently.
    Edt.run(() -> actions.rename(LINE_ITEM, "Mine"));
    var base = workspace.session().state().snapshot();
    var theirs =
        base.edit()
            .put(
                new UmlClass(
                    LINE_ITEM, ORDERING, "Theirs", Visibility.PUBLIC, false, "", Extensions.NONE))
            .build();
    writeExternally(dir, workspaceCleanSnapshot(dir), theirs);
    dialogs.then(0, 2);
    Edt.run(() -> assertFalse(actions.save()));
    assertTrue(dialogs.last().startsWith("choose: Conflicting changes"), dialogs.last());
    assertEquals("Mine", Labels.name(state(), LINE_ITEM), "cancel keeps the in-memory edit");
    var copy = temp.resolve("copy");
    dialogs.then(0, copy);
    Edt.run(() -> assertTrue(actions.reload()));
    assertTrue(Files.exists(copy.resolve("architect-model.json")), "work saved as a copy first");
    assertEquals("Theirs", Labels.name(state(), LINE_ITEM));
    try (var saved = ModelSession.open(copy)) {
      assertEquals("Mine", Labels.name(saved.state(), LINE_ITEM));
    }
  }

  private ModelSnapshot workspaceCleanSnapshot(Path dir) {
    return ModelReader.load(dir).snapshot();
  }

  /** Writes the difference between two snapshots directly, as Git would. */
  private void writeExternally(Path dir, ModelSnapshot base, ModelSnapshot edited)
      throws Exception {
    for (var change : DirtyRecords.between(base, edited).entrySet()) {
      var file = ModelLayout.resolve(dir, change.getKey());
      Files.createDirectories(file.getParent());
      Files.write(file, change.getValue());
    }
  }

  @Test
  void aProfileModelOpensInItsOwnWindowAndTheUmlModelStaysOpen() throws Exception {
    var uml = temp.resolve("uml");
    var profileModel = temp.resolve("landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            profileModel, dev.architect.testkit.ServicesModel.build())) {}
    var opened = new ArrayList<Path>();
    actions.setProfileWindows(
        new ModelActions.ProfileWindows() {
          @Override
          public boolean open(Path dir) {
            opened.add(dir);
            return true;
          }

          @Override
          public void newModel() {}

          @Override
          public void preview() {}
        });
    Edt.run(
        () -> {
          workspace.create(uml, "Shop");
          assertTrue(actions.openPath(profileModel));
          assertEquals(List.of(profileModel), opened);
          assertTrue(workspace.isOpen(), "the UML model was not closed");
          assertEquals(1, settings.recentModels().size(), "remembered as a recent model");
        });
  }
}
