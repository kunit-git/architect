package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.testkit.ServicesModel;
import java.util.*;
import javax.swing.tree.*;
import org.junit.jupiter.api.Test;

/**
 * The containment tree groups each owner's connections under one relationships folder, and a
 * classifier's attributes and operations under one folder each.
 */
class ProfileModelTreeTest {
  static final UUID ZULU_BUS = Ids.of("tree:zulu-bus");
  static final UUID ALPHA_BUS = Ids.of("tree:alpha-bus");

  /** The services model with two more connections under Billing, of another type than its own. */
  static Snapshot model() {
    var b = ServicesModel.build().edit();
    for (var bus : List.of(Map.entry(ZULU_BUS, "Zulu bus"), Map.entry(ALPHA_BUS, "Alpha bus")))
      b.put(
          new Item(
              bus.getKey(),
              ServicesModel.BILLING,
              ServicesModel.stereotype("Bus"),
              Map.of("name", new Text(bus.getValue()))));
    return b.build();
  }

  static DefaultMutableTreeNode child(TreeNode parent, String label) {
    for (int i = 0; i < parent.getChildCount(); i++) {
      var n = (DefaultMutableTreeNode) parent.getChildAt(i);
      if (n.getUserObject() instanceof ProfileModelTree.Row r && r.label().equals(label)) return n;
      if (n.getUserObject() instanceof ProfileModelTree.Folder f && f.label().equals(label))
        return n;
    }
    return null;
  }

  static List<String> labels(TreeNode parent) {
    var out = new ArrayList<String>();
    for (int i = 0; i < parent.getChildCount(); i++) {
      var o = ((DefaultMutableTreeNode) parent.getChildAt(i)).getUserObject();
      out.add(
          o instanceof ProfileModelTree.Row r ? r.label() : ((ProfileModelTree.Folder) o).label());
    }
    return out;
  }

  @Test
  void connectionsAreGroupedSortedByTypeAndOnlyWhereThereAreAny() throws Exception {
    var s = model();
    Edt.run(
        () -> {
          var tree = new ProfileModelTree();
          tree.rebuild(s, Index.of(s));
          var root = (TreeNode) tree.getModel().getRoot();
          var billing = child(child(root, "Payments"), "Billing");
          var folder = child(billing, "Relationships");
          assertNotNull(folder, "Billing's connections are in a folder");
          assertEquals("Relationships", labels(billing).getLast(), "after the other children");
          assertEquals(3, ((ProfileModelTree.Folder) folder.getUserObject()).count());
          var depends = ProfileModelTree.label(s, ServicesModel.BILLING_TO_LEDGER);
          // By type ("Depends on" before "Event bus"), then in tree order within a type.
          assertEquals(List.of(depends, "Alpha bus", "Zulu bus"), labels(folder));
          assertNull(child(child(root, "Payments"), "Relationships"), "no connections, no folder");
          assertNull(child(billing.getParent().getChildAt(1), "Relationships"));
          assertTrue(labels(child(root, "Relationships")).contains("Billing events"));

          // Selection and expansion inside the folder survive a rebuild.
          assertTrue(tree.select(ZULU_BUS));
          assertEquals(ZULU_BUS, tree.selectedRow().id());
          tree.rebuild(s, Index.of(s));
          assertEquals(ZULU_BUS, tree.selectedRow().id());

          var path =
              new TreePath(
                  child(
                          child(child((TreeNode) tree.getModel().getRoot(), "Payments"), "Billing"),
                          "Relationships")
                      .getPath());
          tree.setSelectionPath(path);
          assertNull(tree.selectedRow(), "the folder is not a model row");
          assertEquals(ServicesModel.BILLING, tree.selectedFolderOwner());
          tree.rebuild(s, Index.of(s));
          assertEquals(ServicesModel.BILLING, tree.selectedFolderOwner());
        });
  }

  @Test
  void collapsedModelStaysClosedAcrossRefreshAndModelOpenClose() throws Exception {
    var s = model();
    var other =
        UmlModels.create(Ids.of("tree:bank"), "Bank")
            .add(Ids.of("tree:account"), Ids.of("tree:bank"), "Class", "name", "Account")
            .build();
    var both =
        List.of(
            new ProfileModelTree.Shown(s, Index.of(s), false),
            new ProfileModelTree.Shown(other, Index.of(other), false));
    Edt.run(
        () -> {
          var tree = new ProfileModelTree();
          tree.rebuild(s, Index.of(s));
          assertTrue(tree.isExpanded(0));
          tree.collapseRow(0);
          tree.rebuild(s, Index.of(s));
          assertTrue(tree.isCollapsed(0));
          tree.rebuild(both);
          assertTrue(tree.isCollapsed(0));
          assertTrue(tree.isExpanded(1));
          tree.rebuild(s, Index.of(s));
          assertTrue(tree.isCollapsed(0));
        });
  }

  @Test
  void movingSelectedBranchIntoClosedOwnerDoesNotExpandIt() throws Exception {
    var s = model();
    var edit = s.edit();
    edit.put(s.item(ServicesModel.BILLING).orElseThrow().withOwner(ServicesModel.PLATFORM, null));
    var moved = edit.build();
    Edt.run(
        () -> {
          var tree = new ProfileModelTree();
          tree.rebuild(s, Index.of(s));
          assertTrue(tree.select(ZULU_BUS));
          tree.rebuild(moved, Index.of(moved));
          var root = (TreeNode) tree.getModel().getRoot();
          assertTrue(tree.isCollapsed(new TreePath(child(root, "Platform").getPath())));
          assertTrue(tree.select(ZULU_BUS));
          assertEquals(ZULU_BUS, tree.selectedRow().id());
        });
  }

  @Test
  void attributesAndOperationsAreGroupedInTreeOrderAfterDiagrams() throws Exception {
    var ids = Ids.seeded(11);
    var modelId = ids.get();
    var order = new ArrayList<OrderKey>();
    var key = OrderKey.between(null, null);
    for (int i = 0; i < 4; i++) {
      order.add(key);
      key = OrderKey.between(key, null);
    }
    var account = ids.get();
    var nested = ids.get();
    var empty = ids.get();
    var b =
        UmlModels.create(modelId, "Bank")
            .add(account, modelId, "Class", "name", "Account")
            .add(ids.get(), account, "Property", order.get(1), "name", "owner")
            .add(ids.get(), account, "Property", order.get(0), "name", "balance")
            .add(ids.get(), account, "Operation", order.get(2), "name", "deposit")
            .add(ids.get(), account, "Operation", order.get(3), "name", "withdraw")
            .add(nested, account, "Class", "name", "Statement")
            .add(empty, modelId, "Class", "name", "Empty");
    var s = b.build();
    Edt.run(
        () -> {
          var tree = new ProfileModelTree();
          tree.rebuild(s, Index.of(s));
          var root = (TreeNode) tree.getModel().getRoot();
          var node = child(root, "Account");
          assertEquals(List.of("Attributes", "Operations", "Statement"), labels(node));
          assertEquals(List.of("balance", "owner"), labels(child(node, "Attributes")));
          assertEquals(List.of("deposit", "withdraw"), labels(child(node, "Operations")));
          assertEquals(
              2, ((ProfileModelTree.Folder) child(node, "Operations").getUserObject()).count());
          assertEquals(List.of(), labels(child(root, "Empty")), "no members, no folders");

          // Selecting a folder makes its owner the target, and survives a rebuild.
          tree.setSelectionPath(new TreePath(child(node, "Operations").getPath()));
          assertNull(tree.selectedRow());
          assertEquals(account, tree.selectedFolderOwner());
          tree.rebuild(s, Index.of(s));
          assertEquals("Operations", tree.selectedFolder().label());
          assertEquals(account, tree.selectedFolderOwner());
        });
  }
}
