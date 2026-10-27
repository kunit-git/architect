package dev.architect.profiles;

import java.util.Objects;

/**
 * A property of a stereotype or a field of a structured type. {@code upper} of -1 means unbounded;
 * a property with {@code upper != 1} holds a {@link Value.Many}. A derived property is computed and
 * never stored. {@code hint} is an optional editor hint ({@code multiline}).
 */
public record PropertyDescriptor(
    String key,
    String label,
    ValueType type,
    int lower,
    int upper,
    boolean ordered,
    Value defaultValue,
    boolean derived,
    String hint) {
  public PropertyDescriptor {
    Objects.requireNonNull(key);
    Objects.requireNonNull(label);
    Objects.requireNonNull(type);
    if (lower < 0 || (upper != -1 && upper < Math.max(lower, 1)))
      throw new IllegalArgumentException("Invalid multiplicity of " + key);
  }

  public boolean many() {
    return upper != 1;
  }

  /** The multiplicity as written in definitions: {@code 0..1}, {@code 1}, {@code 2..*}. */
  public String multiplicity() {
    var high = upper == -1 ? "*" : Integer.toString(upper);
    return lower == upper ? high : lower + ".." + high;
  }
}
