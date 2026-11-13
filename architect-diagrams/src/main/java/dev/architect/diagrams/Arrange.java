package dev.architect.diagrams;

import java.util.*;

/** Grid snapping, alignment and free-position placement of node views. */
public final class Arrange {
  /** The grid spacing used for snapping, in diagram units. */
  public static final double GRID = 10;

  /** Space left between nodes placed by {@link #freePosition}. */
  public static final double GAP = 40;

  private Arrange() {}

  public enum Alignment {
    LEFT,
    CENTER,
    RIGHT,
    TOP,
    MIDDLE,
    BOTTOM
  }

  /** Distribute shapes along an axis, keeping the first and last in place. */
  public static Map<UUID, Rect> distribute(Map<UUID, Rect> nodes, boolean horizontal) {
    var out = new TreeMap<UUID, Rect>();
    if (nodes.size() < 3) return out;
    var sorted = new ArrayList<>(nodes.entrySet());
    sorted.sort(
        Comparator.<Map.Entry<UUID, Rect>>comparingDouble(
                e -> horizontal ? e.getValue().x() : e.getValue().y())
            .thenComparing(Map.Entry::getKey));
    var first = sorted.getFirst().getValue();
    var last = sorted.getLast().getValue();
    double start = horizontal ? first.x() : first.y();
    double end = horizontal ? last.maxX() : last.maxY();
    double total =
        sorted.stream()
            .mapToDouble(e -> horizontal ? e.getValue().width() : e.getValue().height())
            .sum();
    double gap = (end - start - total) / (sorted.size() - 1);
    double position = start + (horizontal ? first.width() : first.height());
    for (var entry : sorted.subList(1, sorted.size() - 1)) {
      var r = entry.getValue();
      position += gap;
      var moved =
          horizontal
              ? new Rect(position, r.y(), r.width(), r.height())
              : new Rect(r.x(), position, r.width(), r.height());
      if (!moved.toBounds().equals(r.toBounds())) out.put(entry.getKey(), moved);
      position += horizontal ? r.width() : r.height();
    }
    return out;
  }

  /** {@code value} rounded to the nearest grid line. */
  public static double snap(double value) {
    return Math.round(value / GRID) * GRID;
  }

  /**
   * The offset that moves {@code r}'s top-left corner, after adding {@code dx, dy}, onto the
   * nearest grid point. The same offset is then applied to every dragged shape, so a group keeps
   * its internal layout.
   */
  public static Pt snapOffset(Rect r, double dx, double dy) {
    return new Pt(snap(r.x() + dx) - r.x(), snap(r.y() + dy) - r.y());
  }

  /**
   * New bounds that align {@code nodes} to an edge or center line of their common bounding box.
   * Only nodes whose position changes are returned; sizes never change.
   */
  public static Map<UUID, Rect> align(Map<UUID, Rect> nodes, Alignment alignment) {
    var out = new TreeMap<UUID, Rect>();
    if (nodes.size() < 2) return out;
    Rect box = null;
    for (var r : nodes.values()) box = box == null ? r : box.union(r);
    for (var entry : new TreeMap<>(nodes).entrySet()) {
      var r = entry.getValue();
      var aligned =
          switch (alignment) {
            case LEFT -> new Rect(box.x(), r.y(), r.width(), r.height());
            case CENTER -> new Rect(box.center().x() - r.width() / 2, r.y(), r.width(), r.height());
            case RIGHT -> new Rect(box.maxX() - r.width(), r.y(), r.width(), r.height());
            case TOP -> new Rect(r.x(), box.y(), r.width(), r.height());
            case MIDDLE ->
                new Rect(r.x(), box.center().y() - r.height() / 2, r.width(), r.height());
            case BOTTOM -> new Rect(r.x(), box.maxY() - r.height(), r.width(), r.height());
          };
      if (!aligned.toBounds().equals(r.toBounds())) out.put(entry.getKey(), aligned);
    }
    return out;
  }

  /**
   * Where to put a new node of {@code size} near {@code preferred} (its top-left corner) without
   * overlapping {@code occupied}: the preferred position snapped to the grid if it is free,
   * otherwise the first free position scanning right, then in rows below. Deterministic.
   */
  public static Pt freePosition(Pt preferred, Rect size, Collection<Rect> occupied) {
    double startX = snap(preferred.x()), startY = snap(preferred.y());
    for (int row = 0; row < 200; row++)
      for (int column = 0; column < 20; column++) {
        var candidate =
            new Rect(
                startX + column * (size.width() + GAP),
                startY + row * (size.height() + GAP),
                size.width(),
                size.height());
        var padded = candidate.grow(GAP / 2 - 1);
        if (occupied.stream().noneMatch(padded::intersects))
          return new Pt(candidate.x(), candidate.y());
      }
    return new Pt(startX, startY);
  }

  /** Space kept between a frame's border and the nodes placed inside it. */
  public static final double INSET = 20;

  /** Space kept below a frame's top edge, for its name, by {@link #freePositionInside}. */
  public static final double HEADER = 40;

  /**
   * Where to put a new node of {@code size} inside {@code frame}, near {@code preferred}, without
   * overlapping {@code occupied}: inside the frame's insets and below its header, scanning right
   * and wrapping to the frame's left side in rows below. Rows continue below the frame when it is
   * full; {@link #enclosing} gives the frame grown to hold them. Deterministic.
   */
  public static Pt freePositionInside(
      Rect frame, Pt preferred, Rect size, Collection<Rect> occupied) {
    double left = snap(frame.x() + INSET);
    double right = frame.maxX() - INSET;
    double top = snap(frame.y() + HEADER);
    double x = Math.max(left, Math.min(snap(preferred.x()), right - size.width()));
    double y = Math.max(top, snap(preferred.y()));
    while (true) {
      var candidate = new Rect(x, y, size.width(), size.height());
      var blocker =
          occupied.stream()
              .filter(r -> r.grow(INSET / 2).intersects(candidate))
              .max(Comparator.comparingDouble(Rect::maxX));
      if (blocker.isEmpty()) return new Pt(x, y);
      x = snap(blocker.get().maxX() + INSET);
      if (x + size.width() > right) {
        x = left;
        y += GRID * 2;
      }
    }
  }

  /** {@code frame} grown to the right and downwards to hold {@code contents} within its insets. */
  public static Rect enclosing(Rect frame, Collection<Rect> contents) {
    double maxX = frame.maxX(), maxY = frame.maxY();
    for (var r : contents) {
      maxX = Math.max(maxX, r.maxX() + INSET);
      maxY = Math.max(maxY, r.maxY() + INSET);
    }
    return new Rect(frame.x(), frame.y(), maxX - frame.x(), maxY - frame.y());
  }
}
