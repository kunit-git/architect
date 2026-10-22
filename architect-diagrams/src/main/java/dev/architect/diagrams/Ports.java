package dev.architect.diagrams;

import java.util.*;

/**
 * Port views on component boundaries (ADR 0006). A port view is attached to a view of its owning
 * component when the port's center lies on that view's boundary, within {@value #TOLERANCE} unit.
 * Attached ports slide along the boundary, move with the component and keep their relative position
 * along their side when it is resized. Pure geometry; callers decide which views are candidates.
 */
public final class Ports {
  /** How far a port center may be from the boundary and still count as attached. */
  public static final double TOLERANCE = 1;

  /** Spacing of new ports placed on a component's left side. */
  public static final double SLOT = 30;

  private Ports() {}

  /** The sides of a rectangle, with the outward normal of each. */
  public enum Side {
    LEFT(-1, 0),
    RIGHT(1, 0),
    TOP(0, -1),
    BOTTOM(0, 1);

    public final double nx;
    public final double ny;

    Side(double nx, double ny) {
      this.nx = nx;
      this.ny = ny;
    }
  }

  /** True if {@code port}'s center lies on {@code host}'s boundary. */
  public static boolean isAttached(Rect host, Rect port) {
    var c = port.center();
    return host.grow(TOLERANCE).contains(c)
        && distanceToBoundary(host, c) <= TOLERANCE
        && host.width() > 0
        && host.height() > 0;
  }

  private static double distanceToBoundary(Rect r, Pt p) {
    return nearest(r, p).distance(p);
  }

  /** The side of {@code host} nearest to {@code p}; ties prefer left, right, top, bottom. */
  public static Side side(Rect host, Pt p) {
    var distances = new EnumMap<Side, Double>(Side.class);
    distances.put(Side.LEFT, Math.abs(p.x() - host.x()));
    distances.put(Side.RIGHT, Math.abs(p.x() - host.maxX()));
    distances.put(Side.TOP, Math.abs(p.y() - host.y()));
    distances.put(Side.BOTTOM, Math.abs(p.y() - host.maxY()));
    var best = Side.LEFT;
    for (var side : Side.values()) if (distances.get(side) < distances.get(best)) best = side;
    return best;
  }

  /** The point of {@code host}'s boundary nearest to {@code p}. */
  public static Pt nearest(Rect host, Pt p) {
    double x = clamp(p.x(), host.x(), host.maxX());
    double y = clamp(p.y(), host.y(), host.maxY());
    return switch (side(host, new Pt(x, y))) {
      case LEFT -> new Pt(host.x(), y);
      case RIGHT -> new Pt(host.maxX(), y);
      case TOP -> new Pt(x, host.y());
      case BOTTOM -> new Pt(x, host.maxY());
    };
  }

  /** {@code port} moved so that its center is the boundary point nearest to {@code center}. */
  public static Rect attach(Rect host, Rect port, Pt center) {
    var c = nearest(host, center);
    return new Rect(
        c.x() - port.width() / 2, c.y() - port.height() / 2, port.width(), port.height());
  }

  /**
   * An attached port's new bounds after its host changes from {@code before} to {@code after}: the
   * same side, at the same fraction along it.
   */
  public static Rect reattach(Rect before, Rect after, Rect port) {
    var c = port.center();
    var side = side(before, c);
    double t =
        switch (side) {
          case LEFT, RIGHT -> before.height() == 0 ? 0 : (c.y() - before.y()) / before.height();
          case TOP, BOTTOM -> before.width() == 0 ? 0 : (c.x() - before.x()) / before.width();
        };
    t = clamp(t, 0, 1);
    var moved =
        switch (side) {
          case LEFT -> new Pt(after.x(), after.y() + t * after.height());
          case RIGHT -> new Pt(after.maxX(), after.y() + t * after.height());
          case TOP -> new Pt(after.x() + t * after.width(), after.y());
          case BOTTOM -> new Pt(after.x() + t * after.width(), after.maxY());
        };
    return new Rect(
        moved.x() - port.width() / 2, moved.y() - port.height() / 2, port.width(), port.height());
  }

  /**
   * Where the {@code index}-th new port goes on {@code host}: on the left side, {@value #SLOT}
   * units apart from the top, continuing on the right side when the left side is full.
   */
  public static Pt slot(Rect host, int index) {
    int perSide = Math.max(1, (int) Math.floor((host.height() - 10) / SLOT));
    double y = Math.min(host.y() + SLOT * (index % perSide + 1), host.maxY());
    double x = (index / perSide) % 2 == 0 ? host.x() : host.maxX();
    return new Pt(x, y);
  }

  private static double clamp(double v, double min, double max) {
    return Math.max(min, Math.min(max, v));
  }
}
