package dev.architect.profiles;

import dev.architect.profiles.Value.*;
import java.util.*;

/**
 * Renders the text bound by notation and message templates (PLAN_PROFILE.md §8.1): a node's lines,
 * its compartments, an edge's label and the accessibility label, all from typed property values.
 * The shared scene, the SVG export and screen readers use the same strings.
 */
public final class Labels {
  private Labels() {}

  /** One compartment: its label and one line per member. */
  public record Section(String id, String label, List<String> lines) {
    public Section {
      lines = List.copyOf(lines);
    }
  }

  /** The rendered text of one presentation of one item. */
  public record Rendered(List<String> lines, List<Section> sections, String accessibility) {
    public Rendered {
      lines = List.copyOf(lines);
      sections = List.copyOf(sections);
    }
  }

  public static Rendered render(
      ProfileEnvironment env, ItemLookup model, Notation notation, Item item) {
    var lines = new ArrayList<String>();
    var sections = new ArrayList<Section>();
    switch (notation) {
      case Notation.Node n -> {
        for (var t : n.text()) lines.add(message(model, t.template(), item));
        for (var c : n.compartments()) {
          var members = new ArrayList<String>();
          if (item.values().get(c.property()) instanceof Many m)
            for (var v : m.values())
              members.add(
                  Templates.render(
                      c.template(),
                      key ->
                          v instanceof Struct s
                              ? text(model, s.fields().get(key))
                              : key.equals("value") ? text(model, v) : ""));
          sections.add(new Section(c.id(), c.label(), members));
        }
      }
      case Notation.Edge e -> {
        if (e.label() != null) lines.add(message(model, e.label(), item));
      }
    }
    var accessibility =
        notation.accessibility() != null
            ? message(model, notation.accessibility(), item)
            : env.stereotype(item.stereotype())
                    .map(Stereotype::label)
                    .orElse(item.stereotype().toString())
                + (lines.isEmpty() || lines.getFirst().isEmpty() ? "" : " " + lines.getFirst());
    return new Rendered(lines, sections, accessibility);
  }

  /** A template over {@code item}'s properties. */
  public static String message(ItemLookup model, String template, Item item) {
    return Templates.render(template, key -> text(model, item.values().get(key)));
  }

  /** The display text of a value: references show their target's name, lists join with commas. */
  static String text(ItemLookup model, Value value) {
    return switch (value) {
      case null -> "";
      case Text t -> t.value();
      case Bool b -> Boolean.toString(b.value());
      case Int i -> i.value().toString();
      case Decimal d -> d.value().toPlainString();
      case Literal l -> l.name();
      case Ref r ->
          model
              .item(r.target())
              .flatMap(i -> i.get("name"))
              .filter(Text.class::isInstance)
              .map(n -> ((Text) n).value())
              .orElse(r.target().toString());
      case Many m -> String.join(", ", m.values().stream().map(v -> text(model, v)).toList());
      case Struct s -> "";
    };
  }
}
