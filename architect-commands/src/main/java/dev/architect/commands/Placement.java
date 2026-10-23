package dev.architect.commands;

import java.util.Objects;
import java.util.UUID;

/**
 * Where an ordered member (attribute, operation, parameter, message, combined fragment, interaction
 * operand) goes among its siblings of the same kind; messages and combined fragments are siblings
 * of each other. Unordered elements accept only {@link #END}, which is also the default.
 */
public record Placement(Anchor anchor, UUID siblingId) {
  public enum Anchor {
    START,
    END,
    BEFORE,
    AFTER
  }

  public static final Placement START = new Placement(Anchor.START, null);
  public static final Placement END = new Placement(Anchor.END, null);

  public Placement {
    Objects.requireNonNull(anchor);
    if ((anchor == Anchor.BEFORE || anchor == Anchor.AFTER) != (siblingId != null))
      throw new IllegalArgumentException("BEFORE and AFTER, and only they, need a sibling");
  }

  public static Placement before(UUID siblingId) {
    return new Placement(Anchor.BEFORE, Objects.requireNonNull(siblingId));
  }

  public static Placement after(UUID siblingId) {
    return new Placement(Anchor.AFTER, Objects.requireNonNull(siblingId));
  }
}
