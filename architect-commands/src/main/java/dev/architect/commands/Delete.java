package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * Deletes elements, diagrams or views as one transaction, with the consequences listed by {@link
 * DeletionImpact}: owned descendants, connected relationships, owned diagrams and affected views
 * are removed, and optional references from surviving elements are cleared. Deleting a diagram or a
 * view never deletes the elements it shows. Preview the impact with {@link
 * ModelEditor#previewDelete} before asking the user to confirm.
 */
public record Delete(Set<UUID> ids) implements Command {
  public Delete {
    ids = Collections.unmodifiableSortedSet(new TreeSet<>(ids));
    if (ids.isEmpty()) throw new IllegalArgumentException("Nothing to delete");
  }

  public static Delete of(UUID... ids) {
    return new Delete(Set.of(ids));
  }

  @Override
  public void execute(EditContext ctx) {
    var impact = CommandSupport.deletionImpact(ctx, ids);
    for (var usage : impact.clearedReferences()) {
      var source = ctx.element(usage.sourceId()).orElseThrow();
      ctx.put(ElementProperties.with(source, usage.field(), null));
    }
    impact.views().forEach(ctx::removeView);
    impact.diagrams().forEach(ctx::removeDiagram);
    impact.elements().forEach(ctx::removeElement);
  }

  @Override
  public String label() {
    return ids.size() == 1 ? "Delete" : "Delete " + ids.size() + " items";
  }
}
