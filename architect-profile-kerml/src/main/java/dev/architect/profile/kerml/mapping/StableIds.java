package dev.architect.profile.kerml.mapping;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * Name-based UUIDs (RFC 9562 version 5, SHA-1): the IDs of standard library elements, derived from
 * the library and the element's qualified name (ADR 0018), so every installation and every
 * regeneration gives the same element the same ID.
 */
public final class StableIds {
  /** The namespace of Architect's library IDs. */
  public static final UUID NAMESPACE = UUID.fromString("5d0c1d0e-6a51-4a2e-9d4b-6b65726d6c00");

  private StableIds() {}

  public static UUID v5(UUID namespace, String name) {
    MessageDigest sha1;
    try {
      sha1 = MessageDigest.getInstance("SHA-1");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
    var ns = ByteBuffer.allocate(16);
    ns.putLong(namespace.getMostSignificantBits()).putLong(namespace.getLeastSignificantBits());
    sha1.update(ns.array());
    var hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
    hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
    hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
    var b = ByteBuffer.wrap(hash, 0, 16);
    return new UUID(b.getLong(), b.getLong());
  }

  /** The ID of the library element with path {@code key} in library {@code library}. */
  public static UUID of(String library, String key) {
    return v5(NAMESPACE, library + "\n" + key);
  }
}
