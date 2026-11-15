package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import java.util.*;

/**
 * Checks one item against its compiled stereotype: value types, multiplicities, enumeration
 * literals, member identities, derived and owner-derived values (category {@link Category#VALUE}),
 * and reference targets, ownership and connection roles ({@link Category#STRUCTURAL}). Findings
 * carry the value path, so editors and import reports can point at the field
 * (docs/profile-definition.md).
 */
public final class Conformance {
  /** The built-in codes; profile constraints may not reuse them. */
  public static final Set<String> CODES =
      Set.of(
          "UNKNOWN_STEREOTYPE",
          "ABSTRACT_STEREOTYPE",
          "UNKNOWN_PROPERTY",
          "MISSING_VALUE",
          "TYPE_MISMATCH",
          "UNKNOWN_LITERAL",
          "NOT_A_LIST",
          "MULTIPLICITY",
          "MEMBER_ID",
          "DUPLICATE_MEMBER",
          "DERIVED_STORED",
          "OWNER_DERIVED_STORED",
          "DANGLING_REFERENCE",
          "UNRESOLVED_MODEL_REFERENCE",
          "CROSS_MODEL_PROFILE",
          "REFERENCE_TARGET",
          "ROLE_TARGET",
          "ROLE_ENDS",
          "MISSING_OWNER",
          "ROOT_OWNED",
          "DANGLING_OWNER",
          "OWNER_NOT_ALLOWED",
          "OWNER_ROLE_REQUIRED",
          "OWNER_ROLE_DERIVABLE",
          "INVALID_OWNER_ROLE",
          "TOO_MANY_CHILDREN",
          "MISSING_CHILD",
          "OWNERSHIP_CYCLE",
          "ORDER_REQUIRED",
          "ORDER_NOT_ALLOWED",
          "DUPLICATE_ORDER_KEY",
          "DUPLICATE_VALUE",
          "RULE_LIMIT_EXCEEDED",
          "CAPABILITY_UNAVAILABLE",
          "LIBRARY_ITEM_CHANGED");

  private final ProfileEnvironment env;
  private final ItemLookup model;

  public Conformance(ProfileEnvironment env, ItemLookup model) {
    this.env = env;
    this.model = model;
  }

  public List<Finding> check(Item item) {
    var out = new ArrayList<Finding>();
    var stereotype = env.stereotype(item.stereotype());
    if (stereotype.isEmpty()) {
      add(
          out,
          Category.VALUE,
          item,
          "UNKNOWN_STEREOTYPE",
          "",
          item.stereotype() + " is not in the profile");
      return out;
    }
    if (stereotype.get().isAbstract())
      add(out, Category.VALUE, item, "ABSTRACT_STEREOTYPE", "", item.stereotype() + " is abstract");
    var ownerDerived = ownerDerivedPaths(env, item.stereotype());
    var declared = new HashSet<String>();
    for (var p : env.properties(item.stereotype())) {
      declared.add(p.key());
      property(item, ValuePath.of(p.key()), p, item.values().get(p.key()), ownerDerived, out);
    }
    for (var key : item.values().keySet())
      if (!declared.contains(key))
        add(
            out,
            Category.VALUE,
            item,
            "UNKNOWN_PROPERTY",
            key,
            "not a property of " + item.stereotype());
    var ordered = env.orderScope(item.stereotype()).isPresent();
    if (ordered && item.order() == null && item.ownerId() != null)
      add(out, Category.VALUE, item, "ORDER_REQUIRED", "", item.stereotype() + " has an order key");
    else if (!ordered && item.order() != null)
      add(
          out,
          Category.VALUE,
          item,
          "ORDER_NOT_ALLOWED",
          "",
          item.stereotype() + " has no order scope");
    owner(item, out);
    roles(item, out);
    children(item, out);
    library(item, out);
    out.sort(Finding.ORDER);
    return out;
  }

  /**
   * A library item is the library's copy, not editable model content: its stereotype, values and
   * (below the top level) owner equal the definition, and no item is added inside it. Structural,
   * so an edit that changes library content is rejected.
   */
  private void library(Item item, List<Finding> out) {
    var definition = env.libraryItem(item.id()).orElse(null);
    if (definition != null && env.isResident(item.id())) {
      add(
          out,
          Category.STRUCTURAL,
          item,
          "LIBRARY_ITEM_CHANGED",
          "",
          "an item of resident library "
              + env.libraryOf(item.id()).orElseThrow().id()
              + " is supplied by the profile, not stored in a model");
      return;
    }
    if (definition != null) {
      var library = env.libraryOf(item.id()).orElseThrow().id();
      String changed = null;
      if (!definition.stereotype().equals(item.stereotype())) changed = "";
      else if (definition.ownerId() != null && !definition.ownerId().equals(item.ownerId()))
        changed = "";
      else {
        var keys = new TreeSet<>(definition.values().keySet());
        keys.addAll(item.values().keySet());
        for (var key : keys)
          if (!Objects.equals(definition.values().get(key), item.values().get(key))) {
            changed = key;
            break;
          }
      }
      if (changed != null)
        add(
            out,
            Category.STRUCTURAL,
            item,
            "LIBRARY_ITEM_CHANGED",
            changed,
            "an item of library " + library + " is not edited in a model");
      return;
    }
    if (item.ownerId() != null && env.libraryOf(item.ownerId()).isPresent())
      add(
          out,
          Category.STRUCTURAL,
          item,
          "LIBRARY_ITEM_CHANGED",
          "",
          "library " + env.libraryOf(item.ownerId()).get().id() + " takes no new members");
  }

  /** Paths whose value is the storage owner and therefore never stored (ADR 0009). */
  static Set<String> ownerDerivedPaths(ProfileEnvironment env, StereotypeId stereotype) {
    var paths = new HashSet<String>();
    for (var role : env.roles(stereotype))
      if (role instanceof Role.Ends e && e.firstIsOwner())
        paths.add(ValuePath.of(e.key()).index(0).field(e.typeField()).toString());
    return paths;
  }

  private void property(
      Item item,
      ValuePath path,
      PropertyDescriptor p,
      Value value,
      Set<String> ownerDerived,
      List<Finding> out) {
    var at = path.toString();
    if (ownerDerived.contains(at)) {
      if (value != null)
        add(
            out,
            Category.VALUE,
            item,
            "OWNER_DERIVED_STORED",
            at,
            "is the owner; it is not stored");
      return;
    }
    if (value == null) {
      if (p.lower() > 0 && !p.derived())
        add(out, Category.VALUE, item, "MISSING_VALUE", at, p.label() + " is required");
      return;
    }
    if (p.derived()) {
      add(out, Category.VALUE, item, "DERIVED_STORED", at, "is derived; it is not stored");
      return;
    }
    if (!p.many()) {
      one(item, path, p.type(), value, ownerDerived, out);
      return;
    }
    if (!(value instanceof Many m)) {
      add(out, Category.VALUE, item, "NOT_A_LIST", at, p.label() + " holds several values");
      return;
    }
    int n = m.values().size();
    if (n < p.lower() || (p.upper() != -1 && n > p.upper()))
      add(out, Category.VALUE, item, "MULTIPLICITY", at, n + " values outside " + p.multiplicity());
    var members = new HashSet<UUID>();
    for (int i = 0; i < n; i++) {
      var v = m.values().get(i);
      one(item, path.index(i), p.type(), v, ownerDerived, out);
      if (v instanceof Struct s && s.memberId() != null && !members.add(s.memberId()))
        add(
            out,
            Category.STRUCTURAL,
            item,
            "DUPLICATE_MEMBER",
            path.index(i).toString(),
            s.memberId() + " is repeated");
    }
  }

  private void one(
      Item item,
      ValuePath path,
      ValueType type,
      Value value,
      Set<String> ownerDerived,
      List<Finding> out) {
    var at = path.toString();
    switch (type) {
      case ValueType.Primitive primitive -> {
        boolean ok =
            switch (primitive) {
              case TEXT -> value instanceof Text;
              case BOOLEAN -> value instanceof Bool;
              case INTEGER -> value instanceof Int;
              case DECIMAL -> value instanceof Decimal;
            };
        if (!ok)
          add(out, Category.VALUE, item, "TYPE_MISMATCH", at, "expected " + primitive.jsonName());
      }
      case ValueType.Enumeration e -> {
        if (!(value instanceof Literal l))
          add(out, Category.VALUE, item, "TYPE_MISMATCH", at, "expected a literal");
        else if (!e.literals().contains(l.name()))
          add(
              out,
              Category.VALUE,
              item,
              "UNKNOWN_LITERAL",
              at,
              l.name() + " is not one of " + e.literals());
      }
      case ValueType.Reference r -> {
        if (!(value instanceof Ref ref)) {
          add(out, Category.VALUE, item, "TYPE_MISMATCH", at, "expected a reference");
          return;
        }
        var target = model.stereotypeOf(ref.target());
        if (target.isEmpty()) {
          if (model.isForeign(ref.target()))
            out.add(
                new Finding(
                    Category.SEMANTIC,
                    Diagnostic.warning(
                        "UNRESOLVED_MODEL_REFERENCE",
                        at,
                        ref.target()
                            + " is in another model that is not available or no longer"
                            + " has it",
                        item.id())));
          else
            add(
                out,
                Category.STRUCTURAL,
                item,
                "DANGLING_REFERENCE",
                at,
                "no item " + ref.target());
        } else if (env.stereotype(target.get()).isEmpty())
          add(
              out,
              Category.STRUCTURAL,
              item,
              "CROSS_MODEL_PROFILE",
              at,
              ref.target()
                  + " is a "
                  + target.get()
                  + " of another model, which this model's profile does not know");
        else if (!env.isAnyOf(target.get(), r.targets()))
          add(
              out,
              Category.STRUCTURAL,
              item,
              "REFERENCE_TARGET",
              at,
              target.get() + " is not a " + names(r.targets()));
      }
      case ValueType.Structure s -> {
        if (!(value instanceof Struct struct)) {
          add(out, Category.VALUE, item, "TYPE_MISMATCH", at, "expected " + s.name());
          return;
        }
        if (s.identified() != (struct.memberId() != null))
          add(
              out,
              Category.VALUE,
              item,
              "MEMBER_ID",
              at,
              s.identified() ? "needs a member ID" : "has a member ID");
        for (var f : s.fields())
          property(item, path.field(f.key()), f, struct.fields().get(f.key()), ownerDerived, out);
        for (var key : struct.fields().keySet())
          if (s.field(key).isEmpty())
            add(
                out,
                Category.VALUE,
                item,
                "UNKNOWN_PROPERTY",
                path.field(key).toString(),
                "not a field of " + s.name());
      }
    }
  }

  private void owner(Item item, List<Finding> out) {
    var isRoot = env.isA(item.stereotype(), env.rootStereotype());
    if (item.ownerId() == null) {
      if (!isRoot)
        add(
            out,
            Category.STRUCTURAL,
            item,
            "MISSING_OWNER",
            "",
            "only the root " + env.rootStereotype() + " has no owner");
      return;
    }
    if (isRoot) {
      add(
          out,
          Category.STRUCTURAL,
          item,
          "ROOT_OWNED",
          "",
          "the root " + env.rootStereotype() + " has no owner");
      return;
    }
    // Only the model's own items own; another model's items are referenced, never owners.
    var owner =
        model.isForeign(item.ownerId())
            ? Optional.<StereotypeId>empty()
            : model.stereotypeOf(item.ownerId());
    if (owner.isEmpty()) {
      add(out, Category.STRUCTURAL, item, "DANGLING_OWNER", "", "no owner " + item.ownerId());
      return;
    }
    if (!env.canOwn(owner.get(), item.stereotype())) {
      // A connection owned through one of its roles reports the role instead (ROLE_TARGET).
      if (!ownerBound(item.stereotype()))
        add(
            out,
            Category.STRUCTURAL,
            item,
            "OWNER_NOT_ALLOWED",
            "",
            owner.get() + " cannot own " + item.stereotype());
      return;
    }
    var roles = env.ownerRoles(owner.get(), item.stereotype());
    if (item.ownerRole() == null) {
      var defaults = env.defaultRoles(owner.get(), item.stereotype());
      if (defaults.size() > 1)
        add(
            out,
            Category.STRUCTURAL,
            item,
            "OWNER_ROLE_REQUIRED",
            "",
            "owned as one of " + defaults);
    } else if (!roles.contains(item.ownerRole()))
      add(
          out,
          Category.STRUCTURAL,
          item,
          "INVALID_OWNER_ROLE",
          "",
          owner.get() + " has no containment role " + item.ownerRole() + " for it");
    else if (roles.size() == 1)
      add(
          out,
          Category.VALUE,
          item,
          "OWNER_ROLE_DERIVABLE",
          "",
          "the only role is " + roles.getFirst() + "; it is not stored");
  }

  /**
   * Bounded containment roles: holding more items than a role allows is structural (the edit adding
   * one is rejected); holding fewer than it requires is semantic, so an owner can be created before
   * its required parts.
   */
  private void children(Item item, List<Finding> out) {
    var bounded =
        env.containments(item.stereotype()).stream().filter(Containment::bounded).toList();
    if (bounded.isEmpty()) return;
    var counts = new HashMap<String, Integer>();
    for (var child : model.children(item.id())) {
      var role = env.ownerRole(item, child);
      if (role != null) counts.merge(role, 1, Integer::sum);
    }
    for (var c : bounded) {
      int n = counts.getOrDefault(c.role(), 0);
      if (c.upper() != -1 && n > c.upper())
        add(
            out,
            Category.STRUCTURAL,
            item,
            "TOO_MANY_CHILDREN",
            c.role(),
            n + " items in " + c.role() + ", which holds " + c.multiplicity());
      else if (n < c.lower())
        add(
            out,
            Category.SEMANTIC,
            item,
            "MISSING_CHILD",
            c.role(),
            c.role() + " holds " + c.multiplicity() + (n == 0 ? "; it is empty" : "; it has " + n));
    }
  }

  private boolean ownerBound(StereotypeId stereotype) {
    return env.roles(stereotype).stream()
        .anyMatch(r -> r instanceof Role.Owner || (r instanceof Role.Ends e && e.firstIsOwner()));
  }

  private void roles(Item item, List<Finding> out) {
    for (var role : env.roles(item.stereotype())) {
      var where = "roles/" + role.id();
      switch (role) {
        case Role.Owner o -> {
          var owner =
              item.ownerId() == null
                  ? Optional.<StereotypeId>empty()
                  : model.stereotypeOf(item.ownerId());
          if (owner.isPresent() && !env.isAnyOf(owner.get(), o.targets()))
            add(
                out,
                Category.STRUCTURAL,
                item,
                "ROLE_TARGET",
                where,
                "the owner is not a " + names(o.targets()));
        }
        case Role.Ends e -> {
          int n = item.get(e.key()).map(v -> v instanceof Many m ? m.values().size() : 0).orElse(0);
          if (n < e.minEnds())
            add(
                out,
                Category.STRUCTURAL,
                item,
                "ROLE_ENDS",
                where,
                n + " ends; " + role.id() + " needs " + e.minEnds());
          if (e.firstIsOwner() && item.ownerId() != null) {
            var targets = env.endTargets(item.stereotype(), e);
            var owner = model.stereotypeOf(item.ownerId());
            if (owner.isPresent() && !env.isAnyOf(owner.get(), targets))
              add(
                  out,
                  Category.STRUCTURAL,
                  item,
                  "ROLE_TARGET",
                  where,
                  "the owner is not a " + names(targets));
          }
        }
        case Role.Property p -> {}
      }
    }
  }

  private static String names(Set<StereotypeId> ids) {
    return ids.stream().map(StereotypeId::toString).reduce((a, b) -> a + " or " + b).orElse("item");
  }

  private static void add(
      List<Finding> out, Category category, Item item, String code, String path, String message) {
    out.add(new Finding(category, Diagnostic.error(code, path, message, item.id())));
  }
}
