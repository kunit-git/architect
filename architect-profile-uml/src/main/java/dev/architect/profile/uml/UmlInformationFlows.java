package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import dev.architect.profiles.Role;
import java.util.*;

/**
 * The queries and checks of UML information flows (clause 20) on generic items. An information flow
 * is a packaged element naming its sources, targets, conveyed classifiers and the relationships,
 * edges, connectors and messages realizing it.
 */
public final class UmlInformationFlows {
  private final Uml uml;
  private final UmlStructure structure;

  private UmlInformationFlows(Uml uml) {
    this.uml = uml;
    this.structure = UmlStructure.of(uml);
  }

  public static UmlInformationFlows of(Uml uml) {
    return new UmlInformationFlows(uml);
  }

  /** The information flows conveying {@code classifier}. */
  public List<Item> conveyingFlows(UUID classifier) {
    var out = new ArrayList<Item>();
    for (var i : uml.model.items())
      if (uml.is(i, "InformationFlow") && refs(i, "conveyed").contains(classifier)) out.add(i);
    return out;
  }

  /**
   * The sources and targets of a relationship: its owner for an owner role, the named element for a
   * property role, and every end of an association on both sides.
   */
  public List<Set<UUID>> ends(Item relationship) {
    var sources = new LinkedHashSet<UUID>();
    var targets = new LinkedHashSet<UUID>();
    for (var r : uml.env.roles(relationship.stereotype()))
      switch (r) {
        case Role.Owner o -> sources.add(relationship.ownerId());
        case Role.Property p -> {
          var target = ref(relationship, p.key());
          if (target != null) targets.add(target);
        }
        case Role.Ends e -> {
          for (var end : structure.associationEnds(relationship))
            if (end.type() != null) {
              sources.add(end.type());
              targets.add(end.type());
            }
        }
      }
    return List.of(sources, targets);
  }

  void realization(Item flow, UmlChecks.Out out) {
    var sources = refs(flow, "informationSource");
    var targets = refs(flow, "informationTarget");
    for (var id : refs(flow, "realization")) {
      var r = uml.item(id).orElse(null);
      if (r == null) continue;
      var ends = ends(r);
      boolean forward = conform(sources, ends.get(0)) && conform(targets, ends.get(1));
      boolean backward = conform(sources, ends.get(1)) && conform(targets, ends.get(0));
      if (!forward && !backward)
        out.add(
            "realization",
            "realization "
                + uml.name(id)
                + " does not relate the sources and targets of the information flow",
            id);
    }
  }

  /** Every element is, or specializes, one of {@code ends}. */
  private boolean conform(List<UUID> elements, Set<UUID> ends) {
    for (var e : elements)
      if (uml.generalsAndSelf(e).stream().noneMatch(ends::contains) && !ends.contains(e))
        return false;
    return true;
  }

  void itemFlows(Item informationItem, UmlChecks.Out out) {
    var own = conveyingFlows(informationItem.id());
    var sources = new HashSet<UUID>();
    var targets = new HashSet<UUID>();
    for (var f : own) {
      sources.addAll(refs(f, "informationSource"));
      targets.addAll(refs(f, "informationTarget"));
    }
    for (var represented : refs(informationItem, "represented")) {
      if (!uml.is(represented, "InformationItem")) continue;
      for (var f : conveyingFlows(represented)) {
        var missing = new ArrayList<UUID>();
        for (var s : refs(f, "informationSource")) if (!sources.contains(s)) missing.add(s);
        for (var t : refs(f, "informationTarget")) if (!targets.contains(t)) missing.add(t);
        for (var m : missing)
          out.add(
              "represented",
              uml.name(represented)
                  + " flows to or from "
                  + uml.name(m)
                  + ", which no flow of "
                  + text(informationItem, "name")
                  + " does",
              represented,
              m);
      }
    }
  }
}
