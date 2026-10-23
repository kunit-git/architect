package dev.architect.diagrams;

import dev.architect.model.*;
import java.util.*;

/**
 * The derived geometry of a sequence diagram (ADR 0008 §11). Only the horizontal position and width
 * of lifeline heads (and the height of the topmost heads) are stored; everything vertical follows
 * from the model's order of messages and combined fragments, so reordering or inserting a message
 * never rewrites view files and branches that add messages merge without geometry conflicts.
 *
 * <p>Rules, per interaction shown on the diagram (by its lifeline views):
 *
 * <ul>
 *   <li>The fragments of the interaction are walked in order, depth first through the operands of
 *       combined fragments. Each message with an edge view between two lifeline views gets a row;
 *       each combined fragment with a node view gets a header, a band per operand (with its guard)
 *       and a bottom margin. Fragments without a view add no space; their content still does.
 *   <li>Rows start below the lowest head of a lifeline that is not created by a message. A lifeline
 *       created by a create message has its head at that message's row; one deleted by a delete
 *       message shows a cross there. Only definite destruction ends the lifeline; conditional
 *       destruction leaves it available to surviving paths.
 *   <li>A synchronous call opens an activation bar on its receiver, closed by the first reply from
 *       the receiver to the caller (inner calls first); an unanswered call's bar ends after the
 *       receiver's last message. Nested activations are shifted right; messages attach to the
 *       outermost-but-current bar's side.
 *   <li>A combined fragment spans the lifelines its messages connect (all of its interaction's
 *       lifelines when it has none), widened by its nesting depth; the interaction's frame encloses
 *       all of its lifelines and fragments.
 * </ul>
 */
public final class SequenceLayout {
  /** Height of a lifeline head; a lifeline view's stored height is not used. */
  public static final double HEAD = 40;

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
  static final double ACTIVATION_WIDTH = 10;
  static final double ACTIVATION_SHIFT = 5;
  static final double CROSS = 8;
  static final double FRAME_MARGIN = 20;
  static final double FRAME_HEADER = 30;

  /** An activation bar of a lifeline: its vertical extent and nesting depth (0 = outermost). */
  public record Activation(double top, double bottom, int depth) {}

  /** A lifeline's drawn line end, deletion crosses (including conditional ones) and activations. */
  record Lifetime(double bottom, List<Double> destructions, List<Activation> bars) {}

  /** A message's row: the y of its line and the activation depth at each end. */
  record Row(double y, int sourceDepth, int targetDepth, boolean createsTarget) {}

  /** An operand of a fragment view: where its band starts and its guard. */
  record OperandBand(double top, String guard) {}

  /**
   * Where a message or combined fragment drawn at a height goes: its owner (the interaction or an
   * operand) and the sibling it follows, or precedes; both null means the end of an empty owner.
   */
  public record Insertion(UUID ownerId, UUID afterId, UUID beforeId) {}

  /** A visible owner's vertical band and its shown fragments' heights, for insertion. */
  private record Band(
      UUID interactionId, UUID ownerId, int depth, double top, double bottom, List<Mark> marks) {}

  private record Mark(UUID fragmentId, double y) {}

  private final Map<UUID, Rect> bounds = new HashMap<>();
  private final Map<UUID, Lifetime> lifetimes = new HashMap<>();
  private final Map<UUID, Row> rows = new HashMap<>();
  private final Map<UUID, List<OperandBand>> operands = new HashMap<>();
  private final List<Band> bands = new ArrayList<>();
  private final Set<UUID> laidOutNodes = new HashSet<>();

  private SequenceLayout() {}

  /** A stored node view as the layout sees it. */
  record NodeView(UUID id, UUID elementId, Rect bounds) {}

  /** A stored edge view as the layout sees it. */
  record EdgeView(UUID id, UUID elementId, UUID sourceId, UUID targetId) {}

  static SequenceLayout of(
      ComponentRules.Lookup model, Collection<NodeView> nodes, Collection<EdgeView> edges) {
    var layout = new SequenceLayout();
    layout.compute(model, nodes, edges);
    return layout;
  }

  /** Derived bounds of the node views the layout places (lifelines, fragments, frames). */
  Optional<Rect> bounds(UUID nodeId) {
    return Optional.ofNullable(bounds.get(nodeId));
  }

  /** True for fragment and interaction views, whose bounds are entirely derived. */
  boolean laidOut(UUID nodeId) {
    return laidOutNodes.contains(nodeId);
  }

  Optional<Row> row(UUID messageId) {
    return Optional.ofNullable(rows.get(messageId));
  }

  /**
   * Where a message or combined fragment of {@code interactionId} drawn at height {@code y} goes:
   * the innermost operand band of a fragment view containing {@code y}, else the interaction; after
   * the last shown fragment above {@code y}, else before the first shown one.
   */
  public Insertion insertionAt(UUID interactionId, double y) {
    Band best = null;
    for (var band : bands)
      if (band.interactionId().equals(interactionId)
          && (band.ownerId().equals(interactionId) || (y >= band.top() && y <= band.bottom()))
          && (best == null || band.depth() > best.depth())) best = band;
    if (best == null) return new Insertion(interactionId, null, null);
    Mark after = null;
    for (var mark : best.marks()) if (mark.y() < y) after = mark;
    if (after != null) return new Insertion(best.ownerId(), after.fragmentId(), null);
    if (!best.marks().isEmpty())
      return new Insertion(best.ownerId(), null, best.marks().getFirst().fragmentId());
    return new Insertion(best.ownerId(), null, null);
  }

  // ---- computation -----------------------------------------------------------------------

  private ComponentRules.Lookup model;
  private final Map<UUID, NodeView> lifelineViews = new HashMap<>();
  private final Map<UUID, NodeView> fragmentViews = new HashMap<>();
  private final Map<UUID, EdgeView> messageViews = new HashMap<>();
  private final Map<UUID, Deque<Open>> open = new HashMap<>();
  private final Map<UUID, List<Activation>> bars = new HashMap<>();
  private final Map<UUID, Double> createdAt = new HashMap<>();
  private final Map<UUID, Double> destroyedAt = new HashMap<>();
  private final Map<UUID, List<Double>> destructions = new HashMap<>();
  private final Map<UUID, Double> lastMessage = new HashMap<>();
  private final Map<UUID, Rect> fragmentBounds = new HashMap<>();

  /** An open activation of a lifeline. */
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
  }

  private void compute(
      ComponentRules.Lookup model, Collection<NodeView> nodes, Collection<EdgeView> edges) {
    this.model = model;
    var byView = new HashMap<UUID, NodeView>();
    var interactions = new TreeMap<UUID, List<NodeView>>();
    var frames = new HashMap<UUID, List<NodeView>>();
    for (var n : sorted(nodes)) {
      byView.put(n.id(), n);
      var element = model.element(n.elementId()).orElse(null);
      switch (element) {
        case Lifeline l -> {
          lifelineViews.putIfAbsent(l.id(), n);
          interactions.computeIfAbsent(l.ownerId(), k -> new ArrayList<>()).add(n);
        }
        case CombinedFragment f -> fragmentViews.putIfAbsent(f.id(), n);
        case UmlInteraction i -> frames.computeIfAbsent(i.id(), k -> new ArrayList<>()).add(n);
        case null, default -> {}
      }
    }
    for (var e : edges.stream().sorted(Comparator.comparing(EdgeView::id)).toList()) {
      var source = byView.get(e.sourceId());
      var target = byView.get(e.targetId());
      if (source == null || target == null) continue;
      if (model.element(e.elementId()).orElse(null) instanceof Message m
          && m.sourceId().equals(source.elementId())
          && m.targetId().equals(target.elementId())) messageViews.putIfAbsent(m.id(), e);
    }
    for (var entry : interactions.entrySet()) layoutInteraction(entry.getKey(), entry.getValue());
    for (var entry : frames.entrySet()) {
      Rect extent = null;
      for (var lifeline : interactions.getOrDefault(entry.getKey(), List.of()))
        extent = union(extent, bounds.get(lifeline.id()));
      for (var f : fragmentBounds.entrySet())
        if (Interactions.interactionOf(model, f.getKey()).orElse(null) instanceof UUID owner
            && owner.equals(entry.getKey())) extent = union(extent, f.getValue());
      if (extent == null) continue;
      var frame =
          new Rect(
              extent.x() - FRAME_MARGIN,
              extent.y() - FRAME_HEADER,
              extent.width() + 2 * FRAME_MARGIN,
              extent.height() + FRAME_HEADER + FRAME_MARGIN);
      for (var view : entry.getValue()) {
        bounds.put(view.id(), frame);
        laidOutNodes.add(view.id());
      }
    }
  }

  private static List<NodeView> sorted(Collection<NodeView> nodes) {
    return nodes.stream().sorted(Comparator.comparing(NodeView::id)).toList();
  }

  private static Rect union(Rect a, Rect b) {
    return a == null ? b : b == null ? a : a.union(b);
  }

  private void layoutInteraction(UUID interactionId, List<NodeView> lifelines) {
    var created = new HashSet<UUID>();
    for (var m : Interactions.messages(model, interactionId))
      if (m.messageSort() == MessageSort.CREATE_MESSAGE && messageViews.containsKey(m.id()))
        created.add(m.targetId());
    double headBottom = Double.NEGATIVE_INFINITY;
    for (var view : lifelines)
      if (!created.contains(view.elementId()))
        headBottom = Math.max(headBottom, view.bounds().y() + HEAD);
    if (headBottom == Double.NEGATIVE_INFINITY)
      for (var view : lifelines) headBottom = Math.max(headBottom, view.bounds().y() + HEAD);
    double start = headBottom + FIRST_GAP;
    var marks = new ArrayList<Mark>();
    double end = walk(interactionId, interactionId, start, 0, marks);
    bands.add(new Band(interactionId, interactionId, 0, start, end, List.copyOf(marks)));
    // Activations still open end after their lifeline's last message.
    for (var entry : open.entrySet())
      for (var o : entry.getValue()) close(entry.getKey(), o, o.last + 14);
    open.clear();
    double bottom = end + END_GAP;
    for (var view : lifelines) {
      var id = view.elementId();
      double top = createdAt.containsKey(id) ? createdAt.get(id) - HEAD / 2 : view.bounds().y();
      double destroyed = destroyedAt.getOrDefault(id, Double.NaN);
      // A parallel operand can show a use below another operand's deletion. Keep every visible
      // message reachable, even while a semantically invalid interaction is being edited.
      double lineEnd =
          Double.isNaN(destroyed)
              ? bottom
              : Math.max(destroyed, lastMessage.getOrDefault(id, destroyed));
      var b = view.bounds();
      bounds.put(
          view.id(),
          new Rect(
              b.x(),
              top,
              b.width(),
              Math.max(HEAD, lineEnd + (Double.isNaN(destroyed) ? 0 : CROSS) - top)));
      // One incoming activation can close in several alternatives. Draw its extent once.
      var combined = new TreeMap<Double, Activation>();
      for (var a : bars.getOrDefault(id, List.of()))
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
      lifetimes.put(
          view.id(),
          new Lifetime(lineEnd, List.copyOf(destructions.getOrDefault(id, List.of())), list));
    }
    for (var entry : fragmentBounds.entrySet()) {
      var view = fragmentViews.get(entry.getKey());
      bounds.put(view.id(), entry.getValue());
      laidOutNodes.add(view.id());
    }
  }

  /**
   * Lays out the fragments of {@code ownerId} from {@code cursor}; returns the cursor after them.
   * Shown fragments are added to {@code marks} with their heights.
   */
  private double walk(
      UUID interactionId, UUID ownerId, double cursor, int depth, List<Mark> marks) {
    for (var fragment : Interactions.fragments(model, ownerId)) {
      switch (fragment) {
        case Message m -> {
          if (!messageViews.containsKey(m.id())) continue;
          double y;
          if (m.sourceId().equals(m.targetId())) {
            y = cursor + LINE - 4;
            cursor += ROW + SELF_DROP;
          } else if (m.messageSort() == MessageSort.CREATE_MESSAGE) {
            y = cursor + Math.max(LINE, HEAD / 2 + 6);
            cursor = y + HEAD / 2 + 14;
          } else {
            y = cursor + LINE;
            cursor += ROW;
          }
          rows.put(m.id(), message(m, y));
          marks.add(new Mark(m.id(), y));
        }
        case CombinedFragment f -> {
          var view = fragmentViews.get(f.id());
          boolean shown = view != null;
          double top = shown ? cursor + 6 : cursor;
          var mark = new Mark(f.id(), top);
          // A hidden fragment remains the anchor in its parent's order; its messages belong to
          // operand bands of their own, even though those bands have no drawn decoration.
          marks.add(mark);
          if (shown) cursor = top + HEADER;
          var list = new ArrayList<OperandBand>();
          var ops = Interactions.operands(model, f.id());
          boolean branching =
              f.interactionOperator().optional()
                  || f.interactionOperator() == InteractionOperator.PAR;
          var incoming = capture();
          var paths = new ArrayList<FlowState>();
          if (f.interactionOperator().optional()) paths.add(incoming);
          for (int i = 0; i < ops.size(); i++) {
            var operand = ops.get(i);
            if (branching) restore(incoming);
            double operandTop = cursor;
            if (shown && i > 0) cursor += 4;
            list.add(new OperandBand(operandTop, operand.guard()));
            if (shown && !operand.guard().isEmpty()) cursor += GUARD;
            var inner = new ArrayList<Mark>();
            cursor = walk(interactionId, operand.id(), cursor, depth + 1, inner);
            if (shown) cursor = Math.max(cursor, operandTop + MIN_OPERAND);
            if (shown || cursor > operandTop)
              bands.add(
                  new Band(
                      interactionId,
                      operand.id(),
                      depth + 1,
                      operandTop,
                      cursor,
                      List.copyOf(inner)));
            if (branching) paths.add(capture());
          }
          if (branching && !paths.isEmpty()) join(paths, f.interactionOperator().optional());
          if (shown) {
            if (ops.isEmpty()) cursor += MIN_OPERAND;
            double bottom = cursor + 8;
            cursor = bottom + 8;
            operands.put(view.id(), List.copyOf(list));
            fragmentBounds.put(f.id(), fragmentArea(interactionId, f, top, bottom));
          } else if (cursor == top) marks.remove(mark); // Nothing from this fragment is visible.
        }
        default -> {}
      }
    }
    return cursor;
  }

  /** Branch-local activation stacks and definite destructions; geometry accumulates separately. */
  private record FlowState(Map<UUID, List<Open>> calls, Map<UUID, Double> destroyed) {}

  private static Open copy(Open source) {
    var copy = new Open(source.top, source.caller, source.depth);
    copy.last = source.last;
    return copy;
  }

  private FlowState capture() {
    var calls = new HashMap<UUID, List<Open>>();
    open.forEach((id, stack) -> calls.put(id, stack.stream().map(SequenceLayout::copy).toList()));
    return new FlowState(calls, new HashMap<>(destroyedAt));
  }

  private void restore(FlowState state) {
    open.clear();
    state
        .calls()
        .forEach(
            (id, calls) ->
                open.put(id, new ArrayDeque<>(calls.stream().map(SequenceLayout::copy).toList())));
    destroyedAt.clear();
    destroyedAt.putAll(state.destroyed());
  }

  private void join(List<FlowState> paths, boolean alternative) {
    var calls = new HashMap<UUID, TreeMap<Double, Open>>();
    for (var path : paths)
      path.calls()
          .forEach(
              (id, stack) -> {
                var merged = calls.computeIfAbsent(id, k -> new TreeMap<>());
                for (var call : stack)
                  merged.merge(
                      call.top,
                      copy(call),
                      (a, b) -> {
                        a.last = Math.max(a.last, b.last);
                        return a;
                      });
              });
    open.clear();
    calls.forEach((id, stack) -> open.put(id, new ArrayDeque<>(stack.values())));
    destroyedAt.clear();
    destroyedAt.putAll(paths.getFirst().destroyed());
    for (var path : paths.subList(1, paths.size())) {
      if (alternative) destroyedAt.keySet().retainAll(path.destroyed().keySet());
      path.destroyed()
          .forEach(
              (id, y) -> {
                if (!alternative || destroyedAt.containsKey(id))
                  destroyedAt.merge(id, y, Math::max);
              });
    }
  }

  /** The horizontal span of a fragment over the lifelines its messages connect. */
  private Rect fragmentArea(UUID interactionId, CombinedFragment f, double top, double bottom) {
    var covered = new ArrayList<NodeView>();
    var messages = new ArrayList<Message>();
    for (var operand : Interactions.operands(model, f.id()))
      messages.addAll(Interactions.messages(model, operand.id()));
    for (var m : messages)
      if (messageViews.containsKey(m.id()))
        for (var end : List.of(m.sourceId(), m.targetId())) {
          var view = lifelineViews.get(end);
          if (view != null) covered.add(view);
        }
    if (covered.isEmpty())
      for (var view : lifelineViews.values())
        if (model.element(view.elementId()).map(Element::ownerId).orElse(null) instanceof UUID owner
            && owner.equals(interactionId)) covered.add(view);
    double margin = FRAGMENT_MARGIN + NESTING_MARGIN * nestingHeight(f.id(), new HashSet<>());
    double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
    for (var view : covered) {
      minX = Math.min(minX, view.bounds().x());
      maxX = Math.max(maxX, view.bounds().maxX());
    }
    if (covered.isEmpty()) {
      minX = 0;
      maxX = 200;
    }
    return new Rect(minX - margin, top, maxX - minX + 2 * margin, bottom - top);
  }

  /** How many levels of shown combined fragments are nested inside fragment {@code id}. */
  private int nestingHeight(UUID id, Set<UUID> seen) {
    if (!seen.add(id)) return 0;
    int height = 0;
    for (var operand : Interactions.operands(model, id))
      for (var fragment : Interactions.fragments(model, operand.id()))
        if (fragment instanceof CombinedFragment inner) {
          int below = nestingHeight(inner.id(), seen);
          height = Math.max(height, fragmentViews.containsKey(inner.id()) ? below + 1 : below);
        }
    return height;
  }

  /** Updates activations for message {@code m} at {@code y} and returns its row. */
  private Row message(Message m, double y) {
    var source = m.sourceId();
    var target = m.targetId();
    double last = source.equals(target) ? y + SELF_DROP : y;
    lastMessage.merge(source, last, Math::max);
    lastMessage.merge(target, last, Math::max);
    touch(source, y);
    int sourceDepth = depth(source);
    int targetDepth;
    boolean creates = false;
    switch (m.messageSort()) {
      case REPLY -> {
        var stack = stack(source);
        var list = new ArrayList<>(stack);
        int index = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).caller.equals(target)) index = i;
        if (index >= 0) {
          var matched = list.get(index);
          stack.remove(matched);
          close(source, matched, y);
        }
        touch(target, y);
        targetDepth = depth(target);
      }
      case SYNCH_CALL -> {
        var stack = stack(target);
        stack.addLast(new Open(y, source, depth(target)));
        touch(target, y);
        targetDepth = depth(target);
      }
      case CREATE_MESSAGE -> {
        creates = !source.equals(target) && !createdAt.containsKey(target);
        if (creates) createdAt.put(target, y);
        touch(target, y);
        targetDepth = depth(target);
      }
      case DELETE_MESSAGE -> {
        touch(target, y);
        targetDepth = depth(target);
        destroyedAt.putIfAbsent(target, y);
        destructions.computeIfAbsent(target, k -> new ArrayList<>()).add(y);
        var stack = stack(target);
        while (!stack.isEmpty()) close(target, stack.removeLast(), y);
      }
      default -> {
        touch(target, y);
        targetDepth = depth(target);
      }
    }
    return new Row(y, sourceDepth, targetDepth, creates);
  }

  private Deque<Open> stack(UUID lifeline) {
    return open.computeIfAbsent(lifeline, k -> new ArrayDeque<>());
  }

  private int depth(UUID lifeline) {
    return stack(lifeline).stream().mapToInt(o -> o.depth + 1).max().orElse(0);
  }

  private void touch(UUID lifeline, double y) {
    for (var o : stack(lifeline)) o.last = Math.max(o.last, y);
  }

  private void close(UUID lifeline, Open o, double bottom) {
    bars.computeIfAbsent(lifeline, k -> new ArrayList<>())
        .add(new Activation(o.top - 4, Math.max(bottom, o.top + 10), o.depth));
  }

  // ---- geometry --------------------------------------------------------------------------

  /**
   * The route of a message edge: horizontal at its row from the source lifeline (or its current
   * activation bar's side) to the target, ending at a created lifeline's head; a message to itself
   * loops out to the right and back one step lower.
   */
  List<Pt> messagePath(Row row, Rect source, Rect target, boolean self) {
    double sx = center(source), tx = center(target);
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

  /** The offset of the side of the current activation bar facing {@code direction}. */
  private static double side(int depth, double direction) {
    if (depth == 0) return 0;
    double barCenter = (depth - 1) * ACTIVATION_SHIFT;
    return barCenter + direction * ACTIVATION_WIDTH / 2;
  }

  private static double center(Rect r) {
    return r.x() + r.width() / 2;
  }

  /**
   * The derived symbols of a node view the layout places: a lifeline's dashed line, activation bars
   * and destruction cross; a fragment's outline, operator tab, operand separators and guards; a
   * frame's outline and tab.
   */
  List<Glyph> glyphs(DiagramScene.NodeShape node) {
    var b = node.bounds();
    var out = new ArrayList<Glyph>();
    var lifetime = lifetimes.get(node.id());
    if (lifetime != null) {
      double cx = center(b);
      double lineEnd = lifetime.bottom();
      if (lineEnd > b.y() + HEAD)
        out.add(new Glyph.Dashed(List.of(new Pt(cx, b.y() + HEAD), new Pt(cx, lineEnd))));
      for (var a : lifetime.bars()) {
        double x = cx + a.depth() * ACTIVATION_SHIFT - ACTIVATION_WIDTH / 2;
        out.add(new Glyph.Box(new Rect(x, a.top(), ACTIVATION_WIDTH, a.bottom() - a.top())));
      }
      for (var destruction : lifetime.destructions()) {
        var c = new Pt(cx, destruction);
        out.add(new Glyph.Polyline(List.of(c.plus(-CROSS, -CROSS), c.plus(CROSS, CROSS))));
        out.add(new Glyph.Polyline(List.of(c.plus(-CROSS, CROSS), c.plus(CROSS, -CROSS))));
      }
      return out;
    }
    var shape = node.content().shape();
    if (shape != NodeContent.Shape.COMBINED_FRAGMENT && shape != NodeContent.Shape.INTERACTION)
      return out;
    out.add(
        new Glyph.Polyline(
            List.of(
                new Pt(b.x(), b.y()),
                new Pt(b.maxX(), b.y()),
                new Pt(b.maxX(), b.maxY()),
                new Pt(b.x(), b.maxY()),
                new Pt(b.x(), b.y()))));
    out.add(new Glyph.Polyline(tab(b, NodeLayout.frameLabel(node.content()))));
    for (var operand : operands.getOrDefault(node.id(), List.of())) {
      if (operand.top() > b.y() + HEADER)
        out.add(
            new Glyph.Dashed(
                List.of(new Pt(b.x(), operand.top()), new Pt(b.maxX(), operand.top()))));
      if (!operand.guard().isEmpty()) {
        double baseline = operand.top() + (operand.top() > b.y() + HEADER ? 4 : 0) + 14;
        out.add(
            new Glyph.Text(
                "[" + operand.guard().lines().findFirst().orElse("") + "]",
                new Pt(b.x() + 10, baseline),
                NodeLayout.Anchor.START));
      }
    }
    return out;
  }

  /** The pentagon tab at a frame's top left corner around {@code label}. */
  static List<Pt> tab(Rect b, String label) {
    double width = Math.min(b.width(), Notation.textWidth(label) + 20);
    double height = Math.min(b.height(), 20);
    return List.of(
        new Pt(b.x(), b.y() + height),
        new Pt(b.x() + width - 6, b.y() + height),
        new Pt(b.x() + width, b.y() + height - 6),
        new Pt(b.x() + width, b.y()));
  }
}
