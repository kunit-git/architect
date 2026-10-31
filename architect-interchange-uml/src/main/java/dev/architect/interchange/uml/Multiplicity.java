package dev.architect.interchange.uml;

import java.util.regex.Pattern;

/** UML multiplicity; {@code upper == UNBOUNDED} means {@code *}. */
record Multiplicity(int lower, int upper) {
  public static final int UNBOUNDED = -1;
  public static final Multiplicity ONE = new Multiplicity(1, 1);
  public static final Multiplicity OPTIONAL = new Multiplicity(0, 1);
  public static final Multiplicity MANY = new Multiplicity(0, UNBOUNDED);
  private static final Pattern CANONICAL =
      Pattern.compile("(0|[1-9][0-9]{0,8})(\\.\\.(\\*|0|[1-9][0-9]{0,8}))?");

  public Multiplicity {
    if (lower < 0) throw new IllegalArgumentException("Lower bound must not be negative");
    if (upper != UNBOUNDED && upper < lower)
      throw new IllegalArgumentException("Upper bound must be * or at least the lower bound");
  }

  /** Parses the canonical text form, and {@code *} for {@code 0..*}; {@code 1..1} is rejected. */
  public static Multiplicity parse(String text) {
    if (text.equals("*")) return MANY;
    var m = CANONICAL.matcher(text);
    if (!m.matches()) throw new IllegalArgumentException("Invalid multiplicity: " + text);
    int lower = Integer.parseInt(m.group(1));
    if (m.group(3) == null) return new Multiplicity(lower, lower);
    var result =
        new Multiplicity(lower, m.group(3).equals("*") ? UNBOUNDED : Integer.parseInt(m.group(3)));
    if (result.upper == lower)
      throw new IllegalArgumentException("Non-canonical multiplicity: " + text);
    return result;
  }

  @Override
  public String toString() {
    if (upper == lower) return Integer.toString(lower);
    return lower + ".." + (upper == UNBOUNDED ? "*" : Integer.toString(upper));
  }
}
