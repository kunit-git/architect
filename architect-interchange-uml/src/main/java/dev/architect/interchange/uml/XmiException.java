package dev.architect.interchange.uml;

import dev.architect.interchange.InterchangeException;

/** The input is not readable XMI at all: not well-formed XML, or no UML content. */
public final class XmiException extends InterchangeException {
  public XmiException(String message) {
    super(message);
  }
}
