package dev.architect.mcp;

import java.time.Instant;
import java.util.Objects;

/**
 * One agent connection the user authorized: a display name and a granted mode that trusted UI can
 * change or revoke at any time. Credentials are not part of it; the HTTP endpoint keeps only their
 * hashes.
 */
public final class AgentClient {
  private final String id;
  private final String name;
  private volatile AccessMode mode;
  private volatile boolean revoked;
  private volatile Instant lastSeen;

  public AgentClient(String id, String name, AccessMode mode) {
    this.id = Objects.requireNonNull(id);
    this.name = Objects.requireNonNull(name);
    this.mode = Objects.requireNonNull(mode);
  }

  public String id() {
    return id;
  }

  public String name() {
    return name;
  }

  /** The granted mode; check {@link #isRevoked()} first. */
  public AccessMode mode() {
    return mode;
  }

  void setMode(AccessMode mode) {
    this.mode = Objects.requireNonNull(mode);
  }

  public boolean isRevoked() {
    return revoked;
  }

  void revoke() {
    revoked = true;
  }

  /** When the client last made an authenticated request, or null. */
  public Instant lastSeen() {
    return lastSeen;
  }

  void seen(Instant when) {
    lastSeen = when;
  }

  /** True if the client currently holds at least {@code required}. */
  boolean allows(AccessMode required) {
    return !revoked && (required == AccessMode.READ_ONLY || mode == AccessMode.READ_WRITE);
  }

  @Override
  public String toString() {
    return name + " (" + (revoked ? "revoked" : mode.id()) + ")";
  }
}
