package dev.architect.diagrams;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.EdgeNotation.Decoration;
import dev.architect.diagrams.NodeContent.Shape;
import dev.architect.model.*;
import dev.architect.testkit.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Sequence diagram notation and derived layout (ADR 0008 §11). */
class SequenceNotationTest {
  static final UUID PLACE = Ids.of("shop:message:Checkout.placeOrder");
  static final UUID CREATE = Ids.of("shop:message:Checkout.create");
  static final UUID AUTHORIZE = Ids.of("shop:message:Checkout.authorize");
  static final UUID AUTHORIZED = Ids.of("shop:message:Checkout.authorized");
  static final UUID CONFIRM = Ids.of("shop:message:Checkout.confirm");
  static final UUID DELETE = Ids.of("shop:message:Checkout.delete");
  static final UUID STATUS = Ids.of("shop:message:Checkout.status");

  final ModelSnapshot snapshot = ShopModel.snapshot();
  final DiagramScene scene = DiagramScene.of(snapshot, SEQUENCE_DIAGRAM);

  static UUID view(UUID element) {
    return Ids.of("shop:node:q/" + element);
  }

  static UUID edge(UUID message) {
    return Ids.of("shop:edge:q/" + message);
  }

  NodeContent content(UUID id) {
    return Notation.node(snapshot, ModelIndex.of(snapshot), snapshot.elements().get(id));
  }

  Rect bounds(DiagramScene scene, UUID element) {
    return scene.node(view(element)).orElseThrow().bounds();
  }

  List<Pt> path(DiagramScene scene, UUID message) {
    return scene.edge(edge(message)).orElseThrow().path();
  }

  @Test
  void eachInteractionKindHasItsShapeAndEachMessageSortItsArrow() {
    assertEquals(Shape.INTERACTION, content(CHECKOUT).shape());
    assertEquals(Shape.LIFELINE, content(CUSTOMER_LIFELINE).shape());
    assertEquals(Shape.COMBINED_FRAGMENT, content(PAYMENT_ALT).shape());
    // Lifelines show name : Type, or :Type when anonymous.
    assertEquals("customer : Customer", content(CUSTOMER_LIFELINE).name());
    assertEquals(":OrderService", content(SERVICE_LIFELINE).name());
    assertEquals("alt", content(PAYMENT_ALT).name());
    assertEquals(
        new Rect(0, 0, 120, SequenceLayout.HEAD), Notation.defaultSize(content(ORDER_LIFELINE)));

    var notation = new HashMap<UUID, EdgeNotation>();
    for (var e : scene.edges()) notation.put(e.elementId(), e.notation());
    assertEquals(Decoration.FILLED_ARROW, notation.get(PLACE).target());
    assertFalse(notation.get(PLACE).dashed());
    assertEquals("placeOrder(basket)", notation.get(PLACE).label());
    assertEquals(Decoration.OPEN_ARROW, notation.get(CONFIRM).target());
    assertFalse(notation.get(CONFIRM).dashed());
    assertTrue(notation.get(STATUS).dashed(), "replies are dashed");
    assertEquals(Decoration.OPEN_ARROW, notation.get(STATUS).target());
    assertTrue(notation.get(CREATE).dashed());
    assertEquals("«create»", notation.get(CREATE).label());
    assertEquals("«destroy»", notation.get(DELETE).label());
  }

  @Test
  void messagesAreDrawnInOrderAtDerivedRows() {
    // Rows start below the heads of the lifelines that are not created by a message.
    assertEquals(List.of(new Pt(105, 146), new Pt(275, 146)), path(scene, PLACE));
    // The create message ends at the created lifeline's head, which is centred on its row.
    assertEquals(List.of(new Pt(285, 186), new Pt(390, 186)), path(scene, CREATE));
    assertEquals(166, bounds(scene, ORDER_LIFELINE).y());
    // Messages attach to the side of the current activation bar.
    assertEquals(List.of(new Pt(595, 286), new Pt(285, 286)), path(scene, AUTHORIZED));
    // Operand guards take a line; the delete message ends the order's lifeline with a cross.
    assertEquals(376, path(scene, CONFIRM).getFirst().y());
    assertEquals(440, path(scene, DELETE).getFirst().y());
    // Deletion is conditional: the other alternative keeps the lifeline alive.
    assertEquals(540, bounds(scene, ORDER_LIFELINE).maxY());
    assertEquals(496, path(scene, STATUS).getFirst().y());
    // Other lifelines end below the last row; stored heights are ignored.
    assertEquals(new Rect(40, 60, 130, 480), bounds(scene, CUSTOMER_LIFELINE));
    assertEquals(new Rect(530, 60, 140, 480), bounds(scene, GATEWAY_LIFELINE));
    // The alt fragment spans the lifelines its messages connect; the frame encloses everything.
    assertEquals(new Rect(200, 306, 320, 156), bounds(scene, PAYMENT_ALT));
    assertTrue(scene.frame().orElseThrow().bounds().contains(scene.contentExtent()));
    assertTrue(scene.nodes().stream().noneMatch(n -> n.kind() == ElementKind.INTERACTION));
  }

  @Test
  void glyphsShowLifelinesActivationsDestructionAndOperands() {
    var service = scene.glyphs(view(SERVICE_LIFELINE));
    assertTrue(
        service.contains(new Glyph.Dashed(List.of(new Pt(280, 100), new Pt(280, 540)))),
        service.toString());
    // The customer's call is answered by the final reply.
    assertTrue(service.contains(new Glyph.Box(new Rect(275, 142, 10, 354))), service.toString());
    var gateway = scene.glyphs(view(GATEWAY_LIFELINE));
    assertTrue(gateway.contains(new Glyph.Box(new Rect(595, 242, 10, 44))), gateway.toString());
    var order = scene.glyphs(view(ORDER_LIFELINE));
    assertTrue(
        order.contains(new Glyph.Polyline(List.of(new Pt(442, 432), new Pt(458, 448)))),
        order.toString());
    var alt = scene.glyphs(view(PAYMENT_ALT));
    assertTrue(
        alt.contains(new Glyph.Dashed(List.of(new Pt(200, 390), new Pt(520, 390)))),
        alt.toString());
    assertTrue(
        alt.stream().anyMatch(g -> g instanceof Glyph.Text t && t.text().equals("[result = ok]")));
    assertTrue(alt.stream().anyMatch(g -> g instanceof Glyph.Text t && t.text().equals("[else]")));
    var layout = scene.layout(scene.frame().orElseThrow());
    assertEquals("sd Checkout", layout.texts().getFirst().text());
  }

  @Test
  void reorderingMessagesMovesRowsWithoutTouchingViews() {
    var status = (Message) snapshot.elements().get(STATUS);
    var authorize = (Message) snapshot.elements().get(AUTHORIZE);
    // Move the final reply ahead of the authorization: views and edges are unchanged.
    var key =
        OrderKey.between(((Message) snapshot.elements().get(CREATE)).order(), authorize.order());
    var edited = snapshot.edit().put(ElementProperties.withOrder(status, key)).build();
    var reordered = DiagramScene.of(edited, SEQUENCE_DIAGRAM);
    assertEquals(snapshot.nodes(), edited.nodes());
    assertEquals(246, path(reordered, STATUS).getFirst().y());
    assertEquals(286, path(reordered, AUTHORIZE).getFirst().y());
    // Removing the fragment's view removes its header and margins, not its messages.
    var hidden = snapshot.edit().removeView(view(PAYMENT_ALT)).build();
    var flat = DiagramScene.of(hidden, SEQUENCE_DIAGRAM);
    assertEquals(326, path(flat, CONFIRM).getFirst().y());
    assertEquals(366, path(flat, DELETE).getFirst().y());
  }

  @Test
  void derivedShapesCannotBeMovedOrReshaped() {
    assertTrue(scene.movable(view(CUSTOMER_LIFELINE)));
    assertFalse(scene.reshapable(view(CUSTOMER_LIFELINE)));
    assertFalse(scene.movable(view(PAYMENT_ALT)));
    assertFalse(scene.movable(SEQUENCE_DIAGRAM));
    assertTrue(scene.reshapable(SEQUENCE_DIAGRAM));
    assertFalse(scene.reshapable(edge(PLACE)));
    // Moving a lifeline moves its messages' ends with it.
    var moved = scene.translated(List.of(view(GATEWAY_LIFELINE)), 40, 0);
    assertEquals(new Pt(635, 286), path(moved, AUTHORIZED).getFirst());
    // Other diagrams are unaffected.
    var classes = DiagramScene.of(snapshot, DOMAIN_DIAGRAM);
    assertTrue(classes.nodes().stream().allMatch(n -> classes.movable(n.id())));
    assertTrue(classes.sequence().isEmpty());
  }

  @Test
  void insertionPointsFollowTheRowsAndOperandBands() {
    var sequence = scene.sequence().orElseThrow();
    assertEquals(
        new SequenceLayout.Insertion(CHECKOUT, null, PLACE), sequence.insertionAt(CHECKOUT, 100));
    assertEquals(
        new SequenceLayout.Insertion(CHECKOUT, CREATE, null), sequence.insertionAt(CHECKOUT, 200));
    assertEquals(
        new SequenceLayout.Insertion(PAID_OPERAND, null, CONFIRM),
        sequence.insertionAt(CHECKOUT, 335));
    assertEquals(
        new SequenceLayout.Insertion(PAID_OPERAND, CONFIRM, null),
        sequence.insertionAt(CHECKOUT, 380));
    assertEquals(
        new SequenceLayout.Insertion(DECLINED_OPERAND, DELETE, null),
        sequence.insertionAt(CHECKOUT, 450));
    assertEquals(
        new SequenceLayout.Insertion(CHECKOUT, PAYMENT_ALT, null),
        sequence.insertionAt(CHECKOUT, 470));
    assertEquals(
        new SequenceLayout.Insertion(CHECKOUT, STATUS, null), sequence.insertionAt(CHECKOUT, 600));
  }

  @Test
  void conditionalDestructionKeepsLaterMessagesAndActivationsVisible() {
    var later =
        new Message(
            Ids.of("review:later"),
            SERVICE_LIFELINE,
            CHECKOUT,
            new OrderKey("z"),
            "later()",
            MessageSort.SYNCH_CALL,
            ORDER_LIFELINE,
            "",
            Extensions.NONE);
    var edited =
        snapshot
            .edit()
            .put(later)
            .put(
                new DiagramEdge(
                    edge(later.id()),
                    SEQUENCE_DIAGRAM,
                    later.id(),
                    view(SERVICE_LIFELINE),
                    view(ORDER_LIFELINE),
                    List.of(),
                    Style.DEFAULT,
                    Extensions.NONE))
            .build();
    var drawn = DiagramScene.of(edited, SEQUENCE_DIAGRAM);
    double row = path(drawn, later.id()).getFirst().y();
    assertTrue(bounds(drawn, ORDER_LIFELINE).maxY() > row);
    assertTrue(
        drawn.glyphs(view(ORDER_LIFELINE)).stream()
            .anyMatch(g -> g instanceof Glyph.Dashed d && d.points().getLast().y() > row));
    assertTrue(
        drawn.glyphs(view(ORDER_LIFELINE)).stream()
            .anyMatch(
                g ->
                    g instanceof Glyph.Box b
                        && b.bounds().contains(path(drawn, later.id()).getLast())));
    assertTrue(
        drawn
            .glyphs(view(ORDER_LIFELINE))
            .contains(new Glyph.Polyline(List.of(new Pt(442, 432), new Pt(458, 448)))));
    assertFalse(SvgExport.write(drawn).contains("height=\"-"));
    // Even a semantic error after an unconditional delete must remain renderable.
    var delete = (Message) snapshot.elements().get(DELETE);
    var invalid =
        edited
            .edit()
            .put(
                ElementProperties.withOrder(
                    ElementProperties.with(delete, "enclosingId", CHECKOUT), new OrderKey("y")))
            .build();
    assertFalse(SvgExport.write(DiagramScene.of(invalid, SEQUENCE_DIAGRAM)).contains("height=\"-"));
  }

  @Test
  void hiddenFragmentsKeepInsertionAnchorsInTheirOperand() {
    var hidden = snapshot.edit().removeView(view(PAYMENT_ALT)).build();
    var sequence = DiagramScene.of(hidden, SEQUENCE_DIAGRAM).sequence().orElseThrow();
    assertEquals(
        new SequenceLayout.Insertion(PAID_OPERAND, CONFIRM, null),
        sequence.insertionAt(CHECKOUT, 335));
    assertEquals(
        new SequenceLayout.Insertion(DECLINED_OPERAND, null, DELETE),
        sequence.insertionAt(CHECKOUT, 350));
    // Beyond the hidden fragment, the anchor must be the fragment, not one of its children.
    assertEquals(
        new SequenceLayout.Insertion(CHECKOUT, PAYMENT_ALT, null),
        sequence.insertionAt(CHECKOUT, 395));
  }

  @Test
  void repliesInDifferentAlternativesAttachToTheIncomingActivation() {
    var first =
        new Message(
            CONFIRM,
            SERVICE_LIFELINE,
            PAID_OPERAND,
            ((Message) snapshot.elements().get(CONFIRM)).order(),
            "ok",
            MessageSort.REPLY,
            CUSTOMER_LIFELINE,
            "",
            Extensions.NONE);
    var second =
        new Message(
            DELETE,
            SERVICE_LIFELINE,
            DECLINED_OPERAND,
            ((Message) snapshot.elements().get(DELETE)).order(),
            "failed",
            MessageSort.REPLY,
            CUSTOMER_LIFELINE,
            "",
            Extensions.NONE);
    var edited =
        snapshot.edit().put(first).put(second).removeElement(STATUS).removeView(edge(STATUS));
    for (var reply : List.of(first, second))
      edited.put(
          new DiagramEdge(
              edge(reply.id()),
              SEQUENCE_DIAGRAM,
              reply.id(),
              view(SERVICE_LIFELINE),
              view(CUSTOMER_LIFELINE),
              List.of(),
              Style.DEFAULT,
              Extensions.NONE));
    var drawn = DiagramScene.of(edited.build(), SEQUENCE_DIAGRAM);
    assertEquals(275, path(drawn, CONFIRM).getFirst().x());
    assertEquals(275, path(drawn, DELETE).getFirst().x());
    var bars =
        drawn.glyphs(view(SERVICE_LIFELINE)).stream()
            .filter(Glyph.Box.class::isInstance)
            .map(Glyph.Box.class::cast)
            .toList();
    assertEquals(1, bars.size(), "the shared incoming activation is drawn once");
    assertTrue(bars.getFirst().bounds().contains(path(drawn, DELETE).getFirst()));
  }

  @Test
  void theSequenceDiagramExportsToSvg() {
    var svg = SvgExport.write(scene);
    for (var text :
        List.of(
            ">sd Checkout</text>",
            ">alt</text>",
            ">[result = ok]</text>",
            ">placeOrder(basket)</text>",
            ">«create»</text>",
            ">customer : Customer</text>")) assertTrue(svg.contains(text), text);
    assertTrue(svg.contains("stroke-dasharray=\"6 4\""));
  }
}
