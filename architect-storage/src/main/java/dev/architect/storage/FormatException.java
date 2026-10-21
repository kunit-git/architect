package dev.architect.storage;

/** A record that is valid JSON but violates the native format schema. */
public final class FormatException extends Exception {
  private final String code;

  public FormatException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
