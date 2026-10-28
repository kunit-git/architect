package dev.architect.profile.uml;

import static dev.architect.profile.uml.Uml.*;

import dev.architect.model.generic.Item;
import java.util.*;

/**
 * The queries and checks of UML deployments (clause 19) on generic items. A deployment is owned by
 * its deployed artifact (an artifact or an instance of one) and names its location, a node, a part
 * of a node or an instance of a node; deployment specifications configure it.
 */
public final class UmlDeployments {
  private final Uml uml;

  private UmlDeployments(Uml uml) {
    this.uml = uml;
  }

  public static UmlDeployments of(Uml uml) {
    return new UmlDeployments(uml);
  }

  /** {@code DeploymentTarget::deployment}: the deployments to {@code target}. */
  public List<Item> deployments(UUID target) {
    return uml.referrers(target, "location").stream().filter(d -> uml.is(d, "Deployment")).toList();
  }

  /**
   * {@code DeploymentTarget::deployedElement}: the elements manifested by the artifacts deployed to
   * {@code target}.
   */
  public List<UUID> deployedElements(UUID target) {
    var out = new ArrayList<UUID>();
    for (var d : deployments(target)) {
      var artifact = uml.owner(d);
      if (!uml.is(artifact, "Artifact")) continue;
      for (var m : uml.children(artifact.id(), "Manifestation")) {
        var utilized = ref(m, "utilizedElement");
        if (utilized != null && !out.contains(utilized)) out.add(utilized);
      }
    }
    return out;
  }

  void specificationElements(Item specification, UmlChecks.Out out) {
    var deployment = uml.owner(specification);
    if (!uml.is(deployment, "Deployment")) return;
    var target = ref(deployment, "location");
    if (target == null) return;
    for (var e : deployedElements(target))
      if (!uml.is(e, "Component"))
        out.add(
            "",
            uml.name(e) + " is deployed to " + uml.name(target) + " but is not a component",
            e,
            target);
  }
}
