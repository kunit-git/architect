package dev.architect.validation;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

/** Node views nested in other node views (format v1 node view {@code parentId}). */
class ViewNestingValidationTest {
  static final UUID LANE = view(CUSTOMER);
  static final UUID CHECKOUT = view(CHECK_OUT);

  static UUID view(UUID element) {
    return Ids.of("shop:node:a/" + element);
  }

  static List<String> codes(ModelSnapshot.Builder b) {
    return ModelValidator.validate(b.build()).stream().map(Diagnostic::code).toList();
  }

  static DiagramNode nested(ModelSnapshot m, UUID view, UUID parent) {
    var n = m.nodes().get(view);
    return n.withParent(parent, Bounds.of(10, 40, n.width().doubleValue(), 40));
  }

  @Test
  void aParentMustBeANodeOfTheSameDiagram() {
    var m = ShopModel.snapshot();
    assertEquals(List.of(), codes(m.edit().put(nested(m, CHECKOUT, LANE))));
    var missing = codes(m.edit().put(nested(m, CHECKOUT, UUID.randomUUID())));
    assertEquals(List.of("VIEW_PARENT_MISSING"), missing);
    var elsewhere = codes(m.edit().put(nested(m, CHECKOUT, Ids.of("shop:node:c/OrderService"))));
    assertEquals(List.of("VIEW_PARENT_MISSING"), elsewhere);
    assertTrue(ModelValidator.STRUCTURAL_CODES.contains("VIEW_PARENT_MISSING"));
  }

  @Test
  void nestingMustNotFormACycle() {
    var m = ShopModel.snapshot();
    var cycle = codes(m.edit().put(nested(m, LANE, CHECKOUT)).put(nested(m, CHECKOUT, LANE)));
    assertTrue(cycle.contains("VIEW_NESTING_CYCLE"), cycle.toString());
    assertTrue(ModelValidator.STRUCTURAL_CODES.contains("VIEW_NESTING_CYCLE"));
  }

  @Test
  void aParentShouldShowAnElementThatContainsTheViewsElement() {
    var m = ShopModel.snapshot();
    // Confirm order is executed by the Shop, not the Customer (the Shop lane contains every node
    // of the activity: the Shop owns its use case).
    var confirm = view(CONFIRM_ORDER);
    var wrongLane = ModelValidator.validate(m.edit().put(nested(m, confirm, LANE)).build());
    assertEquals(List.of("VIEW_NOT_CONTAINED"), wrongLane.stream().map(Diagnostic::code).toList());
    assertEquals(Severity.WARNING, wrongLane.getFirst().severity());
    assertFalse(ModelValidator.isStructural(wrongLane.getFirst()));
  }

  @Test
  void aPortSharesTheFrameOfItsComponentsView() {
    // On the structure diagram, Order service is drawn in the Shop with its orders port.
    var m = ShopModel.snapshot();
    var shop = Ids.of("shop:node:s/Shop");
    var part = m.nodes().get(Ids.of("shop:node:s/OrderService"));
    var port = m.nodes().get(Ids.of("shop:node:s/orders"));
    var nested =
        m.edit()
            .put(part.withParent(shop, Bounds.of(120, 80, 200, 150)))
            .put(port.withParent(shop, Bounds.of(110, 90, 20, 20)));
    assertEquals(List.of(), codes(nested));
    // Without its component in that frame, a port is not contained there.
    var alone = m.edit().put(port.withParent(shop, Bounds.of(110, 90, 20, 20)));
    assertEquals(List.of("VIEW_NOT_CONTAINED"), codes(alone));
  }
}
