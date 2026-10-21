package dev.architect.commands;

import dev.architect.model.Diagnostic;
import java.util.List;

/**
 * A transaction was rejected. The model is unchanged: no partial edit of a rejected transaction is
 * ever visible. {@link #problems()} explains why, with stable codes and the affected IDs.
 */
public class CommandException extends RuntimeException {
  private final List<Diagnostic> problems;

  public CommandException(List<Diagnostic> problems) {
    super(problems.isEmpty() ? "Transaction rejected" : summary(problems));
    this.problems = List.copyOf(problems);
  }

  public CommandException(Diagnostic problem) {
    this(List.of(problem));
  }

  private static String summary(List<Diagnostic> problems) {
    var first = problems.getFirst();
    return first.code()
        + ": "
        + first.message()
        + (problems.size() > 1 ? " (and " + (problems.size() - 1) + " more)" : "");
  }

  public List<Diagnostic> problems() {
    return problems;
  }

  /** The code of the first problem. */
  public String code() {
    return problems.isEmpty() ? "REJECTED" : problems.getFirst().code();
  }
}
