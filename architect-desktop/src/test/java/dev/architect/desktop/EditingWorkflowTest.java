package dev.architect.desktop;

import static dev.architect.profile.uml.UmlSamples.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.architect.commands.generic.*;
import dev.architect.diagrams.Arrange;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.Routing;
import dev.architect.model.Diagnostic;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Value;
import dev.architect.profile.uml.Uml;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Editing conveniences of the desktop on a UML-profile model: clipboard in the tree and on
 * diagrams, rename, duplicate, move and reorder, scoped search, usages, the documentation view
 * (items and diagrams) and the problems view.
 */
class EditingWorkflowTest {
  @TempDir Path temp;
  ScriptedDialogs dialogs;
  ProfileModelPanel panel;
  Path dir;

  @BeforeEach
  void setUp() throws Exception {
    dir = UmlWindows.orders(temp.resolve("orders"));
    dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs);
          assertTrue(panel.open(dir));
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(() -> panel.workspace().close());
  }

  Snapshot snapshot() {
    return panel.workspace().state().snapshot();
  }

  int undoDepth() {
    return panel.workspace().session().editor().history().size();
  }

  void run(String action) {
    panel.action(action).actionPerformed(null);
  }

  List<UUID> named(String kind, String name) {
    return snapshot().items().stream()
        .filter(i -> i.stereotype().name().equals(kind))
        .filter(i -> UmlWindows.name(snapshot(), i.id()).equals(name))
        .map(i -> i.id())
        .toList();
  }

  @Test
  void valueSpecificationsAndConstraintsAreCreatedInTheirRoles() throws Exception {
    Edt.run(
        () -> {
          // An attribute's default value is a value specification it owns (4c).
          assertTrue(panel.tree().select(ORDER_NUMBER));
          var creation = panel.creations().stream().map(ProfileModelPanel.Creation::label).toList();
          assertTrue(
              creation.containsAll(List.of("Integer literal", "Opaque expression")),
              creation.toString());
          var literal =
              panel.createItem(ORDER_NUMBER, dev.architect.profile.uml.Uml.id("LiteralString"));
          assertNotNull(literal, panel.status());
          var number = snapshot().item(ORDER_NUMBER).orElseThrow();
          assertEquals(
              Optional.of(new Value.Text("- number : String = \"\"")),
              snapshot().environment().value(snapshot(), number, "signature"));
          // A package holds string expressions as packaged elements or as its name expression.
          assertTrue(panel.tree().select(SALES));
          creation = panel.creations().stream().map(ProfileModelPanel.Creation::label).toList();
          assertTrue(
              creation.containsAll(
                  List.of(
                      "String expression (packaged elements)",
                      "String expression (name expression)",
                      "Constraint",
                      "Comment")),
              creation.toString());
          // Diagrams come first; then elements by the diagram types whose palettes draw them, with
          // those every palette draws as general.
          var creations = panel.creations();
          assertEquals(ProfileModelPanel.DIAGRAMS, creations.getFirst().group());
          java.util.function.Function<String, List<String>> groupsOf =
              label ->
                  creations.stream()
                      .filter(c -> c.label().equals(label))
                      .map(ProfileModelPanel.Creation::group)
                      .toList();
          assertTrue(
              groupsOf.apply("Class").contains("Class diagram"),
              groupsOf.apply("Class").toString());
          assertEquals(List.of(ProfileModelPanel.GENERAL), groupsOf.apply("Comment"));
          // The New Element dialog groups its choices and creates the one picked.
          dialogs.then(
              (java.util.function.Function<List<Dialogs.Choice>, UUID>)
                  choices ->
                      choices.stream()
                          .filter(c -> c.label().equals("String expression (name expression)"))
                          .findFirst()
                          .orElseThrow()
                          .id());
          panel.newElement();
          var expression =
              snapshot().children(SALES).stream()
                  .filter(i -> i.stereotype().name().equals("StringExpression"))
                  .findFirst()
                  .orElseThrow();
          // The more specific role is the default, so it is not stored.
          assertNull(expression.ownerRole());
          var sales = snapshot().item(SALES).orElseThrow();
          assertEquals("nameExpression", snapshot().environment().ownerRole(sales, expression));

          // Required references are picked first: an interval's bounds, an instance value's
          // instance (the model has no object to pick).
          java.util.function.Function<List<Dialogs.Choice>, UUID> first =
              choices -> choices.getFirst().id();
          dialogs.then(first).then(first);
          var interval = panel.createItem(SALES, dev.architect.profile.uml.Uml.id("Interval"));
          assertNotNull(interval, panel.status());
          var bounds = snapshot().item(interval).orElseThrow();
          assertTrue(bounds.values().containsKey("min") && bounds.values().containsKey("max"));
          assertNull(
              panel.createItem(ORDER_NUMBER, dev.architect.profile.uml.Uml.id("InstanceValue")));
          assertTrue(panel.status().startsWith("No item can be the instance"), panel.status());
        });
  }

  @Test
  void nonvisualContentIsCreatedInTheTree() throws Exception {
    Edt.run(
        () -> {
          java.util.function.Function<List<Dialogs.Choice>, UUID> first =
              choices -> choices.getFirst().id();
          // An extension is a connection owned by its stereotype; its metaclass is picked.
          var profile = panel.createItem(snapshot().modelId(), Uml.id("Profile"));
          var stereotype = panel.createItem(profile, Uml.id("Stereotype"));
          assertTrue(panel.tree().select(stereotype));
          var creation = panel.creations().stream().map(ProfileModelPanel.Creation::label).toList();
          assertTrue(creation.contains("Extension"), creation.toString());
          dialogs.then(
              (java.util.function.Function<List<Dialogs.Choice>, UUID>)
                  choices ->
                      choices.stream()
                          .filter(c -> c.label().equals("Class"))
                          .findFirst()
                          .orElseThrow()
                          .id());
          var extension = panel.createItem(stereotype, Uml.id("Extension"));
          assertNotNull(extension, panel.status());
          assertEquals(
              new Value.Literal("Class"),
              snapshot().item(extension).orElseThrow().values().get("metaclass"));
          assertTrue(dialogs.last().startsWith("pick: Metaclass of the new Extension"));

          // A protocol conformance picks its general machine, the end it does not own.
          var general = panel.createItem(SALES, Uml.id("ProtocolStateMachine"));
          var specific = panel.createItem(SALES, Uml.id("ProtocolStateMachine"));
          dialogs.then(general);
          var conformance = panel.createItem(specific, Uml.id("ProtocolConformance"));
          assertNotNull(conformance, panel.status());
          assertEquals(
              new Value.Ref(general),
              snapshot().item(conformance).orElseThrow().values().get("generalMachine"));

          // An information flow needs one conveyed item, source and target: each is picked.
          dialogs.then(ORDER, CUSTOMER, ORDER);
          var flow = panel.createItem(SALES, Uml.id("InformationFlow"));
          assertNotNull(flow, panel.status());
          var values = snapshot().item(flow).orElseThrow().values();
          assertEquals(new Value.Many(List.of(new Value.Ref(ORDER))), values.get("conveyed"));
          assertEquals(
              new Value.Many(List.of(new Value.Ref(CUSTOMER))), values.get("informationSource"));
        });
  }

  @Test
  void copyAndPasteInTheTreeDuplicatesAndCutMoves() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.tree().select(ORDER));
          run("copy");
          assertTrue(panel.status().startsWith("Copied 1 item(s)"), panel.status());
          // Pasting onto an attribute goes to the nearest owner that may own a class: the
          // attribute's class, which nests it (UML Class::nestedClassifier).
          assertTrue(panel.tree().select(ORDER_NUMBER));
          var depth = undoDepth();
          run("paste");
          assertEquals(depth + 1, undoDepth());
          var copies =
              snapshot().children(ORDER).stream()
                  .filter(i -> i.stereotype().name().equals("Class"))
                  .map(i -> i.id())
                  .toList();
          assertEquals(1, copies.size(), panel.status() + " " + snapshot().children(ORDERING));
          assertEquals(ORDER, snapshot().item(copies.getFirst()).orElseThrow().ownerId());
          assertEquals(
              snapshot().children(ORDER).size() - 1,
              snapshot().children(copies.getFirst()).size(),
              "members are copied");

          // Cut and paste moves (no copy) and empties the clipboard.
          assertTrue(panel.tree().select(CUSTOMER));
          run("cut");
          assertTrue(panel.tree().select(PAYMENTS));
          run("paste");
          assertEquals(PAYMENTS, snapshot().item(CUSTOMER).orElseThrow().ownerId());
          assertFalse(panel.action("paste").isEnabled());

          // An owner that cannot hold the copy is explained.
          assertTrue(panel.tree().select(ORDER_NUMBER));
          run("copy");
          assertTrue(panel.tree().select(SALES));
          var before = panel.workspace().state();
          run("paste");
          assertTrue(dialogs.last().startsWith("error: Cannot paste"), dialogs.last());
          assertSame(before, panel.workspace().state());
        });
  }

  @Test
  void pastingOnADiagramDuplicatesWithLayoutOrShowsTheSameItems() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(OVERVIEW);
          canvas.select(List.of(ORDER_NODE));
          var original = canvas.scene().node(ORDER_NODE).orElseThrow().bounds();
          assertTrue(panel.clipboard().copy(List.of(ORDER), Map.of(ORDER, original), false));
          var depth = undoDepth();
          var views = panel.clipboard().pasteOnDiagram(canvas);
          assertEquals(depth + 1, undoDepth(), "copy and view are one undo step");
          assertEquals(1, views.size());
          var node = snapshot().nodes().get(views.getFirst());
          assertEquals(original.translate(20, 20).toBounds(), node.bounds(), "copied layout + 20");
          assertEquals("Order copy", UmlWindows.name(snapshot(), node.itemId()));
          assertEquals(ORDERING, snapshot().item(node.itemId()).orElseThrow().ownerId());
          // Paste as views shows the original item, already shown here: nothing is added.
          var shown = snapshot().nodes().size();
          panel.clipboard().pasteAsViews(canvas);
          assertEquals(shown, snapshot().nodes().size());
        });
  }

  @Test
  void fractionalWheelStepsZoomInAndOutByTheirSize() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(OVERVIEW);
          // A trackpad's small steps have a whole-notch rotation of zero.
          java.util.function.DoubleConsumer wheel =
              precise ->
                  canvas.dispatchEvent(
                      new java.awt.event.MouseWheelEvent(
                          canvas,
                          java.awt.event.MouseEvent.MOUSE_WHEEL,
                          0,
                          java.awt.event.InputEvent.CTRL_DOWN_MASK,
                          100,
                          100,
                          100,
                          100,
                          0,
                          false,
                          java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL,
                          1,
                          0,
                          precise));
          for (int i = 0; i < 10; i++) wheel.accept(-0.1);
          assertEquals(1.1, canvas.zoom(), 0.001, "ten tenths of a notch in are one step in");
          for (int i = 0; i < 10; i++) wheel.accept(0.1);
          assertEquals(1, canvas.zoom(), 0.001, "and as many out return");
          wheel.accept(0);
          assertEquals(1, canvas.zoom(), 0.001, "a still wheel does not zoom");
        });
  }

  @Test
  void aSelectedCommentScrollsTextItsNoteCannotShowAndForgetsItWhenDeselected() throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(OVERVIEW);
          var placed =
              panel
                  .workspace()
                  .execute(
                      "Comment",
                      List.of(
                          new RunRecipe(
                              OVERVIEW,
                              "comment",
                              Map.of("owner", snapshot().modelId()),
                              dev.architect.model.Point.of(0, 600))));
          var comment =
              placed.created().stream()
                  .filter(id -> snapshot().item(id).isPresent())
                  .filter(
                      id ->
                          snapshot().item(id).orElseThrow().stereotype().equals(Uml.id("Comment")))
                  .findFirst()
                  .orElseThrow();
          panel
              .workspace()
              .execute(
                  "Body",
                  List.of(
                      new SetValue(
                          comment,
                          dev.architect.model.generic.ValuePath.of("body"),
                          new Value.Text("one\ntwo\nthree\nfour\nfive\nsix"))));
          canvas.refresh();
          var view = canvas.scene().viewsOf(comment).getFirst();
          var note = canvas.scene().node(view).orElseThrow();
          assertTrue(note.overflow() > 0, "six lines overflow the note");
          assertFalse(canvas.scrollTo(view, 10), "an unselected note does not scroll");

          canvas.select(List.of(view));
          var track = ProfileModelPainter.scrollTrack(note);
          assertNotNull(track, "a selected note that overflows has a scroll bar");
          // Dragging the thumb to the bottom of its track shows the end of the text.
          var thumb = ProfileModelPainter.scrollThumb(note, 0);
          var depth = undoDepth();
          canvas.press(thumb.center(), false);
          canvas.drag(thumb.center().plus(0, track.height()));
          canvas.release(thumb.center().plus(0, track.height()));
          assertEquals(note.overflow(), canvas.scrollOffset(view), 0.001);
          assertEquals(depth, undoDepth(), "scrolling is not an edit");
          assertEquals(note.bounds(), canvas.scene().node(view).orElseThrow().bounds());

          canvas.select(List.of());
          assertEquals(0, canvas.scrollOffset(view), "deselected, the note shows its top again");
        });
  }

  @Test
  void renameDuplicateMoveAndReorderAreUndoableSteps() throws Exception {
    dialogs.then("Purchase", "Overview of orders");
    Edt.run(
        () -> {
          assertTrue(panel.tree().select(ORDER));
          run("rename");
          assertEquals("Purchase", UmlWindows.name(snapshot(), ORDER));
          assertTrue(panel.tree().select(OVERVIEW));
          run("rename");
          assertEquals("Overview of orders", snapshot().diagrams().get(OVERVIEW).name());

          // Duplicating a package copies its diagrams, which show the copies.
          assertTrue(panel.tree().select(ORDERING));
          var diagrams = snapshot().diagrams().size();
          run("duplicate");
          assertFalse(named("Package", "Ordering copy").isEmpty(), panel.status());
          var copy = named("Package", "Ordering copy").getFirst();
          assertEquals(
              diagrams
                  + snapshot().diagrams().values().stream()
                      .filter(d -> d.ownerId().equals(ORDERING))
                      .count(),
              snapshot().diagrams().size());
          for (var d : snapshot().diagrams().values())
            if (d.ownerId().equals(copy))
              for (var n : snapshot().nodes().values())
                if (n.diagramId().equals(d.id()))
                  assertNotEquals(ORDER, n.itemId(), "the copied diagram shows the copies");
          panel.workspace().undo();
          assertTrue(named("Package", "Ordering copy").isEmpty());

          // Move to an owner picked among those that may own it.
          assertTrue(panel.tree().select(CUSTOMER));
        });
    dialogs.then(
        (java.util.function.Function<List<Dialogs.Choice>, UUID>)
            choices -> {
              assertTrue(choices.stream().anyMatch(c -> c.id().equals(PAYMENTS)));
              assertTrue(choices.stream().noneMatch(c -> c.id().equals(ORDER_NUMBER)));
              return PAYMENTS;
            });
    Edt.run(
        () -> {
          run("move");
          assertEquals(PAYMENTS, snapshot().item(CUSTOMER).orElseThrow().ownerId());
          // Reorder an ordered member among its siblings.
          var attributes =
              panel
                  .workspace()
                  .state()
                  .index()
                  .ordered(
                      dev.architect.profiles.Ordering.scope(
                              snapshot().environment(),
                              snapshot(),
                              snapshot().item(ORDER_NUMBER).orElseThrow())
                          .orElseThrow());
          assertEquals(ORDER_NUMBER, attributes.getFirst().id());
          assertTrue(panel.tree().select(ORDER_NUMBER));
          run("moveDown");
          var after =
              panel
                  .workspace()
                  .state()
                  .index()
                  .ordered(
                      dev.architect.profiles.Ordering.scope(
                              snapshot().environment(),
                              snapshot(),
                              snapshot().item(ORDER_NUMBER).orElseThrow())
                          .orElseThrow());
          assertEquals(ORDER_NUMBER, after.get(1).id());
          assertTrue(panel.tree().select(ORDER_NUMBER));
          run("moveUp");
          assertEquals(
              ORDER_NUMBER,
              panel
                  .workspace()
                  .state()
                  .index()
                  .ordered(
                      dev.architect.profiles.Ordering.scope(
                              snapshot().environment(),
                              snapshot(),
                              snapshot().item(ORDER_NUMBER).orElseThrow())
                          .orElseThrow())
                  .getFirst()
                  .id());
        });
  }

  @Test
  void duplicatingASelectedDiagramCopiesItsViewsInOneUndoStep() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.tree().select(OVERVIEW));
          var before = snapshot();
          var depth = undoDepth();
          run("duplicate");
          var copyId = UmlWindows.selected(panel);
          assertNotEquals(OVERVIEW, copyId);
          var original = before.diagrams().get(OVERVIEW);
          var copy = snapshot().diagrams().get(copyId);
          assertNotNull(copy);
          assertEquals(original.name() + " copy", copy.name());
          assertEquals(original.ownerId(), copy.ownerId());
          assertEquals(original.type(), copy.type());
          assertEquals(before.items(), snapshot().items(), "views show the same items");
          var nodes =
              before.nodes().values().stream().filter(n -> n.diagramId().equals(OVERVIEW)).toList();
          var copies =
              snapshot().nodes().values().stream()
                  .filter(n -> n.diagramId().equals(copyId))
                  .toList();
          assertEquals(nodes.size(), copies.size());
          for (var node : nodes)
            assertTrue(
                copies.stream()
                    .anyMatch(
                        n ->
                            !n.id().equals(node.id())
                                && n.itemId().equals(node.itemId())
                                && n.bounds().equals(node.bounds())));
          assertEquals(
              before.edges().values().stream().filter(e -> e.diagramId().equals(OVERVIEW)).count(),
              snapshot().edges().values().stream()
                  .filter(e -> e.diagramId().equals(copyId))
                  .count());
          assertEquals(depth + 1, undoDepth());
          panel.workspace().undo();
          assertEquals(before.itemMap(), snapshot().itemMap());
          assertEquals(before.diagrams(), snapshot().diagrams());
          assertEquals(before.nodes(), snapshot().nodes());
          assertEquals(before.edges(), snapshot().edges());
          panel.workspace().redo();
          assertTrue(snapshot().diagrams().containsKey(copyId));
        });
  }

  @Test
  void canvasSelectionCommitsThePreviousDocumentationDraftAndEditsTheSelectedItem()
      throws Exception {
    Edt.run(
        () -> {
          var canvas = panel.openDiagram(OVERVIEW);
          assertTrue(panel.tree().select(CUSTOMER));
          var docs = panel.documentation();
          docs.area().setText("Customer draft");
          canvas.select(List.of(ORDER_NODE));
          assertEquals(ORDER, UmlWindows.selected(panel));
          assertTrue(docs.heading().endsWith("Sales::Ordering::Order"), docs.heading());
          assertEquals(
              "Customer draft",
              UmlModels.text(snapshot().item(CUSTOMER).orElseThrow(), "documentation"));
          assertFalse(docs.isDirty());
          docs.area().setText("Order documentation");
          assertTrue(docs.commitPendingEdit());
          assertEquals(
              "Order documentation",
              UmlModels.text(snapshot().item(ORDER).orElseThrow(), "documentation"));
          assertEquals(
              "Customer draft",
              UmlModels.text(snapshot().item(CUSTOMER).orElseThrow(), "documentation"));
        });
  }

  @Test
  void scopedSearchFindsNamesAndDocumentationAndFollowsEdits() throws Exception {
    Edt.run(
        () -> {
          var search = panel.search();
          assertTrue(panel.tree().select(ORDERING));
          run("find");
          assertEquals(2, search.scopeBox().getItemCount(), "whole model or the selection");
          assertEquals(1, search.scopeBox().getSelectedIndex());
          search.queryField().setText("order");
          search.run();
          var labels = new ArrayList<String>();
          for (int i = 0; i < search.resultList().getModel().getSize(); i++)
            labels.add(search.resultList().getModel().getElementAt(i).label());
          assertTrue(labels.contains("Class Order"), labels.toString());
          assertTrue(labels.stream().noneMatch(l -> l.contains("Customer")), "scoped: " + labels);
          search.scopeBox().setSelectedIndex(0);
          search.queryField().setText("owned by the order");
          search.run();
          assertEquals(1, search.resultList().getModel().getSize(), search.summary());
          var hit = search.resultList().getModel().getElementAt(0);
          assertEquals(ORDER, hit.id());
          assertTrue(
              hit.detail().contains("documentation: ")
                  && hit.detail().contains("owned by the order"),
              hit.detail());
          search.documentationBox().doClick();
          assertEquals(0, search.resultList().getModel().getSize(), "names only now");
          search.documentationBox().doClick();
          panel.tryExecute(
              "Rename", List.of(SetValue.of(ORDER, "name", new Value.Text("Purchase"))));
          assertEquals("Class Purchase", search.resultList().getModel().getElementAt(0).label());
          search.resultList().setSelectedIndex(0);
          var binding =
              search
                  .resultList()
                  .getInputMap(JComponent.WHEN_FOCUSED)
                  .get(KeyStroke.getKeyStroke("ENTER"));
          search.resultList().getActionMap().get(binding).actionPerformed(null);
          assertEquals(ORDER, UmlWindows.selected(panel));
        });
  }

  @Test
  void usagesListReferencesConnectionsAndDiagrams() throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.tree().select(STRING));
          run("usages");
          var usages = panel.usages();
          assertEquals(STRING, usages.subject());
          var details = new ArrayList<String>();
          for (int i = 0; i < usages.usageList().getModel().getSize(); i++)
            details.add(usages.usageList().getModel().getElementAt(i).detail());
          assertTrue(
              details.stream().anyMatch(d -> d.startsWith("refers to it as")), details.toString());
          assertTrue(panel.tree().select(ORDER));
          run("usages");
          var lines = new ArrayList<String>();
          for (int i = 0; i < usages.usageList().getModel().getSize(); i++) {
            var c = usages.usageList().getModel().getElementAt(i);
            lines.add(c.label() + " — " + c.detail());
          }
          assertTrue(lines.stream().anyMatch(l -> l.contains("shows it")), lines.toString());
          assertTrue(lines.stream().anyMatch(l -> l.contains("has it as")), lines.toString());
        });
  }

  @Test
  void usagesListDiagramsShowingAPartTypedByTheElementOrAnAttributeLine() throws Exception {
    Edt.run(
        () -> {
          var w = panel.workspace();
          java.util.function.BiFunction<String, String, UUID> component =
              (kind, name) ->
                  w.execute(
                          new CreateItem(Uml(kind), ORDERING, Map.of("name", new Value.Text(name))))
                      .created()
                      .getFirst();
          var payments = component.apply("Component", "Payments");
          var shop = component.apply("Component", "Shop");
          var holder = component.apply("Class", "Holder");
          java.util.function.BiFunction<UUID, String, UUID> attribute =
              (owner, name) ->
                  w.execute(
                          new CreateItem(
                              Uml("Property"),
                              owner,
                              Map.of(
                                  "name", new Value.Text(name), "type", new Value.Ref(payments))))
                      .created()
                      .getFirst();
          var part = attribute.apply(shop, "pay");
          var field = attribute.apply(holder, "billing");
          // A component diagram shows Shop with its part typed by Payments; Payments itself is not
          // on it.
          var parts =
              w.execute(
                      new CreateDiagram(
                          dev.architect.model.generic.DiagramTypeId.parse(
                              "org.architect.uml:ComponentDiagram"),
                          ORDERING,
                          "Parts"))
                  .created()
                  .getFirst();
          var shopView =
              w.execute(new AddNode(parts, shop, dev.architect.model.Bounds.of(100, 100, 300, 200)))
                  .created()
                  .getFirst();
          w.execute(
              new AddNode(
                  null,
                  parts,
                  part,
                  "org.architect.uml:Property.part",
                  shopView,
                  dev.architect.model.Bounds.of(20, 60, 120, 60)));
          var submit =
              w.execute(
                      new CreateItem(
                          Uml("Operation"), holder, Map.of("name", new Value.Text("submit"))))
                  .created()
                  .getFirst();
          var parameter =
              w.execute(
                      new CreateItem(
                          Uml("Parameter"),
                          submit,
                          Map.of(
                              "name", new Value.Text("payment"), "type", new Value.Ref(payments))))
                  .created()
                  .getFirst();
          // A class diagram shows Holder, whose attributes compartment lists "billing : Payments".
          var classes =
              w.execute(
                      new CreateDiagram(
                          dev.architect.model.generic.DiagramTypeId.parse(
                              "org.architect.uml:ClassDiagram"),
                          ORDERING,
                          "Classes"))
                  .created()
                  .getFirst();
          w.execute(
              new AddNode(classes, holder, dev.architect.model.Bounds.of(100, 100, 200, 120)));

          assertTrue(panel.tree().select(payments));
          run("usages");
          var listed = new LinkedHashMap<UUID, String>();
          var model = panel.usages().usageList().getModel();
          for (int i = 0; i < model.getSize(); i++)
            listed.put(model.getElementAt(i).id(), model.getElementAt(i).detail());
          assertEquals("refers to it as type", listed.get(part), listed.toString());
          assertEquals("refers to it as type", listed.get(field), listed.toString());
          assertEquals(
              "shows it as the type of attribute 'pay'", listed.get(parts), listed.toString());
          assertEquals("refers to it as type", listed.get(parameter));
          assertEquals(
              Set.of(
                  "lists attribute 'billing' (type) in 'Holder'",
                  "lists parameter 'payment' (type) in 'Holder'"),
              Set.of(listed.get(classes).split("; ")));
        });
  }

  @Test
  void theDocumentationViewEditsItemsAndDiagramsAsOneCommandAndCommitsBeforeSaving()
      throws Exception {
    Edt.run(
        () -> {
          assertTrue(panel.tree().select(CUSTOMER));
          var docs = panel.documentation();
          assertTrue(docs.heading().startsWith("Documentation of Class "), docs.heading());
          docs.area().setText("A person who orders.\nSecond line.");
          assertTrue(docs.isDirty());
          var depth = undoDepth();
          assertTrue(docs.commitPendingEdit());
          assertEquals(depth + 1, undoDepth());
          assertEquals(
              "A person who orders.\nSecond line.",
              UmlModels.text(snapshot().item(CUSTOMER).orElseThrow(), "documentation"));
          // A draft is committed by Save.
          docs.area().setText("Changed before saving.");
          run("save");
          assertFalse(docs.isDirty());
          assertFalse(panel.workspace().session().isDirty());
          assertEquals(
              "Changed before saving.",
              UmlModels.text(
                  GenericReader.load(dir, UmlSamples.capabilities())
                      .snapshot()
                      .item(CUSTOMER)
                      .orElseThrow(),
                  "documentation"));
          // Diagrams have documentation too.
          assertTrue(panel.tree().select(OVERVIEW));
          assertTrue(docs.heading().startsWith("Documentation of Diagram"), docs.heading());
          docs.area().setText("What an order is made of.");
          assertTrue(docs.commitPendingEdit());
          assertEquals(
              "What an order is made of.", snapshot().diagrams().get(OVERVIEW).documentation());
          // A draft for a deleted target is dropped.
          assertTrue(panel.tree().select(CUSTOMER));
          docs.area().setText("draft");
          panel.tryExecute("Delete", List.of(new DeleteItems(new TreeSet<>(Set.of(CUSTOMER)))));
          assertFalse(docs.isDirty());
        });
  }

  @Test
  void theProblemsViewCombinesCategoriesAndFilters() throws Exception {
    Edt.run(
        () -> {
          panel.problemsPanel().awaitFindings();
          var before = panel.problemsPanel().shownCount();
          panel.tryExecute(
              "dup",
              List.of(
                  new CreateItem(Uml("Class"), ORDERING, Map.of("name", new Value.Text("Order")))));
          var problems = panel.problemsPanel();
          problems.awaitFindings();
          assertTrue(problems.shownCount() > before, problems.summary());
          problems.severityFilter().setSelectedIndex(2);
          var codes = new ArrayList<Object>();
          for (int r = 0; r < problems.shownCount(); r++)
            codes.add(problems.table().getValueAt(r, 2));
          assertTrue(codes.contains("DUPLICATE_NAME"), codes.toString());
          problems.severityFilter().setSelectedIndex(0);
          problems.categoryFilter().setSelectedIndex(3);
          assertEquals(0, problems.shownCount(), "no structural findings");
          problems.categoryFilter().setSelectedIndex(4);
          assertTrue(problems.shownCount() > 0);
          assertEquals(ProblemsPanel.Category.SEMANTIC, problems.category(0));
          problems.categoryFilter().setSelectedIndex(0);
          var all = problems.shownCount();
          problems.show(
              panel.workspace().state(),
              List.of(Diagnostic.warning("NON_CANONICAL", "elements/x.json", "not canonical")));
          assertEquals(all + 1, problems.shownCount());
          problems.categoryFilter().setSelectedIndex(1);
          assertEquals(1, problems.shownCount());
          assertEquals("Storage", problems.table().getValueAt(0, 1));
        });
  }

  static dev.architect.model.generic.StereotypeId Uml(String name) {
    return new dev.architect.model.generic.StereotypeId("org.architect.uml", name);
  }

  @Test
  void portsBallsAndSocketsOnlySlideAlongTheirParentsBorder() throws Exception {
    Edt.run(
        () -> {
          // A class with a port and a ball on its border, and another class to the right of it.
          var w = panel.workspace();
          var diagram =
              w.execute(
                      new CreateDiagram(
                          dev.architect.model.generic.DiagramTypeId.parse(
                              "org.architect.uml:CompositeStructureDiagram"),
                          ORDERING,
                          "Ports"))
                  .created()
                  .getFirst();
          var portItem =
              w.execute(new CreateItem(Uml("Port"), ORDER, Map.of("name", new Value.Text("p"))))
                  .created()
                  .getFirst();
          var api =
              w.execute(
                      new CreateItem(
                          Uml("Interface"), ORDERING, Map.of("name", new Value.Text("Api"))))
                  .created()
                  .getFirst();
          var realization =
              w.execute(
                      new CreateItem(
                          Uml("InterfaceRealization"),
                          ORDER,
                          Map.of("contract", new Value.Ref(api))))
                  .created()
                  .getFirst();
          var classView =
              w.execute(
                      new AddNode(
                          diagram, ORDER, dev.architect.model.Bounds.of(100, 100, 240, 160)))
                  .created()
                  .getFirst();
          var other =
              w.execute(
                      new AddNode(
                          diagram,
                          PRIORITY_ORDER,
                          dev.architect.model.Bounds.of(700, 100, 240, 160)))
                  .created()
                  .getFirst();
          var port =
              w.execute(
                      new AddNode(
                          null,
                          diagram,
                          portItem,
                          null,
                          classView,
                          dev.architect.model.Bounds.of(230, 50, 20, 20)))
                  .created()
                  .getFirst();
          var ball =
              w.execute(
                      new AddNode(
                          null,
                          diagram,
                          realization,
                          "org.architect.uml:InterfaceRealization.ball",
                          classView,
                          dev.architect.model.Bounds.of(-10, 30, 20, 20)))
                  .created()
                  .getFirst();
          var canvas = panel.openDiagram(diagram);

          for (var id : List.of(port, ball)) {
            assertTrue(canvas.scene().attached(id), "on the class's border: " + id);
            var parent = canvas.scene().node(classView).orElseThrow().bounds();

            // Into the other class, where it would otherwise be nested: it lands on the right side.
            drag(canvas, id, canvas.scene().node(other).orElseThrow().bounds().center());
            assertOnBorder(canvas, id, classView);
            var drawn = canvas.scene().node(id).orElseThrow().bounds();
            assertTrue(
                drawn.maxX() >= parent.maxX() && drawn.x() <= parent.maxX() + 60,
                "on the right border: " + drawn + " of " + parent);

            // Into empty space below, where it would otherwise stand free: it lands on the bottom.
            drag(canvas, id, new Pt(parent.center().x(), parent.maxY() + 300));
            assertOnBorder(canvas, id, classView);
            drawn = canvas.scene().node(id).orElseThrow().bounds();
            assertTrue(
                drawn.maxY() >= parent.maxY() && drawn.y() <= parent.maxY() + 60,
                "on the bottom border: " + drawn + " of " + parent);
          }
          assertEquals(ORDER, snapshot().item(realization).orElseThrow().ownerId(), "not re-owned");
        });
  }

  private static void drag(ProfileModelCanvas canvas, UUID id, Pt to) {
    canvas.select(List.of(id));
    canvas.press(canvas.scene().node(id).orElseThrow().bounds().center(), false);
    canvas.drag(to);
    canvas.release(to);
  }

  /** {@code id} is still nested in {@code parentId}, drawn on its border and stored there too. */
  private void assertOnBorder(ProfileModelCanvas canvas, UUID id, UUID parentId) {
    assertEquals(parentId, snapshot().nodes().get(id).parentId(), "keeps its parent");
    assertTrue(canvas.scene().attached(id));
    var drawn = canvas.scene().node(id).orElseThrow().bounds();
    var parent = canvas.scene().node(parentId).orElseThrow().bounds();
    var stored = Rect.of(snapshot().nodes().get(id).bounds()).translate(parent.x(), parent.y());
    assertEquals(drawn, stored, "stored where it is drawn");
  }

  @Test
  void connectorsTurnRightAngledAndBendsAreAddedMovedAndRemovedOnTheCanvas() throws Exception {
    Edt.run(
        () -> {
          // A line (not a hub) between two shapes, without stored bends.
          var edge =
              snapshot().edges().values().stream()
                  .filter(e -> e.hub() == null && e.points().isEmpty())
                  .filter(e -> e.endViews().stream().allMatch(snapshot().nodes()::containsKey))
                  .filter(e -> !e.endViews().get(0).equals(e.endViews().get(1)))
                  .min(Comparator.comparing(EdgeView::id))
                  .orElseThrow();
          var canvas = panel.openDiagram(edge.diagramId());
          assumeTrue(canvas.scene().edge(edge.id()).orElseThrow().bendable(), "a laid-out line");
          var diagram = edge.diagramId();

          run("orthogonalConnectors");
          assertTrue(snapshot().diagrams().get(diagram).orthogonal());
          assertEquals(
              Boolean.TRUE, panel.action("orthogonalConnectors").getValue(Action.SELECTED_KEY));
          var path = canvas.scene().edge(edge.id()).orElseThrow().path();
          for (int i = 1; i < path.size(); i++)
            assertTrue(
                path.get(i - 1).x() == path.get(i).x() || path.get(i - 1).y() == path.get(i).y(),
                "right-angled: " + path);

          canvas.select(List.of(edge.id()));
          var on = Routing.midpoint(path);
          canvas.press(on, false);
          canvas.release(on);
          assertEquals(List.of(), snapshot().edges().get(edge.id()).points(), "a click adds none");

          var target = on.plus(0, 200);
          canvas.press(on, false);
          canvas.drag(target);
          canvas.release(target);
          var bends = snapshot().edges().get(edge.id()).points();
          assertEquals(1, bends.size(), "dragging the line adds a bend");
          var bend = Pt.of(bends.getFirst());
          assertEquals(Arrange.snap(target.x()), bend.x());
          assertEquals(Arrange.snap(target.y()), bend.y());

          var moved = bend.plus(40, 0);
          canvas.press(bend, false);
          canvas.drag(moved);
          canvas.release(moved);
          assertEquals(
              List.of(new Pt(Arrange.snap(moved.x()), Arrange.snap(moved.y())).toPoint()),
              snapshot().edges().get(edge.id()).points(),
              "dragging the handle moves the bend");

          assertTrue(canvas.removeBendAt(Pt.of(snapshot().edges().get(edge.id()).points().get(0))));
          assertEquals(List.of(), snapshot().edges().get(edge.id()).points());
          panel.workspace().undo();
          assertEquals(1, snapshot().edges().get(edge.id()).points().size(), "undo restores it");

          canvas.select(List.of(edge.id()));
          run("straighten");
          assertEquals(List.of(), snapshot().edges().get(edge.id()).points());

          run("orthogonalConnectors");
          assertFalse(snapshot().diagrams().get(diagram).orthogonal());
          panel.workspace().undo();
          assertTrue(snapshot().diagrams().get(diagram).orthogonal(), "undo the toggle");
        });
  }

  @Test
  void theDiagramTurnsBlackAndWhiteAndBackInColour() throws Exception {
    Edt.run(
        () -> {
          var diagram =
              snapshot().nodes().values().stream()
                  .map(dev.architect.model.generic.NodeView::diagramId)
                  .sorted()
                  .findFirst()
                  .orElseThrow();
          var canvas = panel.openDiagram(diagram);
          java.util.function.Supplier<Set<String>> colours =
              () -> {
                var out = new TreeSet<String>();
                for (var n : canvas.scene().nodes())
                  for (var m : n.marks())
                    switch (m) {
                      case dev.architect.diagrams.profile.Mark.Outline o -> {
                        if (o.fill() != null) out.add(o.fill());
                        if (o.stroke() != null) out.add(o.stroke());
                      }
                      case dev.architect.diagrams.profile.Mark.Polyline p -> out.add(p.stroke());
                      case dev.architect.diagrams.profile.Mark.Label l -> {
                        if (l.color() != null) out.add(l.color());
                      }
                      default -> {}
                    }
                return out;
              };
          assertFalse(snapshot().diagrams().get(diagram).monochrome(), "in colour by default");
          assertFalse(Set.of("#000000", "#ffffff").containsAll(colours.get()), "coloured");

          run("monochrome");
          assertTrue(snapshot().diagrams().get(diagram).monochrome());
          assertEquals(Boolean.TRUE, panel.action("monochrome").getValue(Action.SELECTED_KEY));
          assertTrue(
              Set.of("#000000", "#ffffff").containsAll(colours.get()), "black and white only");

          panel.workspace().undo();
          assertFalse(snapshot().diagrams().get(diagram).monochrome(), "undo the toggle");
          assertEquals(Boolean.FALSE, panel.action("monochrome").getValue(Action.SELECTED_KEY));
        });
  }
}
