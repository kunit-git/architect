package dev.architect.profile.kerml;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Derivation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import java.util.ArrayList;
import java.util.List;

/**
 * Capability {@code org.architect.kerml.semantics/1}, its derivations (ADR 0018): for a derived
 * property whose {@code derivation} is this capability, given the snapshot and the item, the value
 * below, or none when it would be empty. Deterministic; the names and documentation read the item
 * and its owned items, the derived features the resolver's index of the snapshot and libraries.
 *
 * <ul>
 *   <li>{@code displayName} of any element: {@code <shortName> name}, either part alone when the
 *       other is absent.
 *   <li>{@code documentation} of any element: the bodies of its owned {@code Documentation} items
 *       in order, separated by a blank line (SV2-02: documentation is owned elements, each with its
 *       own identity).
 *   <li>{@code docLines} of any element: that documentation as lines for a {@code doc} compartment,
 *       each paragraph wrapped at word boundaries to {@value #DOC_WIDTH} code points (a longer word
 *       stays whole); blank lines are kept between paragraphs.
 *   <li>{@code qualifiedName} of any element: its names from its outermost named namespace, joined
 *       by {@code ::}; none for an unnamed element or one in an unnamed namespace.
 *   <li>{@code kind} of any element: its stereotype's label ({@code Part usage}), a browser view's
 *       column.
 *   <li>{@code effectiveTypes} of a feature: its types, typed or through what it subsets,
 *       redefines, references or chains, the most specific ones only (KerML Feature::type).
 *   <li>{@code inheritedFeatures} of a type: the features it inherits and does not redefine,
 *       nearest generals first (KerML Type::inheritedFeature).
 *   <li>{@code supertypes} of a type: every type it specializes, directly or not, its implicit
 *       library generals included (KerML Type::allSupertypes()), nearest first.
 * </ul>
 */
public final class KermlSemantics implements Derivation {
  public static final int DOC_WIDTH = 40;

  private final dev.architect.profile.kerml.semantics.Implicit implicit;

  /** KerML's own implicit specializations. */
  public KermlSemantics() {
    this(dev.architect.profile.kerml.semantics.Implicit.kerml());
  }

  /**
   * With a language's implicit specializations: SysML installs KerML's table with its own entries
   * first, which still treats a KerML-only model as KerML does.
   */
  public KermlSemantics(dev.architect.profile.kerml.semantics.Implicit implicit) {
    this.implicit = java.util.Objects.requireNonNull(implicit);
  }

  /** The implicit specializations the resolver applies. */
  public dev.architect.profile.kerml.semantics.Implicit implicit() {
    return implicit;
  }

  /** The implicit specializations installed for {@code env}: its semantics capability's. */
  public static dev.architect.profile.kerml.semantics.Implicit implicit(ProfileEnvironment env) {
    return env.service(KermlProfile.SEMANTICS.id(), dev.architect.profiles.Derivation.class)
                .orElse(null)
            instanceof KermlSemantics s
        ? s.implicit
        : dev.architect.profile.kerml.semantics.Implicit.kerml();
  }

  @Override
  public Value derive(ProfileEnvironment env, ItemLookup model, Item item, PropertyDescriptor p) {
    return switch (p.key()) {
      case "displayName" -> text(displayName(item));
      case "documentation" -> text(documentation(env, model, item));
      case "docLines" -> {
        var lines = docLines(documentation(env, model, item));
        yield lines.isEmpty()
            ? null
            : new Value.Many(lines.stream().map(l -> (Value) new Value.Text(l)).toList());
      }
      case "qualifiedName" -> {
        var kerml = dev.architect.profile.kerml.semantics.Kerml.cached(env, model);
        String q;
        synchronized (kerml) {
          q = kerml.qualifiedName(item.id());
        }
        yield q == null ? null : text(q);
      }
      case "kind" ->
          env.stereotype(item.stereotype())
              .map(s -> (Value) new Value.Text(s.label()))
              .orElse(null);
      case "effectiveTypes" -> refs(env, model, item, true);
      case "inheritedFeatures" -> refs(env, model, item, false);
      case "supertypes" -> {
        var kerml = dev.architect.profile.kerml.semantics.Kerml.cached(env, model);
        List<java.util.UUID> ids;
        synchronized (kerml) {
          ids = kerml.supertypes(item.id());
        }
        yield ids.isEmpty()
            ? null
            : new Value.Many(ids.stream().map(id -> (Value) new Value.Ref(id)).toList());
      }
      default -> null;
    };
  }

  /** A feature's effective types, or a type's inherited features, as references. */
  private static Value refs(ProfileEnvironment env, ItemLookup model, Item item, boolean types) {
    var kerml = dev.architect.profile.kerml.semantics.Kerml.cached(env, model);
    List<java.util.UUID> ids;
    synchronized (kerml) {
      ids = types ? kerml.effectiveTypes(item.id()) : kerml.inheritedFeatures(item.id());
    }
    return ids.isEmpty()
        ? null
        : new Value.Many(ids.stream().map(id -> (Value) new Value.Ref(id)).toList());
  }

  private static Value text(String s) {
    return s.isEmpty() ? null : new Value.Text(s);
  }

  public static String displayName(Item item) {
    var shortName = string(item, "shortName");
    var name = string(item, "name");
    if (shortName.isEmpty()) return name;
    return name.isEmpty() ? "<" + shortName + ">" : "<" + shortName + "> " + name;
  }

  /** The bodies of the owned documentation of {@code item}, in order. */
  public static String documentation(ProfileEnvironment env, ItemLookup model, Item item) {
    var documentation =
        new dev.architect.model.generic.StereotypeId(KermlProfile.NS, "Documentation");
    var bodies = new ArrayList<String>();
    for (var child : ordered(env, model, item))
      if (env.stereotype(child.stereotype()).isPresent()
          && env.isA(child.stereotype(), documentation)) bodies.add(string(child, "body"));
    return String.join("\n\n", bodies);
  }

  private static List<Item> ordered(ProfileEnvironment env, ItemLookup model, Item item) {
    var children = new ArrayList<>(model.children(item.id()));
    if (children.isEmpty()) children.addAll(env.residentChildren(item.id()));
    children.sort(
        java.util.Comparator.comparing(
                Item::order,
                java.util.Comparator.nullsFirst(
                    java.util.Comparator.<dev.architect.model.OrderKey>naturalOrder()))
            .thenComparing(Item::id));
    return children;
  }

  public static List<String> docLines(String documentation) {
    var out = new ArrayList<String>();
    if (documentation.isEmpty()) return out;
    for (var paragraph : documentation.split("\\R", -1)) {
      var line = new StringBuilder();
      for (var word : paragraph.strip().split("\\s+")) {
        if (word.isEmpty()) continue;
        if (!line.isEmpty()
            && line.codePointCount(0, line.length()) + 1 + word.codePointCount(0, word.length())
                > DOC_WIDTH) {
          out.add(line.toString());
          line.setLength(0);
        }
        if (!line.isEmpty()) line.append(' ');
        line.append(word);
      }
      out.add(line.toString());
    }
    return out;
  }

  private static String string(Item item, String key) {
    return item.values().get(key) instanceof Value.Text t ? t.value() : "";
  }
}
