package dev.architect.mcp;

import java.time.Instant;
import java.util.Objects;

/**
 * One agent connection the user authorized: a display name, a granted mode and whether it is
 * active, all of which trusted UI can change, deactivate or revoke at any time. An inactive client
 * keeps its credential but every request is refused until it is activated again. Credentials are
 * not part of it; the HTTP endpoint keeps only their hashes.
 */
public final class AgentClient {
  private final String id;
  private final String name;
  private volatile AccessMode mode;
  private volatile boolean active;
  private volatile boolean revoked;
  private volatile Instant lastSeen;

  public AgentClient(String id, String name, AccessMode mode) {
    this(id, name, mode, true);
  }

  public AgentClient(String id, String name, AccessMode mode, boolean active) {
    this.id = Objects.requireNonNull(id);
    this.name = Objects.requireNonNull(name);
    this.mode = Objects.requireNonNull(mode);
    this.active = active;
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

  /** Whether the user lets this client make requests; an inactive client keeps its credential. */
  public boolean isActive() {
    return active;
  }

  void setActive(boolean active) {
    this.active = active;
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

  /** Refuses a revoked or deactivated client with {@code ACCESS_DENIED}. */
  void requireUsable() {
    if (revoked) throw new ToolError("ACCESS_DENIED", "Access for this client was revoked");
    if (!active)
      throw new ToolError("ACCESS_DENIED", "Access for this client is deactivated in Architect");
  }

  /** True if the client currently holds at least {@code required}. */
  boolean allows(AccessMode required) {
    return !revoked
        && active
        && (required == AccessMode.READ_ONLY || mode == AccessMode.READ_WRITE);
  }

  @Override
  public String toString() {
    return name + " (" + (revoked ? "revoked" : active ? mode.id() : "inactive") + ")";
  }
}
