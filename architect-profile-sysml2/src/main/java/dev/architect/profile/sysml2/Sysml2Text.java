package dev.architect.profile.sysml2;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Derivation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Capability {@code org.architect.sysml2.text/1}: the texts the SysML notation shows, composed from
 * stored values only. Contract: for a derived property whose {@code derivation} is this capability,
 * given the snapshot and the item, the value below, or none when it would be empty; deterministic,
 * reading only the item and the names of the items it refers to.
 *
 * <ul>
 *   <li>{@code displayName} of any element: {@code <shortName> name}, either part alone when the
 *       other is absent (a requirement {@code <R1> MassLimit}).
 *   <li>{@code declaration} of a usage, in the textual notation's order: {@code <short> name :
 *       Def1, ~Def2 [multiplicity] :> subsetted :>> redefined ::> referenced = value}; a default
 *       value is {@code default = v} and an initial one {@code := v}. Conjugated port typings are
 *       prefixed with {@code ~}.
 *   <li>{@code label} of a transition: {@code trigger [guard] / effect}, each part only when set.
 *   <li>{@code isReference} of an attribute or reference usage: always true, as SysML 2.0 requires
 *       of both kinds.
 *   <li>{@code docLines} of any element: its documentation as lines for a {@code doc} compartment,
 *       each paragraph wrapped at word boundaries to {@value #DOC_WIDTH} code points (a longer word
 *       stays whole); blank lines are kept between paragraphs.
 * </ul>
 */
final class Sysml2Text implements Derivation {
  static final int DOC_WIDTH = 40;

  @Override
  public Value derive(ProfileEnvironment env, ItemLookup model, Item item, PropertyDescriptor p) {
    // Attribute and reference usages are always referential (validateAttributeUsageIsReference,
    // validateReferenceUsageIsReference); their descriptors derive the flag here.
    if (p.key().equals("isReference")) return new Value.Bool(true);
    if (p.key().equals("docLines")) {
      var lines = docLines(text(item, "documentation"));
      return lines.isEmpty()
          ? null
          : new Value.Many(lines.stream().map(l -> (Value) new Value.Text(l)).toList());
    }
    var text =
        switch (p.key()) {
          case "displayName" -> displayName(item);
          case "declaration" -> declaration(model, item);
          case "label" -> transitionLabel(env, model, item);
          default -> "";
        };
    return text.isEmpty() ? null : new Value.Text(text);
  }

  static String displayName(Item item) {
    var shortName = text(item, "shortName");
    var name = text(item, "name");
    if (shortName.isEmpty()) return name;
    return name.isEmpty() ? "<" + shortName + ">" : "<" + shortName + "> " + name;
  }

  static String declaration(ItemLookup model, Item item) {
    var out = new StringBuilder(displayName(item));
    var types = names(model, item, "types");
    if (!types.isEmpty()) {
      var prefix = bool(item, "isConjugated") ? "~" : "";
      append(out, ": " + prefix + String.join(", " + prefix, types));
    }
    var multiplicity = text(item, "multiplicity");
    if (!multiplicity.isEmpty()) append(out, "[" + multiplicity + "]");
    relation(out, ":>", names(model, item, "subsets"));
    relation(out, ":>>", names(model, item, "redefines"));
    relation(out, "::>", names(model, item, "references"));
    var value = text(item, "value");
    if (!value.isEmpty()) {
      if (bool(item, "isDefault")) append(out, "default");
      append(out, (bool(item, "isInitial") ? ":= " : "= ") + value);
    }
    return out.toString();
  }

  /**
   * {@code trigger [guard] / effect} of a transition, from its owned trigger, guard and effect
   * (SV2-10): an accept action's {@code accept payload}, a guard expression's text, and an effect
   * action's declaration ({@code send payload}, or the action it performs).
   */
  static String transitionLabel(ProfileEnvironment env, ItemLookup model, Item item) {
    String trigger = "", guard = "", effect = "";
    for (var child : model.children(item.id())) {
      var role =
          child.ownerRole() != null
              ? child.ownerRole()
              : env.defaultRole(item.stereotype(), child.stereotype());
      switch (role == null ? "" : role) {
        case "trigger" -> trigger = "accept " + text(child, "payload");
        case "guard" -> guard = text(child, "result");
        case "effect" -> effect = actionText(model, child);
        default -> {}
      }
    }
    var out = new StringBuilder(trigger.strip());
    if (!guard.isEmpty()) append(out, "[" + guard + "]");
    if (!effect.isEmpty()) append(out, "/ " + effect);
    return out.toString();
  }

  private static String actionText(ItemLookup model, Item action) {
    if (!text(action, "payload").isEmpty()) {
      var s = "send " + text(action, "payload");
      if (!text(action, "to").isEmpty()) s += " to " + text(action, "to");
      return s;
    }
    var names = names(model, action, "references");
    if (!names.isEmpty()) return String.join(", ", names);
    return displayName(action);
  }

  static List<String> docLines(String documentation) {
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

  private static void relation(StringBuilder out, String symbol, List<String> names) {
    if (!names.isEmpty()) append(out, symbol + " " + String.join(", ", names));
  }

  private static void append(StringBuilder out, String part) {
    if (!out.isEmpty()) out.append(' ');
    out.append(part);
  }

  /**
   * The display names of the items {@code key} refers to, in stored order; dangling ones skipped.
   */
  private static List<String> names(ItemLookup model, Item item, String key) {
    var out = new ArrayList<String>();
    for (var v : values(item, key))
      if (v instanceof Value.Ref r)
        model
            .item(r.target())
            .map(Sysml2Text::displayName)
            .filter(n -> !n.isEmpty())
            .ifPresent(out::add);
    return out;
  }

  private static List<Value> values(Item item, String key) {
    return item.get(key)
        .map(v -> v instanceof Value.Many m ? m.values() : List.of(v))
        .orElse(List.of());
  }

  private static String text(Item item, String key) {
    Optional<Value> v = item.get(key);
    return v.isPresent() && v.get() instanceof Value.Text t ? t.value().strip() : "";
  }

  private static boolean bool(Item item, String key) {
    return item.get(key).orElse(null) instanceof Value.Bool b && b.value();
  }
}
