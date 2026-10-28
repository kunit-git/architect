package dev.architect.interchange;

/** The input is not readable in the format at all, for example not well-formed XML. */
public class InterchangeException extends Exception {
  public InterchangeException(String message) {
    super(message);
  }
}
