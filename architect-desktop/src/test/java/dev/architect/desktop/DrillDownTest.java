package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateDiagram;
import dev.architect.model.generic.DiagramTypeId;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Double-clicking an activity or a call behavior action opens the activity's diagram. */
class DrillDownTest {
  /** The shop sample's "Place order flow" activity diagram. */
  static final UUID PLACE_ORDER = UUID.fromString("905addd7-7c7a-4e9d-b4da-d9b43ff756f2");

  /** The "Pay" call behavior action's view on it. */
  static final UUID PAY_CALL_VIEW = UUID.fromString("5a48162e-7d0c-4de7-9a31-be28f18ced3a");

  static final UUID PAY_CALL = UUID.fromString("d07e4ba1-6c9a-45e4-b30e-ab3e6222c3da");

  /** The "Pay" activity the call behavior action calls; it has no diagram in the sample. */
  static final UUID PAY = UUID.fromString("4d0c7dc8-ddad-4e86-975f-7f838b678e1f");

  static final DiagramTypeId ACTIVITY_DIAGRAM =
      DiagramTypeId.parse("org.architect.uml:ActivityDiagram");

  @TempDir Path temp;

  @Test
  void doubleClickingACallBehaviorActionOpensTheCalledActivitysDiagram() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs());
          try {
            assertTrue(panel.open(dir));
            var canvas = panel.openDiagram(PLACE_ORDER);
            var call = canvas.scene().node(PAY_CALL_VIEW).orElseThrow().bounds().center();
            // Without a diagram for the called activity there is nothing to open.
            assertFalse(canvas.openAt(call));
            assertSame(canvas, panel.activeCanvas().orElseThrow());

            var payFlow =
                panel
                    .workspace()
                    .execute(new CreateDiagram(ACTIVITY_DIAGRAM, PAY, "Pay flow"))
                    .created()
                    .getFirst();
            assertTrue(canvas.openAt(call));
            assertEquals(payFlow, panel.activeCanvas().orElseThrow().diagramId());
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void anElementLeadsToADiagramOfTheSameTypeItOrWhatItReferencesOwns() throws Exception {
    var dir = UmlWindows.shop(temp.resolve("shop"));
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(new ScriptedDialogs());
          try {
            assertTrue(panel.open(dir));
            var workspace = panel.workspace();
            var payFlow =
                workspace
                    .execute(new CreateDiagram(ACTIVITY_DIAGRAM, PAY, "Pay flow"))
                    .created()
                    .getFirst();
            var s = workspace.state().snapshot();
            // The activity itself owns the diagram.
            assertEquals(payFlow, DrillDown.target(s, PAY, PLACE_ORDER).orElseThrow());
            // The call behavior action reaches it through its behavior.
            assertEquals(payFlow, DrillDown.target(s, PAY_CALL, PLACE_ORDER).orElseThrow());
            // The diagram already shown is not opened again.
            assertTrue(DrillDown.target(s, PAY, payFlow).isEmpty());
          } finally {
            panel.workspace().close();
          }
        });
  }
}
