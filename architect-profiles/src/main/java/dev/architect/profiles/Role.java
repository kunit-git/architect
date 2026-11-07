package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * A named role of a connection stereotype and where its endpoint comes from. Connections have no
 * built-in source and target fields (docs/profile-definition.md): each role is bound to the storage
 * owner, to a single reference property, or to the members of a list of identified ends. Roles are
 * listed in order; the first is the source of a binary projection.
 */
public sealed interface Role {
  String id();

  /**
   * The endpoint is the item's storage owner (ADR 0009: a relationship is owned by its source), so
   * it is never stored a second time.
   */
  record Owner(String id, Set<StereotypeId> targets) implements Role {
    public Owner {
      targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    }
  }

  /**
   * The endpoint is the value of a reference property. A multi-valued one (a UML information flow's
   * sources) gives one end per reference, each identified by its target, so a view's end names the
   * reference it shows.
   */
  record Property(String id, String key) implements Role {}

  /**
   * Each member of the identified-structure list {@code key} is one end, its endpoint given by the
   * reference field {@code typeField}. With {@code firstIsOwner} the first end's endpoint is the
   * storage owner and its {@code typeField} is not stored (an association's end 0, ADR 0009).
   */
  record Ends(String id, String key, String typeField, boolean firstIsOwner, int minEnds)
      implements Role {}
}
