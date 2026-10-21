package dev.architect.testkit;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Deterministic version-4-shaped UUIDs for fixtures, so golden files are stable. */
public final class Ids {
  private Ids() {}

  public static UUID of(String label) {
    try {
      var hash =
          MessageDigest.getInstance("SHA-256").digest(label.getBytes(StandardCharsets.UTF_8));
      hash[6] = (byte) ((hash[6] & 0x0f) | 0x40);
      hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
      var buffer = ByteBuffer.wrap(hash);
      return new UUID(buffer.getLong(), buffer.getLong());
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A seeded sequence of version-4-shaped UUIDs. */
  public static java.util.function.Supplier<UUID> seeded(long seed) {
    var random = new Random(seed);
    return () ->
        new UUID(
            (random.nextLong() & 0xffffffffffff0fffL) | 0x0000000000004000L,
            (random.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L);
  }
}
