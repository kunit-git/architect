package dev.architect.diagrams.profile;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import java.util.*;
import java.util.function.Function;

/**
 * The derived geometry of sequence diagrams, on the shared scene contract so that drawing, hit
 * testing and export agree. It is the layout {@code sequence} of any profile ({@link #STANDARD},
 * reading interactions through {@link ShapeSequence}) and, with UML's {@link SequenceSemantics},
 * the capability {@code org.architect.uml.sequence/1} (ADR 0008 §11, UB-R13). Contract: only a
 * lifeline view's horizontal position and width and the head of a lifeline that no create message
 * creates are stored; everything vertical follows from the order of messages and combined
 * fragments, so reordering or inserting a message never rewrites a view.
 *
 * <ul>
 *   <li>Each interaction shown by lifeline views is laid out from below its lowest stored head. Its
 *       fragments are walked in order, depth first through operands: a message with an edge view
 *       between two lifeline views gets a row; a combined fragment view gets a header, a band per
 *       operand (an operand view, when shown, is drawn at its band) and a bottom margin.
 *   <li>A lifeline created by a create message has its head at that row; one deleted by a delete
 *       message ends there with a cross. A synchronous call opens an activation bar on its
 *       receiver, closed by the matching reply (inner calls first) or after the receiver's last
 *       message. Branches (alt, opt, loop, break, neg, par) restore and join activations and
 *       definite destructions as the format-1 layout did.
 *   <li>A combined fragment spans the lifelines its messages connect, widened by its nesting depth;
 *       an interaction view frames all of its lifelines and fragments.
 *   <li>Message routes are horizontal at their rows, from an activation bar's side; a message to
 *       itself loops out to the right and back one step lower.
 * </ul>
 *
 * Lifeline, fragment, operand and interaction views cannot be moved vertically by people; a
 * lifeline view may be moved horizontally (its stored {@code x}).
 */
public final class SequenceLayout implements SceneLayout {
  /** The layout of profiles that declare {@code sequence}: shape-identified lifelines. */
  public static final SequenceLayout STANDARD = new SequenceLayout(ShapeSequence::new);

  private final Function<Input, SequenceSemantics> semantics;

  /** A sequence layout reading interactions through {@code semantics}. */
  public SequenceLayout(Function<Input, SequenceSemantics> semantics) {
    this.semantics = Objects.requireNonNull(semantics);
  }

  static final double HEAD = Outlines.LIFELINE_HEAD;
  static final double FIRST_GAP = 20;
  static final double ROW = 40;
  static final double LINE = 26;
  static final double SELF_WIDTH = 30;
  static final double SELF_DROP = 18;
  static final double END_GAP = 30;
  static final double HEADER = 24;
  static final double GUARD = 20;
  static final double MIN_OPERAND = 24;
  static final double FRAGMENT_MARGIN = 10;
  static final double NESTING_MARGIN = 8;
  static final double FRAME_MARGIN = 20;
  static final double ACTIVATION_WIDTH = 10;
  static final double ACTIVATION_SHIFT = 5;
  static final double CROSS = 8;
  static final double USE_HEIGHT = 40;
  static final double SMALL = 26;
  static final double LOST = 90;
  static final double GATE = 6;

  @Override
  public Map<UUID, Rect> arrange(Input input) {
    return compute(input).bounds;
  }

  @Override
  public List<ContextRegion> contextRegions(Input input, Map<UUID, Rect> arranged) {
    return List.copyOf(compute(input).contexts);
  }

  @Override
  public Map<UUID, List<Pt>> routes(Input input, Map<UUID, Rect> arranged) {
    var c = compute(input);
    var out = new HashMap<UUID, List<Pt>>();
    c.rows.forEach(
        (edge, row) -> {
          var e = input.snapshot().edges().get(edge);
          var source = arranged.get(row.sourceView);
          var target = row.targetView == null ? null : arranged.get(row.targetView);
          if (e == null || source == null) return;
          if (row.lost()) {
            // A lost message ends in a dot beside its sender.
            double sx = source.center().x() + side(row.sourceDepth(), 1);
            out.put(edge, List.of(new Pt(sx, row.y()), new Pt(sx + LOST, row.y())));
          } else if (target != null && row.found()) {
            // A found message starts at a dot beside its receiver.
            double tx = target.center().x() + side(row.targetDepth(), -1);
            out.put(edge, List.of(new Pt(tx - LOST, row.y()), new Pt(tx, row.y())));
          } else if (target != null)
            out.put(edge, path(row, source, target, row.sourceView.equals(row.targetView)));
        });
    return out;
  }

  @Override
  public Map<UUID, List<Mark>> decorations(Input input, Map<UUID, Rect> arranged) {
    var c = compute(input);
    var out = new HashMap<UUID, List<Mark>>();
    c.lifetimes.forEach(
        (view, lifetime) -> {
          var b = arranged.get(view);
          if (b == null) return;
          double cx = b.center().x();
          var marks = new ArrayList<Mark>();
          for (var a : lifetime.bars) {
            double x = cx + a.depth * ACTIVATION_SHIFT - ACTIVATION_WIDTH / 2;
            marks.add(
                new Mark.Outline(
                    Outlines.shape(
                        dev.architect.profiles.Notation.Shape.RECTANGLE,
                        new Rect(x, a.top, ACTIVATION_WIDTH, a.bottom - a.top)),
                    Colors.CANVAS,
                    Colors.LINE,
                    null,
                    1));
          }
          for (var d : lifetime.destructions) {
            var p = new Pt(cx, d);
            marks.add(
                new Mark.Polyline(
                    List.of(p.plus(-CROSS, -CROSS), p.plus(CROSS, CROSS)), Colors.LINE, null));
            marks.add(
                new Mark.Polyline(
                    List.of(p.plus(-CROSS, CROSS), p.plus(CROSS, -CROSS)), Colors.LINE, null));
          }
          if (!marks.isEmpty()) out.put(view, marks);
        });
    // General orderings: a dotted line from one message end to another, an arrowhead at its middle.
    for (var o : c.orderings) {
      var marks = new ArrayList<Mark>();
      var a = o.from();
      var b = o.to();
      marks.add(
          new Mark.Polyline(
              List.of(a, b), Colors.LINE, dev.architect.profiles.Notation.LineStyle.DOTTED));
      double dx = b.x() - a.x(), dy = b.y() - a.y(), length = Math.hypot(dx, dy);
      if (length > 0) {
        double ux = dx / length, uy = dy / length;
        var tip = new Pt(a.x() + dx / 2 + ux * 5, a.y() + dy / 2 + uy * 5);
        marks.add(
            new Mark.Outline(
                List.of(
                    new dev.architect.profiles.VectorSymbol.Segment.MoveTo(tip.x(), tip.y()),
                    new dev.architect.profiles.VectorSymbol.Segment.LineTo(
                        tip.x() - ux * 10 - uy * 5, tip.y() - uy * 10 + ux * 5),
                    new dev.architect.profiles.VectorSymbol.Segment.LineTo(
                        tip.x() - ux * 10 + uy * 5, tip.y() - uy * 10 - ux * 5),
                    new dev.architect.profiles.VectorSymbol.Segment.Close()),
                Colors.LINE,
                Colors.LINE,
                null,
                1));
      }
      out.merge(
          o.view(),
          marks,
          (x, y) -> {
            var all = new ArrayList<>(x);
            all.addAll(y);
            return all;
          });
    }
    // Operands without views of their own: a dashed separator above each but the first, and the
    // guard's first line at the band's top left, as format 1 drew them.
    c.operandBands.forEach(
        (view, bands) -> {
          var b = arranged.get(view);
          if (b == null) return;
          var marks = new ArrayList<Mark>();
          for (var band : bands) {
            if (!band.first())
              marks.add(
                  new Mark.Polyline(
                      List.of(new Pt(b.x(), band.top()), new Pt(b.maxX(), band.top())),
                      Colors.LINE,
                      dev.architect.profiles.Notation.LineStyle.DASHED));
            if (!band.guard().isEmpty())
              marks.add(
                  new Mark.Label(
                      "[" + band.guard() + "]",
                      new Pt(b.x() + 10, band.top() + (band.first() ? 0 : 4) + 14),
                      Mark.Anchor.START,
                      dev.architect.profiles.Notation.TextStyle.NORMAL,
                      Colors.TEXT));
          }
          if (!marks.isEmpty())
            out.merge(
                view,
                marks,
                (a, x) -> {
                  var all = new ArrayList<>(a);
                  all.addAll(x);
                  return all;
                });
        });
    return out;
  }

  @Override
  public boolean movable(Input input, UUID view) {
    var node = input.nodes().stream().filter(n -> n.id().equals(view)).findFirst().orElse(null);
    if (node == null) return true;
    var s = semantics.apply(input);
    // Lifelines move sideways only, which the canvas does by storing the new x; the rest is
    // derived.
    return s.movable(s.item(node.itemId()).orElse(null));
  }

  // ---------------------------------------------------------------- computation

  private record Activation(double top, double bottom, int depth) {}

  private record Lifetime(List<Activation> bars, List<Double> destructions) {}

  private record Row(
      double y,
      int sourceDepth,
      int targetDepth,
      boolean createsTarget,
      UUID sourceView,
      UUID targetView,
      boolean lost,
      boolean found) {
    Row(
        double y,
        int sourceDepth,
        int targetDepth,
        boolean createsTarget,
        UUID sourceView,
        UUID targetView) {
      this(y, sourceDepth, targetDepth, createsTarget, sourceView, targetView, false, false);
    }
  }

  /** A general ordering's dotted line, drawn with the view {@code view}. */
  private record Ordering(UUID view, Pt from, Pt to) {}

  /** An execution specification view and where its fragment came in the order. */
  private record Execution(Item fragment, NodeView view, double at) {}

  private static final class Open {
    final double top;
    final UUID caller;
    final int depth;
    double last;

    Open(double top, UUID caller, int depth) {
      this.top = top;
      this.caller = caller;
      this.depth = depth;
      this.last = top;
    }

    Open copy() {
      var o = new Open(top, caller, depth);
      o.last = last;
      return o;
    }
  }

  /** An operand band drawn by the layout: its top, guard, and whether it is the first operand. */
  private record Band(double top, String guard, boolean first) {}

  private record FlowState(Map<UUID, List<Open>> calls, Map<UUID, Double> destroyed) {}

  /** The layout of one input; small enough to recompute for each scene query. */
  private static final class Computation {
    final Map<UUID, Rect> bounds = new LinkedHashMap<>();
    final Map<UUID, Row> rows = new HashMap<>();
    final Map<UUID, Lifetime> lifetimes = new HashMap<>();
    final SequenceSemantics uml;
    final Map<UUID, NodeView> lifelineViews = new HashMap<>();
    final Map<UUID, NodeView> fragmentViews = new HashMap<>();
    final Map<UUID, NodeView> operandViews = new HashMap<>();
    final Map<UUID, EdgeView> messageViews = new HashMap<>();
    final Map<UUID, Rect> stored;
    final Map<UUID, Deque<Open>> open = new HashMap<>();
    final Map<UUID, List<Activation>> bars = new HashMap<>();
    final Map<UUID, Double> createdAt = new HashMap<>();
    final Map<UUID, Double> destroyedAt = new HashMap<>();
    final Map<UUID, List<Double>> destructions = new HashMap<>();
    final Map<UUID, Double> lastMessage = new HashMap<>();
    final Map<UUID, List<Band>> operandBands = new HashMap<>();
    final List<ContextRegion> contexts = new ArrayList<>();
    final Map<UUID, NodeView> fragmentShapes = new HashMap<>();
    final Map<UUID, NodeView> gateViews = new HashMap<>();
    final Map<UUID, NodeView> itemViews = new HashMap<>();
    final Map<UUID, Double> messageRows = new HashMap<>();
    final List<Execution> executions = new ArrayList<>();
    final List<Ordering> orderings = new ArrayList<>();

    Computation(Input input, SequenceSemantics semantics) {
      this.uml = semantics;
      this.stored = input.stored();
    }
  }

  private Computation compute(Input input) {
    var c = new Computation(input, semantics.apply(input));
    var interactions = new TreeMap<UUID, List<NodeView>>();
    var interactionViews = new HashMap<UUID, NodeView>();
    var nodesById = new HashMap<UUID, NodeView>();
    for (var n : input.nodes()) {
      nodesById.put(n.id(), n);
      c.itemViews.putIfAbsent(n.itemId(), n);
      var item = c.uml.item(n.itemId()).orElse(null);
      if (item == null) continue;
      switch (c.uml.kind(item, n)) {
        case LIFELINE -> {
          c.lifelineViews.putIfAbsent(item.id(), n);
          var interaction = c.uml.interactionOfLifeline(item);
          if (interaction != null)
            interactions.computeIfAbsent(interaction, k -> new ArrayList<>()).add(n);
        }
        case COMBINED_FRAGMENT -> c.fragmentViews.putIfAbsent(item.id(), n);
        case OPERAND -> c.operandViews.putIfAbsent(item.id(), n);
        case GATE -> c.gateViews.putIfAbsent(item.id(), n);
        case INTERACTION_USE, STATE_INVARIANT, CONTINUATION, EXECUTION ->
            c.fragmentShapes.putIfAbsent(item.id(), n);
        case INTERACTION -> interactionViews.putIfAbsent(item.id(), n);
        case OTHER -> {}
      }
    }
    if (input.diagram() != null)
      input.snapshot().edges().values().stream()
          .filter(e -> e.diagramId().equals(input.diagram().id()))
          .sorted(Comparator.comparing(EdgeView::id))
          .forEach(
              e -> {
                var m = c.uml.item(e.itemId()).orElse(null);
                if (m == null || !c.uml.isMessage(m) || e.ends().isEmpty() || e.ends().size() > 2)
                  return;
                var sv = c.uml.senderView(e);
                var rv = c.uml.receiverView(e);
                var s = sv == null ? null : nodesById.get(sv);
                var t = rv == null ? null : nodesById.get(rv);
                var receiver = c.uml.receiver(m);
                boolean lost = receiver == null && e.ends().size() == 1;
                if (s != null
                    && s.itemId().equals(c.uml.sender(m))
                    && (lost || (t != null && t.itemId().equals(receiver))))
                  c.messageViews.putIfAbsent(m.id(), e);
              });
    for (var entry : interactions.entrySet())
      interaction(c, entry.getKey(), entry.getValue(), interactionViews.get(entry.getKey()));
    return c;
  }

  private void interaction(
      Computation c, UUID interaction, List<NodeView> lifelines, NodeView frame) {
    var created = new HashSet<UUID>();
    for (var m : c.uml.messages(interaction))
      if (c.uml.sort(m) == SequenceSemantics.Sort.CREATE && c.messageViews.containsKey(m.id()))
        created.add(c.uml.receiver(m));
    double headBottom = Double.NEGATIVE_INFINITY;
    for (var view : lifelines)
      if (!created.contains(view.itemId()))
        headBottom = Math.max(headBottom, c.stored.get(view.id()).y() + HEAD);
    if (headBottom == Double.NEGATIVE_INFINITY)
      for (var view : lifelines)
        headBottom = Math.max(headBottom, c.stored.get(view.id()).y() + HEAD);
    double start = headBottom + FIRST_GAP;
    double end = walk(c, interaction, interaction, start);
    for (var entry : c.open.entrySet())
      for (var o : entry.getValue()) close(c, entry.getKey(), o, o.last + 14);
    c.open.clear();
    double bottom = end + END_GAP;
    var area = (Rect) null;
    for (var view : lifelines) {
      var id = view.itemId();
      var b = c.stored.get(view.id());
      double top = c.createdAt.containsKey(id) ? c.createdAt.get(id) - HEAD / 2 : b.y();
      double destroyed = c.destroyedAt.getOrDefault(id, Double.NaN);
      double lineEnd =
          Double.isNaN(destroyed)
              ? bottom
              : Math.max(destroyed, c.lastMessage.getOrDefault(id, destroyed));
      var r =
          new Rect(
              b.x(),
              top,
              b.width(),
              Math.max(HEAD, lineEnd + (Double.isNaN(destroyed) ? 0 : CROSS) - top));
      c.bounds.put(view.id(), r);
      area = area == null ? r : area.union(r);
      var combined = new TreeMap<Double, Activation>();
      for (var a : c.bars.getOrDefault(id, List.of()))
        combined.merge(
            a.top(),
            a,
            (first, next) ->
                new Activation(
                    first.top(), Math.max(first.bottom(), next.bottom()), first.depth()));
      var list =
          combined.values().stream()
              .map(a -> new Activation(a.top(), Math.min(a.bottom(), lineEnd), a.depth()))
              .filter(a -> a.bottom() > a.top())
              .sorted(Comparator.comparingInt(Activation::depth))
              .toList();
      c.lifetimes.put(
          view.id(), new Lifetime(list, List.copyOf(c.destructions.getOrDefault(id, List.of()))));
    }
    executions(c, interaction);
    // Lost and found messages reach beyond their lifeline; the frame encloses their dots.
    var own = new HashSet<UUID>();
    for (var view : lifelines) own.add(view.id());
    for (var row : c.rows.values()) {
      if (area == null || !(row.lost() || row.found())) continue;
      var at = row.lost() ? row.sourceView() : row.targetView();
      var lifeline = own.contains(at) ? c.bounds.get(at) : null;
      if (lifeline == null) continue;
      double x = lifeline.center().x() + (row.lost() ? LOST : -LOST);
      area = area.union(new Rect(x - 6, row.y(), 12, 1));
    }
    for (var f : c.fragmentViews.values()) {
      var r = c.bounds.get(f.id());
      if (r != null
          && area != null
          && c.uml.interactionOf(f.itemId()).filter(interaction::equals).isPresent())
        area = area.union(r);
    }
    if (frame != null && area != null)
      c.bounds.put(
          frame.id(),
          new Rect(
              area.x() - FRAME_MARGIN,
              area.y() - FRAME_MARGIN - 20,
              area.width() + 2 * FRAME_MARGIN,
              area.height() + 2 * FRAME_MARGIN + 20));
    gates(c, interaction);
    orderings(c, interaction, frame);
  }

  /**
   * The row of an interaction use, state invariant, continuation or execution specification with a
   * view: an interaction use is a "ref" frame and a continuation a rounded box across the lifelines
   * they cover (all of them when none), a state invariant a box on its lifeline. An execution
   * specification takes a row only when it has no start and finish messages to span. Fragments
   * without views take no space.
   */
  private double occurrence(Computation c, UUID interaction, Item fragment, double cursor) {
    var view = c.fragmentShapes.get(fragment.id());
    if (view == null) return cursor;
    var covered = new ArrayList<Rect>();
    for (var lifeline : c.uml.covered(fragment)) {
      var v = c.lifelineViews.get(lifeline);
      if (v != null) covered.add(c.stored.get(v.id()));
    }
    var kind = c.uml.kind(fragment, view);
    if (kind == SequenceSemantics.Kind.EXECUTION) {
      c.executions.add(new Execution(fragment, view, cursor));
      boolean spans = c.uml.start(fragment) != null && c.uml.finish(fragment) != null;
      return spans ? cursor : cursor + ROW;
    }
    if (kind == SequenceSemantics.Kind.STATE_INVARIANT) {
      var width = c.stored.get(view.id()).width();
      double cx = covered.isEmpty() ? 0 : covered.getFirst().center().x();
      c.bounds.put(view.id(), new Rect(cx - width / 2, cursor + 7, width, SMALL));
      return cursor + ROW;
    }
    if (covered.isEmpty())
      for (var v : c.lifelineViews.values())
        if (c.uml
            .item(v.itemId())
            .map(c.uml::interactionOfLifeline)
            .filter(interaction::equals)
            .isPresent()) covered.add(c.stored.get(v.id()));
    double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
    for (var r : covered) {
      minX = Math.min(minX, r.x());
      maxX = Math.max(maxX, r.maxX());
    }
    if (covered.isEmpty()) {
      minX = 0;
      maxX = 200;
    }
    boolean use = kind == SequenceSemantics.Kind.INTERACTION_USE;
    double height = use ? USE_HEIGHT : SMALL;
    double margin = use ? FRAGMENT_MARGIN : 0;
    c.bounds.put(view.id(), new Rect(minX - margin, cursor + 6, maxX - minX + 2 * margin, height));
    return cursor + 6 + height + 8;
  }

  /** The size of a point occurrence's mark. */
  static final double POINT = 10;

  /** Execution specifications: a bar on their lifeline from their start to their finish row. */
  private void executions(Computation c, UUID interaction) {
    for (var e : c.executions) {
      var lifeline = c.uml.lifelineOf(e.fragment());
      var lifelineView = lifeline == null ? null : c.lifelineViews.get(lifeline);
      var bounds = lifelineView == null ? null : c.bounds.get(lifelineView.id());
      if (bounds == null) continue;
      var startMessage = c.uml.start(e.fragment());
      var finishMessage = c.uml.finish(e.fragment());
      var start = startMessage == null ? null : c.messageRows.get(startMessage);
      var finish = finishMessage == null ? null : c.messageRows.get(finishMessage);
      double top = start != null ? start : e.at() + 10;
      double bottom = finish != null ? finish : top + ROW - 10;
      if (c.uml.point(e.fragment())) {
        // A point occurrence: a mark centred on its row.
        double row = start != null ? start : e.at() + ROW / 2;
        top = row - POINT / 2;
        bottom = row + POINT / 2;
        c.bounds.put(e.view().id(), new Rect(bounds.center().x() - POINT / 2, top, POINT, POINT));
        continue;
      }
      if (bottom < top + 10) bottom = top + 10;
      c.bounds.put(
          e.view().id(),
          new Rect(
              bounds.center().x() - ACTIVATION_WIDTH / 2, top, ACTIVATION_WIDTH, bottom - top));
    }
  }

  /**
   * Gates sit on the border of their interaction, interaction use or combined fragment, on the side
   * nearest where they are stored, at the row of the first message through them.
   */
  private void gates(Computation c, UUID interaction) {
    for (var entry : c.gateViews.entrySet()) {
      var gate = c.uml.item(entry.getKey()).orElse(null);
      var view = entry.getValue();
      if (gate == null || !c.uml.interactionOf(gate.id()).filter(interaction::equals).isPresent())
        continue;
      // On the view it is nested in, else on a view of its owner.
      var holder = view.parentId() != null ? view.parentId() : null;
      if (holder == null && c.itemViews.containsKey(gate.ownerId()))
        holder = c.itemViews.get(gate.ownerId()).id();
      var parent = holder == null ? null : c.bounds.get(holder);
      if (parent == null) continue;
      Double y = null;
      for (var m : c.uml.messages(interaction)) {
        if (!gate.id().equals(c.uml.sender(m)) && !gate.id().equals(c.uml.receiver(m))) continue;
        var row = c.messageRows.get(m.id());
        if (row != null && (y == null || row < y)) y = row;
      }
      var stored = c.stored.get(view.id());
      double x =
          Math.abs(stored.center().x() - parent.x())
                  <= Math.abs(stored.center().x() - parent.maxX())
              ? parent.x()
              : parent.maxX();
      double cy = y != null ? y : parent.center().y();
      c.bounds.put(view.id(), new Rect(x - GATE / 2, cy - GATE / 2, GATE, GATE));
    }
  }

  /** General orderings between two drawn messages of {@code interaction}. */
  private void orderings(Computation c, UUID interaction, NodeView frame) {
    for (var o : c.uml.orderings()) {
      var before = o.before();
      var after = o.after();
      if (before == null || after == null) continue;
      var from = end(c, before, o.beforeReceive());
      var to = end(c, after, o.afterReceive());
      if (from == null || to == null) continue;
      // Drawn with a lifeline, so it is painted over the frames between the two messages.
      var lifeline = c.lifelineViews.get(c.uml.sender(before));
      var holder = lifeline != null ? lifeline : frame;
      if (holder == null
          || !c.uml.interactionOf(before.id()).filter(interaction::equals).isPresent()) continue;
      c.orderings.add(new Ordering(holder.id(), from, to));
    }
  }

  /** Where a message's send or receive occurrence is drawn: its lifeline at its row. */
  private Pt end(Computation c, Item message, boolean receive) {
    var y = c.messageRows.get(message.id());
    if (y == null) return null;
    var lifeline = receive ? c.uml.receiver(message) : c.uml.sender(message);
    var view = lifeline == null ? null : c.lifelineViews.get(lifeline);
    var b = view == null ? null : c.bounds.get(view.id());
    return b == null ? null : new Pt(b.center().x(), y);
  }

  /** Lays out the fragments of {@code owner} from {@code cursor}; returns the cursor after them. */
  private double walk(Computation c, UUID interaction, UUID owner, double cursor) {
    for (var fragment : c.uml.fragments(owner)) {
      if (c.uml.isMessage(fragment)) {
        var view = c.messageViews.get(fragment.id());
        if (view == null) continue;
        double y;
        var sort = c.uml.sort(fragment);
        if (Objects.equals(c.uml.sender(fragment), c.uml.receiver(fragment))) {
          y = cursor + LINE - 4;
          cursor += ROW + SELF_DROP;
        } else if (sort == SequenceSemantics.Sort.CREATE) {
          y = cursor + Math.max(LINE, HEAD / 2 + 6);
          cursor = y + HEAD / 2 + 14;
        } else {
          y = cursor + LINE;
          cursor += ROW;
        }
        c.rows.put(view.id(), message(c, fragment, y, view));
        c.messageRows.put(fragment.id(), y);
        continue;
      }
      if (c.uml.kind(fragment, null) != SequenceSemantics.Kind.COMBINED_FRAGMENT) {
        cursor = occurrence(c, interaction, fragment, cursor);
        continue;
      }
      var view = c.fragmentViews.get(fragment.id());
      boolean shown = view != null;
      double top = shown ? cursor + 6 : cursor;
      if (shown) cursor = top + HEADER;
      boolean optional = c.uml.optional(fragment);
      boolean branching = c.uml.branching(fragment);
      var incoming = capture(c);
      var paths = new ArrayList<FlowState>();
      if (optional) paths.add(incoming);
      var ops = c.uml.operands(fragment.id());
      var bands = new ArrayList<double[]>();
      for (int i = 0; i < ops.size(); i++) {
        var operand = ops.get(i);
        if (branching) restore(c, incoming);
        double operandTop = cursor;
        if (shown && i > 0) cursor += 4;
        if (shown && !c.uml.guard(operand).isEmpty()) cursor += GUARD;
        cursor = walk(c, interaction, operand.id(), cursor);
        if (shown) cursor = Math.max(cursor, operandTop + MIN_OPERAND);
        bands.add(new double[] {operandTop, cursor});
        if (branching) paths.add(capture(c));
      }
      if (branching && !paths.isEmpty()) join(c, paths, optional);
      if (shown) {
        if (ops.isEmpty()) cursor += MIN_OPERAND;
        double bottom = cursor + 8;
        cursor = bottom + 8;
        var area = fragmentArea(c, interaction, fragment, top, bottom);
        c.bounds.put(view.id(), area);
        var drawn = new ArrayList<Band>();
        for (int i = 0; i < ops.size(); i++) {
          double bandTop = i == 0 ? top + HEADER : bands.get(i)[0];
          double bandBottom = i + 1 < ops.size() ? bands.get(i + 1)[0] : bottom;
          var bandBounds =
              new Rect(area.x(), bandTop, area.width(), Math.max(1, bandBottom - bandTop));
          // Recursive walks have already added inner operands, which take priority over these.
          c.contexts.add(new ContextRegion(ops.get(i).id(), bandBounds));
          var operandView = c.operandViews.get(ops.get(i).id());
          if (operandView == null) {
            drawn.add(new Band(bands.get(i)[0], c.uml.guard(ops.get(i)), i == 0));
            continue;
          }
          c.bounds.put(operandView.id(), bandBounds);
        }
        if (!drawn.isEmpty()) c.operandBands.put(view.id(), drawn);
      }
    }
    return cursor;
  }

  private static FlowState capture(Computation c) {
    var calls = new HashMap<UUID, List<Open>>();
    c.open.forEach((id, stack) -> calls.put(id, stack.stream().map(Open::copy).toList()));
    return new FlowState(calls, new HashMap<>(c.destroyedAt));
  }

  private static void restore(Computation c, FlowState state) {
    c.open.clear();
    state
        .calls()
        .forEach(
            (id, calls) ->
                c.open.put(id, new ArrayDeque<>(calls.stream().map(Open::copy).toList())));
    c.destroyedAt.clear();
    c.destroyedAt.putAll(state.destroyed());
  }

  private static void join(Computation c, List<FlowState> paths, boolean alternative) {
    var calls = new HashMap<UUID, TreeMap<Double, Open>>();
    for (var path : paths)
      path.calls()
          .forEach(
              (id, stack) -> {
                var merged = calls.computeIfAbsent(id, k -> new TreeMap<>());
                for (var call : stack)
                  merged.merge(
                      call.top,
                      call.copy(),
                      (a, b) -> {
                        a.last = Math.max(a.last, b.last);
                        return a;
                      });
              });
    c.open.clear();
    calls.forEach((id, stack) -> c.open.put(id, new ArrayDeque<>(stack.values())));
    c.destroyedAt.clear();
    c.destroyedAt.putAll(paths.getFirst().destroyed());
    for (var path : paths.subList(1, paths.size())) {
      if (alternative) c.destroyedAt.keySet().retainAll(path.destroyed().keySet());
      path.destroyed()
          .forEach(
              (id, y) -> {
                if (!alternative || c.destroyedAt.containsKey(id))
                  c.destroyedAt.merge(id, y, Math::max);
              });
    }
  }

  private Rect fragmentArea(
      Computation c, UUID interaction, Item fragment, double top, double bottom) {
    var covered = new ArrayList<Rect>();
    for (var operand : c.uml.operands(fragment.id()))
      for (var m : c.uml.messages(operand.id()))
        if (c.messageViews.containsKey(m.id()))
          for (var end : Arrays.asList(c.uml.sender(m), c.uml.receiver(m))) {
            var view = c.lifelineViews.get(end);
            if (view != null) covered.add(c.stored.get(view.id()));
          }
    if (covered.isEmpty())
      for (var view : c.lifelineViews.values())
        if (c.uml
            .item(view.itemId())
            .map(c.uml::interactionOfLifeline)
            .filter(interaction::equals)
            .isPresent()) covered.add(c.stored.get(view.id()));
    double margin = FRAGMENT_MARGIN + NESTING_MARGIN * nesting(c, fragment.id(), new HashSet<>());
    double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
    for (var r : covered) {
      minX = Math.min(minX, r.x());
      maxX = Math.max(maxX, r.maxX());
    }
    if (covered.isEmpty()) {
      minX = 0;
      maxX = 200;
    }
    return new Rect(minX - margin, top, maxX - minX + 2 * margin, bottom - top);
  }

  private static int nesting(Computation c, UUID fragment, Set<UUID> seen) {
    if (!seen.add(fragment)) return 0;
    int height = 0;
    for (var operand : c.uml.operands(fragment))
      for (var inner : c.uml.fragments(operand.id()))
        if (c.uml.kind(inner, null) == SequenceSemantics.Kind.COMBINED_FRAGMENT) {
          int below = nesting(c, inner.id(), seen);
          height = Math.max(height, c.fragmentViews.containsKey(inner.id()) ? below + 1 : below);
        }
    return height;
  }

  private Row message(Computation c, Item m, double y, EdgeView view) {
    var source = c.uml.sender(m);
    var target = c.uml.receiver(m);
    if (target == null) {
      c.lastMessage.merge(source, y, Math::max);
      touch(c, source, y);
      return new Row(y, depth(c, source), 0, false, c.uml.senderView(view), null, true, false);
    }
    if (c.uml.found(m)) {
      c.lastMessage.merge(target, y, Math::max);
      touch(c, target, y);
      return new Row(
          y,
          0,
          depth(c, target),
          false,
          c.uml.senderView(view),
          c.uml.receiverView(view),
          false,
          true);
    }
    double last = source.equals(target) ? y + SELF_DROP : y;
    c.lastMessage.merge(source, last, Math::max);
    c.lastMessage.merge(target, last, Math::max);
    touch(c, source, y);
    int sourceDepth = depth(c, source);
    int targetDepth;
    boolean creates = false;
    switch (c.uml.sort(m)) {
      case REPLY -> {
        var stack = stack(c, source);
        var list = new ArrayList<>(stack);
        int index = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).caller.equals(target)) index = i;
        if (index >= 0) {
          var matched = list.get(index);
          stack.remove(matched);
          close(c, source, matched, y);
        }
        touch(c, target, y);
        targetDepth = depth(c, target);
      }
      case SYNCH_CALL -> {
        stack(c, target).addLast(new Open(y, source, depth(c, target)));
        touch(c, target, y);
        targetDepth = depth(c, target);
      }
      case CREATE -> {
        creates = !source.equals(target) && !c.createdAt.containsKey(target);
        if (creates) c.createdAt.put(target, y);
        touch(c, target, y);
        targetDepth = depth(c, target);
      }
      case DELETE -> {
        touch(c, target, y);
        targetDepth = depth(c, target);
        c.destroyedAt.putIfAbsent(target, y);
        c.destructions.computeIfAbsent(target, k -> new ArrayList<>()).add(y);
        var stack = stack(c, target);
        while (!stack.isEmpty()) close(c, target, stack.removeLast(), y);
      }
      default -> {
        touch(c, target, y);
        targetDepth = depth(c, target);
      }
    }
    return new Row(
        y, sourceDepth, targetDepth, creates, c.uml.senderView(view), c.uml.receiverView(view));
  }

  private static Deque<Open> stack(Computation c, UUID lifeline) {
    return c.open.computeIfAbsent(lifeline, k -> new ArrayDeque<>());
  }

  private static int depth(Computation c, UUID lifeline) {
    return stack(c, lifeline).stream().mapToInt(o -> o.depth + 1).max().orElse(0);
  }

  private static void touch(Computation c, UUID lifeline, double y) {
    for (var o : stack(c, lifeline)) o.last = Math.max(o.last, y);
  }

  private static void close(Computation c, UUID lifeline, Open o, double bottom) {
    c.bars
        .computeIfAbsent(lifeline, k -> new ArrayList<>())
        .add(new Activation(o.top - 4, Math.max(bottom, o.top + 10), o.depth));
  }

  private static List<Pt> path(Row row, Rect source, Rect target, boolean self) {
    double sx = source.center().x(), tx = target.center().x();
    if (self) {
      double out = sx + side(row.sourceDepth(), 1);
      double back = sx + side(row.targetDepth(), 1);
      double far = Math.max(out, back) + SELF_WIDTH;
      return List.of(
          new Pt(out, row.y()),
          new Pt(far, row.y()),
          new Pt(far, row.y() + SELF_DROP),
          new Pt(back, row.y() + SELF_DROP));
    }
    double direction = Math.signum(tx - sx);
    if (direction == 0) direction = 1;
    var from = new Pt(sx + side(row.sourceDepth(), direction), row.y());
    double end =
        row.createsTarget()
            ? (direction > 0 ? target.x() : target.maxX())
            : tx + side(row.targetDepth(), -direction);
    return List.of(from, new Pt(end, row.y()));
  }

  private static double side(int depth, double direction) {
    if (depth == 0) return 0;
    return (depth - 1) * ACTIVATION_SHIFT + direction * ACTIVATION_WIDTH / 2;
  }
}
