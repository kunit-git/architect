package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import java.util.*;

/**
 * A model diagnostic with its {@link Category}. The diagnostic's path is the value path inside the
 * item ({@code endpoints[1].port}, empty for the item itself) and its IDs name the item.
 */
public record Finding(Category category, Diagnostic diagnostic) {
  public static final Comparator<Finding> ORDER =
      Comparator.comparing((Finding f) -> f.diagnostic().ids().toString())
          .thenComparing(f -> f.diagnostic().path() == null ? "" : f.diagnostic().path())
          .thenComparing(f -> f.diagnostic().code())
          .thenComparing(f -> f.diagnostic().severity())
          .thenComparing(f -> f.diagnostic().message());

  public Finding {
    Objects.requireNonNull(category);
    Objects.requireNonNull(diagnostic);
  }

  public String code() {
    return diagnostic.code();
  }

  public String path() {
    return diagnostic.path();
  }

  /** True for an error that a transaction may not introduce (value/type or structural). */
  public boolean blocking() {
    return diagnostic.isError() && category.blocksEdits();
  }

  /** The identity used to tell whether an edit introduced this finding. */
  String identity() {
    return code() + " " + diagnostic.ids() + " " + path();
  }

  @Override
  public String toString() {
    return category.jsonName() + " " + diagnostic;
  }
}
