package dev.architect.model;

import java.util.*;

/**
 * Owner-local fractional ordering key over {@code 0-9A-Za-z}, compared by ASCII value. Keys never
 * end in {@code 0}, so another key always fits between two distinct keys.
 */
public record OrderKey(String value) implements Comparable<OrderKey> {
  private static final String DIGITS =
      "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

  public OrderKey {
    if (!value.matches("[0-9A-Za-z]+") || value.endsWith("0"))
      throw new IllegalArgumentException("Invalid order key: " + value);
  }

  /** A key strictly between {@code before} and {@code after}; either may be null (open end). */
  public static OrderKey between(OrderKey before, OrderKey after) {
    String a = before == null ? "" : before.value;
    String b = after == null ? null : after.value;
    if (b != null && a.compareTo(b) >= 0)
      throw new IllegalArgumentException("Keys are not in ascending order: " + a + ", " + b);
    return new OrderKey(midpoint(a, b));
  }

  /**
   * {@code count} strictly ascending, evenly spaced keys of minimal equal width (before stripping
   * trailing zeros), used to rebalance a sibling group explicitly.
   */
  public static List<OrderKey> sequence(int count) {
    if (count < 0) throw new IllegalArgumentException("Negative key count");
    int width = 1;
    long range = DIGITS.length();
    while (range <= count) {
      width++;
      range = Math.multiplyExact(range, DIGITS.length());
    }
    var keys = new ArrayList<OrderKey>(count);
    for (int i = 0; i < count; i++) {
      long value =
          java.math.BigInteger.valueOf(i + 1L)
              .multiply(java.math.BigInteger.valueOf(range))
              .divide(java.math.BigInteger.valueOf(count + 1L))
              .longValueExact();
      var digits = new char[width];
      for (int d = width - 1; d >= 0; d--) {
        digits[d] = DIGITS.charAt((int) (value % DIGITS.length()));
        value /= DIGITS.length();
      }
      var text = new String(digits).replaceAll("0+$", "");
      keys.add(new OrderKey(text));
    }
    return List.copyOf(keys);
  }

  private static String midpoint(String a, String b) {
    if (b != null) {
      int n = 0;
      while (n < b.length() && (n < a.length() ? a.charAt(n) : '0') == b.charAt(n)) n++;
      if (n > 0)
        return b.substring(0, n) + midpoint(a.substring(Math.min(n, a.length())), b.substring(n));
    }
    int digitA = a.isEmpty() ? 0 : DIGITS.indexOf(a.charAt(0));
    int digitB = b == null ? DIGITS.length() : DIGITS.indexOf(b.charAt(0));
    if (digitB - digitA > 1) return String.valueOf(DIGITS.charAt((digitA + digitB + 1) / 2));
    if (b != null && b.length() > 1) return b.substring(0, 1);
    return DIGITS.charAt(digitA) + midpoint(a.isEmpty() ? "" : a.substring(1), null);
  }

  @Override
  public int compareTo(OrderKey other) {
    return value.compareTo(other.value);
  }

  @Override
  public String toString() {
    return value;
  }
}
