package dev.architect.diagrams;

import dev.architect.model.Bounds;

/** An axis-aligned rectangle in diagram coordinates. */
public record Rect(double x, double y, double width, double height) {
  public static Rect of(Bounds b) {
    return new Rect(
        b.x().doubleValue(),
        b.y().doubleValue(),
        b.width().doubleValue(),
        b.height().doubleValue());
  }

  /** The rectangle spanned by two corners in any order. */
  public static Rect spanning(Pt a, Pt b) {
    return new Rect(
        Math.min(a.x(), b.x()),
        Math.min(a.y(), b.y()),
        Math.abs(a.x() - b.x()),
        Math.abs(a.y() - b.y()));
  }

  public double maxX() {
    return x + width;
  }

  public double maxY() {
    return y + height;
  }

  public Pt center() {
    return new Pt(x + width / 2, y + height / 2);
  }

  public boolean contains(Pt p) {
    return p.x() >= x && p.x() <= maxX() && p.y() >= y && p.y() <= maxY();
  }

  /** True if {@code other} lies completely inside this rectangle. */
  public boolean contains(Rect other) {
    return other.x >= x && other.y >= y && other.maxX() <= maxX() && other.maxY() <= maxY();
  }

  public boolean intersects(Rect other) {
    return other.x <= maxX() && other.maxX() >= x && other.y <= maxY() && other.maxY() >= y;
  }

  public Rect union(Rect other) {
    double minX = Math.min(x, other.x), minY = Math.min(y, other.y);
    return new Rect(
        minX, minY, Math.max(maxX(), other.maxX()) - minX, Math.max(maxY(), other.maxY()) - minY);
  }

  public Rect translate(double dx, double dy) {
    return new Rect(x + dx, y + dy, width, height);
  }

  public Rect grow(double margin) {
    return new Rect(x - margin, y - margin, width + 2 * margin, height + 2 * margin);
  }

  /** The persisted form, rounded half-even to 0.01. */
  public Bounds toBounds() {
    return Bounds.of(x, y, width, height);
  }

  /**
   * Where the segment from the center towards {@code toward} leaves this rectangle. Returns the
   * center if {@code toward} is the center itself.
   */
  public Pt boundaryToward(Pt toward) {
    return boundaryFrom(center(), toward);
  }

  /**
   * Where the segment from {@code inside} (a point in this rectangle) towards {@code toward} leaves
   * the rectangle; {@code toward} itself if it is inside too.
   */
  public Pt boundaryFrom(Pt inside, Pt toward) {
    double dx = toward.x() - inside.x(), dy = toward.y() - inside.y();
    if (contains(toward)) return toward;
    double t = Double.POSITIVE_INFINITY;
    if (dx > 0) t = Math.min(t, (maxX() - inside.x()) / dx);
    if (dx < 0) t = Math.min(t, (x - inside.x()) / dx);
    if (dy > 0) t = Math.min(t, (maxY() - inside.y()) / dy);
    if (dy < 0) t = Math.min(t, (y - inside.y()) / dy);
    if (!Double.isFinite(t)) return inside;
    t = Math.max(0, Math.min(1, t));
    return new Pt(inside.x() + dx * t, inside.y() + dy * t);
  }
}
