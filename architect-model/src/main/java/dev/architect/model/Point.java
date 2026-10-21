package dev.architect.model;

import java.math.BigDecimal;

public record Point(BigDecimal x, BigDecimal y) {
  public Point {
    x = Geometry.canonical(x);
    y = Geometry.canonical(y);
  }

  public static Point of(double x, double y) {
    return new Point(Geometry.round(x), Geometry.round(y));
  }
}
