package dev.architect.commands.generic;

import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Changes one end of a connection to {@code target}: the end of role {@code role}, and of the
 * identified member {@code member} for an ends role. An owner-bound end is a move of the connection
 * (ADR 0009); other ends rewrite their reference. Eligibility is the role rule shared with palettes
 * and validation, and edge views follow in the same transaction (see {@link MoveItem}).
 */
public record Retarget(UUID connection, String role, UUID member, UUID target) implements Edit {
  public Retarget {
    Objects.requireNonNull(connection);
    Objects.requireNonNull(role);
    Objects.requireNonNull(target);
  }

  public Retarget(UUID connection, String role, UUID target) {
    this(connection, role, null, target);
  }

  @Override
  public void execute(EditScope scope) {
    var item = scope.require(connection);
    var env = scope.env();
    var r =
        env.role(item.stereotype(), role)
            .orElseThrow(
                () -> Reject.of(Reject.UNKNOWN_ROLE, item.stereotype() + " has no role " + role));
    var candidate = scope.require(target);
    if (!Connections.eligible(env, item.stereotype(), role, candidate.stereotype()))
      throw Reject.of(
          Reject.ROLE_TARGET,
          candidate.stereotype() + " cannot be the " + role + " of " + item.stereotype(),
          target);
    switch (r) {
      case Role.Owner o -> new MoveItem(connection, target, item.ownerRole()).execute(scope);
      case Role.Property p ->
          new SetValue(connection, ValuePath.of(p.key()), new Ref(target)).execute(scope);
      case Role.Ends e -> {
        var members =
            item.get(e.key()).orElse(null) instanceof Many m ? m.values() : List.<Value>of();
        int index = -1;
        for (int i = 0; i < members.size(); i++)
          if (members.get(i) instanceof Struct s
              && s.memberId() != null
              && s.memberId().equals(member)) index = i;
        if (index < 0)
          throw Reject.of(Reject.NOT_FOUND, "No end " + member + " of role " + role, connection);
        if (index == 0 && e.firstIsOwner())
          new MoveItem(connection, target, item.ownerRole()).execute(scope);
        else
          new SetValue(
                  connection,
                  ValuePath.of(e.key()).index(index).field(e.typeField()),
                  new Ref(target))
              .execute(scope);
      }
    }
  }

  @Override
  public String label() {
    return "Change " + role;
  }
}
