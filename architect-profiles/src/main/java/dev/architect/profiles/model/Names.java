package dev.architect.profiles.model;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import dev.architect.profiles.PropertyRole;
import dev.architect.profiles.Stereotype;
import java.util.*;

/**
 * Names of items and diagrams for people, by {@linkplain PropertyRole property role} rather than by
 * key (ADR 0019 §4): an item shows its label property when it has one with a value, otherwise its
 * name, otherwise its stereotype's label; qualified names join the owners' names with {@code ::}.
 * Used wherever a record is shown in text (reviews, conflicts, reports, trees). Generic code reads
 * and writes names and documentation only through this class and {@link ProfileEnvironment}.
 */
public final class Names {
  private Names() {}

  /** The item's display text, or a diagram's name, or the ID. */
  public static String name(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) {
      var d = s.diagrams().get(id);
      return d == null ? id.toString() : d.name();
    }
    return display(s.environment(), s, item);
  }

  /**
   * What {@code item} is shown as: its label (stored or derived) when not blank, else its stored
   * name when not blank, else its stereotype's label (or name, when the stereotype is unknown).
   */
  public static String display(ProfileEnvironment env, ItemLookup lookup, Item item) {
    var label =
        env.labelProperty(item.stereotype())
            .flatMap(p -> env.value(lookup, item, p.key()))
            .orElse(null);
    if (label instanceof Value.Text t && !t.value().isBlank()) return t.value();
    var name = storedName(env, item);
    if (!name.isBlank()) return name;
    return env.stereotype(item.stereotype())
        .map(Stereotype::label)
        .orElse(item.stereotype().name());
  }

  /**
   * How a reference to {@code item} reads in a template: its label when not blank, else its stored
   * name (even blank); empty when it has neither. Without {@code env} the default name key is read.
   */
  public static Optional<String> referenceText(
      ProfileEnvironment env, ItemLookup lookup, Item item) {
    if (env != null) {
      var label =
          env.labelProperty(item.stereotype())
              .flatMap(p -> env.value(lookup, item, p.key()))
              .orElse(null);
      if (label instanceof Value.Text t && !t.value().isBlank()) return Optional.of(t.value());
    }
    var key =
        env != null && env.stereotype(item.stereotype()).isPresent()
            ? env.nameProperty(item.stereotype()).map(PropertyDescriptor::key).orElse(null)
            : PropertyRole.NAME.defaultKey();
    return key != null && item.values().get(key) instanceof Value.Text t
        ? Optional.of(t.value())
        : Optional.empty();
  }

  /** The item's stored name, or its stereotype's name when it has none (for pickers and lists). */
  public static String nameOrKind(ProfileEnvironment env, Item item) {
    var name = storedName(env, item);
    return name.isBlank() ? item.stereotype().name() : name;
  }

  /**
   * The stored value of the item's name property, or "" when it has none. An item whose stereotype
   * the environment does not know (one of another model of the project) is read by the default key.
   */
  public static String storedName(ProfileEnvironment env, Item item) {
    var key =
        env.stereotype(item.stereotype()).isPresent()
            ? env.nameProperty(item.stereotype()).map(PropertyDescriptor::key).orElse(null)
            : PropertyRole.NAME.defaultKey();
    return key != null && item.values().get(key) instanceof Value.Text t ? t.value() : "";
  }

  /** The key a rename writes: the stored, single-valued text name property of the stereotype. */
  public static Optional<String> writableName(ProfileEnvironment env, Item item) {
    return env.nameProperty(item.stereotype()).map(PropertyDescriptor::key);
  }

  /** {@code item} with its name set to {@code name}; unchanged when it has no name property. */
  public static Item withName(ProfileEnvironment env, Item item, String name) {
    return writableName(env, item).map(k -> item.with(k, new Value.Text(name))).orElse(item);
  }

  /**
   * The item's documentation (stored or derived), "" when empty, or empty when its stereotype has
   * no documentation property.
   */
  public static Optional<String> documentation(
      ProfileEnvironment env, ItemLookup lookup, Item item) {
    var p = env.documentationProperty(item.stereotype());
    if (p.isEmpty()) return Optional.empty();
    return Optional.of(
        env.value(lookup, item, p.get().key()).orElse(null) instanceof Value.Text t
            ? t.value()
            : "");
  }

  /** The stereotype label of an item, "Diagram" for a diagram, or empty for an unknown ID. */
  public static String kind(Snapshot s, UUID id) {
    var item = s.item(id).orElse(null);
    if (item == null) return s.diagrams().containsKey(id) ? "Diagram" : "";
    return s.environment()
        .stereotype(item.stereotype())
        .map(Stereotype::label)
        .orElse(item.stereotype().name());
  }

  /**
   * The item's name preceded by its owners' names, without the model root: {@code Sales::Order},
   * each the stored name (never a label), or the stereotype label when blank. A diagram is
   * qualified by its owner. Cycles and missing owners end the chain.
   */
  public static String qualified(Snapshot s, UUID id) {
    var parts = new ArrayDeque<String>();
    var seen = new HashSet<UUID>();
    var d = s.diagrams().get(id);
    UUID current = id;
    if (d != null && s.item(id).isEmpty()) {
      parts.push(d.name());
      current = d.ownerId();
    }
    while (current != null && seen.add(current)) {
      var item = s.item(current).orElse(null);
      if (item == null || item.ownerId() == null) break;
      var name = storedName(s.environment(), item);
      parts.push(name.isBlank() ? kind(s, current) : name);
      current = item.ownerId();
    }
    if (parts.isEmpty()) parts.push(name(s, id));
    return String.join("::", parts);
  }

  /** {@code kind qualified}, for example {@code Class Sales::Order}. */
  public static String describe(Snapshot s, UUID id) {
    var kind = kind(s, id);
    return kind.isEmpty() ? id.toString() : kind + " " + qualified(s, id);
  }
}
