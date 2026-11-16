package dev.architect.interchange.uml;

import dev.architect.interchange.Loss;
import dev.architect.model.generic.*;
import dev.architect.profile.uml.Uml;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.Notation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * A model of a profile that extends UML, seen as plain UML for XMI (FIX_ARCH.md PX3, first cut):
 * each item of an extension stereotype becomes an instance of the nearest UML stereotype it
 * specializes, values UML does not declare are dropped, views switch to the nearest UML
 * presentation, and diagrams of extension diagram types are left out. Everything left out is
 * reported as a {@link Loss}; a model of UML itself is returned unchanged.
 *
 * <p>Writing the extension as a UML profile with stereotype applications is the second cut.
 */
final class UmlProjection {
  private UmlProjection() {}

  static final String NS = UmlProfile.ID.value();

  record Projected(Snapshot model, List<Loss> losses) {}

  static Projected of(Snapshot model) {
    var env = model.environment();
    if (env.root().id().equals(UmlProfile.ID)) return new Projected(model, List.of());
    var losses = new ArrayList<Loss>();
    var b = model.edit();
    var removed = new HashSet<UUID>();
    for (var item : model.items()) {
      if (item.stereotype().namespace().equals(NS)) continue;
      var base = base(env, item.stereotype());
      if (base == null) {
        removed.add(item.id());
        continue;
      }
      var values = new TreeMap<String, Value>();
      var dropped = new TreeSet<String>();
      for (var e : item.values().entrySet())
        if (env.property(base, e.getKey()).filter(p -> !p.derived()).isPresent())
          values.put(e.getKey(), e.getValue());
        else dropped.add(e.getKey());
      losses.add(
          new Loss(
              "EXTENSION_STEREOTYPE_NOT_EXPORTED",
              ExternalIds.nativeId(item.id()),
              base.name(),
              "'"
                  + label(item)
                  + "' is a "
                  + item.stereotype()
                  + " and was written as a UML "
                  + base.name()));
      if (!dropped.isEmpty())
        losses.add(
            new Loss(
                "EXTENSION_VALUE_NOT_EXPORTED",
                ExternalIds.nativeId(item.id()),
                base.name(),
                "'"
                    + label(item)
                    + "': "
                    + String.join(", ", dropped)
                    + " of "
                    + item.stereotype()
                    + " were not written"));
      b.put(
          new Item(
              item.id(),
              item.ownerId(),
              item.ownerRole(),
              item.order(),
              base,
              values,
              item.extensions()));
    }
    // An item of a kind outside UML is left out with what it owns.
    boolean grew = true;
    while (grew) {
      grew = false;
      for (var item : model.items())
        if (!removed.contains(item.id())
            && item.ownerId() != null
            && removed.contains(item.ownerId())) grew |= removed.add(item.id());
    }
    for (var id : removed) {
      var item = model.item(id).orElseThrow();
      b.removeItem(id);
      losses.add(
          new Loss(
              "ELEMENT_NOT_EXPORTED",
              ExternalIds.nativeId(id),
              item.stereotype().name(),
              "'"
                  + label(item)
                  + "' is a "
                  + item.stereotype()
                  + ", which is not a kind of UML element, and was not written"));
    }
    for (var d : model.diagrams().values())
      if (!d.type().namespace().equals(NS)) {
        b.removeDiagram(d.id());
        losses.add(
            new Loss(
                "DIAGRAM_NOT_EXPORTED",
                ExternalIds.nativeId(d.id()),
                d.type().name(),
                "Diagram '"
                    + d.name()
                    + "' is a "
                    + d.type()
                    + ", which is not a UML diagram type, and was not written"));
      }
    var kept = b.build();
    var views = kept.edit();
    for (var n : kept.nodes().values()) {
      if (removed.contains(n.itemId())) {
        views.removeView(n.id());
        continue;
      }
      var p = presentation(kept, n.itemId(), n.presentation(), false);
      if (p == null) views.removeView(n.id());
      else if (!p.equals(n.presentation())) views.put(n.withPresentation(p));
    }
    for (var e : kept.edges().values()) {
      if (removed.contains(e.itemId())) {
        views.removeView(e.id());
        continue;
      }
      var p = presentation(kept, e.itemId(), e.presentation(), true);
      if (p == null) views.removeView(e.id());
      else if (!p.equals(e.presentation())) views.put(e.withPresentation(p));
    }
    return new Projected(views.build(), losses);
  }

  /** The nearest UML stereotype {@code id} is or specializes; null if none. */
  static StereotypeId base(ProfileEnvironment env, StereotypeId id) {
    for (var s : env.linearization(id)) if (s.namespace().equals(NS)) return s;
    return null;
  }

  /** {@code current} if it is UML's, else the most specific UML presentation of the item. */
  private static String presentation(Snapshot s, UUID item, String current, boolean edge) {
    if (Ids.namespaceOf(current).equals(NS)) return current;
    var stereotype = s.item(item).map(Item::stereotype).orElse(null);
    if (stereotype == null) return null;
    for (var n : s.environment().presentations(stereotype))
      if (Ids.namespaceOf(n.id()).equals(NS) && (n instanceof Notation.Edge) == edge) return n.id();
    return null;
  }

  private static String label(Item item) {
    var name = Uml.text(item, "name");
    return name.isEmpty() ? item.stereotype().name() : name;
  }
}
