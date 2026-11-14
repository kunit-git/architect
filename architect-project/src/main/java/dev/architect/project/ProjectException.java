package dev.architect.project;

/** A project operation that was refused; nothing was changed. {@link #code()} is stable. */
public class ProjectException extends RuntimeException {
  private final String code;

  public ProjectException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
