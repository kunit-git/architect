package dev.architect.model;

import java.util.*;

/** Derived stereotype information shared by notation, the desktop and agents (ADR 0008). */
public final class Stereotypes {
  private Stereotypes() {}

  /**
   * The stereotype applications owned by {@code elementId} whose stereotype exists, by stereotype
   * name then application ID.
   */
  public static List<StereotypeApplication> applications(
      ComponentRules.Lookup model, UUID elementId) {
    return model.children(elementId).stream()
        .filter(StereotypeApplication.class::isInstance)
        .map(StereotypeApplication.class::cast)
        .filter(a -> model.element(a.stereotypeId()).orElse(null) instanceof UmlStereotype)
        .sorted(
            Comparator.comparing((StereotypeApplication a) -> name(model, a.stereotypeId()))
                .thenComparing(Element::id))
        .toList();
  }

  /**
   * The stereotypes that may be applied to {@code element} and are not applied to it yet, by name
   * then ID.
   */
  public static List<UmlStereotype> applicable(ModelSnapshot snapshot, Element element) {
    var applied = new HashSet<UUID>();
    for (var e : snapshot.elements().values())
      if (e instanceof StereotypeApplication a && a.ownerId().equals(element.id()))
        applied.add(a.stereotypeId());
    return snapshot.elements().values().stream()
        .filter(UmlStereotype.class::isInstance)
        .map(UmlStereotype.class::cast)
        .filter(s -> s.metaclasses().contains(element.kind()) && !applied.contains(s.id()))
        .sorted(Comparator.comparing(UmlStereotype::name).thenComparing(Element::id))
        .toList();
  }

  private static String name(ComponentRules.Lookup model, UUID id) {
    return model.element(id).map(Element::label).orElse("?");
  }
}
