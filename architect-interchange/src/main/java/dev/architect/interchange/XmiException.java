package dev.architect.interchange;

/** The input is not readable XMI at all: not well-formed XML, or no UML content. */
public final class XmiException extends Exception {
  public XmiException(String message) {
    super(message);
  }
}
