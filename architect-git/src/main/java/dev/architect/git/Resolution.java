package dev.architect.git;

import dev.architect.model.json.JsonValue;
import java.util.Locale;
import java.util.Objects;

/**
 * The decision for one {@link GenericMerge.Conflict}: keep one revision's value, or (for a field
 * conflict) a new value. For a diagram deleted on one side and changed on the other, a side means
 * that side's diagram with all of its views.
 */
public record Resolution(Side side, JsonValue value) {
  public enum Side {
    BASE,
    OURS,
    THEIRS;

    public static Side parse(String text) {
      return valueOf(text.trim().toUpperCase(Locale.ROOT));
    }
  }

  public Resolution {
    if ((side == null) == (value == null))
      throw new IllegalArgumentException("A resolution is either a side or a value");
  }

  public static Resolution of(Side side) {
    return new Resolution(Objects.requireNonNull(side), null);
  }

  public static Resolution ours() {
    return of(Side.OURS);
  }

  public static Resolution theirs() {
    return of(Side.THEIRS);
  }

  public static Resolution base() {
    return of(Side.BASE);
  }

  /** A new value for a field conflict, as the field's JSON value. */
  public static Resolution value(JsonValue value) {
    return new Resolution(null, Objects.requireNonNull(value));
  }
}
