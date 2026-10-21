package dev.architect.diagrams;

import dev.architect.model.Point;

/** A point in diagram coordinates (the units of the persisted geometry). */
public record Pt(double x, double y) {
  public static Pt of(Point p) {
    return new Pt(p.x().doubleValue(), p.y().doubleValue());
  }

  public Pt plus(double dx, double dy) {
    return new Pt(x + dx, y + dy);
  }

  public double distance(Pt other) {
    return Math.hypot(other.x - x, other.y - y);
  }

  /** The persisted form, rounded half-even to 0.01. */
  public Point toPoint() {
    return Point.of(x, y);
  }
}
