package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import java.util.List;

/**
 * The contract of a constraint capability (ADR 0014 §2): a reviewed Java service, installed with
 * Architect under a stable ID and version, that checks a constraint the rule language cannot
 * express. It reads the snapshot and the compiled environment and returns findings with the
 * constraint's code, category and severity; it never changes the model.
 */
@FunctionalInterface
public interface ConstraintCheck {
  /** The findings for {@code item}; empty when the constraint holds. */
  List<Finding> check(ProfileEnvironment env, ItemLookup model, Item item, Constraint constraint);
}
