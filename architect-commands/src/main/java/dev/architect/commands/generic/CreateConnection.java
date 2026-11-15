package dev.architect.commands.generic;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import java.util.*;

/**
 * Creates a connection from its endpoints by role (docs/profile-definition.md): an owner-bound role
 * makes its endpoint the storage owner (ADR 0009) and stores nothing else; a property role sets its
 * reference; an ends role gets one identified member per endpoint, the first owner-derived when the
 * role says so. A connection without an owner-bound role is owned by {@code owner}. Ineligible
 * endpoints are rejected with {@code ROLE_TARGET} by the same rule palettes and validation use.
 */
public record CreateConnection(
    UUID id,
    StereotypeId stereotype,
    Map<String, List<UUID>> endpoints,
    UUID owner,
    Map<String, Value> values)
    implements Edit {
  public CreateConnection {
    Objects.requireNonNull(stereotype);
    var copy = new LinkedHashMap<String, List<UUID>>();
    endpoints.forEach((k, v) -> copy.put(k, List.copyOf(v)));
    endpoints = Collections.unmodifiableMap(copy);
    values = Map.copyOf(values);
  }

  /** A binary connection from {@code source} in the first role to {@code target} in the second. */
  public static CreateConnection between(
      ProfileEnvironment env, StereotypeId stereotype, UUID source, UUID target) {
    var roles = env.roles(stereotype);
    if (roles.isEmpty()) throw Reject.of(Reject.NOT_A_CONNECTION, stereotype + " has no roles");
    var endpoints = new LinkedHashMap<String, List<UUID>>();
    if (roles.size() == 1) endpoints.put(roles.getFirst().id(), List.of(source, target));
    else {
      endpoints.put(roles.get(0).id(), List.of(source));
      endpoints.put(roles.get(1).id(), List.of(target));
    }
    return new CreateConnection(null, stereotype, endpoints, null, Map.of());
  }

  @Override
  public void execute(EditScope scope) {
    scope.concrete(stereotype);
    var env = scope.env();
    if (!env.isConnection(stereotype))
      throw Reject.of(Reject.NOT_A_CONNECTION, stereotype + " has no roles");
    for (var role : endpoints.keySet())
      if (env.role(stereotype, role).isEmpty())
        throw Reject.of(Reject.UNKNOWN_ROLE, stereotype + " has no role " + role);
    var all = scope.defaults(stereotype);
    for (var e : new TreeMap<>(values).entrySet())
      all.put(
          e.getKey(), scope.withMemberIds(scope.property(stereotype, e.getKey()), e.getValue()));
    scope.withSequences(stereotype, all);
    UUID storageOwner = owner;
    for (var role : env.roles(stereotype)) {
      var targets = endpoints.getOrDefault(role.id(), List.of());
      for (var t : targets) {
        var target = scope.require(t);
        if (!Connections.eligible(env, stereotype, role.id(), target.stereotype()))
          throw Reject.of(
              Reject.ROLE_TARGET,
              target.stereotype() + " cannot be the " + role.id() + " of " + stereotype,
              t);
      }
      switch (role) {
        case Role.Owner o -> {
          if (targets.size() != 1)
            throw Reject.of(Reject.INVALID_VALUE, "role " + o.id() + " has one endpoint");
          storageOwner = targets.getFirst();
        }
        case Role.Property p -> {
          boolean many = env.property(stereotype, p.key()).map(d -> d.many()).orElse(false);
          if (targets.size() > 1 && !many)
            throw Reject.of(Reject.INVALID_VALUE, "role " + p.id() + " has one endpoint");
          if (many && !targets.isEmpty())
            all.put(p.key(), new Many(targets.stream().map(t -> (Value) new Ref(t)).toList()));
          else if (!targets.isEmpty()) all.put(p.key(), new Ref(targets.getFirst()));
        }
        case Role.Ends e -> {
          var members = new ArrayList<Value>();
          for (int i = 0; i < targets.size(); i++) {
            var fields = new TreeMap<String, Value>();
            if (i == 0 && e.firstIsOwner()) storageOwner = targets.get(i);
            else if (env.endIsChain(stereotype, e))
              fields.put(e.typeField(), new Many(List.of(new Ref(targets.get(i)))));
            else fields.put(e.typeField(), new Ref(targets.get(i)));
            members.add(new Struct(null, fields));
          }
          if (!targets.isEmpty())
            all.put(
                e.key(),
                scope.withMemberIds(scope.property(stereotype, e.key()), new Many(members)));
        }
      }
    }
    if (storageOwner == null) throw Reject.of(Reject.MISSING_OWNER, stereotype + " needs an owner");
    scope.require(storageOwner);
    var item = new Item(scope.claim(id), storageOwner, null, stereotype, all);
    scope.put(Support.appendOrder(scope, item));
    scope.created(item.id());
  }

  @Override
  public String label() {
    return "Create " + stereotype.name();
  }
}
