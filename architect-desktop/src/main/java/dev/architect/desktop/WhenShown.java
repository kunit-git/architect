package dev.architect.desktop;

import java.awt.event.HierarchyEvent;
import javax.swing.JComponent;

/**
 * Defers a panel's expensive refresh (Git subprocesses, reading a revision) until the panel is on
 * screen, or until something reads its content. A hidden bottom tab then costs nothing when a model
 * opens or an edit commits. Call on the event dispatch thread.
 */
final class WhenShown {
  private final JComponent panel;
  private final Runnable work;
  private boolean pending;

  WhenShown(JComponent panel, Runnable work) {
    this.panel = panel;
    this.work = work;
    panel.addHierarchyListener(
        e -> {
          if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && panel.isShowing())
            flush();
        });
  }

  /** Runs the work now if the panel is showing, otherwise when it is shown or read. */
  void request() {
    pending = true;
    if (panel.isShowing()) flush();
  }

  /** Drops a pending run; the caller has brought the panel up to date itself. */
  void cancel() {
    pending = false;
  }

  /** Runs pending work now. */
  void flush() {
    if (!pending) return;
    pending = false;
    work.run();
  }
}
