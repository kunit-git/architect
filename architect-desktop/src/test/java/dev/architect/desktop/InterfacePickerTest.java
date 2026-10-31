package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A provided or required interface tool asks for the interface: one the model has, or a new one.
 */
class InterfacePickerTest {
  @TempDir Path temp;

  @Test
  void aBallOrSocketToolAsksForAnExistingInterfaceOrANewOne() throws Exception {
    var shop = UmlWindows.shop(temp.resolve("shop"));
    var dialogs = new ScriptedDialogs();
    Edt.run(
        () -> {
          var panel = UmlWindows.panel(dialogs);
          try {
            assertTrue(panel.open(shop));
            var s = panel.workspace().state().snapshot();
            var diagram =
                s.diagrams().values().stream()
                    .filter(d -> d.name().equals("Shop components"))
                    .findFirst()
                    .orElseThrow();
            var canvas = panel.openDiagram(diagram.id());
            var component =
                canvas.scene().nodes().stream()
                    .filter(n -> n.itemId().equals(named(s, "PaymentGateway")))
                    .findFirst()
                    .orElseThrow();
            // OrderService already requires IPayments; the gateway requires nothing yet.
            var orders = named(s, "IOrders");
            int interfaces = count(s, "Interface");
            var tool = ProfileModelPanelTest.tool(canvas, "requiredInterface");
            List<Dialogs.Choice> offered = new ArrayList<>();
            Function<List<Dialogs.Choice>, UUID> pickOrders =
                choices -> {
                  offered.addAll(choices);
                  return orders;
                };

            canvas.select(List.of(component.id()));
            dialogs.then(pickOrders);
            canvas.createFromSelection(tool);
            assertEquals("pick: Required interface (socket): choose the Interface", dialogs.last());
            assertEquals("New Interface", offered.getFirst().label(), "a new one comes first");
            assertTrue(offered.stream().anyMatch(c -> c.label().equals("IPayments")));
            var after = panel.workspace().state().snapshot();
            assertEquals(interfaces, count(after, "Interface"), "no new interface");
            var usage = newest(s, after, "Usage");
            assertEquals(new Ref(orders), usage.get("supplier").orElseThrow());

            canvas.select(List.of(component.id()));
            dialogs.then(ProfileModelCanvas.NEW);
            canvas.createFromSelection(tool);
            assertEquals(
                interfaces + 1,
                count(panel.workspace().state().snapshot(), "Interface"),
                "a new interface");

            var before = panel.workspace().state().snapshot().items().size();
            canvas.select(List.of(component.id()));
            dialogs.then(ScriptedDialogs.NULL);
            canvas.createFromSelection(tool);
            assertEquals(
                before,
                panel.workspace().state().snapshot().items().size(),
                "cancelling creates nothing");
          } finally {
            panel.workspace().close();
          }
        });
  }

  private static int count(Snapshot s, String kind) {
    return (int) s.items().stream().filter(i -> i.stereotype().name().equals(kind)).count();
  }

  private static UUID named(Snapshot s, String name) {
    return s.items().stream()
        .filter(i -> i.get("name").equals(Optional.of(new Text(name))))
        .map(Item::id)
        .findFirst()
        .orElseThrow();
  }

  private static Item newest(Snapshot before, Snapshot after, String kind) {
    return after.items().stream()
        .filter(i -> i.stereotype().name().equals(kind) && before.item(i.id()).isEmpty())
        .findFirst()
        .orElseThrow(() -> new AssertionError("no new " + kind));
  }
}
