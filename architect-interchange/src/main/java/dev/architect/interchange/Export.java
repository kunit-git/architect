package dev.architect.interchange;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** An exported file and the report of model content it does not carry. */
public record Export(String text, List<Loss> report) {
  public Export {
    report = List.copyOf(report);
  }

  public byte[] bytes() {
    return text.getBytes(StandardCharsets.UTF_8);
  }
}
