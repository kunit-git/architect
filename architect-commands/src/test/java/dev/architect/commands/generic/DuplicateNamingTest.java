package dev.architect.commands.generic;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Value;
import dev.architect.testkit.ServicesModel;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Copies are named apart from their siblings and lose imported identities. */
class DuplicateNamingTest {
  @Test
  void aRootCopyIsNamedApartFromItsSiblings() {
    var editor = new Editor(ServicesModel.build());
    var first = editor.execute(new DuplicateItems(Set.of(BILLING), null)).created().getFirst();
    var second = editor.execute(new DuplicateItems(Set.of(BILLING), null)).created().getFirst();
    var s = editor.state().snapshot();
    assertEquals(new Value.Text("Billing copy"), s.item(first).orElseThrow().get("name").get());
    assertEquals(new Value.Text("Billing copy 2"), s.item(second).orElseThrow().get("name").get());
  }

  @Test
  void copiesPastedTogetherReserveNamesForEachOther() {
    var editor = new Editor(ServicesModel.build());
    var other =
        editor
            .execute(
                new CreateItem(
                    ServicesModel.stereotype("Service"),
                    PLATFORM,
                    Map.of("name", new Value.Text("Billing"), "tier", new Value.Literal("core"))))
            .created()
            .getFirst();
    var before = editor.state().snapshot();
    var copies = editor.execute(new DuplicateItems(Set.of(BILLING, other), PAYMENTS)).created();
    var snapshot = editor.state().snapshot();
    assertEquals(
        List.of("Billing copy", "Billing copy 2"),
        copies.stream()
            .map(id -> ((Value.Text) snapshot.item(id).orElseThrow().values().get("name")).value())
            .sorted()
            .toList());
    editor.undo();
    assertEquals(before.items(), editor.state().snapshot().items(), "one undo removes both copies");
  }
}
