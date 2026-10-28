package dev.architect.commands.generic;

import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.*;
import java.util.Objects;

/**
 * Rebinds the model to another compiled version of its own root profile, as one transaction with
 * any edits it is combined with (ADR 0015 §6). Every record is then validated under the new
 * environment, so a version that would make existing items invalid is rejected with their findings;
 * edits adapting the items must be part of the same transaction. Selecting a different root profile
 * is a conversion and is refused ({@code PROFILE_CHANGE_UNSUPPORTED}). The previewed upgrade diff
 * and mapping of PLAN_PROFILE.md §6.3 build on this step.
 */
public record ChangeProfile(ProfileEnvironment environment) implements Edit {
  public ChangeProfile {
    Objects.requireNonNull(environment);
  }

  @Override
  public void execute(EditScope scope) {
    var current = scope.snapshot().manifest();
    var next = Manifest.of(current.modelId(), environment);
    if (!next.profile().equals(current.profile()))
      throw Reject.of(
          Reject.PROFILE_CHANGE_UNSUPPORTED,
          "The model selects "
              + current.profile()
              + "; changing to "
              + next.profile()
              + " needs a conversion, which is not available");
    var binding = new Binding(next, environment);
    if (!binding.equals(scope.snapshot().binding())) scope.binding(binding);
  }

  @Override
  public String label() {
    return "Change profile version";
  }
}
