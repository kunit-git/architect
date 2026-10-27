package dev.architect.model.json;

/** Invalid JSON text, with a 1-based line and column. */
public final class JsonSyntaxException extends Exception {
  private final int line;
  private final int column;

  public JsonSyntaxException(String message, int line, int column) {
    super(message + " at line " + line + ", column " + column);
    this.line = line;
    this.column = column;
  }

  public int line() {
    return line;
  }

  public int column() {
    return column;
  }
}
