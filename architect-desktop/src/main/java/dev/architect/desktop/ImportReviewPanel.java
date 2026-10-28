package dev.architect.desktop;

import dev.architect.interchange.ImportPlan;
import java.awt.*;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

/**
 * The review step of a standard-file import (ADR 0008 §6): what the import would create and update,
 * and a table of everything it would not import as is, read before the one transaction is applied.
 */
final class ImportReviewPanel extends JPanel {
  final JTable report;

  ImportReviewPanel(String file, String target, ImportPlan plan) {
    super(new BorderLayout(0, 8));
    var summary =
        new JLabel(
            "<html>Import <b>"
                + escape(file)
                + "</b> into <b>"
                + escape(target)
                + "</b>: create "
                + plan.created()
                + ", update "
                + plan.updated()
                + ", unchanged "
                + plan.unchanged()
                + ".<br>"
                + (plan.report().isEmpty()
                    ? "Everything in the file can be imported."
                    : plan.report().size() + " item(s) will not be imported as they are:")
                + (plan.findings().isEmpty()
                    ? ""
                    : "<br>The model will have " + plan.findings().size() + " new problem(s).")
                + "<br>The import is one step you can undo.</html>");
    add(summary, BorderLayout.NORTH);
    var model =
        new DefaultTableModel(new Object[] {"Code", "File ID", "Metaclass", "What happens"}, 0) {
          @Override
          public boolean isCellEditable(int row, int column) {
            return false;
          }
        };
    for (var loss : plan.report())
      model.addRow(new Object[] {loss.code(), loss.externalId(), loss.metaclass(), loss.message()});
    for (var f : plan.findings())
      model.addRow(new Object[] {f.code(), null, "after import", f.diagnostic().message()});
    report = new JTable(model);
    report.setAutoCreateRowSorter(true);
    report.getAccessibleContext().setAccessibleName("Import report");
    report.getColumnModel().getColumn(3).setPreferredWidth(420);
    var scroll = new JScrollPane(report);
    scroll.setPreferredSize(new Dimension(760, plan.report().isEmpty() ? 60 : 280));
    add(scroll, BorderLayout.CENTER);
    getAccessibleContext().setAccessibleName("Import review");
  }

  private static String escape(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
