package dev.architect.desktop;

import java.util.concurrent.*;
import javax.swing.SwingUtilities;

/** Runs test code on the Swing event dispatch thread and rethrows its failures. */
final class Edt {
  private Edt() {}

  interface Task {
    void run() throws Exception;
  }

  static void run(Task task) throws Exception {
    call(
        () -> {
          task.run();
          return null;
        });
  }

  static <T> T call(Callable<T> task) throws Exception {
    var future = new FutureTask<>(task);
    SwingUtilities.invokeAndWait(future);
    try {
      return future.get();
    } catch (ExecutionException e) {
      if (e.getCause() instanceof Exception ex) throw ex;
      if (e.getCause() instanceof Error err) throw err;
      throw e;
    }
  }
}
