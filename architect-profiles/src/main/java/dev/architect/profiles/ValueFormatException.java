package dev.architect.profiles;

/**
 * A JSON value that does not match its declared type, with the value path and a stable code: {@code
 * UNKNOWN_STEREOTYPE}, {@code UNKNOWN_PROPERTY}, {@code UNKNOWN_FIELD} or {@code INVALID_VALUE}.
 */
public final class ValueFormatException extends IllegalArgumentException {
  private final String code;
  private final String path;

  public ValueFormatException(String path, String message) {
    this("INVALID_VALUE", path, message);
  }

  public ValueFormatException(String code, String path, String message) {
    super(path + ": " + message);
    this.code = code;
    this.path = path;
  }

  public String code() {
    return code;
  }

  public String path() {
    return path;
  }
}
