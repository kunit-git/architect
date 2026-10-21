package dev.architect.model;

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
