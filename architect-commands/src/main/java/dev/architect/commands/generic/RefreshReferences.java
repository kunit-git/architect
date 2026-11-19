package dev.architect.commands.generic;

import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.profiles.model.Names;
import java.util.*;

/**
 * Brings the root item's {@link ForeignRefs} table up to date (docs/projects.md): an entry whose
 * target its model still has gets that model's current stereotype and name (after a rename there),
 * and an entry nothing in this model references or shows any more is removed. A target in use that
 * cannot be resolved (another model unavailable, or deleted there) keeps its last known entry. A
 * table already up to date changes nothing. {@link Session#save} runs it before writing.
 */
public record RefreshReferences() implements Edit {
  @Override
  public void execute(EditScope scope) {
    var s = scope.snapshot();
    var root = s.item(s.modelId()).orElse(null);
    if (root == null) return;
    var table = ForeignRefs.of(root);
    if (table.isEmpty()) return;
    var used = new HashSet<UUID>();
    for (var item : s.items()) for (var v : item.values().values()) refs(v, used);
    var referenceBoxes = new HashSet<UUID>();
    for (var n : s.nodes().values()) {
      used.add(n.itemId());
      if (NodeView.FOREIGN_REFERENCE.equals(n.presentation())) referenceBoxes.add(n.itemId());
    }
    for (var e : s.edges().values()) used.add(e.itemId());
    var next = new TreeMap<UUID, ForeignRefs.Entry>();
    table.forEach(
        (id, entry) -> {
          if (!used.contains(id) || s.contains(id)) return;
          var found = scope.foreign().find(id);
          next.put(
              id,
              found
                  .map(
                      f ->
                          new ForeignRefs.Entry(
                              f.model(),
                              f.item().stereotype(),
                              referenceBoxes.contains(id)
                                  ? scope.foreign().sourceName(f, s.environment())
                                  : Names.storedName(s.environment(), f.item())))
                  .orElse(entry));
        });
    if (!next.equals(table)) scope.put(ForeignRefs.with(root, next));
  }

  private static void refs(Value value, Set<UUID> out) {
    if (value instanceof Value.Ref r) out.add(r.target());
    else if (value instanceof Value.Many m) m.values().forEach(v -> refs(v, out));
    else if (value instanceof Value.Struct st) st.fields().values().forEach(v -> refs(v, out));
  }

  @Override
  public String label() {
    return "Update references to other models";
  }
}
