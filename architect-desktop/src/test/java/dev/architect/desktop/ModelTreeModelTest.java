package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.nio.file.Path;
import java.util.*;
import javax.swing.event.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelTreeModelTest {
  static final UUID ASSOCIATION_ID = Ids.of("association:Order-LineItem");
  static final UUID DEPENDENCY_ID = Ids.of("dependency:Order->Customer");

  @TempDir Path temp;

  @Test
  void sequenceInteractionAndDiagramShareOneVisibleRow() throws Exception {
    try (var session = ModelSession.open(Fixtures.orders(temp.resolve("m")))) {
      var diagramId = UUID.randomUUID();
      session.execute(
          new CreateDiagram(diagramId, ORDERING, DiagramKind.SEQUENCE_DIAGRAM, "Calls"));
      var interactionId = session.state().snapshot().diagrams().get(diagramId).ownerId();
      var model = new ModelTreeModel((id, name) -> {});
      model.reset(session.state());
      var row = TreeRef.element(interactionId);
      assertEquals(row, model.refOf(diagramId));
      assertEquals(model.pathTo(row), model.pathTo(TreeRef.diagramRef(diagramId)));
      assertTrue(model.children(row).isEmpty());
      assertTrue(model.isLeaf(row));
      assertEquals(Optional.of(TreeRef.diagramRef(diagramId)), model.diagramToOpen(row));
      var lifeline =
          session.execute(CreateElement.named(ElementKind.LIFELINE, interactionId, "caller"));
      model.update(lifeline.state(), lifeline.delta());
      assertEquals(List.of(TreeRef.element(lifeline.created().getFirst())), model.children(row));
      assertFalse(model.isLeaf(row));
      var secondId = UUID.randomUUID();
      var second =
          session.execute(
              new CreateDiagram(
                  secondId, interactionId, DiagramKind.SEQUENCE_DIAGRAM, "Alternate"));
      model.update(second.state(), second.delta());
      assertEquals(TreeRef.diagramRef(diagramId), model.refOf(diagramId));
      assertTrue(model.children(row).contains(TreeRef.diagramRef(secondId)));
      assertTrue(model.children(row).contains(TreeRef.diagramRef(diagramId)));
      assertTrue(
          model.diagramToOpen(row).isEmpty(), "multiple views remain independently accessible");
    }
  }

  @Test
  void treeProjectsOwnershipWithDiagramsUnderTheirSemanticOwners() throws Exception {
    try (var session = ModelSession.open(Fixtures.orders(temp.resolve("m")))) {
      var renamed = new ArrayList<String>();
      var model = new ModelTreeModel((id, name) -> renamed.add(id + "=" + name));
      assertNull(model.getRoot());
      model.reset(session.state());
      assertEquals(TreeRef.element(MODEL), model.getRoot());
      var ordering = model.children(TreeRef.element(ORDERING));
      assertEquals(TreeRef.diagramRef(OVERVIEW), ordering.getFirst(), "diagrams come first");
      assertTrue(ordering.contains(TreeRef.element(ORDER)));
      assertTrue(model.isLeaf(TreeRef.diagramRef(OVERVIEW)));
      assertFalse(model.isLeaf(TreeRef.element(ORDER)));
      assertTrue(model.isLeaf(TreeRef.element(STRING)));
      // Ordered members follow their order keys, not their names.
      var members =
          model.children(TreeRef.element(ORDER)).stream()
              .map(r -> Labels.name(session.state(), r.id()))
              .toList();
      assertEquals(
          List.of("number", "status", "total", "instances", "addLine", "cancel"),
          members.subList(0, 6));
      var path = model.pathTo(TreeRef.diagramRef(OVERVIEW));
      assertArrayEquals(
          new Object[] {
            TreeRef.element(MODEL),
            TreeRef.element(SALES),
            TreeRef.element(ORDERING),
            TreeRef.diagramRef(OVERVIEW)
          },
          path.getPath());
      assertTrue(model.getIndexOfChild(path.getPathComponent(1), path.getPathComponent(2)) >= 0);
      assertEquals(-1, model.getIndexOfChild(path.getPathComponent(1), TreeRef.element(ORDER)));
      assertNull(model.pathTo(TreeRef.element(UUID.randomUUID())));
      assertEquals(TreeRef.diagramRef(OVERVIEW), model.refOf(OVERVIEW));
      model.valueForPathChanged(model.pathTo(TreeRef.element(ORDER)), "PurchaseOrder");
      assertEquals(List.of(ORDER + "=PurchaseOrder"), renamed);
    }
  }

  @Test
  void relationshipsAppearUnderTheirSource() throws Exception {
    // ADR 0009: a relationship is owned by its source, so the tree lists it there.
    try (var session = ModelSession.open(Fixtures.orders(temp.resolve("m")))) {
      var model = new ModelTreeModel((id, name) -> {});
      model.reset(session.state());
      var order = model.children(TreeRef.element(ORDER));
      assertTrue(order.contains(TreeRef.element(ASSOCIATION_ID)), order.toString());
      assertTrue(order.contains(TreeRef.element(DEPENDENCY_ID)), order.toString());
      assertFalse(
          model.children(TreeRef.element(ORDERING)).contains(TreeRef.element(ASSOCIATION_ID)));
      assertArrayEquals(
          new Object[] {
            TreeRef.element(MODEL),
            TreeRef.element(SALES),
            TreeRef.element(ORDERING),
            TreeRef.element(ORDER),
            TreeRef.element(DEPENDENCY_ID)
          },
          model.pathTo(TreeRef.element(DEPENDENCY_ID)).getPath());
    }
    var shop = new ModelEditor(ShopModel.snapshot()).state();
    var model = new ModelTreeModel((id, name) -> {});
    model.reset(shop);
    for (var e : shop.snapshot().elements().values())
      if (e.kind().isRelationship())
        assertEquals(
            UmlRules.relationshipEnds(e).getFirst(),
            e.ownerId(),
            e.kind().jsonName() + " '" + e.label() + "' is owned by its source");
    var message = Ids.of("shop:message:Checkout.confirm");
    var sender = shop.snapshot().elements().get(message).ownerId();
    assertTrue(shop.snapshot().elements().get(sender) instanceof Lifeline);
    assertTrue(model.children(TreeRef.element(sender)).contains(TreeRef.element(message)));
  }

  @Test
  void updatesRefreshOnlyTheAffectedParents() throws Exception {
    try (var session = ModelSession.open(Fixtures.orders(temp.resolve("m")))) {
      var model = new ModelTreeModel((id, name) -> {});
      model.reset(session.state());
      var events = new ArrayList<List<Object>>();
      model.addTreeModelListener(
          new TreeModelListener() {
            @Override
            public void treeNodesChanged(TreeModelEvent e) {}

            @Override
            public void treeNodesInserted(TreeModelEvent e) {}

            @Override
            public void treeNodesRemoved(TreeModelEvent e) {}

            @Override
            public void treeStructureChanged(TreeModelEvent e) {
              events.add(List.of(e.getPath()));
            }
          });
      var rename = session.execute(new Rename(ORDER, "PurchaseOrder"));
      assertEquals(Set.of(ORDERING), model.update(rename.state(), rename.delta()));
      assertEquals(1, events.size());
      assertEquals(TreeRef.element(ORDERING), events.getFirst().getLast());
      var move = session.execute(Move.to(LINE_ITEM, TYPES));
      assertEquals(Set.of(ORDERING, TYPES), model.update(move.state(), move.delta()));
      assertTrue(model.children(TreeRef.element(TYPES)).contains(TreeRef.element(LINE_ITEM)));
      assertFalse(model.children(TreeRef.element(ORDERING)).contains(TreeRef.element(LINE_ITEM)));
      var created = session.execute(CreateElement.named(ElementKind.PACKAGE, MODEL, "New"));
      assertEquals(Set.of(MODEL), model.update(created.state(), created.delta()));
    }
  }
}
