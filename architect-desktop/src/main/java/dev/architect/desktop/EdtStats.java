package dev.architect.desktop;

import dev.architect.storage.Trace;
import java.awt.AWTEvent;
import java.awt.EventQueue;
import java.awt.Toolkit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * With {@linkplain Trace.Stats statistics} on, times every event the event dispatch thread handles
 * (input, painting, actions, timers): how responsive the window is, whatever the work. Events of
 * 100 ms and more, which a user notices as a stall, are also recorded on their own. An event that
 * opened a modal dialog is left out: its time is the time the dialog was open.
 */
final class EdtStats extends EventQueue {
  static final double STALL_MS = 100;
  private static final AtomicBoolean INSTALLED = new AtomicBoolean();

  private EdtStats() {}

  /** Replaces the system event queue once, when statistics are on; otherwise does nothing. */
  static void install() {
    if (!Trace.Stats.ENABLED || !INSTALLED.compareAndSet(false, true)) return;
    Toolkit.getDefaultToolkit().getSystemEventQueue().push(new EdtStats());
  }

  /** How many events were handled inside another one's dispatch, by a modal dialog's loop. */
  private static volatile long nestedEvents;

  /** A count that changes whenever a modal dialog handled events, to tell waiting from work. */
  static long nestedEvents() {
    return nestedEvents;
  }

  /** How many dispatches are running: more than one inside a modal dialog's own event loop. */
  private int depth;

  /** Whether the running outer dispatch handled other events itself (a modal dialog was open). */
  private boolean nested;

  @Override
  protected void dispatchEvent(AWTEvent event) {
    if (depth > 0) {
      nested = true;
      nestedEvents++;
    }
    depth++;
    long start = System.nanoTime();
    try {
      super.dispatchEvent(event);
    } finally {
      depth--;
      double ms = Trace.ms(start);
      // An event that waited on a dialog measures the user, not the application.
      boolean waited = depth == 0 && nested;
      if (depth == 0) nested = false;
      if (!waited) {
        Trace.Stats.record("UI event (any)", ms, 0);
        if (ms >= STALL_MS) Trace.Stats.record("UI event ≥ 100 ms (stall)", ms, 0);
      }
    }
  }
}
