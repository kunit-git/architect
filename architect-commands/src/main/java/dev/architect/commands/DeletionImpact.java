package dev.architect.commands;

import dev.architect.model.ModelIndex;
import java.util.*;

/**
 * Everything a deletion affects, computed before anything is changed so that it can be shown for
 * confirmation and then applied as one undoable transaction.
 *
 * @param requested the IDs the user asked to delete
 * @param elements requested elements, their owned descendants and every relationship connected to
 *     any of them
 * @param clearedReferences optional references (attribute, parameter and port types, operation
 *     results) from surviving elements to deleted ones; they are set to null
 * @param diagrams requested diagrams and diagrams owned by deleted elements (with all their views)
 * @param views node and edge views removed: views of deleted elements and relationships, views on
 *     deleted diagrams, requested views and edges attached to removed nodes. Deleting a diagram or
 *     a view never deletes the elements it shows.
 */
public record DeletionImpact(
    SortedSet<UUID> requested,
    SortedSet<UUID> elements,
    List<ModelIndex.Usage> clearedReferences,
    SortedSet<UUID> diagrams,
    SortedSet<UUID> views) {
  public DeletionImpact {
    requested = Collections.unmodifiableSortedSet(new TreeSet<>(requested));
    elements = Collections.unmodifiableSortedSet(new TreeSet<>(elements));
    clearedReferences = List.copyOf(clearedReferences);
    diagrams = Collections.unmodifiableSortedSet(new TreeSet<>(diagrams));
    views = Collections.unmodifiableSortedSet(new TreeSet<>(views));
  }
}
