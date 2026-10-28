package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * The queries and checks of UML use cases (clause 18) on generic items. A use case names its
 * subjects; owning a use case does not make a classifier its subject. Includes and extends are
 * owned by the including and extending use case.
 */
public final class UmlUseCases {
  private final Uml uml;
  private final UmlStructure structure;

  private UmlUseCases(Uml uml) {
    this.uml = uml;
    this.structure = UmlStructure.of(uml);
  }

  public static UmlUseCases of(Uml uml) {
    return new UmlUseCases(uml);
  }

  /** {@code UseCase::allIncludedUseCases()}: the use cases it includes, transitively. */
  public Set<UUID> allIncludedUseCases(Item useCase) {
    var out = new LinkedHashSet<UUID>();
    var todo = new ArrayDeque<UUID>(List.of(useCase.id()));
    while (!todo.isEmpty())
      for (var include : uml.children(todo.pop(), "Include")) {
        var addition = ref(include, "addition");
        if (addition != null && out.add(addition)) todo.add(addition);
      }
    return out;
  }

  /** The associations with an end typed by {@code classifier}. */
  public List<Item> associations(UUID classifier) {
    var out = new ArrayList<Item>();
    for (var i : uml.model.items())
      if (uml.is(i, "Association") && uml.endTypes(i).contains(classifier)) out.add(i);
    return out;
  }

  void associations(Item useCase, UmlChecks.Out out) {
    var subjects = new HashSet<>(refs(useCase, "subject"));
    for (var a : associations(useCase.id())) {
      var ends = structure.associationEnds(a);
      if (ends.size() != 2) {
        out.add("", "association " + uml.name(a.id()) + " has " + ends.size() + " ends", a.id());
        continue;
      }
      for (var e : ends) {
        var other = uml.item(e.type()).orElse(null);
        if (other == null || other.id().equals(useCase.id()) || !uml.is(other, "UseCase")) continue;
        if (refs(other, "subject").stream().anyMatch(subjects::contains))
          out.add(
              "",
              "it is associated with use case "
                  + text(other, "name")
                  + ", which applies to the same subject",
              a.id(),
              other.id());
      }
    }
  }
}
