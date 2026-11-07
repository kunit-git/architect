package dev.architect.interchange.uml;

import java.util.*;

/**
 * How the fourteen UML diagram types of the bundled profile map to UMLDI's diagram classes (UML
 * 2.5.1 Annex B): the class, its {@code kind} for interaction diagrams, and the context UMLDI names
 * as the diagram's {@code modelElement} (none for the structure and use case diagrams, which
 * UMLDI's {@code no_modelElement} constraints forbid one; their package owns them).
 *
 * <p>An interaction overview diagram is owned by an activity in the profile, so it is a {@code
 * UMLActivityDiagram} of that activity (UML 17.10: a variant of activity diagrams); UMLDI's {@code
 * overview} kind, whose context is an interaction, is read as a sequence diagram, as is the {@code
 * table} kind, whose table labels have no drawing in Architect.
 */
final class UmlDi {
  static final String NS = Xmi.UML_NS + "/UMLDI";

  /** One mapping; {@code context} is the metaclass of the diagram's modelElement, or null. */
  record Type(String umldi, String kind, String context) {
    boolean hasContext() {
      return context != null;
    }
  }

  static final Map<String, Type> TYPES =
      Map.ofEntries(
          Map.entry("ClassDiagram", new Type("UMLClassDiagram", null, null)),
          Map.entry("PackageDiagram", new Type("UMLPackageDiagram", null, null)),
          Map.entry("ComponentDiagram", new Type("UMLComponentDiagram", null, null)),
          Map.entry(
              "CompositeStructureDiagram",
              new Type("UMLCompositeStructureDiagram", null, "StructuredClassifier")),
          Map.entry("DeploymentDiagram", new Type("UMLDeploymentDiagram", null, null)),
          Map.entry("ObjectDiagram", new Type("UMLObjectDiagram", null, null)),
          Map.entry("ProfileDiagram", new Type("UMLProfileDiagram", null, null)),
          Map.entry("UseCaseDiagram", new Type("UMLUseCaseDiagram", null, null)),
          Map.entry("ActivityDiagram", new Type("UMLActivityDiagram", null, "Activity")),
          Map.entry("InteractionOverviewDiagram", new Type("UMLActivityDiagram", null, "Activity")),
          Map.entry(
              "StateMachineDiagram", new Type("UMLStateMachineDiagram", null, "StateMachine")),
          Map.entry(
              "SequenceDiagram", new Type("UMLInteractionDiagram", "sequence", "Interaction")),
          Map.entry(
              "CommunicationDiagram",
              new Type("UMLInteractionDiagram", "communication", "Interaction")),
          Map.entry("TimingDiagram", new Type("UMLInteractionDiagram", "timing", "Interaction")));

  /**
   * The profile diagram type of a UMLDI diagram class and interaction kind, for files without one.
   */
  static Optional<String> typeOf(String umldi, String kind) {
    if (umldi.equals("UMLInteractionDiagram")) {
      var k = kind == null || kind.isEmpty() ? "sequence" : kind;
      return Optional.of(
          switch (k) {
            case "communication" -> "CommunicationDiagram";
            case "timing" -> "TimingDiagram";
            default -> "SequenceDiagram";
          });
    }
    for (var e : new TreeMap<>(TYPES).entrySet())
      if (e.getValue().umldi().equals(umldi) && !e.getKey().equals("InteractionOverviewDiagram"))
        return Optional.of(e.getKey());
    return Optional.empty();
  }

  private UmlDi() {}
}
