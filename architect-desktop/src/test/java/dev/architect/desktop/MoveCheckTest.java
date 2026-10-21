package dev.architect.desktop;

import static dev.architect.testkit.SampleModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.ModelSession;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MoveCheckTest {
  @TempDir Path temp;

  @Test
  void invalidContainmentMovesAreExplained() throws Exception {
    try (var session = ModelSession.open(Fixtures.orders(temp.resolve("m")))) {
      var state = session.state();
      var order = List.of(TreeRef.element(ORDER));
      assertTrue(MoveCheck.explain(state, order, TYPES).isEmpty());
      assertEquals(
          "A Class cannot be owned by a Attribute; allowed owners: Model, Package, Component",
          MoveCheck.explain(state, order, ORDER_NUMBER).orElseThrow());
      assertEquals(
          "Package 'Sales' cannot be moved into itself or one of its descendants",
          MoveCheck.explain(state, List.of(TreeRef.element(SALES)), ORDERING).orElseThrow());
      assertEquals(
          "The model root cannot be moved",
          MoveCheck.explain(state, List.of(TreeRef.element(MODEL)), SALES).orElseThrow());
      assertTrue(MoveCheck.explain(state, order, ORDERING).orElseThrow().contains("already owned"));
      assertTrue(
          MoveCheck.explain(state, order, OVERVIEW)
              .orElseThrow()
              .startsWith("A diagram cannot contain"));
      var diagram = List.of(TreeRef.diagramRef(OVERVIEW));
      assertTrue(MoveCheck.explain(state, diagram, ORDER).isEmpty());
      assertTrue(
          MoveCheck.explain(state, diagram, ORDER_NUMBER)
              .orElseThrow()
              .startsWith("A diagram cannot be owned by a Attribute"));
      assertEquals("Nothing is selected", MoveCheck.explain(state, List.of(), SALES).orElseThrow());
      // One invalid item makes the whole multi-item move invalid.
      assertTrue(
          MoveCheck.explain(
                  state, List.of(TreeRef.element(ORDER), TreeRef.element(ORDER_NUMBER)), TYPES)
              .isPresent());
    }
  }
}
