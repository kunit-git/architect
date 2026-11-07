package dev.architect.model.generic;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/**
 * A typed property value. An absent value is the absence of the key, not a value. A {@link Ref} is
 * a different type from a {@link Text} that happens to contain a UUID, so traversal, deletion and
 * copying never mistake one for the other (docs/profile-definition.md).
 */
public sealed interface Value {
  record Text(String value) implements Value {
    public Text {
      Objects.requireNonNull(value);
    }
  }

  record Bool(boolean value) implements Value {}

  record Int(BigInteger value) implements Value {
    public Int {
      Objects.requireNonNull(value);
    }

    public static Int of(long value) {
      return new Int(BigInteger.valueOf(value));
    }
  }

  /** An exact decimal; its scale is kept, so {@code 1.50} stays {@code 1.50}. */
  record Decimal(BigDecimal value) implements Value {
    public Decimal {
      Objects.requireNonNull(value);
    }
  }

  record Literal(String name) implements Value {
    public Literal {
      Objects.requireNonNull(name);
    }
  }

  record Ref(UUID target) implements Value {
    public Ref {
      Objects.requireNonNull(target);
    }
  }

  /** The values of a multi-valued property, in stored order. */
  record Many(List<Value> values) implements Value {
    public Many {
      values = List.copyOf(values);
    }
  }

  /**
   * A structured value. {@code memberId} is its stable identity when its type is identified (an
   * association end, for example), so merges and references can address it independently of its
   * position in a list; it is null otherwise.
   */
  record Struct(UUID memberId, SortedMap<String, Value> fields) implements Value {
    public Struct {
      fields = Collections.unmodifiableSortedMap(new TreeMap<>(fields));
    }

    public Struct with(String key, Value value) {
      var copy = new TreeMap<>(fields);
      if (value == null) copy.remove(key);
      else copy.put(key, value);
      return new Struct(memberId, copy);
    }
  }
}
