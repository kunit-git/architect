package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.model.ElementKind;
import java.nio.file.Path;
import java.util.*;
import javax.swing.event.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelTreeModelTest {
  @TempDir Path temp;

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
