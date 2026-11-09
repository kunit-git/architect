package dev.architect.profiles;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import java.math.BigInteger;
import java.util.*;

/**
 * Identifiers the tool assigns: properties declared with a {@code sequence} such as {@code "{n}"}
 * or {@code "REQ-{n}"} (docs/profile-definition.md). The items of a sequence are those of the
 * stereotype that first declares the key, with its specializations, so a SysML requirement and a
 * requirement specializing it count in one sequence. A new or copied item gets one more than the
 * highest number in use; values that do not follow the format are kept and only checked for
 * uniqueness. Two items of a sequence with the same non-empty value are a structural {@code
 * DUPLICATE_VALUE}, so an edit that reuses an identifier is rejected.
 */
public final class Sequences {
  public static final String PLACEHOLDER = "{n}";

  private Sequences() {}

  /** Whether {@code format} has exactly one {@code {n}} and no other brace. */
  public static boolean validFormat(String format) {
    int at = format.indexOf(PLACEHOLDER);
    if (at < 0 || format.indexOf(PLACEHOLDER, at + 1) >= 0) return false;
    var rest = format.substring(0, at) + format.substring(at + PLACEHOLDER.length());
    return rest.indexOf('{') < 0 && rest.indexOf('}') < 0;
  }

  /** The stereotype whose items share the sequence of {@code key}: its most general declarer. */
  public static StereotypeId scope(ProfileEnvironment env, StereotypeId stereotype, String key) {
    StereotypeId out = stereotype;
    for (var s : env.linearization(stereotype)) {
      var declared = env.stereotype(s);
      if (declared.isPresent()
          && declared.get().properties().stream().anyMatch(p -> p.key().equals(key))) out = s;
    }
    return out;
  }

  /**
   * The next value of {@code p}'s sequence for an item of {@code stereotype} in {@code model}: one
   * more than the highest number any item of the sequence holds in its format, or 1.
   */
  public static Value.Text next(
      ProfileEnvironment env, ItemLookup model, StereotypeId stereotype, PropertyDescriptor p) {
    var scope = scope(env, stereotype, p.key());
    var highest = BigInteger.ZERO;
    for (var item : model.items()) {
      if (!env.isA(item.stereotype(), scope)) continue;
      if (!(item.values().get(p.key()) instanceof Value.Text t)) continue;
      var n = number(p.sequence(), t.value());
      if (n != null && n.compareTo(highest) > 0) highest = n;
    }
    return new Value.Text(
        p.sequence().replace(PLACEHOLDER, highest.add(BigInteger.ONE).toString()));
  }

  /**
   * {@code values} with the next value of each sequence property of {@code stereotype} it does not
   * set. {@code model} must include the items created earlier in the same edit.
   */
  public static SortedMap<String, Value> assign(
      ProfileEnvironment env,
      ItemLookup model,
      StereotypeId stereotype,
      SortedMap<String, Value> values) {
    for (var p : env.properties(stereotype))
      if (p.sequence() != null && !values.containsKey(p.key()))
        values.put(p.key(), next(env, model, stereotype, p));
    return values;
  }

  /**
   * {@code copy} with a new value for each sequence property it holds, so that a duplicate does not
   * reuse the original's identifier. {@code model} must include the copies made before it.
   */
  public static Item renumber(ProfileEnvironment env, ItemLookup model, Item copy) {
    var out = copy;
    for (var p : env.properties(copy.stereotype()))
      if (p.sequence() != null && copy.values().containsKey(p.key()))
        out = out.with(p.key(), next(env, model, copy.stereotype(), p));
    return out;
  }

  /** The number {@code value} holds in {@code format}, or null when it does not follow it. */
  static BigInteger number(String format, String value) {
    int at = format.indexOf(PLACEHOLDER);
    var prefix = format.substring(0, at);
    var suffix = format.substring(at + PLACEHOLDER.length());
    if (value.length() <= prefix.length() + suffix.length()
        || !value.startsWith(prefix)
        || !value.endsWith(suffix)) return null;
    var digits = value.substring(prefix.length(), value.length() - suffix.length());
    for (int i = 0; i < digits.length(); i++)
      if (digits.charAt(i) < '0' || digits.charAt(i) > '9') return null;
    return new BigInteger(digits);
  }

  /**
   * A structural {@code DUPLICATE_VALUE} for every item whose sequence value another item of the
   * same sequence also holds. Empty values are not identifiers yet and are not compared.
   */
  static List<Finding> duplicates(ProfileEnvironment env, ItemLookup model) {
    var keys = new HashMap<StereotypeId, List<PropertyDescriptor>>();
    var holders = new HashMap<String, Map<String, List<UUID>>>();
    for (var item : model.items()) {
      var sequenced =
          keys.computeIfAbsent(
              item.stereotype(),
              s -> env.properties(s).stream().filter(p -> p.sequence() != null).toList());
      for (var p : sequenced) {
        if (!(item.values().get(p.key()) instanceof Value.Text t) || t.value().isEmpty()) continue;
        var group = scope(env, item.stereotype(), p.key()) + "/" + p.key();
        holders
            .computeIfAbsent(group, k -> new HashMap<>())
            .computeIfAbsent(t.value(), k -> new ArrayList<>())
            .add(item.id());
      }
    }
    var out = new ArrayList<Finding>();
    for (var group : holders.entrySet()) {
      var key = group.getKey().substring(group.getKey().lastIndexOf('/') + 1);
      for (var value : group.getValue().entrySet()) {
        var ids = value.getValue();
        if (ids.size() < 2) continue;
        Collections.sort(ids);
        for (var id : ids) {
          var others = ids.stream().filter(o -> !o.equals(id)).map(UUID::toString).toList();
          out.add(
              new Finding(
                  Category.STRUCTURAL,
                  Diagnostic.error(
                      "DUPLICATE_VALUE",
                      key,
                      key
                          + " \""
                          + value.getKey()
                          + "\" is also used by "
                          + String.join(", ", others),
                      id)));
        }
      }
    }
    return out;
  }
}
