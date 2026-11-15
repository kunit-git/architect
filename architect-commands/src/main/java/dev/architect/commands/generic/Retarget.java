package dev.architect.commands.generic;

import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Changes one end of a connection to {@code target}: the end of role {@code role}, and of the
 * identified member {@code member} for an ends role or, for a role bound to a list of references,
 * the reference to {@code member}. An owner-bound end is a move of the connection (ADR 0009); other
 * ends rewrite their reference. Eligibility is the role rule shared with palettes and validation,
 * and edge views follow in the same transaction (see {@link MoveItem}).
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
      case Role.Property p -> {
        if (!(item.get(p.key()).orElse(null) instanceof Many m)) {
          new SetValue(connection, ValuePath.of(p.key()), new Ref(target)).execute(scope);
          return;
        }
        // An end of a list of references is identified by its target: replace that reference and
        // let the edge ends showing it name the new one, so the repair moves them along.
        var values = new ArrayList<>(m.values());
        int index = values.indexOf(new Ref(member == null ? target : member));
        if (member == null || index < 0)
          throw Reject.of(Reject.NOT_FOUND, "No end " + member + " of role " + role, connection);
        if (values.contains(new Ref(target)))
          throw Reject.of(Reject.INVALID_VALUE, "The " + role + " already names " + target, target);
        values.set(index, new Ref(target));
        for (var viewId : new TreeSet<>(scope.index().views(connection))) {
          var edge = scope.snapshot().edges().get(viewId);
          if (edge == null) continue;
          var ends = new ArrayList<dev.architect.model.generic.EdgeView.End>();
          for (var end : edge.ends())
            ends.add(
                end.role().equals(role) && member.equals(end.memberId())
                    ? new dev.architect.model.generic.EdgeView.End(end.viewId(), role, target)
                    : end);
          if (!ends.equals(edge.ends())) scope.put(edge.withEnds(ends));
        }
        new SetValue(connection, ValuePath.of(p.key()), new Many(values)).execute(scope);
      }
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
                  scope.env().endIsChain(item.stereotype(), e)
                      ? new Many(List.of(new Ref(target)))
                      : new Ref(target))
              .execute(scope);
      }
    }
  }

  @Override
  public String label() {
    return "Change " + role;
  }
}
