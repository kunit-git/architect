package dev.architect.profile.uml;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.SceneLayout;
import dev.architect.model.generic.EdgeView;
import dev.architect.profiles.Notation;
import dev.architect.profiles.VectorSymbol.Segment;
import java.util.*;

/**
 * Capability {@code org.architect.uml.communication/1}: the messages of UML communication diagrams,
 * on the shared scene contract so that drawing, hit testing and export agree. Contract: lifelines
 * are drawn where they are stored, and each message is a line between its lifelines; the lines of
 * the messages between two lifelines coincide, so they read as one link.
 *
 * <ul>
 *   <li>Messages are numbered in their interaction's order, depth first through combined fragments'
 *       operands, from 1 (UML's sequence expression, without nesting levels).
 *   <li>Beside the middle of each link, one short arrow per message points from its sender to its
 *       receiver (filled for a synchronous call, open otherwise, dashed for a reply), labelled
 *       {@code 1: place(order)}, in number order: stacked away from a flat link, one above another
 *       beside a steep one, with the labels outside.
 * </ul>
 */
final class CommunicationLayout implements SceneLayout {
  private static final double OFFSET = 14;
  private static final double STEP = 16;
  private static final double ARROW = 12;

  @Override
  public Map<UUID, Rect> arrange(Input input) {
    return input.stored();
  }

  @Override
  public Map<UUID, List<Mark>> decorations(Input input, Map<UUID, Rect> arranged) {
    var out = new HashMap<UUID, List<Mark>>();
    if (input.diagram() == null) return out;
    var snapshot = input.snapshot();
    var uml = Uml.of(snapshot.environment(), snapshot);
    var numbers = new HashMap<UUID, Integer>();
    var links = new TreeMap<String, List<EdgeView>>();
    for (var e : snapshot.edges().values()) {
      if (!e.diagramId().equals(input.diagram().id()) || e.ends().size() != 2) continue;
      var m = uml.item(e.itemId()).orElse(null);
      if (!uml.is(m, "Message")) continue;
      var interaction = uml.interactionOf(m.id()).orElse(null);
      if (interaction != null && !numbers.containsKey(m.id())) {
        var ordered = uml.messages(interaction);
        for (int i = 0; i < ordered.size(); i++) numbers.putIfAbsent(ordered.get(i).id(), i + 1);
      }
      var a = e.ends().get(0).viewId();
      var b = e.ends().get(1).viewId();
      if (!arranged.containsKey(a) || !arranged.containsKey(b) || a.equals(b)) continue;
      var key = a.compareTo(b) < 0 ? a + "/" + b : b + "/" + a;
      links.computeIfAbsent(key, k -> new ArrayList<>()).add(e);
    }
    for (var link : links.values()) {
      link.sort(
          Comparator.comparingInt((EdgeView e) -> numbers.getOrDefault(e.itemId(), 0))
              .thenComparing(EdgeView::id));
      var first = link.getFirst();
      var p = arranged.get(endView(first, "sender")).center();
      var q = arranged.get(endView(first, "receiver")).center();
      double dx = q.x() - p.x(), dy = q.y() - p.y(), length = Math.hypot(dx, dy);
      if (length == 0) continue;
      double ux = dx / length, uy = dy / length;
      // The labels go on the side of the line that faces up (or left for a vertical line).
      double nx = uy, ny = -ux;
      if (ny > 0 || (ny == 0 && nx > 0)) {
        nx = -nx;
        ny = -ny;
      }
      var mid = new Pt((p.x() + q.x()) / 2, (p.y() + q.y()) / 2);
      for (int k = 0; k < link.size(); k++) {
        var e = link.get(k);
        var m = uml.item(e.itemId()).orElseThrow();
        var from = arranged.get(endView(e, "sender")).center();
        double sx =
            Math.signum(
                (q.x() - p.x()) * (mid.x() - from.x()) + (q.y() - p.y()) * (mid.y() - from.y()));
        double ax = ux * (sx == 0 ? 1 : sx), ay = uy * (sx == 0 ? 1 : sx);
        // Along a flat link the arrows stack away from it; along a steep one they stack beside it,
        // one above another, so the labels never cross the arrows.
        boolean steep = Math.abs(uy) > Math.abs(ux);
        double d = steep ? OFFSET : OFFSET + k * STEP;
        double along = steep ? (k - (link.size() - 1) / 2.0) * 2 * STEP : 0;
        var base = new Pt(mid.x() + nx * d + ux * along, mid.y() + ny * d + uy * along);
        var tail = new Pt(base.x() - ax * ARROW, base.y() - ay * ARROW);
        var tip = new Pt(base.x() + ax * ARROW, base.y() + ay * ARROW);
        var sort = Uml.literal(m, "messageSort");
        var marks = new ArrayList<Mark>();
        marks.add(
            new Mark.Polyline(
                List.of(tail, tip),
                Colors.LINE,
                sort.equals("reply") ? Notation.LineStyle.DASHED : null));
        var a = new Pt(tip.x() - ax * 6 + ay * 3.5, tip.y() - ay * 6 - ax * 3.5);
        var b = new Pt(tip.x() - ax * 6 - ay * 3.5, tip.y() - ay * 6 + ax * 3.5);
        boolean filled = sort.equals("synchCall");
        var head = new ArrayList<Segment>();
        head.add(new Segment.MoveTo(a.x(), a.y()));
        head.add(new Segment.LineTo(tip.x(), tip.y()));
        head.add(new Segment.LineTo(b.x(), b.y()));
        if (filled) head.add(new Segment.Close());
        marks.add(new Mark.Outline(head, filled ? Colors.LINE : null, Colors.LINE, null, 1));
        var label = Uml.text(m, "name");
        var derived =
            snapshot.environment().value(snapshot, m, "label").orElse(null)
                    instanceof dev.architect.model.generic.Value.Text t
                ? t.value()
                : label;
        var number = numbers.get(m.id());
        var text = (number == null ? "" : number + ": ") + derived;
        marks.add(
            steep
                ? new Mark.Label(
                    text,
                    new Pt(base.x() + (nx < 0 ? -8 : 8), base.y() + 4),
                    nx < 0 ? Mark.Anchor.END : Mark.Anchor.START,
                    Notation.TextStyle.NORMAL,
                    Colors.TEXT)
                : new Mark.Label(
                    text,
                    new Pt(Math.max(tail.x(), tip.x()) + 4, base.y() + 4),
                    Mark.Anchor.START,
                    Notation.TextStyle.NORMAL,
                    Colors.TEXT));
        out.computeIfAbsent(endView(e, "sender"), x -> new ArrayList<>()).addAll(marks);
      }
    }
    return out;
  }

  private static UUID endView(EdgeView e, String role) {
    for (var end : e.ends()) if (role.equals(end.role())) return end.viewId();
    return e.ends().getFirst().viewId();
  }
}
