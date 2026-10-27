package dev.architect.profiles;

/** A JSON value that does not match its declared type, with the value path. */
public final class ValueFormatException extends IllegalArgumentException {
  private final String path;

  public ValueFormatException(String path, String message) {
    super(path + ": " + message);
    this.path = path;
  }

  public String path() {
    return path;
  }
}
