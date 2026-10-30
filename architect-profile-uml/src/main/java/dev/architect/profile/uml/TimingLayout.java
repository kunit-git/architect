package dev.architect.profile.uml;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.SceneLayout;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.Notation;
import java.util.*;

/**
 * Capability {@code org.architect.uml.timing/1}: the geometry of UML timing diagrams, on the shared
 * scene contract so that drawing, hit testing and export agree. Contract: only the order and height
 * of lifeline views are stored; time is the order of the interaction's fragments.
 *
 * <ul>
 *   <li>Lifeline views are rows, ordered by their stored tops, abutting from the first one's
 *       position, all as wide as the widest or as the time axis needs.
 *   <li>Time runs left to right: each message and state invariant of the interaction, in order
 *       (depth first through combined fragments' operands), is one tick, {@value #TICK} units
 *       apart, right of the state column.
 *   <li>A lifeline's states are the texts of the state invariants that cover it, in order of first
 *       appearance, listed in the state column, each at its own level of the row. Its timeline runs
 *       at the level of its current state from its first state invariant on, stepping to the next
 *       state at that invariant's tick.
 *   <li>A message goes from its sender's timeline to its receiver's at its tick.
 * </ul>
 */
final class TimingLayout implements SceneLayout {
  static final double HEADER = 22;
  static final double STATES = 110;
  static final double TICK = 50;
  static final double LEAD = 20;
  static final double SLANT = 10;

  @Override
  public Map<UUID, Rect> arrange(Input input) {
    return compute(input).bounds;
  }

  @Override
  public Map<UUID, List<Pt>> routes(Input input, Map<UUID, Rect> arranged) {
    var c = compute(input);
    var out = new HashMap<UUID, List<Pt>>();
    if (input.diagram() == null) return out;
    for (var e : input.snapshot().edges().values()) {
      if (!e.diagramId().equals(input.diagram().id()) || e.ends().size() != 2) continue;
      var tick = c.ticks.get(e.itemId());
      var source = c.lines.get(endView(e, "sender"));
      var target = c.lines.get(endView(e, "receiver"));
      if (tick == null || source == null || target == null) continue;
      double x = c.x(tick);
      out.put(
          e.id(),
          List.of(new Pt(x, source.levelAt(tick)), new Pt(x + SLANT, target.levelAt(tick))));
    }
    return out;
  }

  @Override
  public Map<UUID, List<Mark>> decorations(Input input, Map<UUID, Rect> arranged) {
    var c = compute(input);
    var out = new HashMap<UUID, List<Mark>>();
    c.lines.forEach(
        (view, line) -> {
          var r = arranged.get(view);
          if (r == null) return;
          var marks = new ArrayList<Mark>();
          double column = r.x() + STATES;
          marks.add(
              new Mark.Polyline(
                  List.of(new Pt(column, r.y() + HEADER), new Pt(column, r.maxY())),
                  Colors.LINE,
                  null));
          marks.add(
              new Mark.Polyline(
                  List.of(new Pt(r.x(), r.y() + HEADER), new Pt(r.maxX(), r.y() + HEADER)),
                  Colors.LINE,
                  null));
          for (int i = 0; i < line.states.size(); i++)
            marks.add(
                new Mark.Label(
                    line.states.get(i),
                    new Pt(column - 6, line.level(i) + 4),
                    Mark.Anchor.END,
                    Notation.TextStyle.NORMAL,
                    Colors.TEXT));
          if (!line.changes.isEmpty()) {
            var points = new ArrayList<Pt>();
            var first = line.changes.firstEntry();
            double y = line.level(first.getValue());
            points.add(new Pt(c.x(first.getKey()) - LEAD / 2, y));
            for (var change : line.changes.entrySet()) {
              double x = c.x(change.getKey());
              double next = line.level(change.getValue());
              points.add(new Pt(x, y));
              points.add(new Pt(x, next));
              y = next;
            }
            points.add(new Pt(r.maxX() - LEAD / 2, y));
            marks.add(new Mark.Polyline(points, Colors.LINE, null));
          }
          out.put(view, marks);
        });
    return out;
  }

  @Override
  public boolean movable(Input input, UUID view) {
    return true;
  }

  // ---------------------------------------------------------------- computation

  /** One lifeline row: its states, the tick at which each state begins, and its bounds. */
  private static final class Line {
    final List<String> states = new ArrayList<>();
    final TreeMap<Integer, Integer> changes = new TreeMap<>();
    Rect bounds;

    double level(int state) {
      double body = bounds.height() - HEADER;
      int n = Math.max(1, states.size());
      return bounds.y() + HEADER + body * (n - state - 0.5) / n;
    }

    /** The level of the state current at {@code tick}, or the middle of the row before any. */
    double levelAt(int tick) {
      var at = changes.floorEntry(tick);
      if (at == null && !changes.isEmpty()) at = changes.firstEntry();
      return at == null
          ? bounds.y() + HEADER + (bounds.height() - HEADER) / 2
          : level(at.getValue());
    }
  }

  private static final class Computation {
    final Map<UUID, Rect> bounds = new LinkedHashMap<>();
    final Map<UUID, Line> lines = new LinkedHashMap<>();
    final Map<UUID, Integer> ticks = new HashMap<>();
    double origin;

    double x(int tick) {
      return origin + STATES + LEAD + tick * TICK;
    }
  }

  private Computation compute(Input input) {
    var c = new Computation();
    var snapshot = input.snapshot();
    var uml = Uml.of(snapshot.environment(), snapshot);
    var lifelines = new ArrayList<NodeView>();
    for (var v : input.nodes())
      if (uml.is(uml.item(v.itemId()).orElse(null), "Lifeline")) lifelines.add(v);
    if (lifelines.isEmpty()) return c;
    lifelines.sort(
        Comparator.comparingDouble((NodeView v) -> input.stored().get(v.id()).y())
            .thenComparing(NodeView::id));
    var interactions = new LinkedHashSet<UUID>();
    for (var v : lifelines) uml.item(v.itemId()).map(Item::ownerId).ifPresent(interactions::add);
    var byLifeline = new HashMap<UUID, Line>();
    for (var v : lifelines) {
      var line = new Line();
      c.lines.put(v.id(), line);
      byLifeline.putIfAbsent(v.itemId(), line);
    }
    int tick = 0;
    for (var interaction : interactions)
      for (var f : order(uml, interaction, new HashSet<>())) {
        if (uml.is(f, "Message")) c.ticks.put(f.id(), tick++);
        else if (uml.is(f, "StateInvariant")) {
          var line = byLifeline.get(Uml.ref(f, "covered"));
          if (line != null) {
            var text =
                snapshot.environment().value(snapshot, f, "label").orElse(null)
                        instanceof dev.architect.model.generic.Value.Text t
                    ? t.value().replaceAll("^\\{|\\}$", "")
                    : "";
            int state = line.states.indexOf(text);
            if (state < 0) {
              state = line.states.size();
              line.states.add(text);
            }
            line.changes.put(tick, state);
          }
          tick++;
        }
      }
    var first = input.stored().get(lifelines.getFirst().id());
    c.origin = first.x();
    double width = STATES + 2 * LEAD + Math.max(1, tick) * TICK;
    for (var v : lifelines) width = Math.max(width, input.stored().get(v.id()).width());
    double y = first.y();
    for (var v : lifelines) {
      var stored = input.stored().get(v.id());
      var r = new Rect(first.x(), y, width, stored.height());
      c.bounds.put(v.id(), r);
      c.lines.get(v.id()).bounds = r;
      y += stored.height();
    }
    return c;
  }

  /** Messages and other fragments in order, depth first through combined fragments' operands. */
  private static List<Item> order(Uml uml, UUID owner, Set<UUID> seen) {
    var out = new ArrayList<Item>();
    if (!seen.add(owner)) return out;
    for (var f : uml.fragments(owner)) {
      if (uml.is(f, "CombinedFragment"))
        for (var operand : uml.operands(f.id())) out.addAll(order(uml, operand.id(), seen));
      else out.add(f);
    }
    return out;
  }

  private static UUID endView(EdgeView e, String role) {
    for (var end : e.ends()) if (role.equals(end.role())) return end.viewId();
    return null;
  }
}
