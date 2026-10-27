package dev.architect.profiles.prototype;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Bounds;
import dev.architect.profiles.prototype.Attachments.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Prototype PM0-04: views attached to a host's boundary follow the host, lines can end on lines
 * (association classes, hub spokes), and missing hosts and attachment cycles are diagnosed.
 */
class AttachmentsTest {
  private static UUID id(String label) {
    return UUID.nameUUIDFromBytes(label.getBytes());
  }

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  private static Attached port(String label, String host, Side side, String offset) {
    return new Attached(id(label), id(host), side, d(offset), d("12"), d("12"));
  }

  @Test
  void boundaryAttachedViewsFollowTheirHost() {
    var component = new Box(id("component"), Bounds.of(100, 50, 200, 100));
    var port = port("port", "component", Side.RIGHT, "0.5");
    var event = port("timer", "component", Side.BOTTOM, "0.25");
    var layout = Attachments.resolve(List.of(component, port, event));
    assertEquals(List.of(), layout.problems());
    assertEquals(new Rect(294, 94, 12, 12), layout.shapes().get(port.id()));
    assertEquals(new Rect(144, 144, 12, 12), layout.shapes().get(event.id()));

    // Moving the host rewrites the host's view only; the port's record is unchanged.
    var moved = new Box(id("component"), Bounds.of(0, 0, 200, 100));
    var after = Attachments.resolve(List.of(moved, port, event));
    assertEquals(new Rect(194, 44, 12, 12), after.shapes().get(port.id()));
  }

  @Test
  void linesEndOnLinesAndAHubProjectsOneConnectionIntoSeveralViews() {
    var a = new Box(id("a"), Bounds.of(0, 0, 100, 50));
    var b = new Box(id("b"), Bounds.of(300, 0, 100, 50));
    var c = new Box(id("c"), Bounds.of(150, 200, 100, 50));
    // An association class: its class view is joined by a dashed line to the association's line.
    var association = new Line(id("assoc"), id("a"), id("b"));
    var klass = new Box(id("class"), Bounds.of(150, -150, 100, 50));
    var dashed = new Line(id("dashed"), id("class"), id("assoc"));
    // A ternary association: a hub view and one spoke per end.
    var hub = new Box(id("hub"), Bounds.of(190, 90, 20, 20));
    var spokes =
        List.of(
            new Line(id("s0"), id("hub"), id("a")),
            new Line(id("s1"), id("hub"), id("b")),
            new Line(id("s2"), id("hub"), id("c")));
    var views = new ArrayList<View>(List.of(a, b, c, association, klass, dashed, hub));
    views.addAll(spokes);
    var layout = Attachments.resolve(views);
    assertEquals(List.of(), layout.problems());
    assertEquals(new Segment(200, -125, 200, 25), layout.shapes().get(dashed.id()));
    assertEquals(new Segment(200, 100, 200, 225), layout.shapes().get(id("s2")));
  }

  @Test
  void missingHostsCyclesAndLineHostsAreDiagnosed() {
    var a = new Box(id("a"), Bounds.of(0, 0, 100, 50));
    var orphan = port("orphan", "nowhere", Side.TOP, "0.5");
    var loop1 = port("loop1", "loop2", Side.TOP, "0.5");
    var loop2 = port("loop2", "loop1", Side.TOP, "0.5");
    var line = new Line(id("line"), id("a"), id("a2"));
    var onLine = port("onLine", "line", Side.TOP, "0.5");
    var self = new Line(id("self"), id("self"), id("a"));
    var layout = Attachments.resolve(List.of(a, orphan, loop1, loop2, line, onLine, self));
    var codes = layout.problems().stream().map(Problem::code).sorted().toList();
    assertEquals(
        List.of(
            "ATTACHMENT_CYCLE",
            "ATTACHMENT_CYCLE",
            "ATTACHMENT_CYCLE",
            "ATTACHMENT_HOST_MISSING",
            "ATTACHMENT_HOST_NOT_A_NODE",
            "LINE_END_MISSING"),
        codes);
    assertTrue(layout.shapes().containsKey(a.id()));
    assertFalse(layout.shapes().containsKey(orphan.id()));
  }
}
