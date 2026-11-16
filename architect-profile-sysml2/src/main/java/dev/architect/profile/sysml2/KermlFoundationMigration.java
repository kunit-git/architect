package dev.architect.profile.sysml2;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.RecordMigration;
import java.util.*;

/**
 * SysML v2 1.x to 2.0.0 (ADR 0018): the profile is rebuilt on KerML, so the records move with it.
 *
 * <p>The mapping moves the 14 foundation stereotypes to {@code org.architect.kerml}, renames {@code
 * definition} to {@code types}, {@code payloadType} to {@code payloadTypes}, {@code expression} to
 * {@code result} and a membership import's {@code importedMember} to {@code importedMembership},
 * drops the {@code isReference} that attribute and reference usages derive (SV2-03), and renames
 * the ends of subclassification lines to {@code specific} and {@code general}.
 *
 * <p>The rewrite turns values into the items 2.0.0 keeps them as: an element's {@code
 * documentation} into a {@code Documentation} annotation; a transition's trigger, guard and effect
 * texts into its accept action, Boolean expression and effect action; a view's {@code exposes} into
 * membership exposes. A subclassification gets its owner as {@code specific} and its {@code
 * superclassifier} as {@code general}; a dependency its owner as client. Connector ends {@code
 * {feature, context}} become feature chains ({@code context.feature}). An assignment's target text
 * becomes the reference it names, or, when it names nothing, stays as a comment on the action.
 * Owner roles 2.0.0 no longer has (packages, definitions, usages, aliases, comments, metadata) move
 * to the role the new profile holds the item in. New items take IDs derived from their source item,
 * so the same model migrates to the same records.
 */
final class KermlFoundationMigration implements RecordMigration {
  static final String NS = Sysml2Profile.NS;
  static final String KERML = KermlProfile.NS;

  /** The stereotypes 1.x declared that 2.0.0 takes from KerML. */
  static final List<String> MOVED =
      List.of(
          "Comment",
          "Dependency",
          "Element",
          "Import",
          "LibraryPackage",
          "Membership",
          "MembershipImport",
          "Namespace",
          "NamespaceImport",
          "Package",
          "RootNamespace",
          "Subclassification",
          "TextualRepresentation",
          "Type");

  @Override
  public ProfileId profile() {
    return Sysml2Profile.ID;
  }

  @Override
  public Range from() {
    return Range.of("1.0.0", "2.0.0");
  }

  @Override
  public Range to() {
    return Range.of("2.0.0", "3.0.0");
  }

  @Override
  public Map<String, Object> mapping(ProfileEnvironment from, ProfileEnvironment to) {
    var rename = new TreeMap<String, Object>();
    for (var s : MOVED) rename.put(NS + ":" + s, KERML + ":" + s);
    var properties = new TreeMap<String, Object>();
    properties.put(NS + ":Usage", Map.of("definition", "types"));
    properties.put(NS + ":FlowUsage", Map.of("payloadType", "payloadTypes"));
    properties.put(NS + ":MembershipImport", Map.of("importedMember", "importedMembership"));
    for (var s :
        List.of(
            "CalculationDefinition", "CalculationUsage", "ConstraintDefinition", "ConstraintUsage"))
      properties.put(NS + ":" + s, Map.of("expression", "result"));
    return Map.of(
        "renameStereotypes",
        rename,
        "renameProperties",
        properties,
        "dropProperties",
        Map.of(
            NS + ":AttributeUsage", List.of("isReference"),
            NS + ":ReferenceUsage", List.of("isReference")),
        "renameEndRoles",
        Map.of(
            NS + ":Subclassification",
            Map.of("subclassifier", "specific", "superclassifier", "general")));
  }

  @Override
  public Rewrite rewrite(ProfileEnvironment from, ProfileEnvironment to, ItemLookup model) {
    return new Rewriter(to, model).run();
  }

  @Override
  public String toString() {
    return "sysml2 on KerML";
  }

  private static final class Rewriter {
    final ProfileEnvironment env;
    final ItemLookup model;
    final Map<UUID, Item> out = new LinkedHashMap<>();
    final Map<UUID, OrderKey> last = new HashMap<>();
    Kerml kerml;

    Rewriter(ProfileEnvironment env, ItemLookup model) {
      this.env = env;
      this.model = model;
    }

    /** Order keys 2.0.0 needs where 1.x had none (KerML members are ordered), or drops. */
    final Map<UUID, Optional<OrderKey>> orders = new HashMap<>();

    Rewrite run() {
      orders();
      for (var item : model.items()) rewrite(item);
      return new Rewrite(List.copyOf(out.values()), new TreeSet<>());
    }

    boolean ordered(StereotypeId st) {
      return env.stereotype(st).isPresent() && env.orderScope(st).isPresent();
    }

    /** The order an item has after the migration. */
    OrderKey orderOf(Item i) {
      var o = orders.get(i.id());
      return o == null ? i.order() : o.orElse(null);
    }

    /**
     * Unordered siblings that 2.0.0 orders follow the ordered ones, by name then ID, so the same
     * model gets the same keys; an order 2.0.0 does not allow is dropped.
     */
    void orders() {
      var byOwner = new TreeMap<UUID, List<Item>>();
      for (var i : model.items()) {
        if (i.ownerId() == null) continue;
        boolean wanted = ordered(i.stereotype());
        if (wanted && i.order() == null)
          byOwner.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i);
        else if (!wanted && i.order() != null) orders.put(i.id(), Optional.empty());
      }
      for (var e : byOwner.entrySet()) {
        OrderKey max = null;
        for (var c : model.children(e.getKey()))
          if (c.order() != null
              && ordered(c.stereotype())
              && (max == null || c.order().compareTo(max) > 0)) max = c.order();
        var items = new ArrayList<>(e.getValue());
        items.sort(
            Comparator.comparing(
                    (Item i) ->
                        i.values().get("name") instanceof Value.Text t ? t.value() : "\uffff")
                .thenComparing(Item::id));
        for (var i : items) {
          max = OrderKey.between(max, null);
          orders.put(i.id(), Optional.of(max));
        }
      }
    }

    StereotypeId sysml(String name) {
      return new StereotypeId(NS, name);
    }

    StereotypeId kerml(String name) {
      return new StereotypeId(KERML, name);
    }

    boolean isA(Item i, StereotypeId st) {
      return env.stereotype(i.stereotype()).isPresent() && env.isA(i.stereotype(), st);
    }

    void rewrite(Item item) {
      var values = new TreeMap<>(item.values());
      var role = item.ownerRole();
      var owner = item.ownerId() == null ? null : model.item(item.ownerId()).orElse(null);
      if (owner != null) role = role(owner, item, role);
      if (values.remove("documentation") instanceof Value.Text doc && !doc.value().isBlank())
        add(item, "documentation", kerml("Documentation"), Map.of("body", doc), true);
      if (isA(item, kerml("Subclassification"))) {
        if (owner != null) values.put("specific", new Value.Ref(owner.id()));
        var general = values.remove("superclassifier");
        if (general != null) values.put("general", general);
      }
      if (isA(item, kerml("Dependency")) && !values.containsKey("client") && owner != null)
        values.put("client", new Value.Many(List.of(new Value.Ref(owner.id()))));
      if (values.get("ends") instanceof Value.Many ends) values.put("ends", chains(ends));
      if (isA(item, sysml("TransitionUsage"))) transition(item, values);
      if (isA(item, sysml("AssignmentActionUsage"))
          && values.get("target") instanceof Value.Text target) {
        values.remove("target");
        var resolved = resolve(target.value(), item.ownerId());
        if (resolved != null) values.put("target", new Value.Ref(resolved));
        else
          add(
              item,
              "target",
              kerml("Comment"),
              Map.of("body", new Value.Text("Assignment target: " + target.value())),
              false);
      }
      if (isA(item, sysml("ViewUsage")) && values.remove("exposes") instanceof Value v)
        for (var target : refs(v))
          add(
              item,
              "expose/" + target,
              sysml("MembershipExpose"),
              Map.of("importedMembership", new Value.Ref(target)),
              false);
      var order = orderOf(item);
      if (!values.equals(item.values())
          || !Objects.equals(role, item.ownerRole())
          || !Objects.equals(order, item.order()))
        out.put(
            item.id(),
            new Item(
                item.id(),
                item.ownerId(),
                role,
                order,
                item.stereotype(),
                values,
                item.extensions()));
    }

    /** 1.x trigger, guard and effect texts as the transition's owned items. */
    void transition(Item t, SortedMap<String, Value> values) {
      if (values.remove("trigger") instanceof Value.Text trigger && !trigger.value().isBlank()) {
        var payload = trigger.value().strip().replaceFirst("^accept\\s+", "");
        add(
            t,
            "trigger",
            sysml("AcceptActionUsage"),
            Map.of("payload", new Value.Text(payload)),
            false,
            "trigger");
      }
      if (values.remove("guard") instanceof Value.Text guard && !guard.value().isBlank())
        add(
            t,
            "guard",
            kerml("BooleanExpression"),
            Map.of("result", new Value.Text(guard.value().strip())),
            false,
            "guard");
      if (values.remove("effect") instanceof Value.Text effect && !effect.value().isBlank()) {
        var text = effect.value().strip().replaceFirst("^do\\s+", "");
        if (text.startsWith("send "))
          add(
              t,
              "effect",
              sysml("SendActionUsage"),
              Map.of("payload", new Value.Text(text.substring("send ".length()).strip())),
              false,
              "effect");
        else {
          var action = resolve(text, t.ownerId());
          if (action != null)
            add(
                t,
                "effect",
                sysml("ActionUsage"),
                Map.of("references", new Value.Ref(action)),
                false,
                "effect");
          else
            add(
                t,
                "effect",
                kerml("Comment"),
                Map.of("body", new Value.Text("Effect: " + text)),
                false);
        }
      }
    }

    /** Ends {feature, context} as chains: through the context usage, then the feature. */
    Value.Many chains(Value.Many ends) {
      var mapped = new ArrayList<Value>();
      for (var v : ends.values()) {
        if (!(v instanceof Value.Struct s) || s.fields().containsKey("chain")) {
          mapped.add(v);
          continue;
        }
        var fields = new TreeMap<>(s.fields());
        var chain = new ArrayList<Value>();
        if (fields.remove("context") instanceof Value.Ref c) chain.add(c);
        if (fields.remove("feature") instanceof Value.Ref f) chain.add(f);
        if (!chain.isEmpty()) fields.put("chain", new Value.Many(chain));
        mapped.add(new Value.Struct(s.memberId(), fields));
      }
      return new Value.Many(mapped);
    }

    /**
     * The role {@code child} is held in under 2.0.0: its stored role while the new profile still
     * offers it, annotations for 1.x comments and metadata, else the default.
     */
    String role(Item owner, Item child, String stored) {
      var offered = env.ownerRoles(owner.stereotype(), child.stereotype());
      if (stored != null && offered.contains(stored)) return stored;
      if (stored != null
          && Set.of("comments", "textualRepresentations", "metadata").contains(stored)
          && offered.contains("annotations")) return "annotations";
      var defaults = env.defaultRoles(owner.stereotype(), child.stereotype());
      if (defaults.size() <= 1) return null;
      // Several (a part under a case: parts or actors): the general one, not one only a phrase
      // of the notation implies.
      return defaults.stream()
          .filter(r -> !Sysml2Language.ROLES.containsValue(r))
          .findFirst()
          .orElse(defaults.getFirst());
    }

    /** The element {@code text} names from {@code context}: a name, qualified or a chain's last. */
    UUID resolve(String text, UUID context) {
      if (context == null || !text.matches("[\\w'.:\\s]+")) return null;
      if (kerml == null) kerml = Kerml.of(env, model, Sysml2Language.SYSML.implicit());
      var steps = text.strip().split("\\s*\\.\\s*");
      UUID at = null;
      for (int i = 0; i < steps.length; i++) {
        var segments = List.of(steps[i].split("\\s*::\\s*"));
        Kerml.Resolution r;
        try {
          r =
              i == 0
                  ? kerml.resolve(segments, context, null)
                  : kerml.member(at, segments.getLast(), null, null);
        } catch (RuntimeException e) {
          return null;
        }
        if (r == null || !r.ok()) return null;
        at = r.element();
      }
      return at;
    }

    void add(Item owner, String key, StereotypeId st, Map<String, Value> values, boolean first) {
      add(owner, key, st, values, first, null);
    }

    /** Adds an item owned by {@code owner}, keyed by what it comes from. */
    void add(
        Item owner,
        String key,
        StereotypeId st,
        Map<String, Value> values,
        boolean first,
        String role) {
      var id = StableIds.v5(owner.id(), "sysml2-2.0.0/" + key);
      if (model.item(id).isPresent()) return;
      if (role == null) {
        var defaults = env.defaultRoles(owner.stereotype(), st);
        var offered = env.ownerRoles(owner.stereotype(), st);
        if (defaults.size() > 1 || (defaults.isEmpty() && !offered.isEmpty()))
          role = offered.contains("annotations") ? "annotations" : offered.getFirst();
      }
      out.put(
          id,
          new Item(
              id,
              owner.id(),
              role,
              ordered(st) ? order(owner.id(), first) : null,
              st,
              new TreeMap<>(values),
              dev.architect.model.Extensions.NONE));
    }

    /** An order key before the owner's children ({@code first}) or after those and earlier adds. */
    OrderKey order(UUID owner, boolean first) {
      OrderKey min = null, max = null;
      for (var c : model.children(owner)) {
        var o = orderOf(c);
        if (o == null || !ordered(c.stereotype())) continue;
        if (min == null || o.compareTo(min) < 0) min = o;
        if (max == null || o.compareTo(max) > 0) max = o;
      }
      if (first) return OrderKey.between(null, min);
      var after = last.containsKey(owner) ? last.get(owner) : max;
      var key = OrderKey.between(after, null);
      last.put(owner, key);
      return key;
    }

    static List<UUID> refs(Value v) {
      var out = new ArrayList<UUID>();
      if (v instanceof Value.Ref r) out.add(r.target());
      else if (v instanceof Value.Many m)
        for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
      return out;
    }
  }
}
