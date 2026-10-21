package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.*;
import dev.architect.storage.ModelLockedException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceTest {
  @TempDir Path temp;

  @Test
  void editsFromAnotherThreadReachListenersOnTheEventDispatchThread() throws Exception {
    var dir = Fixtures.orders(temp.resolve("m"));
    var workspace = new Workspace(-1);
    var changes = new LinkedBlockingQueue<Boolean>();
    var opened = new ArrayList<Boolean>();
    Edt.run(
        () -> {
          workspace.addListener(
              new Workspace.Listener() {
                @Override
                public void modelChanged(ModelChange change) {
                  changes.add(SwingUtilities.isEventDispatchThread());
                }

                @Override
                public void workspaceChanged() {
                  opened.add(workspace.isOpen());
                }
              });
          workspace.open(dir);
        });
    // Like a future attached agent: same session, same command engine and undo history.
    var session = Edt.call(workspace::session);
    session.execute(new Rename(ORDER, "Agent edit"));
    assertEquals(Boolean.TRUE, changes.poll(10, TimeUnit.SECONDS));
    Edt.run(
        () -> {
          assertEquals("Agent edit", Labels.name(workspace.state(), ORDER));
          assertTrue(workspace.undo().isPresent());
        });
    assertEquals(Boolean.TRUE, changes.poll(10, TimeUnit.SECONDS));
    assertThrows(IllegalStateException.class, () -> Edt.run(() -> workspace.open(dir)));
    assertThrows(ModelLockedException.class, () -> ModelSession.open(dir));
    Edt.run(workspace::close);
    assertEquals(List.of(true, false), opened);
    try (var again = ModelSession.open(dir)) {
      assertEquals("Order", Labels.name(again.state(), ORDER), "closing does not save");
    }
    // A change from a closed session is not delivered to the next one.
    Edt.run(() -> assertNull(workspace.state()));
  }
}
