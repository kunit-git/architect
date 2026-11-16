package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The contract of an edit policy (ADR 0014 §2, ADR 0018): a reviewed Java service, installed under
 * a capability ID that a profile requires, that keeps a language rule through any edit. After a
 * transaction's edits and before its validation, the editor asks each policy of the model's
 * environment once what records follow from the change (a rename that the names in expressions must
 * follow), and writes them in the same transaction: desktop, CLI and MCP edits behave alike, and
 * the follow-up is part of the same preview and undo step. Policies are not run on their own
 * results.
 */
@FunctionalInterface
public interface EditPolicy {
  /**
   * The complete records to write so that {@code after} keeps the rule; empty when nothing follows.
   * {@code changed} holds the IDs of the items the transaction's edits created, changed or removed.
   * A policy never deletes and must be deterministic.
   */
  List<Item> follow(ProfileEnvironment env, ItemLookup before, ItemLookup after, Set<UUID> changed);
}
