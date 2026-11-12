package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Index;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.testkit.ServicesModel;
import java.util.*;
import javax.swing.tree.*;
import org.junit.jupiter.api.Test;

/** The containment tree groups each owner's connections under one relationships folder. */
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
      if (n.getUserObject() instanceof ProfileModelTree.Folder && label.equals("Relationships"))
        return n;
    }
    return null;
  }

  static List<String> labels(TreeNode parent) {
    var out = new ArrayList<String>();
    for (int i = 0; i < parent.getChildCount(); i++) {
      var o = ((DefaultMutableTreeNode) parent.getChildAt(i)).getUserObject();
      out.add(o instanceof ProfileModelTree.Row r ? r.label() : "Relationships");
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
}
