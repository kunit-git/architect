package dev.architect.interchange;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * An exported file and the report of model content it does not carry: its bytes, and whether they
 * are binary (a {@code .kpar} archive) rather than UTF-8 text. MCP carries binary content as
 * base64.
 */
public record Export(byte[] content, boolean binary, List<Loss> report) {
  public Export {
    content = content.clone();
    report = List.copyOf(report);
  }

  /** A text file. */
  public Export(String text, List<Loss> report) {
    this(text.getBytes(StandardCharsets.UTF_8), false, report);
  }

  /** The text of a text export. */
  public String text() {
    if (binary) throw new IllegalStateException("A binary export has no text");
    return new String(content, StandardCharsets.UTF_8);
  }

  public byte[] bytes() {
    return content.clone();
  }
}
