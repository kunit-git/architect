package dev.architect.commands.generic;

import dev.architect.model.generic.Ids;
import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ProfilePackage;
import dev.architect.profiles.model.*;
import java.util.*;

/**
 * Rebinds the model to another compiled profile, as one transaction with any edits it is combined
 * with (ADR 0015 §6). Every record is then validated under the new environment, so a profile that
 * would make existing items invalid is rejected with their findings; edits adapting the items must
 * be part of the same transaction.
 *
 * <p>The new profile is another version of the model's root profile, or an extension of it, or a
 * profile it extends (FIX_ARCH.md PX1), and in every case keeps the root stereotype:
 *
 * <ul>
 *   <li><b>Adopting an extension:</b> the new closure contains the current root profile (at any
 *       version), so every record stays meaningful.
 *   <li><b>Dropping an extension:</b> the current closure contains the new root profile. Refused
 *       with {@code PROFILE_IN_USE}, naming the records, while an item, diagram or view uses a
 *       stereotype, diagram type or presentation of a package the change removes; retype or delete
 *       them first, or map them in the same transaction.
 * </ul>
 *
 * Any other change of root profile is a conversion and is refused ({@code
 * PROFILE_CHANGE_UNSUPPORTED}).
 */
public record ChangeProfile(ProfileEnvironment environment) implements Edit {
  public ChangeProfile {
    Objects.requireNonNull(environment);
  }

  @Override
  public void execute(EditScope scope) {
    var snapshot = scope.snapshot();
    var current = snapshot.manifest();
    var next = Manifest.of(current.modelId(), environment);
    var from = snapshot.environment();
    if (!next.profile().equals(current.profile())) {
      boolean adopts = ids(environment).contains(current.profile());
      boolean drops = ids(from).contains(next.profile());
      if ((!adopts && !drops) || !from.rootStereotype().equals(environment.rootStereotype()))
        throw Reject.of(
            Reject.PROFILE_CHANGE_UNSUPPORTED,
            "The model selects "
                + current.profile()
                + "; changing to "
                + next.profile()
                + " needs a conversion, which is not available. A model can change only to a"
                + " profile that extends its own or that its own extends, with the same root"
                + " stereotype");
    }
    var binding = new Binding(next, environment);
    if (!binding.equals(snapshot.binding())) scope.binding(binding);
  }

  /**
   * Refuses dropping packages that records still use. Runs after the transaction's other edits, so
   * a mapping in the same transaction (renaming stereotypes, presentations or diagram types)
   * counts.
   */
  static void requireUnused(Snapshot from, Snapshot to) {
    var removed = new TreeSet<String>();
    for (var id : ids(from.environment())) removed.add(id.value());
    for (var id : ids(to.environment())) removed.remove(id.value());
    if (removed.isEmpty()) return;
    var blocking = new TreeSet<UUID>();
    var kinds = new TreeSet<String>();
    for (var item : to.items())
      if (removed.contains(item.stereotype().namespace())) {
        blocking.add(item.id());
        kinds.add(item.stereotype().toString());
      }
    for (var d : to.diagrams().values())
      if (removed.contains(d.type().namespace())) {
        blocking.add(d.id());
        kinds.add(d.type().toString());
      }
    for (var n : to.nodes().values())
      if (removed.contains(Ids.namespaceOf(n.presentation()))) {
        blocking.add(n.id());
        kinds.add(n.presentation());
      }
    for (var e : to.edges().values())
      if (removed.contains(Ids.namespaceOf(e.presentation()))) {
        blocking.add(e.id());
        kinds.add(e.presentation());
      }
    if (blocking.isEmpty()) return;
    throw Reject.of(
        Reject.PROFILE_IN_USE,
        blocking.size()
            + " record(s) still use "
            + String.join(", ", removed)
            + " ("
            + String.join(", ", kinds)
            + "); change their type or delete them before dropping it",
        blocking.toArray(UUID[]::new));
  }

  private static Set<ProfileId> ids(ProfileEnvironment env) {
    var out = new HashSet<ProfileId>();
    for (ProfilePackage p : env.packages()) out.add(p.id());
    return out;
  }

  @Override
  public String label() {
    return "Change profile";
  }
}
