package dev.architect.model;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Loads the bundled deterministic UI fixture; this is deliberately not a native model parser. */
public final class SampleModel {
  private SampleModel() {}

  public static List<SampleElement> load() {
    try (var in =
            Objects.requireNonNull(SampleModel.class.getResourceAsStream("/samples/orders.tsv"));
        var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
      return reader
          .lines()
          .filter(line -> !line.startsWith("#"))
          .map(
              line -> {
                var fields = line.split("\t", -1);
                return new SampleElement(
                    UUID.fromString(fields[0]),
                    fields[1].isEmpty() ? null : UUID.fromString(fields[1]),
                    SampleElement.Kind.valueOf(fields[2]),
                    fields[3]);
              })
          .toList();
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
  }
}
