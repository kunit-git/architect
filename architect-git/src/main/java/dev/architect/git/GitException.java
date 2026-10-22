package dev.architect.git;

import java.io.IOException;

/** A Git command failed, Git is missing or too old, or the model is not in a work tree. */
public final class GitException extends IOException {
  private final int exitCode;
  private final String output;

  public GitException(String message) {
    this(message, -1, "");
  }

  public GitException(String message, int exitCode, String output) {
    super(message);
    this.exitCode = exitCode;
    this.output = output;
  }

  /** The command's exit code, or -1 if it did not run. */
  public int exitCode() {
    return exitCode;
  }

  /** Git's error output, for diagnostics. */
  public String output() {
    return output;
  }
}
