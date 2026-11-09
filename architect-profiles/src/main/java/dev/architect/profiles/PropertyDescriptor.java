package dev.architect.profiles;

import dev.architect.model.generic.Value;
import java.util.Objects;

/**
 * A property of a stereotype or a field of a structured type. {@code upper} of -1 means unbounded;
 * a property with {@code upper != 1} holds a {@link Value.Many}. A derived property is computed and
 * never stored; its value comes from the installed derived-value capability named by {@code
 * derivation}, or it has none. {@code hint} is an optional editor hint ({@code multiline}).
 *
 * <p>{@code sequence} makes a single-valued text property an identifier the tool assigns: a format
 * with one {@code {n}} ({@code "{n}"}, {@code "REQ-{n}"}). A created or copied item gets the next
 * free number of its sequence, and no two items of the stereotype that first declares the key may
 * share a non-empty value ({@code DUPLICATE_VALUE}, structural). See {@link Sequences}.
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
    String hint,
    String derivation,
    String sequence) {
  public PropertyDescriptor {
    Objects.requireNonNull(key);
    Objects.requireNonNull(label);
    Objects.requireNonNull(type);
    if (lower < 0 || (upper != -1 && upper < Math.max(lower, 1)))
      throw new IllegalArgumentException("Invalid multiplicity of " + key);
    if (derivation != null && !derived)
      throw new IllegalArgumentException(key + " has a derivation but is not derived");
    if (sequence != null && !Sequences.validFormat(sequence))
      throw new IllegalArgumentException(key + " has an invalid sequence " + sequence);
  }

  public PropertyDescriptor(
      String key,
      String label,
      ValueType type,
      int lower,
      int upper,
      boolean ordered,
      Value defaultValue,
      boolean derived,
      String hint,
      String derivation) {
    this(key, label, type, lower, upper, ordered, defaultValue, derived, hint, derivation, null);
  }

  public PropertyDescriptor(
      String key,
      String label,
      ValueType type,
      int lower,
      int upper,
      boolean ordered,
      Value defaultValue,
      boolean derived,
      String hint) {
    this(key, label, type, lower, upper, ordered, defaultValue, derived, hint, null, null);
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
