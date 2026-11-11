package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import org.junit.jupiter.api.Test;

class RowTableTest {
  record Type(String name, String profile) {}

  private static RowTable<Type> table(boolean checks) {
    var t =
        new RowTable<Type>(
            List.of(
                new RowTable.Col<>("Type", Type::name),
                new RowTable.Col<>("Profile", Type::profile)),
            checks);
    t.setRows(
        List.of(
            new Type("Satisfy", "sysml1"), new Type("Usage", "uml"), new Type("Refine", "sysml1")));
    return t;
  }

  @Test
  void showsOneColumnPerFieldAndALeadingCheckBox() throws Exception {
    Edt.run(
        () -> {
          var t = table(true);
          assertEquals(3, t.getColumnCount());
          assertEquals("Type", t.getColumnName(1));
          assertEquals("Profile", t.getColumnName(2));
          assertEquals(Boolean.class, t.getColumnClass(0));
          assertEquals("uml", t.getValueAt(1, 2));
          assertFalse(t.isCellEditable(0, 1), "values are read-only");
        });
  }

  @Test
  void selectionAndChecksStayInModelOrderWhenSorted() throws Exception {
    Edt.run(
        () -> {
          var t = table(true);
          t.check(type -> type.profile().equals("sysml1"));
          t.getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(1, SortOrder.ASCENDING)));
          assertEquals("Refine", t.getValueAt(0, 1), "sorted by type");

          t.select(1);
          assertEquals("Usage", t.selected().name());
          assertEquals(1, t.selectedIndex());

          // Checking from the view (row 0 is Refine) updates the model row.
          t.setValueAt(false, 0, 0);
          assertEquals(List.of("Satisfy"), t.checkedValues().stream().map(Type::name).toList());
        });
  }

  @Test
  void spaceChecksTheSelectedRowsThenClearsThem() throws Exception {
    Edt.run(
        () -> {
          var t = table(true);
          t.setChecked(0, true);
          t.setRowSelectionInterval(0, 1);
          var toggle = t.getActionMap().get("architect-toggle");
          toggle.actionPerformed(null);
          assertEquals(2, t.checkedValues().size(), "one was clear, so both are checked");
          toggle.actionPerformed(null);
          assertTrue(t.checkedValues().isEmpty());
          assertEquals(2, t.getSelectedRowCount(), "the selection survives");
        });
  }
}
