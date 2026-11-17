package dev.architect.profiles;

import dev.architect.model.generic.Value;
import java.util.Objects;

/**
 * A property of a stereotype or a field of a structured type. {@code upper} of -1 means unbounded;
 * a property with {@code upper != 1} holds a {@link Value.Many}. A derived property is computed and
 * never stored; its value comes from its {@link DerivedBy derivation}: an installed derived-value
 * capability or, in schema 2, an expression of the rule language; or it has none. {@code hint} is
 * an optional editor hint ({@code multiline}).
 *
 * <p>{@code sequence} makes a single-valued text property an identifier the tool assigns: a format
 * with one {@code {n}} ({@code "{n}"}, {@code "REQ-{n}"}). A created or copied item gets the next
 * free number of its sequence, and no two items of the stereotype that first declares the key may
 * share a non-empty value ({@code DUPLICATE_VALUE}, structural). See {@link Sequences}.
 *
 * <p>{@code role} is the {@link PropertyRole} the property declares (schema 2), or null; {@link
 * ProfileEnvironment#roleProperty} resolves the effective one, defaults included.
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
    DerivedBy derivation,
    String sequence,
    PropertyRole role) {
  /** How a derived property gets its value. */
  public sealed interface DerivedBy {
    /** The installed derived-value capability {@code id} computes it (schema 1 and 2). */
    record ByCapability(String id) implements DerivedBy {
      public ByCapability {
        Objects.requireNonNull(id);
      }
    }

    /**
     * An expression of the rule language evaluated with {@code self} bound to the item (schema 2,
     * ADR 0019 §5).
     */
    record ByExpression(Expr expr) implements DerivedBy {
      public ByExpression {
        Objects.requireNonNull(expr);
      }
    }
  }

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
    this(
        key,
        label,
        type,
        lower,
        upper,
        ordered,
        defaultValue,
        derived,
        hint,
        derivation == null ? null : new DerivedBy.ByCapability(derivation),
        null,
        null);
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
    this(
        key,
        label,
        type,
        lower,
        upper,
        ordered,
        defaultValue,
        derived,
        hint,
        (DerivedBy) null,
        null,
        null);
  }

  /** The derived-value capability computing this property, or null. */
  public String derivationCapability() {
    return derivation instanceof DerivedBy.ByCapability c ? c.id() : null;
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
