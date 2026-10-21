package dev.architect.model;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * A node view's position and size in canonical geometry decimals ({@link Geometry}). Width and
 * height are positive.
 */
public record Bounds(BigDecimal x, BigDecimal y, BigDecimal width, BigDecimal height) {
  public Bounds {
    Objects.requireNonNull(x);
    Objects.requireNonNull(y);
    Objects.requireNonNull(width);
    Objects.requireNonNull(height);
    x = Geometry.canonical(x);
    y = Geometry.canonical(y);
    width = Geometry.canonical(width);
    height = Geometry.canonical(height);
    if (width.signum() <= 0 || height.signum() <= 0)
      throw new IllegalArgumentException("Node width and height must be positive");
  }

  /** Bounds from producer values, each rounded half-even to 0.01. */
  public static Bounds of(double x, double y, double width, double height) {
    return new Bounds(
        Geometry.round(x), Geometry.round(y), Geometry.round(width), Geometry.round(height));
  }

  /** The same size at an offset; fails if the result leaves the geometry range. */
  public Bounds translate(BigDecimal dx, BigDecimal dy) {
    return new Bounds(x.add(dx), y.add(dy), width, height);
  }
}
