package dev.architect.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Canonical geometry decimals: at most two fractional digits, magnitude at most 10^6. */
public final class Geometry {
  public static final BigDecimal LIMIT = BigDecimal.valueOf(1_000_000);

  private Geometry() {}

  /** Rounds a producer value half-even to 0.01 and normalizes its representation. */
  public static BigDecimal round(double value) {
    if (!Double.isFinite(value)) throw new IllegalArgumentException("Geometry must be finite");
    return canonical(BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN));
  }

  public static BigDecimal of(String text) {
    return canonical(new BigDecimal(text));
  }

  /** Validates and strips trailing zeros; rejects values that need rounding. */
  public static BigDecimal canonical(BigDecimal value) {
    if (value.abs().compareTo(LIMIT) > 0)
      throw new IllegalArgumentException("Geometry value out of range: " + value);
    var stripped = value.signum() == 0 ? BigDecimal.ZERO : value.stripTrailingZeros();
    if (stripped.scale() > 2)
      throw new IllegalArgumentException("Geometry has more than two decimals: " + value);
    return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
  }

  public static String format(BigDecimal value) {
    return canonical(value).toPlainString();
  }
}
