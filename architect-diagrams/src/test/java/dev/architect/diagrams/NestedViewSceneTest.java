package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.*;

/** Views nested in other views are drawn in diagram coordinates, over their parent. */
class NestedViewSceneTest {
  static final UUID LANE = view(CUSTOMER);
  static final UUID CHECKOUT = view(CHECK_OUT);
  static final UUID FILL = view(FILL_CART);

  static UUID view(UUID element) {
    return Ids.of("shop:node:a/" + element);
  }

  /** The shop model with Check out nested in the Customer lane (20,20) at (50,170). */
  static ModelSnapshot nested() {
    var m = ShopModel.snapshot();
    var checkout = m.nodes().get(CHECKOUT);
    // Larger than its parent, so only nesting puts it above the lane.
    return m.edit().put(checkout.withParent(LANE, Bounds.of(50, 170, 400, 800))).build();
  }

  @Test
  void aNestedViewIsDrawnRelativeToItsParentAndAfterIt() {
    var scene = DiagramScene.of(nested(), ACTIVITY_DIAGRAM);
    assertEquals(new Rect(70, 190, 400, 800), scene.node(CHECKOUT).orElseThrow().bounds());
    assertEquals(Optional.of(LANE), scene.parent(CHECKOUT));
    assertEquals(List.of(CHECKOUT), scene.nested(LANE));
    var order = scene.nodes().stream().map(DiagramScene.NodeShape::id).toList();
    assertTrue(order.indexOf(LANE) < order.indexOf(CHECKOUT), order.toString());
    assertEquals(Optional.of(CHECKOUT), scene.hit(new Pt(75, 195), 0));
    assertEquals(new Rect(50, 170, 10, 10), scene.stored(LANE, new Rect(70, 190, 10, 10)));
    assertEquals(new Rect(70, 190, 10, 10), scene.stored(null, new Rect(70, 190, 10, 10)));
  }

  @Test
  void draggingAParentPreviewsWhatIsInsideMovingWithIt() {
    var scene = DiagramScene.of(nested(), ACTIVITY_DIAGRAM);
    var moved = scene.translated(List.of(LANE), 10, 0);
    assertEquals(new Rect(80, 190, 400, 800), moved.node(CHECKOUT).orElseThrow().bounds());
    assertEquals(scene.node(FILL).orElseThrow().bounds(), moved.node(FILL).orElseThrow().bounds());
    assertEquals(Set.of(LANE, CHECKOUT), scene.withAttachedPorts(List.of(LANE)));
    assertEquals(Set.of(CHECKOUT), scene.descendants(List.of(LANE)));
  }

  @Test
  void aMissingOrCyclicParentLeavesTheViewTopLevel() {
    var m = ShopModel.snapshot();
    var checkout = m.nodes().get(CHECKOUT);
    var lane = m.nodes().get(LANE);
    var cyclic =
        m.edit()
            .put(checkout.withParent(LANE, checkout.bounds()))
            .put(lane.withParent(CHECKOUT, lane.bounds()))
            .build();
    var scene = DiagramScene.of(cyclic, ACTIVITY_DIAGRAM);
    assertEquals(Rect.of(checkout.bounds()), scene.node(CHECKOUT).orElseThrow().bounds());
    assertEquals(Optional.empty(), scene.parent(CHECKOUT));
    var orphan = m.edit().put(checkout.withParent(UUID.randomUUID(), checkout.bounds())).build();
    assertEquals(
        Rect.of(checkout.bounds()),
        DiagramScene.of(orphan, ACTIVITY_DIAGRAM).node(CHECKOUT).orElseThrow().bounds());
  }

  @Test
  void contentsAreWhatAShapeHoldsDirectly() {
    var m = ShopModel.snapshot();
    var lookup = ComponentRules.lookup(m, ModelIndex.of(m));
    var activity = m.elements().get(PLACE_ORDER_ACTIVITY);
    var contents = ViewNesting.contents(lookup, activity).stream().map(Element::id).toList();
    // Lanes are the actor and component executing the nodes, not content of the activity.
    assertFalse(contents.contains(CUSTOMER), contents.toString());
    assertFalse(contents.contains(CHECK_OUT), "Check out is in a lane");
    var lane = ViewNesting.contents(lookup, m.elements().get(CUSTOMER));
    assertTrue(lane.stream().map(Element::id).toList().contains(CHECK_OUT));
    assertEquals(
        List.of(CUSTOMER, PLACE_ORDER_ACTIVITY),
        ViewNesting.containers(lookup, m.elements().get(CHECK_OUT)).stream().limit(2).toList());
  }
}
