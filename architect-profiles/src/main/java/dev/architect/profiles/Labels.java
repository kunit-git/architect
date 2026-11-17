package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import java.util.*;

/**
 * Renders the text bound by notation and message templates (docs/profile-definition.md): a node's
 * lines, its compartments, an edge's label and the accessibility label, all from typed property
 * values. The shared scene, the SVG export and screen readers use the same strings.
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

  /**
   * The text of {@code item} under {@code notation}, with the presentation's first holding variant
   * applied (see {@link Appearance#effective}).
   */
  public static Rendered render(
      ProfileEnvironment env, ItemLookup model, Notation notation, Item item) {
    notation = Appearance.effective(env, model, notation, item);
    var lines = new ArrayList<String>();
    var sections = new ArrayList<Section>();
    switch (notation) {
      case Notation.Node n -> {
        for (var t : n.text()) lines.add(message(env, model, t.template(), item));
        for (var c : n.compartments()) {
          var members = new ArrayList<String>();
          if (c.children() != null) {
            for (var child : children(env, model, item, c.children()))
              members.add(message(env, model, c.template(), child));
          } else if (env.value(model, item, c.property()).orElse(null) instanceof Many m)
            for (var v : m.values())
              members.add(
                  Templates.render(
                      c.template(),
                      key ->
                          v instanceof Struct s
                              ? text(env, model, s.fields().get(key))
                              : key.equals("value") ? text(env, model, v) : ""));
          if (!members.isEmpty() || !c.hideEmpty())
            sections.add(new Section(c.id(), c.label(), members));
        }
      }
      case Notation.Edge e -> {
        if (e.label() != null) lines.add(message(env, model, e.label(), item));
      }
    }
    var accessibility =
        notation.accessibility() != null
            ? message(env, model, notation.accessibility(), item)
            : env.stereotype(item.stereotype())
                    .map(Stereotype::label)
                    .orElse(item.stereotype().toString())
                + (lines.isEmpty() || lines.getFirst().isEmpty() ? "" : " " + lines.getFirst());
    return new Rendered(lines, sections, accessibility);
  }

  /**
   * One line of a {@link Notation.Link}: to a view of {@code target}, labelled {@code label}; with
   * {@code toLine} to a line or hub showing it rather than a shape.
   */
  public record LinkLine(
      UUID target,
      String label,
      Notation.LineStyle line,
      Notation.Decoration sourceEnd,
      Notation.Decoration targetEnd,
      boolean toLine) {
    public LinkLine(
        UUID target,
        String label,
        Notation.LineStyle line,
        Notation.Decoration sourceEnd,
        Notation.Decoration targetEnd) {
      this(target, label, line, sourceEnd, targetEnd, false);
    }
  }

  /** The lines {@code notation}'s links draw from {@code item}, in stored order. */
  public static List<LinkLine> links(
      ProfileEnvironment env, ItemLookup model, Notation.Node notation, Item item) {
    var out = new ArrayList<LinkLine>();
    for (var link : notation.links()) {
      if (link.self()) {
        var label = link.label() == null ? "" : message(env, model, link.label(), item);
        out.add(
            new LinkLine(item.id(), label, link.line(), link.sourceEnd(), link.targetEnd(), true));
        continue;
      }
      if (link.owner()) {
        if (item.ownerId() == null) continue;
        var label = link.label() == null ? "" : message(env, model, link.label(), item);
        out.add(
            new LinkLine(item.ownerId(), label, link.line(), link.sourceEnd(), link.targetEnd()));
        continue;
      }
      if (!(env.value(model, item, link.property()).orElse(null) instanceof Many m)) continue;
      for (var v : m.values()) {
        var target = v instanceof Struct s ? s.fields().get(link.to()) : v;
        if (!(target instanceof Ref r)) continue;
        var label =
            link.label() == null
                ? ""
                : Templates.render(
                    link.label(),
                    key -> v instanceof Struct s ? text(env, model, s.fields().get(key)) : "");
        out.add(new LinkLine(r.target(), label, link.line(), link.sourceEnd(), link.targetEnd()));
      }
    }
    return out;
  }

  /**
   * The items {@code owner} owns in containment role {@code role}: in order when they are ordered,
   * otherwise by ID.
   */
  public static List<Item> children(
      ProfileEnvironment env, ItemLookup model, Item owner, String role) {
    return model.children(owner.id()).stream()
        .filter(c -> role.equals(Ordering.role(env, model, c)))
        .sorted(Ordering.ORDER)
        .toList();
  }

  /** A template over {@code item}'s stored properties. */
  public static String message(ItemLookup model, String template, Item item) {
    return Templates.render(template, key -> text(null, model, item.values().get(key)));
  }

  /** A template over {@code item}'s properties, derived ones included. */
  public static String message(
      ProfileEnvironment env, ItemLookup model, String template, Item item) {
    return Templates.render(
        template, key -> text(env, model, env.value(model, item, key).orElse(null)));
  }

  /**
   * The display text of a value: references show their target's label or name ({@link
   * dev.architect.profiles.model.Names#referenceText}), lists join with commas. Without {@code
   * env}, names are read by the default key.
   */
  static String text(ProfileEnvironment env, ItemLookup model, Value value) {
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
              .flatMap(i -> dev.architect.profiles.model.Names.referenceText(env, model, i))
              .orElse(r.target().toString());
      case Many m -> String.join(", ", m.values().stream().map(v -> text(env, model, v)).toList());
      case Struct s -> "";
    };
  }
}
