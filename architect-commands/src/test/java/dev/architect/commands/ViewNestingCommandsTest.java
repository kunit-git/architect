package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.*;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;

/** Node views drawn inside other node views, stored relative to their parent. */
class ViewNestingCommandsTest {
  static final UUID LANE = view(CUSTOMER);
  static final UUID OTHER_LANE = view(SHOP);
  static final UUID FILL = view(FILL_CART);
  static final UUID CHECKOUT = view(CHECK_OUT);
  static final UUID FILL_TO_CHECKOUT = Ids.of("shop:edge:a/" + Ids.of("shop:flow:fill-checkout"));

  ModelEditor editor;

  static UUID view(UUID element) {
    return Ids.of("shop:node:a/" + element);
  }

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(41), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  DiagramNode node(UUID id) {
    return snapshot().nodes().get(id);
  }

  Rect drawn(UUID id) {
    return DiagramScene.of(snapshot(), ACTIVITY_DIAGRAM).node(id).orElseThrow().bounds();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  static BigDecimal d(double value) {
    return Geometry.round(value);
  }

  /** Nests the Fill cart and Check out views in the Customer lane view (20,20 300×750). */
  void nestInLane() {
    editor.execute("nest", List.of(new SetParent(FILL, LANE), new SetParent(CHECKOUT, LANE)));
  }

  @Test
  void nestingKeepsWhereAViewIsDrawnAndStoresItRelativeToItsParent() {
    var before = drawn(CHECKOUT);
    nestInLane();
    assertEquals(LANE, node(CHECKOUT).parentId());
    assertEquals(new Bounds(d(50), d(170), d(100), d(40)), node(CHECKOUT).bounds());
    assertEquals(before, drawn(CHECKOUT));
    assertEquals(Optional.of(LANE), DiagramScene.of(snapshot(), ACTIVITY_DIAGRAM).parent(CHECKOUT));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    // Moving it out again restores diagram coordinates.
    editor.execute(new SetParent(CHECKOUT, null));
    assertNull(node(CHECKOUT).parentId());
    assertEquals(new Bounds(d(70), d(190), d(100), d(40)), node(CHECKOUT).bounds());
  }

  @Test
  void movingAParentMovesWhatIsInsideWithoutRewritingIt() {
    nestInLane();
    editor.execute(new SetRoute(FILL_TO_CHECKOUT, List.of(Point.of(200, 175), Point.of(200, 205))));
    var checkout = node(CHECKOUT);
    var result = editor.execute(MoveViews.of(List.of(LANE), 10, 5));
    assertSame(checkout, node(CHECKOUT), "a nested view's record is not rewritten");
    assertEquals(new Rect(80, 195, 100, 40), drawn(CHECKOUT));
    // The route between two views in the lane moves with them.
    assertEquals(
        List.of(Point.of(210, 180), Point.of(210, 210)),
        snapshot().edges().get(FILL_TO_CHECKOUT).points());
    assertTrue(result.transaction().delta().nodes().containsKey(LANE));
    assertFalse(result.transaction().delta().nodes().containsKey(FILL));
    // A view moved together with its parent moves once.
    editor.execute(MoveViews.of(List.of(LANE, CHECKOUT), 10, 0));
    assertEquals(new Rect(90, 195, 100, 40), drawn(CHECKOUT));
    // Moving a nested view alone moves it within its parent.
    editor.execute(MoveViews.of(List.of(CHECKOUT), 0, 20));
    assertEquals(new Bounds(d(50), d(190), d(100), d(40)), node(CHECKOUT).bounds());
  }

  @Test
  void resizingAParentKeepsWhatIsInsideInPlace() {
    nestInLane();
    editor.execute(new SetBounds(LANE, Bounds.of(0, 10, 340, 770)));
    assertEquals(new Rect(70, 190, 100, 40), drawn(CHECKOUT));
    assertEquals(new Bounds(d(70), d(180), d(100), d(40)), node(CHECKOUT).bounds());
  }

  @Test
  void removingAParentRemovesWhatIsInsideButKeepsTheElements() {
    nestInLane();
    var impact = editor.previewDelete(Set.of(LANE));
    assertTrue(impact.views().containsAll(Set.of(LANE, FILL, CHECKOUT, FILL_TO_CHECKOUT)));
    assertFalse(impact.views().contains(OTHER_LANE));
    editor.execute(Delete.of(LANE));
    assertNull(node(CHECKOUT));
    assertNull(node(FILL));
    assertNotNull(snapshot().elements().get(CHECK_OUT));
  }

  @Test
  void onlyViewsOfContainingElementsCanHoldAView() {
    // Confirm order is executed by the Shop, not the Customer.
    var confirm = view(CONFIRM_ORDER);
    assertEquals("INVALID_NESTING", rejection(new SetParent(confirm, LANE)));
    assertEquals(
        "INVALID_NESTING",
        rejection(new AddNode(null, ACTIVITY_DIAGRAM, CONFIRM_ORDER, LANE, Bounds.of(0, 0, 1, 1))));
    // A parent on another diagram does not exist here.
    assertEquals(
        "NOT_FOUND",
        rejection(
            new AddNode(
                null,
                ACTIVITY_DIAGRAM,
                CHECK_OUT,
                Ids.of("shop:node:c/OrderService"),
                Bounds.of(0, 0, 1, 1))));
    // A partition cannot be drawn inside an action it contains.
    nestInLane();
    assertEquals("INVALID_NESTING", rejection(new SetParent(LANE, CHECKOUT)));
    // The activity contains everything in it, through its partitions too.
    var diagram = UUID.randomUUID();
    var activityView = UUID.randomUUID();
    var created =
        editor.execute(
            "show",
            List.of(
                new CreateDiagram(
                    diagram, PLACE_ORDER_ACTIVITY, DiagramKind.ACTIVITY_DIAGRAM, "Nested"),
                new AddNode(
                    activityView, diagram, PLACE_ORDER_ACTIVITY, Bounds.of(10, 10, 600, 400)),
                AddNode.defaultSize(null, diagram, CHECK_OUT, activityView, Point.of(20, 40))));
    var nested = snapshot().nodes().get(created.created().getLast());
    assertEquals(activityView, nested.parentId());
    assertEquals(
        new Rect(30, 50, nested.width().doubleValue(), nested.height().doubleValue()),
        DiagramScene.of(snapshot(), diagram).node(nested.id()).orElseThrow().bounds());
  }

  @Test
  void anActivityCanHoldANestedActivity() {
    var inner =
        editor
            .execute(
                new CreateElement(
                    null,
                    ElementKind.ACTIVITY,
                    PLACE_ORDER_ACTIVITY,
                    Map.of("name", "Verify"),
                    null))
            .created()
            .getFirst();
    var innerView = UUID.randomUUID();
    editor.execute(new AddNode(innerView, ACTIVITY_DIAGRAM, inner, Bounds.of(700, 20, 300, 200)));
    // The Customer's lane does not contain the nested activity; the activity, which has no view
    // here, does.
    assertEquals("INVALID_NESTING", rejection(new SetParent(innerView, LANE)));
    var action =
        editor
            .execute(
                new CreateElement(
                    null, ElementKind.OPAQUE_ACTION, inner, Map.of("name", "Look up"), null))
            .created()
            .getFirst();
    editor.execute(
        AddNode.defaultSize(null, ACTIVITY_DIAGRAM, action, innerView, Point.of(20, 40)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void duplicatingADiagramKeepsNesting() {
    nestInLane();
    var copy = editor.execute(new Duplicate(ACTIVITY_DIAGRAM, null)).created().getFirst();
    var scene = DiagramScene.of(snapshot(), copy);
    var lane = scene.viewsOf(CUSTOMER).getFirst();
    var checkout = scene.viewsOf(CHECK_OUT).getFirst();
    assertEquals(Optional.of(lane), scene.parent(checkout));
    assertEquals(new Rect(70, 190, 100, 40), scene.node(checkout).orElseThrow().bounds());
  }
}
